package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ReactorStatus;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairResult;
import dev.voidcraft.model.repair.RepairStatus;
import dev.voidcraft.model.repair.RepairTarget;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldHitResult;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The engagement steps scenarios share. Each one is a crew member pressing a console key when the
 * console would show it is time, followed by a wait on what the production systems committed.
 *
 * <p>The scripts decide <em>when</em>. What happens — whether the array sees anything, whether a
 * lock settles, whether the mount is charged, where the round goes, what the shield absorbs, which
 * blocks break, which network loses its generation — is decided by the systems, and every wait here
 * is on their committed state.
 */
public final class CombatSteps {

    /** How long a crew waits for a sensor contact to deepen to an analysis. */
    static final int CONTACT_TIMEOUT = 2_400;

    /** How long a gunner waits for a lock to settle. */
    static final int LOCK_TIMEOUT = 1_200;

    /** How long a gunner waits for a mount to charge, cool and come off cooldown. */
    static final int READY_TIMEOUT = 1_600;

    /** How long a round may fly before the scenario gives up on it. */
    static final int FLIGHT_TIMEOUT = 600;

    /** How long a gunner holds a settled lock before firing: Issue #171's confirmation. */
    static final int LOCK_HOLD_TICKS = 40;

    /** How long a camera cut is held before the next key, so a watcher sees the shot. */
    public static final int SHOT_HOLD_TICKS = 40;

    /** How often an unanswered key is pressed again. */
    static final int REPRESS_TICKS = 20;

    private CombatSteps() {
    }

    // ------------------------------------------------------------------ crews

    /** Which consoles a ship's crew takes. */
    public enum Station {
        HELM, TACTICAL, ENGINEERING, DAMAGE_CONTROL
    }

    /**
     * Seats a ship's crew at its consoles and starts watching it.
     *
     * @param phase setup or running
     * @param label the step label
     * @param side the ship
     * @param stations which consoles are crewed
     * @return the step
     */
    public static ScenarioStep board(ScenarioLifecycle phase, String label, CrewedShip side, Set<Station> stations) {
        return ScenarioStep.act(phase, label, side + "'s crew take their stations", run -> {
            ScenarioContext ctx = run.context();
            ScenarioShip ship = side.ship(ctx);
            ScriptedCrew crew = ctx.crew();
            if (stations.contains(Station.ENGINEERING)) {
                side.engineer = crew.seat(side + " engineer", ship, StationRoles.ENGINEERING, true);
            }
            if (stations.contains(Station.HELM)) {
                side.pilot = crew.seat(side + " pilot", ship, StationRoles.HELM, true);
            }
            if (stations.contains(Station.TACTICAL)) {
                side.gunner = crew.seat(side + " gunner", ship, StationRoles.TACTICAL, true);
            }
            if (stations.contains(Station.DAMAGE_CONTROL)) {
                side.damageControl = crew.seat(side + " damage controller", ship, StationRoles.DAMAGE_CONTROL, false);
            }
            ctx.systems().damage().watch(ship.key());
            ctx.resources().hold(side + " damage watch", () -> ctx.systems().damage().forget(ship.key()));
            List<String> seated = new ArrayList<>();
            for (Station station : stations) {
                seated.add(station.name().toLowerCase(Locale.ROOT).replace('_', ' '));
            }
            run.beat(side + ": crew at " + String.join(", ", seated));
        });
    }

    /**
     * Grants each side the right to damage the other, and nobody else, for this run only.
     *
     * @param phase setup or running
     * @param label the step label
     * @param sides who fights whom: each ship may be damaged by the gunners of every other side
     * @return the step
     */
    public static ScenarioStep claims(ScenarioLifecycle phase, String label, List<CrewedShip> sides) {
        return ScenarioStep.act(phase, label, "scope damage claims so each side may hit the other", run -> {
            ScenarioContext ctx = run.context();
            for (CrewedShip victim : sides) {
                Set<dev.voidcraft.model.actor.ActorKey> attackers = new LinkedHashSet<>();
                for (CrewedShip attacker : sides) {
                    if (attacker != victim && attacker.gunner != null) {
                        attackers.add(attacker.gunner.actor());
                    }
                }
                if (attackers.isEmpty()) {
                    continue;
                }
                var owner = attackers.iterator().next();
                attackers.remove(owner);
                try {
                    ctx.systems().protection().scoped().grant(ctx.scope(), victim.ship(ctx).key(),
                            new dev.voidcraft.application.damage.DamageClaim(owner, attackers),
                            ctx.systems().protection().fileClaims());
                } catch (IllegalStateException refused) {
                    throw new ScenarioException(refused.getMessage());
                }
            }
            run.note("damage claims scoped to " + ctx.scope());
        });
    }

    /**
     * Engineering caps every warp core on a ship at a target it can shed, restarting any that
     * scrammed first.
     *
     * <p>This is the workaround for #241 — a placed reactor core declares more output than it can
     * cool — done the way Issue #241 says a crew would: from the Engineering console, through
     * {@code reactor.set_target} and {@code reactor.restart}. One key per tick, as a person would.
     *
     * @param phase setup or running
     * @param label the step label
     * @param side the ship
     * @param watts the target
     * @return the step
     */
    public static ScenarioStep capReactors(ScenarioLifecycle phase, String label, CrewedShip side, int watts) {
        Set<ComponentKey> targeted = new HashSet<>();
        Map<ComponentKey, Long> restarted = new HashMap<>();
        return ScenarioStep.of(phase, label, side + "'s engineer to cap every warp core at " + watts + " W (#241)", 1_200,
                run -> { },
                run -> {
                    ScenarioContext ctx = run.context();
                    ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
                    ShipKey ship = side.ship(ctx).key();
                    List<ComponentRecord> cores = read.generators(ship);
                    Map<PowerNodeId, ReactorStatus> reactors = read.reactors(ship);
                    if (cores.isEmpty()) {
                        return StepOutcome.CONTINUE;
                    }
                    boolean settled = true;
                    for (ComponentRecord core : cores) {
                        ReactorStatus status = reactors.get(PowerNodeId.ofComponent(core.key()));
                        if (status == null) {
                            settled = false;
                            continue;
                        }
                        if (status.state().targetWatts() != watts) {
                            settled = false;
                            if (targeted.add(core.key())) {
                                ctx.crew().reactorTarget(side.engineer(), core.key(), watts);
                                return StepOutcome.CONTINUE;
                            }
                        }
                        ReactorMode mode = status.state().mode();
                        if (mode == ReactorMode.SCRAMMED || mode == ReactorMode.SHUTDOWN) {
                            settled = false;
                            long last = restarted.getOrDefault(core.key(), Long.MIN_VALUE / 2);
                            if (run.elapsedTicks() - last >= 60) {
                                restarted.put(core.key(), run.elapsedTicks());
                                ctx.crew().reactorRestart(side.engineer(), core.key());
                                return StepOutcome.CONTINUE;
                            }
                        } else if (mode != ReactorMode.RUNNING) {
                            settled = false;
                        }
                    }
                    if (settled) {
                        run.beat(side + ": engineer set " + cores.size() + " warp cores to " + watts
                                + " W so none overheats (#241)");
                        return StepOutcome.DONE;
                    }
                    return StepOutcome.CONTINUE;
                },
                run -> {
                    ScenarioReadouts read = new ScenarioReadouts(run.context().systems());
                    ShipKey ship = side.ship(run.context()).key();
                    List<String> states = new ArrayList<>();
                    read.reactors(ship).forEach((node, status) -> states.add(node.value() + ":" + status.state().mode()
                            + "@" + status.state().targetWatts()));
                    return "cores " + states;
                });
    }

    // ------------------------------------------------------------------ helm

    /**
     * The pilot presses Forward, holds it, then All Stop, and the scenario waits for the hull to
     * come to rest.
     *
     * <p>The hold is the one deliberate delay in a script: long enough to see the ship move. It ends
     * early once the hull has moved {@code metres}. Everything else waits on committed state: the
     * press has to be APPLIED by the station pipeline, and "at rest" is the engine's own velocity.
     *
     * @param label the step label
     * @param side the ship
     * @param metres how far to move before All Stop
     * @param maxHoldTicks the longest Forward is held
     * @return the step
     */
    public static ScenarioStep helmBurn(String label, CrewedShip side, double metres, int maxHoldTicks) {
        Holder<CrewAction> forward = new Holder<>();
        Holder<CrewAction> stop = new Holder<>();
        Holder<WorldPoint> start = new Holder<>();
        Holder<Long> pressedAt = new Holder<>();
        Holder<Double> peak = new Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label, side + "'s pilot to fly a Helm burn and come to rest",
                maxHoldTicks + 1_200,
                run -> {
                    ScenarioContext ctx = run.context();
                    start.value = new ScenarioReadouts(ctx.systems()).frame(side.ship(ctx))
                            .map(frame -> frame.worldAnchor()).orElse(null);
                    forward.value = ctx.crew().helm(side.pilot(), HelmManeuvers.FORWARD);
                    pressedAt.value = run.elapsedTicks();
                    peak.value = 0.0;
                    stop.value = null;
                    run.beat(side + ": pilot presses FORWARD");
                },
                run -> {
                    ScenarioContext ctx = run.context();
                    ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
                    Optional<CommandAcknowledgement> drained = ctx.crew().drainOf(forward.value);
                    if (drained.isEmpty()) {
                        return StepOutcome.CONTINUE;
                    }
                    if (drained.orElseThrow().status() != CommandStatus.APPLIED) {
                        return StepOutcome.fail(side + "'s Forward press was " + drained.orElseThrow().status()
                                + drained.orElseThrow().reason().map(code -> " " + code).orElse(""));
                    }
                    double moved = displacement(read, side.ship(ctx), start.value);
                    peak.value = Math.max(peak.value, read.speed(side.ship(ctx)));
                    if (stop.value == null) {
                        if (moved >= metres || run.elapsedTicks() - pressedAt.value >= maxHoldTicks) {
                            stop.value = ctx.crew().helm(side.pilot(), HelmManeuvers.ALL_STOP);
                            pressedAt.value = run.elapsedTicks();
                            run.beat(String.format(Locale.ROOT, "%s: pilot presses ALL STOP (%.1f m travelled, %.1f m/s)",
                                    side, moved, read.speed(side.ship(ctx))));
                        }
                        return StepOutcome.CONTINUE;
                    }
                    if (run.elapsedTicks() - pressedAt.value >= 20 && read.speed(side.ship(ctx)) < 0.3) {
                        run.beat(String.format(Locale.ROOT, "%s: at rest after the burn, %.1f m from where it started"
                                + " (peak %.1f m/s)", side, displacement(read, side.ship(ctx), start.value), peak.value));
                        return StepOutcome.DONE;
                    }
                    return StepOutcome.CONTINUE;
                },
                run -> {
                    ScenarioReadouts read = new ScenarioReadouts(run.context().systems());
                    return String.format(Locale.ROOT, "speed %.2f m/s, moved %.1f m",
                            read.speed(side.ship(run.context())),
                            displacement(read, side.ship(run.context()), start.value));
                });
    }

    private static double displacement(ScenarioReadouts read, ScenarioShip ship, WorldPoint from) {
        if (from == null) {
            return 0.0;
        }
        return read.frame(ship).map(frame -> distance(frame.worldAnchor(), from)).orElse(0.0);
    }

    // ------------------------------------------------------------------ sensors and targeting

    /**
     * Waits until a gunner's seat plots another ship and its scan reaches a tier.
     *
     * @param label the step label
     * @param side the observing ship
     * @param target the ship to find
     * @param tier the tier to wait for
     * @return the step
     */
    public static ScenarioStep awaitContact(String label, CrewedShip side, CrewedShip target, ScanTier tier) {
        Holder<Boolean> plotted = new Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label,
                side + "'s sensors to find " + target + " and resolve it to " + tier, CONTACT_TIMEOUT,
                run -> plotted.value = false,
                run -> {
                    ScenarioContext ctx = run.context();
                    ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
                    Optional<ContactRecord> contact = read.contact(side.gunner(), target.ship(ctx).key());
                    if (contact.isEmpty() || !contact.orElseThrow().state().plotted()) {
                        return StepOutcome.CONTINUE;
                    }
                    if (!plotted.value) {
                        plotted.value = true;
                        run.beat("Sensors: " + side + " has a contact on " + target + " ("
                                + contact.orElseThrow().tier() + ")");
                    }
                    if (contact.orElseThrow().tier().compareTo(tier) >= 0) {
                        run.beat("Sensors: " + side + " resolved " + target + " to " + contact.orElseThrow().tier());
                        return StepOutcome.DONE;
                    }
                    return StepOutcome.CONTINUE;
                },
                run -> {
                    ScenarioContext ctx = run.context();
                    ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
                    ShipKey ship = side.ship(ctx).key();
                    return "contact=" + read.contact(side.gunner(), target.ship(ctx).key())
                            .map(held -> held.state() + "/" + held.tier()).orElse("none")
                            + ", array served " + side.array(ctx).map(array -> read.served(ship, array)).orElse(0) + " W";
                });
    }

    /**
     * The gunner presses Next Target until their designation is the named ship.
     *
     * @param label the step label
     * @param side the ship
     * @param target the ship to designate
     * @return the step
     */
    public static ScenarioStep designate(String label, CrewedShip side, CrewedShip target) {
        Holder<Long> lastPress = new Holder<>();
        Holder<Integer> presses = new Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label, side + "'s gunner to designate " + target, 600,
                run -> {
                    lastPress.value = Long.MIN_VALUE / 2;
                    presses.value = 0;
                },
                run -> {
                    ScenarioContext ctx = run.context();
                    ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
                    if (read.designated(side.gunner()).filter(target.ship(ctx).key()::equals).isPresent()) {
                        run.beat(side + ": gunner designated " + target + " (Next Target x" + presses.value + ")");
                        return StepOutcome.DONE;
                    }
                    if (run.elapsedTicks() - lastPress.value >= REPRESS_TICKS) {
                        lastPress.value = run.elapsedTicks();
                        presses.value++;
                        ctx.crew().nextTarget(side.gunner());
                    }
                    return StepOutcome.CONTINUE;
                },
                run -> side + "'s designation is " + new ScenarioReadouts(run.context().systems())
                        .designated(side.gunner()).map(ship -> "ship#" + ship.value()).orElse("nothing"));
    }

    /**
     * Waits until the gunner's lock on a ship is {@link LockState#LOCKED}, then holds it a moment.
     *
     * <p>The hold is Issue #171's: a gunner confirms a lock is held rather than merely reached before
     * committing to a shot. A lock that drops during the hold starts the hold again.
     *
     * @param label the step label
     * @param side the ship
     * @param target the target
     * @return the step
     */
    public static ScenarioStep awaitLock(String label, CrewedShip side, CrewedShip target) {
        Holder<Long> lockedAt = new Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label, side + "'s lock on " + target + " to settle and hold",
                LOCK_TIMEOUT,
                run -> lockedAt.value = null,
                run -> {
                    ScenarioContext ctx = run.context();
                    boolean locked = new ScenarioReadouts(ctx.systems()).lock(side.gunner(), target.ship(ctx).key())
                            == LockState.LOCKED;
                    if (!locked) {
                        lockedAt.value = null;
                        return StepOutcome.CONTINUE;
                    }
                    if (lockedAt.value == null) {
                        lockedAt.value = run.elapsedTicks();
                        run.beat(side + ": target LOCKED on " + target);
                    }
                    return run.elapsedTicks() - lockedAt.value >= LOCK_HOLD_TICKS ? StepOutcome.DONE : StepOutcome.CONTINUE;
                },
                run -> "lock is " + new ScenarioReadouts(run.context().systems())
                        .lock(side.gunner(), target.ship(run.context()).key()));
    }

    // ------------------------------------------------------------------ weapons

    /**
     * The gunner fires the primary weapon once it is charged, and the scenario reports what the
     * target's shield bank and hull committed.
     *
     * @param label the step label
     * @param side the firing ship
     * @param target the ship it faces
     * @return the step
     */
    public static ScenarioStep fire(String label, CrewedShip side, CrewedShip target) {
        return weaponStep(label, side, target, false);
    }

    /**
     * The gunner launches a guided torpedo at their designation once the tube is ready, and the
     * scenario follows the round until it is gone, then reports what the target committed.
     *
     * @param label the step label
     * @param side the launching ship
     * @param target the ship designated
     * @return the step
     */
    public static ScenarioStep launch(String label, CrewedShip side, CrewedShip target) {
        return weaponStep(label, side, target, true, true);
    }

    /**
     * The gunner launches a torpedo and the script goes on while it flies, so several rounds can be
     * in the air at once; {@link #awaitRounds} follows them down.
     *
     * @param label the step label
     * @param side the launching ship
     * @param target the ship designated
     * @return the step
     */
    public static ScenarioStep salvo(String label, CrewedShip side, CrewedShip target) {
        return weaponStep(label, side, target, true, false);
    }

    /**
     * Waits until every round some ships have in flight is gone, then reports what the target's
     * bank and hull committed.
     *
     * @param label the step label
     * @param target the ship being fired on
     * @param attackers the ships whose rounds to follow
     * @return the step
     */
    public static ScenarioStep awaitRounds(String label, CrewedShip target, List<CrewedShip> attackers) {
        Holder<Impact> before = new Holder<>();
        Holder<Integer> peak = new Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label, "every round at " + target + " to land", FLIGHT_TIMEOUT,
                run -> {
                    ScenarioContext ctx = run.context();
                    before.value = target.impactBefore == null
                            ? Impact.read(new ScenarioReadouts(ctx.systems()), target.ship(ctx).key())
                            : target.impactBefore;
                    peak.value = 0;
                },
                run -> {
                    ScenarioContext ctx = run.context();
                    ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
                    int flying = 0;
                    for (CrewedShip attacker : attackers) {
                        flying += read.rounds(attacker.ship(ctx).key()).size();
                    }
                    if (flying > peak.value) {
                        peak.value = flying;
                        if (flying > 1) {
                            run.beat(flying + " rounds in flight at once");
                        }
                    }
                    if (flying > 0) {
                        return StepOutcome.CONTINUE;
                    }
                    run.beat(before.value.describe(target.name(), Impact.read(read, target.ship(ctx).key())));
                    target.impactBefore = null;
                    return StepOutcome.DONE;
                },
                run -> "");
    }

    private static ScenarioStep weaponStep(String label, CrewedShip side, CrewedShip target, boolean torpedo) {
        return weaponStep(label, side, target, torpedo, true);
    }

    private static ScenarioStep weaponStep(
            String label, CrewedShip side, CrewedShip target, boolean torpedo, boolean follow) {
        Holder<CrewAction> press = new Holder<>();
        Holder<Impact> before = new Holder<>();
        Holder<Set<ProjectileKey>> inFlight = new Holder<>();
        Holder<Long> resolvedAt = new Holder<>();
        Holder<Double> launchRange = new Holder<>();
        String weapon = torpedo ? "torpedo" : "spinal mount";
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label,
                side + "'s gunner to " + (torpedo ? "launch a torpedo at " : "fire the spinal mount at ") + target,
                READY_TIMEOUT + FLIGHT_TIMEOUT,
                run -> {
                    press.value = null;
                    inFlight.value = Set.of();
                    resolvedAt.value = null;
                },
                run -> {
                    ScenarioContext ctx = run.context();
                    ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
                    ShipKey ship = side.ship(ctx).key();
                    ShipKey victim = target.ship(ctx).key();
                    if (press.value == null) {
                        boolean ready = torpedo
                                ? side.launcher(ctx).map(tube -> read.launcherReady(ship, tube)).orElse(false)
                                        && read.roundsLoaded(ship) > 0
                                : side.weapon(ctx).map(mount -> read.weaponReady(ship, mount)).orElse(false);
                        if (!ready) {
                            return StepOutcome.CONTINUE;
                        }
                        before.value = Impact.read(read, victim);
                        if (!follow && target.impactBefore == null) {
                            target.impactBefore = before.value;
                        }
                        press.value = torpedo ? ctx.crew().launch(side.gunner()) : ctx.crew().fire(side.gunner());
                        if (press.value.refusedLocally().isPresent()) {
                            return StepOutcome.fail(press.value.describe());
                        }
                        return StepOutcome.CONTINUE;
                    }
                    if (resolvedAt.value == null) {
                        Optional<CommandAcknowledgement> drained = ctx.crew().drainOf(press.value);
                        if (drained.isEmpty()) {
                            return StepOutcome.CONTINUE;
                        }
                        if (drained.orElseThrow().status() != CommandStatus.APPLIED) {
                            return StepOutcome.fail(side + "'s " + weapon + " press was " + drained.orElseThrow().status()
                                    + drained.orElseThrow().reason().map(code -> " " + code).orElse(""));
                        }
                        if (torpedo) {
                            Set<ProjectileKey> rounds = new HashSet<>();
                            for (ProjectileState round : read.rounds(ship)) {
                                rounds.add(round.key());
                            }
                            if (rounds.isEmpty()) {
                                return StepOutcome.CONTINUE;
                            }
                            inFlight.value = rounds;
                            launchRange.value = read.frame(target.ship(ctx))
                                    .map(frame -> distance(frame.worldAnchor(),
                                            read.rounds(ship).get(0).position())).orElse(0.0);
                            run.beat(String.format(Locale.ROOT, "%s: torpedo away at %s, %.0f m out",
                                    side, target, launchRange.value));
                        } else {
                            run.beat(side + ": spinal mount FIRED at " + target);
                        }
                        resolvedAt.value = run.elapsedTicks();
                        return follow ? StepOutcome.CONTINUE : StepOutcome.DONE;
                    }
                    if (torpedo) {
                        Set<ProjectileKey> still = new HashSet<>();
                        for (ProjectileState round : read.rounds(ship)) {
                            if (inFlight.value.contains(round.key())) {
                                still.add(round.key());
                            }
                        }
                        if (!still.isEmpty()) {
                            return StepOutcome.CONTINUE;
                        }
                    } else if (run.elapsedTicks() - resolvedAt.value < 3) {
                        return StepOutcome.CONTINUE;
                    }
                    Impact after = Impact.read(read, victim);
                    String line = before.value.describe(target.name(), after);
                    if (!after.touched(before.value)) {
                        // Say what the frames can: a fixed mount's line leaves its target when
                        // either hull has turned or slid since the geometry was laid out. With no
                        // drift, a beam has usually gone down the tunnel an earlier shot cut.
                        List<String> drift = new ArrayList<>();
                        for (CrewedShip each : List.of(side, target)) {
                            ScenarioShip built = each.ship(ctx);
                            read.frame(built).flatMap(built::driftSinceFitted).ifPresent(drift::add);
                        }
                        line += " - the shot touched nothing on its line"
                                + (drift.isEmpty() ? "" : " (" + String.join("; ", drift) + ")");
                    }
                    run.beat(line);
                    return StepOutcome.DONE;
                },
                run -> {
                    ScenarioContext ctx = run.context();
                    ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
                    ShipKey ship = side.ship(ctx).key();
                    if (press.value == null) {
                        return torpedo
                                ? "tube " + side.launcher(ctx).map(tube -> read.launcherReady(ship, tube) ? "ready" : "not ready")
                                        .orElse("gone") + ", " + read.roundsLoaded(ship) + " rounds loaded"
                                : "mount " + side.weapon(ctx).map(mount -> read.weaponState(ship, mount)).orElse("gone");
                    }
                    return "press " + press.value.describe() + ", drain "
                            + ctx.crew().drainOf(press.value).map(ack -> ack.status().name()).orElse("pending")
                            + ", rounds in flight " + read.rounds(ship).size();
                });
    }

    /**
     * A target's shield bank and hull at one moment, to report what a shot changed.
     *
     * @param regions every region
     * @param lastHit the bank's last committed hit
     * @param tally committed damage so far
     */
    record Impact(Map<ShieldRegion, ShieldRegionState> regions, Optional<ShieldHitResult> lastHit,
            ScenarioDamageLedger.Tally tally) {

        static Impact read(ScenarioReadouts read, ShipKey ship) {
            Map<ShieldRegion, ShieldRegionState> regions = new EnumMap<>(ShieldRegion.class);
            read.shields(ship).ifPresent(bank -> regions.putAll(bank.regions()));
            return new Impact(regions, read.lastShieldHit(ship), read.damage(ship));
        }

        /**
         * @param before the reading before the shot
         * @return whether anything changed between the two readings: a shield hit or hull damage
         */
        boolean touched(Impact before) {
            return !lastHit.equals(before.lastHit)
                    || tally.blocksRemoved() != before.tally.blocksRemoved()
                    || tally.componentStrikes() != before.tally.componentStrikes();
        }

        String describe(String target, Impact after) {
            StringBuilder line = new StringBuilder(target).append(": ");
            Optional<ShieldHitResult> hit = after.lastHit.filter(result -> !after.lastHit.equals(lastHit));
            if (hit.isPresent()) {
                ShieldRegion region = hit.orElseThrow().region();
                ShieldRegionState was = regions.get(region);
                ShieldRegionState now = after.regions.get(region);
                line.append(region).append(" shield hit");
                if (was != null && now != null) {
                    line.append(String.format(Locale.ROOT, " (%.0f -> %.0f", was.charge(), now.charge()));
                    line.append(now.collapsed() && !was.collapsed() ? ", COLLAPSED)"
                            : now.collapsed() ? ", already down)" : ")");
                }
            } else {
                line.append("no shield contact");
            }
            int blocks = after.tally.blocksRemoved() - tally.blocksRemoved();
            int strikes = after.tally.componentStrikes() - tally.componentStrikes();
            if (blocks > 0 || strikes > 0) {
                line.append("; hull damage: ").append(blocks).append(" blocks destroyed, ")
                        .append(strikes).append(" components struck");
            } else {
                line.append("; no hull damage committed");
            }
            return line.toString();
        }
    }

    // ------------------------------------------------------------------ consequences and repair

    /**
     * Waits for a real subsystem consequence on a ship: an actuator starved of power, or a power
     * component destroyed.
     *
     * @param label the step label
     * @param side the ship
     * @param settleTicks how long to wait after the hit before calling it none
     * @param otherwise where to go when nothing happened; null to fail
     * @return the step
     */
    public static ScenarioStep awaitConsequence(String label, CrewedShip side, int settleTicks, String otherwise) {
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label, "a subsystem consequence aboard " + side, settleTicks + 1,
                run -> { },
                run -> {
                    ScenarioContext ctx = run.context();
                    ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
                    ShipKey ship = side.ship(ctx).key();
                    Set<ComponentKey> starved = read.starved(ship);
                    List<RepairTask> conduits = tasks(ctx, side, EnumSet.of(RepairKind.CONDUIT, RepairKind.COMPONENT));
                    // A subsystem consequence is committed state a crew has to act on: an actuator
                    // the allocator can no longer feed, or a component the damage commit destroyed
                    // and the repair system has minted a work order for. Hull loss alone is not one.
                    if (!conduits.isEmpty() && (!starved.isEmpty() || run.stepElapsedTicks() >= 20)) {
                        side.starved.clear();
                        side.starved.addAll(starved);
                        run.beat(side + ": " + (starved.isEmpty() ? "" : starved.size() + " thruster(s) POWER_STARVED; ")
                                + conduits.size() + " subsystem repair order(s) raised");
                        return StepOutcome.DONE;
                    }
                    if (run.stepElapsedTicks() >= settleTicks) {
                        if (otherwise != null) {
                            run.beat(side + ": that hit left every subsystem working"
                                    + (conduits.isEmpty() ? "" : " (" + conduits.size() + " repair orders)"));
                            return StepOutcome.goTo(otherwise);
                        }
                        return StepOutcome.fail(side + " took no subsystem consequence");
                    }
                    return StepOutcome.CONTINUE;
                },
                run -> "");
    }

    /**
     * Damage Control works through the ship's repair orders through {@code RepairSystem} — power
     * first (conduits, then components), then hull seals, each nearest a cell first — and then waits
     * for every starved actuator to be fed again.
     *
     * <p>The list is re-read whenever the controller is free, because a repair re-commits blocks and
     * the damage commit keeps minting orders as the fight goes on. At most {@code maxOrders} are
     * worked; power orders are never skipped for want of budget before hull seals are.
     *
     * @param label the step label
     * @param side the ship
     * @param kinds the kinds of order to work
     * @param near the blueprint cell to start nearest, for example the cascade's critical conduit
     * @param maxOrders the most orders to work
     * @return the step
     */
    public static ScenarioStep repair(
            String label, CrewedShip side, Set<RepairKind> kinds, BlockCell near, int maxOrders) {
        Set<Object> attempted = new HashSet<>();
        Holder<RepairResult> working = new Holder<>();
        Holder<RepairTask> workingTask = new Holder<>();
        Holder<Integer> done = new Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label, side + "'s damage control to repair and restore power",
                4_800,
                run -> {
                    attempted.clear();
                    working.value = null;
                    done.value = 0;
                    run.beat(side + ": damage control has " + tasks(run.context(), side, kinds).size()
                            + " repair order(s)");
                },
                run -> {
                    ScenarioContext ctx = run.context();
                    CrewSeat controller = side.damageControl();
                    if (working.value != null) {
                        Optional<RepairResult> result = ctx.systems().repairs().resultOf(working.value.key());
                        RepairStatus status = result.map(RepairResult::status).orElse(RepairStatus.STARTED);
                        if (status == RepairStatus.STARTED || status == RepairStatus.READY_TO_COMMIT) {
                            return StepOutcome.CONTINUE;
                        }
                        if (status == RepairStatus.COMPLETED) {
                            done.value++;
                            run.beat(side + ": damage control repaired " + describe(workingTask.value));
                        } else {
                            run.note(side + " repair " + working.value.task() + " ended " + status
                                    + result.flatMap(RepairResult::fault).map(code -> " " + code).orElse(""));
                        }
                        working.value = null;
                    }
                    ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
                    boolean powered = read.starved(side.ship(ctx).key()).isEmpty();
                    BlockCell centre = side.ship(ctx).local(near);
                    List<RepairTask> open = tasks(ctx, side, kinds).stream()
                            .filter(task -> !attempted.contains(task.id()))
                            .filter(task -> !powered || task.kind() == RepairKind.HULL_SEAL || done.value < maxOrders)
                            .sorted(Comparator.<RepairTask>comparingInt(task -> priority(task.kind()))
                                    .thenComparingDouble(task -> distanceSq(cellOf(task), centre)))
                            .toList();
                    for (RepairTask task : open) {
                        if (done.value >= maxOrders && task.kind() == RepairKind.HULL_SEAL) {
                            break;
                        }
                        attempted.add(task.id());
                        var material = task.recipe().material();
                        ctx.systems().roster().stock(controller.actor(), material.type(), Math.max(1, material.count()));
                        RepairResult started = ctx.crew().startRepair(controller, task);
                        if (started.status() == RepairStatus.STARTED || started.status() == RepairStatus.READY_TO_COMMIT) {
                            working.value = started;
                            workingTask.value = task;
                            if (done.value == 0) {
                                run.beat(side + ": damage control repairing " + describe(task));
                            }
                            return StepOutcome.CONTINUE;
                        }
                    }
                    if (powered) {
                        run.beat(side + ": power restored - every thruster is fed again (" + done.value + " repairs)");
                        return StepOutcome.DONE;
                    }
                    return StepOutcome.CONTINUE;
                },
                run -> {
                    ScenarioContext ctx = run.context();
                    return done.value + " repairs done, " + attempted.size() + " attempted, starved "
                            + new ScenarioReadouts(ctx.systems()).starved(side.ship(ctx).key()).size()
                            + ", open orders " + tasks(ctx, side, kinds).size();
                });
    }

    private static int priority(RepairKind kind) {
        return switch (kind) {
            case CONDUIT -> 0;
            case COMPONENT -> 1;
            case HULL_SEAL -> 3;
            default -> 2;
        };
    }

    private static String describe(RepairTask task) {
        return task.kind().name().toLowerCase(Locale.ROOT).replace('_', ' ') + " at " + cellOf(task);
    }

    static List<RepairTask> tasks(ScenarioContext ctx, CrewedShip side, Set<RepairKind> kinds) {
        return side.ship(ctx).handle(ctx.systems().directory())
                .map(handle -> ctx.systems().repairs().tasks(handle).stream()
                        .filter(task -> kinds.contains(task.kind())).toList())
                .orElse(List.of());
    }

    static BlockCell cellOf(RepairTask task) {
        if (task.target() instanceof RepairTarget.Component component) {
            return component.cell();
        }
        return ((RepairTarget.Block) task.target()).cell();
    }

    private static double distanceSq(BlockCell a, BlockCell b) {
        double dx = a.x() - b.x();
        double dy = a.y() - b.y();
        double dz = a.z() - b.z();
        return dx * dx + dy * dy + dz * dz;
    }

    // ------------------------------------------------------------------ outcome

    /**
     * Whether a ship can still fight, read from its own committed allocation: its launcher and its
     * array are served nothing and no generation serves the launcher's network.
     *
     * <p>"Unpowered" alone is not "cannot fire" while #239 lets an unpowered tube launch, so this is
     * only the first half of disabled; {@link #awaitDisabled} adds the half that actually stops the
     * next round.
     *
     * @param ctx the context
     * @param side the ship
     * @return true when its weapons and sensors are dark
     */
    public static boolean dark(ScenarioContext ctx, CrewedShip side) {
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        ShipKey ship = side.ship(ctx).key();
        int launcher = side.launcher(ctx).map(tube -> read.served(ship, tube) + read.generationServing(ship, tube)).orElse(0);
        int array = side.array(ctx).map(dish -> read.served(ship, dish)).orElse(0);
        return launcher == 0 && array == 0;
    }

    /**
     * The disabled outcome: a ship's weapons and array are dark, its gunner's contact on the enemy
     * has aged out of the plot, and a Launch press is refused at the console for want of a
     * designation, so no round leaves.
     *
     * @param label the step label
     * @param side the ship that should be disabled
     * @param enemy the ship it was fighting
     * @return the step
     */
    public static ScenarioStep awaitDisabled(String label, CrewedShip side, CrewedShip enemy) {
        Holder<Boolean> announcedDark = new Holder<>();
        Holder<CrewAction> lastPress = new Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label, side + " to be unable to fight", 2_400,
                run -> {
                    announcedDark.value = false;
                    lastPress.value = null;
                },
                run -> {
                    ScenarioContext ctx = run.context();
                    ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
                    ShipKey ship = side.ship(ctx).key();
                    if (!dark(ctx, side)) {
                        return StepOutcome.CONTINUE;
                    }
                    if (!announcedDark.value) {
                        announcedDark.value = true;
                        run.beat(side + ": launcher and sensor array are served 0 W; generation lost ("
                                + read.generators(ship).size() + " warp core(s) left)");
                    }
                    if (read.plots(side.gunner(), enemy.ship(ctx).key())) {
                        return StepOutcome.CONTINUE;
                    }
                    if (lastPress.value == null) {
                        lastPress.value = ctx.crew().launch(side.gunner());
                        run.beat(side + ": gunner presses Launch - " + lastPress.value.refusedLocally()
                                .map(reason -> "refused at the console, " + reason).orElse("submitted"));
                    }
                    if (lastPress.value.refusedLocally().isPresent()) {
                        run.outcome(side + " DISABLED: weapons and array unpowered, contact on " + enemy
                                + " lost, Launch refused " + lastPress.value.refusedLocally().orElseThrow());
                        return StepOutcome.DONE;
                    }
                    return StepOutcome.fail(side + " is dark but its gunner's Launch was still submitted: "
                            + lastPress.value.describe());
                },
                run -> {
                    ScenarioContext ctx = run.context();
                    ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
                    ShipKey ship = side.ship(ctx).key();
                    return "launcher served " + side.launcher(ctx).map(t -> read.served(ship, t)).orElse(0)
                            + " W, generation " + side.launcher(ctx).map(t -> read.generationServing(ship, t)).orElse(0)
                            + " W, array " + side.array(ctx).map(a -> read.served(ship, a)).orElse(0)
                            + " W, still plots " + enemy + ": " + read.plots(side.gunner(), enemy.ship(ctx).key());
                });
    }

    /**
     * The pilot presses Forward until every actuator the last consequence starved is firing again,
     * read from the allocator's committed solution, then All Stop.
     *
     * <p>This is what turns "the conduit is repaired" into "the thruster came back": the allocator
     * only commands a throttle on an actuator whose network is feeding it.
     *
     * @param label the step label
     * @param side the ship
     * @return the step
     */
    public static ScenarioStep provenThrust(String label, CrewedShip side) {
        Holder<CrewAction> forward = new Holder<>();
        Holder<Boolean> stopped = new Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label,
                side + "'s repaired thrusters to fire on a Forward press", 400,
                run -> {
                    stopped.value = false;
                    forward.value = run.context().crew().helm(side.pilot(), HelmManeuvers.FORWARD);
                    run.beat(side + ": pilot presses FORWARD to test the repaired thrusters");
                },
                run -> {
                    ScenarioContext ctx = run.context();
                    ShipKey ship = side.ship(ctx).key();
                    if (stopped.value) {
                        return run.stepElapsedTicks() >= 10 ? StepOutcome.DONE : StepOutcome.CONTINUE;
                    }
                    Map<ComponentKey, Double> throttles = new HashMap<>();
                    ctx.systems().propulsion().solutionOf(ship).ifPresent(solution -> solution.allocation().commands()
                            .forEach(command -> throttles.put(command.key(), command.throttle())));
                    boolean firing = !throttles.isEmpty() && side.starved.stream()
                            .allMatch(actuator -> throttles.getOrDefault(actuator, 0.0) > 0.01);
                    if (!firing) {
                        return StepOutcome.CONTINUE;
                    }
                    run.beat(side + ": " + (side.starved.isEmpty() ? "every thruster" : side.starved.size()
                            + " repaired thruster(s)") + " firing again under the Helm");
                    ctx.crew().helm(side.pilot(), HelmManeuvers.ALL_STOP);
                    stopped.value = true;
                    return StepOutcome.CONTINUE;
                },
                run -> {
                    ScenarioContext ctx = run.context();
                    ShipKey ship = side.ship(ctx).key();
                    return "Forward drain " + ctx.crew().drainOf(forward.value).map(ack -> ack.status().name())
                            .orElse("pending") + ", still excluded " + new ScenarioReadouts(ctx.systems())
                            .exclusions(ship).keySet().stream().filter(side.starved::contains).count();
                });
    }

    // ------------------------------------------------------------------ camera

    /**
     * Cuts the observer's camera to one ship, filmed from another's side, and holds the shot a
     * moment before the next key is pressed.
     *
     * <p>The camera is the one thing here that is presentation only: it moves the player who asked,
     * as a spectator, and nothing else. It stays within Valkyrien Skies' default 128 m client load
     * distance of every ship in the fight, because a ship outside it is not sent to the client at
     * all. The hold is the second deliberate delay a script has: long enough to see the shot.
     *
     * @param label the step label
     * @param subject the ship to film
     * @param toward the ship whose side to film it from
     * @param fleet every ship in the fight
     * @param holdTicks how long to hold the shot before going on
     * @return the step
     */
    public static ScenarioStep cut(String label, CrewedShip subject, CrewedShip toward, List<CrewedShip> fleet,
            int holdTicks) {
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label, "cut the camera to " + subject, holdTicks + 1,
                run -> {
                    ScenarioContext ctx = run.context();
                    ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
                    Optional<WorldPoint> at = read.frame(subject.ship(ctx)).map(frame -> frame.worldAnchor());
                    Optional<WorldPoint> from = read.frame(toward.ship(ctx)).map(frame -> frame.worldAnchor());
                    if (at.isEmpty() || from.isEmpty()) {
                        return;
                    }
                    List<WorldPoint> others = new ArrayList<>();
                    for (CrewedShip ship : fleet) {
                        if (ship != subject) {
                            read.frame(ship.ship(ctx)).ifPresent(frame -> others.add(frame.worldAnchor()));
                        }
                    }
                    WorldPoint target = at.orElseThrow();
                    FleetGeometry.shot(target, others, from.orElseThrow()).ifPresent(eye ->
                            ScenarioBuild.place(run, r -> eye, r -> target));
                },
                run -> run.stepElapsedTicks() >= holdTicks ? StepOutcome.DONE : StepOutcome.CONTINUE,
                run -> "");
    }

    // ------------------------------------------------------------------ narration

    /**
     * A monitor that announces what happens to a ship as it happens: a shield region collapsing, a
     * new alert its crew is shown, a component destroyed. Everything it says is read from committed
     * state; it never acts.
     *
     * @param side the ship
     * @return the monitor
     */
    public static java.util.function.Consumer<ScenarioRun> narrator(CrewedShip side) {
        return narrator(side, false);
    }

    /**
     * {@link #narrator(CrewedShip)}, optionally announcing every shield hit the bank commits and
     * which region took it — for a fight where rounds from several bearings are in the air at once
     * and no one step follows each of them down.
     *
     * @param side the ship
     * @param everyHit whether to announce each committed shield hit
     * @return the monitor
     */
    public static java.util.function.Consumer<ScenarioRun> narrator(CrewedShip side, boolean everyHit) {
        Set<ShieldRegion> collapsed = EnumSet.noneOf(ShieldRegion.class);
        Set<ShipAlertKind> alerted = EnumSet.noneOf(ShipAlertKind.class);
        Map<ComponentTypeId, Integer> alive = new HashMap<>();
        Holder<Optional<ShieldHitResult>> lastHit = new Holder<>();
        return run -> {
            ScenarioContext ctx = run.context();
            if (!run.lifecycle().advancing()) {
                return;
            }
            ScenarioShip ship;
            try {
                ship = side.ship(ctx);
            } catch (ScenarioException notYet) {
                return;
            }
            ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
            read.shields(ship.key()).map(ShieldBankSnapshot::regions).ifPresent(regions -> regions.forEach((region, state) -> {
                if (state.collapsed() && collapsed.add(region)) {
                    run.beat(side + " " + region + " shield COLLAPSED");
                } else if (!state.collapsed() && state.charge() > 0.0 && collapsed.remove(region)) {
                    run.beat(String.format(Locale.ROOT, "%s %s shield back up (%.0f)", side, region, state.charge()));
                }
            }));
            Optional<ShieldHitResult> hit = read.lastShieldHit(ship.key());
            if (everyHit && lastHit.value != null && hit.isPresent() && !hit.equals(lastHit.value)) {
                run.beat(side + " " + hit.orElseThrow().region() + " shield struck by "
                        + hit.orElseThrow().causeRef().replaceAll(":.*", ""));
            }
            lastHit.value = hit;
            Set<ShipAlertKind> showing = read.alerts(ship.key());
            for (ShipAlertKind kind : showing) {
                if (alerted.add(kind)) {
                    run.beat(side + " alert: " + kind);
                }
            }
            // A condition alert lives exactly as long as its condition, so its clearing is news:
            // the breach sealed, the thrusters fed again. An event alert just expires.
            for (ShipAlertKind kind : List.copyOf(alerted)) {
                if (!showing.contains(kind)) {
                    alerted.remove(kind);
                    if (kind.lifetimeTicks() == 0) {
                        run.beat(side + " alert cleared: " + kind);
                    }
                }
            }
            Map<ComponentTypeId, Integer> now = new HashMap<>();
            for (ComponentRecord record : ctx.systems().registry().recordsOf(ship.key())) {
                if (record.operatingState() != ComponentOperatingState.DESTROYED) {
                    now.merge(record.typeId(), 1, Integer::sum);
                }
            }
            if (run.lifecycle() == ScenarioLifecycle.RUNNING) {
                for (Map.Entry<ComponentTypeId, Integer> was : alive.entrySet()) {
                    int left = now.getOrDefault(was.getKey(), 0);
                    if (left < was.getValue()) {
                        run.beat(side + ": " + (was.getValue() - left) + " " + was.getKey().path().replace('/', ' ')
                                + " destroyed" + (was.getKey().equals(PowerTypes.GENERATOR) ? " (" + left + " left)" : ""));
                    }
                }
            }
            alive.clear();
            alive.putAll(now);
        };
    }

    static double distance(WorldPoint a, WorldPoint b) {
        double dx = a.x() - b.x();
        double dy = a.y() - b.y();
        double dz = a.z() - b.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** A mutable cell shared by a step's enter and poll. */
    static final class Holder<T> {
        T value;
    }
}
