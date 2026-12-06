# EssGuard 1.21.4

Server-side anti-cheat for **Paper 1.21.4 / Java 21**.

## Current implementation

- Movement heuristics: **Speed**, **Fly**, and **Jesus**.
- Movement sampling accounts for movement attributes, gravity/jump attributes, variable sample gaps, ping, server tick delays, external velocity, damage, teleport and post-exemption grace periods.
- Movement scans the nearby block environment once per sample and reuses the result across Speed, Fly and Jesus checks.
- Loaded-chunk-only block queries for movement collision and environment checks; unknown/unloaded terrain is not treated as cheat evidence.
- Conservative collision-shape support checks and exemptions for common movement-altering terrain, effects, vehicles, and custom entity scale.
- Combat observation: **melee Reach** checks only direct entity attacks, uses the attacker's interaction-range attribute, and checks the target's recent position history for conservative ping compensation. Projectile hits are excluded.
- Violation levels, decay, staff alerts, /essguard reload, and /essguard info <player>.

## Build

Run: mvn clean package

Output: target/EssGuard-1.21.4.jar.

## Important

This is an early development build, not a production-certified anti-cheat. The checks are heuristic, not a packet-level movement simulator, and require live testing with normal players, different ping, effects, terrain, vehicles, knockback, and server load. Alerts are not proof for punishment. This build does not automatically kick or ban players.


## Source layout

- `EssGuard.java` — plugin startup, scheduler, and admin command.
- `checks/MovementCheck.java` — Speed, Fly, Jesus, movement sampling, movement event handling, grace periods, and per-player movement state.
- `checks/CombatCheck.java` — combat event handling, target movement history, and latency-compensated melee Reach checks.
- `ViolationManager.java` — shared violation levels, decay, and staff alerts.

Movement-specific state is nested inside `MovementCheck`; the former standalone `PlayerData.java` has been removed.
