package me.essde.essguard;

import me.essde.essguard.checks.CombatCheck;
import me.essde.essguard.checks.MovementCheck;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public final class EssGuard extends JavaPlugin {
    private ViolationManager violations;
    private MovementCheck movement;
    private CombatCheck combat;
    private int tick;
    private long previousTickNs;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        violations = new ViolationManager(this);
        movement = new MovementCheck(this);
        combat = new CombatCheck(this);

        Bukkit.getPluginManager().registerEvents(movement, this);
        Bukkit.getPluginManager().registerEvents(combat, this);

        Bukkit.getScheduler().runTaskTimer(this, () -> {
            tick++;
            long now = System.nanoTime();
            boolean serverLag = previousTickNs != 0L && now - previousTickNs > 75_000_000L;
            previousTickNs = now;
            for (Player player : Bukkit.getOnlinePlayers()) {
                movement.sample(player, tick, now, serverLag);
            }
        }, 1L, 1L);

        Bukkit.getScheduler().runTaskTimer(this, () -> violations.decay(), 20L, 20L);

        if (getCommand("essguard") != null) {
            getCommand("essguard").setExecutor((sender, command, label, args) -> {
                if (args.length == 0) {
                    sender.sendMessage("EssGuard 1.0.0 | /essguard reload | /essguard info <player>");
                    return true;
                }
                if (args[0].equalsIgnoreCase("reload") && sender.hasPermission("essguard.admin")) {
                    reloadConfig();
                    sender.sendMessage("EssGuard config reloaded.");
                    return true;
                }
                if (args[0].equalsIgnoreCase("info") && args.length > 1
                        && sender.hasPermission("essguard.admin")) {
                    Player target = Bukkit.getPlayerExact(args[1]);
                    if (target == null) {
                        sender.sendMessage("Player not found.");
                        return true;
                    }
                    sender.sendMessage("Speed " + violations.get(target, "Speed")
                            + " | Fly " + violations.get(target, "Fly")
                            + " | Jesus " + violations.get(target, "Jesus")
                            + " | Reach " + violations.get(target, "Reach"));
                    return true;
                }
                sender.sendMessage("No permission or unknown command.");
                return true;
            });
        }

        getLogger().info("EssGuard enabled for Paper 1.21.4 (alert-only).");
    }

    @Override
    public void onDisable() {
        if (movement != null) movement.shutdown();
        if (combat != null) combat.shutdown();
        previousTickNs = 0L;
    }

    public ViolationManager getViolations() {
        return violations;
    }
}
