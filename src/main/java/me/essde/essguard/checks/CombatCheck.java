package me.essde.essguard.checks;

import me.essde.essguard.EssGuard;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Conservative melee reach observer with simple lag compensation.
 *
 * Changes vs. the previous version:
 *  - only DamageCause.ENTITY_ATTACK is evaluated (sweep attacks / thorns / plugin damage
 *    are not reach evidence and used to produce false positives);
 *  - the base range comes from the attacker's ENTITY_INTERACTION_RANGE attribute;
 *  - the target is compared against its recent position history (ping window) instead of a
 *    tiny constant ping allowance, which was far too small to cover real movement during latency.
 *
 * Projectile travel distance is deliberately excluded; it is not melee reach evidence.
 */
public final class CombatCheck implements Listener {
    private static final long HISTORY_MS = 1500L;

    private final EssGuard plugin;
    private final Map<UUID, ArrayDeque<Sample>> history = new ConcurrentHashMap<>();

    private record Sample(long timeMs, double x, double y, double z) {}

    public CombatCheck(EssGuard plugin) {
        this.plugin = plugin;
    }

    public void shutdown() {
        history.clear();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        boolean teleport = event instanceof PlayerTeleportEvent;
        if (!teleport && !event.hasChangedPosition()) return;
        Location to = event.getTo();
        if (to == null) return;

        ArrayDeque<Sample> queue = history.computeIfAbsent(event.getPlayer().getUniqueId(), k -> new ArrayDeque<>());
        long now = System.currentTimeMillis();
        if (teleport) queue.clear(); // a teleport is a discontinuity, never interpolate across it
        queue.addLast(new Sample(now, to.getX(), to.getY(), to.getZ()));
        while (!queue.isEmpty() && now - queue.peekFirst().timeMs() > HISTORY_MS) queue.pollFirst();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        history.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        // Only a direct melee swing is reach evidence (not sweep, thorns, custom plugin damage).
        if (event.getCause() != DamageCause.ENTITY_ATTACK) return;
        if (!(event.getEntity() instanceof Player target)) return;
        if (!(event.getDamager() instanceof Player attacker)) return;
        if (attacker.equals(target) || attacker.isDead() || target.isDead()) return;
        if (attacker.getWorld() != target.getWorld()) return;

        FileConfiguration cfg = plugin.getConfig();
        if (!cfg.getBoolean("checks.reach.enabled", true)) return;
        if (attacker.hasPermission(cfg.getString("general.bypass-permission", "essguard.bypass"))
                || attacker.getGameMode() == GameMode.CREATIVE
                || attacker.getGameMode() == GameMode.SPECTATOR
                || attacker.isInsideVehicle() || attacker.isFlying() || attacker.isGliding()) return;
        if (hasCustomScale(attacker) || hasCustomScale(target)) return;

        int ping = Math.max(Math.max(0, attacker.getPing()), Math.max(0, target.getPing()));
        if (ping > cfg.getInt("checks.reach.max-ping-ms", 400)) return;

        AttributeInstance range = attacker.getAttribute(Attribute.ENTITY_INTERACTION_RANGE);
        double baseRange = range == null ? 3.0D : range.getValue();
        double limit = baseRange + cfg.getDouble("checks.reach.tolerance", 0.20D);

        long now = System.currentTimeMillis();
        long windowMs = ping + cfg.getLong("checks.reach.history-slack-ms", 100L);
        double distance = lagCompensatedDistance(attacker, target, now, windowMs);

        if (distance > limit) {
            plugin.getViolations().flag(attacker, "Reach", 0.8D,
                    String.format("distance=%.3f limit=%.3f ping=%d target=%s",
                            distance, limit, ping, target.getName()));
        } else {
            plugin.getViolations().reward(attacker, "Reach", 0.15D);
        }
    }

    /**
     * Smallest eye-to-hitbox distance over the target's current position and its positions
     * inside the latency window. Taking the minimum is the conservative choice: the attacker
     * saw the target somewhere in that window.
     */
    private double lagCompensatedDistance(Player attacker, Player target, long now, long windowMs) {
        Vector eye = attacker.getEyeLocation().toVector();
        BoundingBox box = target.getBoundingBox().expand(0.10D);
        Location targetLoc = target.getLocation();
        double best = distanceToBox(eye, box);

        ArrayDeque<Sample> queue = history.get(target.getUniqueId());
        if (queue == null || queue.isEmpty()) return best;

        long cutoff = now - windowMs;
        Sample anchor = null; // last sample older than the window = where the target was at its start
        for (Sample s : queue) {
            if (s.timeMs() < cutoff) {
                anchor = s;
                continue;
            }
            best = Math.min(best, distanceAt(eye, box, targetLoc, s));
        }
        if (anchor != null) best = Math.min(best, distanceAt(eye, box, targetLoc, anchor));
        return best;
    }

    private double distanceAt(Vector eye, BoundingBox currentBox, Location currentLoc, Sample s) {
        BoundingBox shifted = currentBox.clone().shift(
                s.x() - currentLoc.getX(), s.y() - currentLoc.getY(), s.z() - currentLoc.getZ());
        return distanceToBox(eye, shifted);
    }

    private double distanceToBox(Vector eye, BoundingBox box) {
        double x = Math.max(box.getMinX(), Math.min(eye.getX(), box.getMaxX()));
        double y = Math.max(box.getMinY(), Math.min(eye.getY(), box.getMaxY()));
        double z = Math.max(box.getMinZ(), Math.min(eye.getZ(), box.getMaxZ()));
        double dx = eye.getX() - x, dy = eye.getY() - y, dz = eye.getZ() - z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private boolean hasCustomScale(Player p) {
        AttributeInstance inst = p.getAttribute(Attribute.SCALE);
        return inst != null && Math.abs(inst.getValue() - 1.0D) > 0.001D;
    }
}