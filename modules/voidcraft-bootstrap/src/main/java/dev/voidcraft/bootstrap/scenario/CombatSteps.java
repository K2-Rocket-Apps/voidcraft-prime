package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.combat.ShipCombatRecord;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ReactorStatus;
import dev.voidcraft.model.power.ThermalAlarmLevel;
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
import dev.voidcraft.model.station.StationFaultCode;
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
import java.util.OptionalDouble;
import java.util.OptionalInt;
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

    /** The least a Helm burn must move the hull to count as a maneuver rather than a press. */
    static final double MIN_BURN_METRES = 2.0;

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
     * Scopes the damage claims the fight needs, in memory and for this run only: each ship may be
     * damaged by the gunners of the other team, and nobody else — not its own side, not a player,
     * not the file's principals. {@link dev.voidcraft.application.damage.ScopedDamageClaims}
     * refuses a ship the operator's claim file already names.
     *
     * @param phase setup or running
     * @param label the step label
     * @param blue one team
     * @param red the other team
     * @return the step
     */
    public static ScenarioStep claims(ScenarioLifecycle phase, String label, List<CrewedShip> blue,
            List<CrewedShip> red) {
        return ScenarioStep.act(phase, label, "scope damage claims so each side may hit the other", run -> {
            ScenarioContext ctx = run.context();
            grantAgainst(ctx, blue, red);
            grantAgainst(ctx, red, blue);
            run.note("damage claims scoped to " + ctx.scope());
        });
    }

    private static void grantAgainst(ScenarioContext ctx, List<CrewedShip> victims, List<CrewedShip> attackers) {
        Set<dev.voidcraft.model.actor.ActorKey> gunners = new LinkedHashSet<>();
        for (CrewedShip attacker : attackers) {
            if (attacker.gunner != null) {
                gunners.add(attacker.gunner.actor());
            }
        }
        if (gunners.isEmpty()) {
            return;
        }
        var owner = gunners.iterator().next();
        gunners.remove(owner);
        for (CrewedShip victim : victims) {
            try {
                ctx.systems().protection().scoped().grant(ctx.scope(), victim.ship(ctx).key(),
                        new dev.voidcraft.application.damage.DamageClaim(owner, Set.copyOf(gunners)),
                        ctx.systems().protection().fileClaims());
            } catch (IllegalStateException refused) {
                throw new ScenarioException(refused.getMessage());
            }
        }
    }

    /**
     * Engineering caps every warp core on a ship at a target it can shed, restarting any that
     * scrammed first.
     *
     * <p>This is the workaround for #241 — a placed reactor core declares more output than it can
     * cool — done the way Issue #241 says a crew would: from the Engineering console, through
     * {@code reactor.set_target} and {@code reactor.restart}. One key per tick, as a person would.
     * Standard cores are capped at {@code watts}: a light or capital core is coolable at its whole declared
     * output (Issue #271), so a ship refitted with one keeps all of it. A supercapital or strategic core is
     * coolable only to a continuous line below its rating (ADR-0174), so its engineer caps it at that line, read
     * from the profile it runs. A ship with only light and capital cores (Endeavour 2) has nothing to cap, and
     * the step is done as soon as her cores are discovered. Otherwise it is done once every cap has taken hold: each
     * capped core running, its ceiling ramped down to its line, and none at its warning heat. A core starts at its
     * whole rating, so a cap only ordered leaves a hot core heating for a few ticks more. In a running fight the heat
     * is waited for at most {@link #HEAT_WAIT_TICKS} once the rest has taken hold, and a core still hot then is said
     * and left (final review 2, finding 2): a core hit or damaged in the fight must not fail it on the watchdog. A
     * core whose cooling is destroyed runs to critical and scrams; that scram and the restart after it are its heat's
     * doing and keep counting as heat ({@link #heldByHeat}), so the wait is not begun again at each one.
     *
     * @param phase setup or running
     * @param label the step label
     * @param side the ship
     * @param watts the target
     * @return the step
     */
    public static ScenarioStep capReactors(ScenarioLifecycle phase, String label, CrewedShip side, int watts) {
        Map<ComponentKey, Long> targeted = new HashMap<>();
        Map<ComponentKey, Long> restarted = new HashMap<>();
        // Cores whose heat holds them: hot, or down in the scram and restart their heat caused (RUNNING only).
        Set<ComponentKey> heatHeld = new HashSet<>();
        long[] hotSince = {Long.MIN_VALUE};
        return ScenarioStep.of(phase, label, side + "'s engineer to cap every warp core at " + watts + " W (#241)",
                1_200,
                run -> {
                    targeted.clear();
                    restarted.clear();
                    heatHeld.clear();
                    hotSince[0] = Long.MIN_VALUE;
                },
                run -> {
                    ScenarioContext ctx = run.context();
                    ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
                    ShipKey ship = side.ship(ctx).key();
                    List<ComponentRecord> generators = read.generators(ship);
                    if (generators.isEmpty()) {
                        // Discovery has not authored her cores yet.
                        return StepOutcome.CONTINUE;
                    }
                    List<ComponentRecord> cores = generators.stream()
                            .filter(core -> core.grade() == ComponentGrade.STANDARD || core.grade().aboveCapital())
                            .toList();
                    if (cores.isEmpty()) {
                        // Every core is light or capital, coolable at its whole rating (Issue #271): nothing
                        // to cap. Waiting for a standard core here would only run out the watchdog and roll
                        // the whole build back (Endeavour 2, whose capital refit leaves her none).
                        side.starvedAtStart.clear();
                        side.starvedAtStart.addAll(read.starved(ship));
                        run.beat(side + ": engineer left " + generators.size() + " warp cores at their full rating;"
                                + " none is a standard core that needs a cap (#241, #271)");
                        return StepOutcome.DONE;
                    }
                    Map<PowerNodeId, ReactorStatus> reactors = read.reactors(ship);
                    boolean settled = true;
                    List<String> hot = new ArrayList<>();
                    boolean downFromHeat = false;
                    for (ComponentRecord core : cores) {
                        ReactorStatus status = reactors.get(PowerNodeId.ofComponent(core.key()));
                        if (status == null) {
                            settled = false;
                            continue;
                        }
                        int target = core.grade().aboveCapital() ? status.profile().coolableWatts() : watts;
                        if (status.state().targetWatts() != target) {
                            settled = false;
                            // Pressed again if the last press has had time to land and did not.
                            long last = targeted.getOrDefault(core.key(), Long.MIN_VALUE / 2);
                            if (run.elapsedTicks() - last >= 60) {
                                targeted.put(core.key(), run.elapsedTicks());
                                ctx.crew().reactorTarget(side.engineer(), core.key(), target);
                                return StepOutcome.CONTINUE;
                            }
                        }
                        ReactorMode mode = status.state().mode();
                        // In a running fight a core its heat holds is waited for as heat, through the scram its heat
                        // caused and the restart after it: counted as unsettled, the wait began again at every scram
                        // and a core whose cooling was destroyed failed the fight on the watchdog (final review 3).
                        boolean heat = phase == ScenarioLifecycle.RUNNING
                                && heldByHeat(mode, status.alarmLevel(), heatHeld.contains(core.key()));
                        if (heat) {
                            heatHeld.add(core.key());
                        } else {
                            heatHeld.remove(core.key());
                        }
                        if (mode == ReactorMode.SCRAMMED || mode == ReactorMode.SHUTDOWN) {
                            settled &= heat;
                            long last = restarted.getOrDefault(core.key(), Long.MIN_VALUE / 2);
                            if (run.elapsedTicks() - last >= 60) {
                                restarted.put(core.key(), run.elapsedTicks());
                                ctx.crew().reactorRestart(side.engineer(), core.key());
                                return StepOutcome.CONTINUE;
                            }
                        } else if (mode != ReactorMode.RUNNING) {
                            settled &= heat;
                        }
                        if (!cooled(status, target) || heat) {
                            // Capped, a core ramps down to its line at its own rate, and until it is there a hot one
                            // is still heating: seen live (2026-12-28), one crossed its warning line a tick after this
                            // step said done, and the warp scenario's first arm was refused as overheating.
                            hot.add(core(status, PowerNodeId.ofComponent(core.key())));
                            downFromHeat |= heat && status.alarmLevel() == ThermalAlarmLevel.NOMINAL;
                        }
                    }
                    if (!settled) {
                        hotSince[0] = Long.MIN_VALUE;
                    } else if (!hot.isEmpty()) {
                        // Everything else has taken hold: only heat is waited for now.
                        if (hotSince[0] == Long.MIN_VALUE) {
                            hotSince[0] = run.elapsedTicks();
                        }
                        if (!givesUpOnHeat(phase, run.elapsedTicks() - hotSince[0])) {
                            return StepOutcome.CONTINUE;
                        }
                        run.beat(side + ": engineer capped every warp core, but " + hot + " still "
                                + (hot.size() == 1 ? "is" : "are") + (downFromHeat ? " hot or down from its heat"
                                        : " hot") + " after " + HEAT_WAIT_TICKS
                                + " ticks; the fight goes on without waiting for it (#241)");
                        side.starvedAtStart.clear();
                        side.starvedAtStart.addAll(read.starved(ship));
                        return StepOutcome.DONE;
                    }
                    if (settled) {
                        // What was already starved before any shot, so a consequence is only
                        // what the fight did.
                        side.starvedAtStart.clear();
                        side.starvedAtStart.addAll(read.starved(ship));
                        run.beat(side + ": engineer set " + cores.size() + " warp cores to their coolable line ("
                                + watts + " W a standard core, a supercapital or strategic core its own line) so"
                                + " none overheats (#241, ADR-0174)");
                        return StepOutcome.DONE;
                    }
                    return StepOutcome.CONTINUE;
                },
                run -> {
                    ScenarioReadouts read = new ScenarioReadouts(run.context().systems());
                    ShipKey ship = side.ship(run.context()).key();
                    List<String> states = new ArrayList<>();
                    read.reactors(ship).forEach((node, status) -> states.add(core(status, node)));
                    return "cores " + states;
                });
    }

    /**
     * How long a running fight's engineer step waits for a capped core's heat once everything else has taken hold:
     * ten seconds, a hundred times what an undamaged standard core takes at its cap.
     */
    static final int HEAT_WAIT_TICKS = 200;

    /** @return whether a capped core has ramped down to its line and is below its warning heat */
    static boolean cooled(ReactorStatus status, int target) {
        return status.state().ceilingWatts() <= target && status.alarmLevel() == ThermalAlarmLevel.NOMINAL;
    }

    /**
     * Whether a core's heat is what holds it in a running fight's cap step: it is at warning heat or over, or its heat
     * held it already and it is now in the scram that heat caused, or in the restart after it. A core scrammed or shut
     * down while cool, by its crew or by a hit, is not held by heat; heat never shuts a core down (it scrams it).
     *
     * @param mode the core's mode
     * @param alarm its alarm level
     * @param heldByHeat whether its heat held it on the step's last look
     * @return whether its heat holds it now
     */
    static boolean heldByHeat(ReactorMode mode, ThermalAlarmLevel alarm, boolean heldByHeat) {
        return alarm != ThermalAlarmLevel.NOMINAL
                || heldByHeat && (mode == ReactorMode.SCRAMMED || mode == ReactorMode.RESTARTING);
    }

    /**
     * @param phase the step's phase
     * @param hotTicks how long only heat has held the step
     * @return whether the step stops waiting on it: only in a running fight, and only after {@link #HEAT_WAIT_TICKS}
     */
    static boolean givesUpOnHeat(ScenarioLifecycle phase, long hotTicks) {
        return phase == ScenarioLifecycle.RUNNING && hotTicks >= HEAT_WAIT_TICKS;
    }

    /** One core as the step's beats and its watchdog name it: everything it waits on. */
    static String core(ReactorStatus status, PowerNodeId node) {
        return node.value() + ":" + status.state().mode() + "@" + status.state().targetWatts() + " ceiling="
                + status.state().ceilingWatts() + "W " + status.alarmLevel() + " heat=" + status.state().heat()
                + " cooling-damage=" + status.state().coolingDamagePermille() + " permille";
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
                    if (forward.value.refusedLocally().isPresent()) {
                        throw new ScenarioException(forward.value.describe());
                    }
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
                            run.beat(String.format(Locale.ROOT,
                                    "%s: pilot presses ALL STOP (%.1f m travelled, %.1f m/s)",
                                    side, moved, read.speed(side.ship(ctx))));
                        }
                        return StepOutcome.CONTINUE;
                    }
                    if (run.elapsedTicks() - pressedAt.value >= 20 && read.speed(side.ship(ctx)) < 0.3) {
                        double travelled = displacement(read, side.ship(ctx), start.value);
                        if (travelled < MIN_BURN_METRES) {
                            return StepOutcome.fail(String.format(Locale.ROOT,
                                    "%s's Helm burn was applied but the hull moved only %.1f m", side, travelled));
                        }
                        run.beat(String.format(Locale.ROOT, "%s: at rest after the burn, %.1f m from where it started"
                                + " (peak %.1f m/s)", side, travelled, peak.value));
                        return StepOutcome.DONE;
                    }
                    return StepOutcome.CONTINUE;
                },
                run -> {
                    ScenarioReadouts read = new ScenarioReadouts(run.context().systems());
                    // Which press the wait is stuck behind, and what became of it: a Forward the pipeline
                    // never drained reads differently from a hull that was pushed and did not move.
                    return String.format(Locale.ROOT, "speed %.2f m/s, moved %.1f m; %s; %s",
                            read.speed(side.ship(run.context())),
                            displacement(read, side.ship(run.context()), start.value),
                            run.context().crew().drainReport(forward.value),
                            stop.value == null
                                    ? "ALL STOP not pressed yet"
                                    : run.context().crew().drainReport(stop.value));
                });
    }

    /** How near the line to her target a fixed mount must point before the pilot is done turning, degrees. */
    static final double BEARING_TOLERANCE_DEGREES = 1.0;

    /** The rate the pilot turns her at, per degree she is off the line, a second: she slows as she comes onto it. */
    static final double TURN_RATE_PER_DEGREE = 0.5;

    /** The fastest the pilot turns her, degrees a second. */
    static final double TURN_MAX_DEGREES_PER_SECOND = 3.0;

    /** How far her turn rate may stray from the one the pilot wants before a key is pressed, degrees a second. */
    static final double TURN_RATE_BAND = 0.2;

    /** Below this rate a ship on the line has stopped turning, degrees a second. */
    static final double TURN_SETTLED_DEGREES_PER_SECOND = 0.5;

    /** Ticks her turn rate is measured across, from her own frames. */
    static final int TURN_RATE_TICKS = 5;

    /** How long she may come no nearer the line, whatever keys are pressed, before the step says she cannot turn. */
    static final int TURN_STALL_TICKS = 200;

    /** How much nearer the line she must come to count as progress, degrees. */
    static final double TURN_PROGRESS_DEGREES = 0.5;

    /**
     * The furthest the line to the target may leave the plane her mount turns in, degrees. Her yaw keys turn her about
     * her own up, so they close the error in that plane and never the angle out of it; past this the step refuses.
     */
    static final double BEAR_MAX_ELEVATION_DEGREES = 30.0;

    /**
     * The least the pilot eases the throttle to on the line, percent. The Helm's throttle scales the rotation stick
     * too, so each halving halves what one press does to her turn rate.
     */
    static final int TURN_FINE_THROTTLE_PERCENT = 12;

    /** The longest the pilot is given to bring a fixed mount to bear. */
    static final int BEAR_TIMEOUT_TICKS = 1_200;

    /**
     * The pilot turns the ship with her own Helm and thrusters until her primary weapon, a fixed mount, points at a
     * target's plotted position, and stops her there. She is flown on her turn rate, the engine's own angular velocity
     * about the world's up (her frames' change over {@value #TURN_RATE_TICKS} ticks when it cannot be read): the
     * pilot wants a rate toward the line of {@value #TURN_RATE_PER_DEGREE} degrees a second for each degree she is off
     * it, at most {@value #TURN_MAX_DEGREES_PER_SECOND}, and presses Yaw Left or Yaw Right when she turns slower than
     * that and All Stop when she turns faster, so she slows onto the line rather than coasting past it. Each time she
     * reverses on the line the pilot halves the throttle, which scales the rotation stick (to
     * {@value #TURN_FINE_THROTTLE_PERCENT} % at least), and puts it back to full off the line and before the step
     * ends: full is where every scenario's Helm is flown, so it is not read back. Nothing places
     * her; every press goes through the station pipeline and every reading is the engine's own frame.
     *
     * <p>What it turns is yaw about the world's up, read in the horizontal plane ({@link Bearing}): a level ship and a
     * target near her mount's plane, as every scenario that uses it lays them. A target more than
     * {@value #BEAR_MAX_ELEVATION_DEGREES} degrees out of that plane, which no yaw can close, is refused at once; the
     * pitch and roll she picks up while turning are not flown out.
     *
     * <p>A ship that cannot be turned onto the line says why, in words, rather than waiting: a mount that is gone, a
     * press the pipeline refused, a target out of her mount's plane, no progress toward the line for
     * {@value #TURN_STALL_TICKS} ticks whatever keys were pressed, a target past the mount's reach once she bears, or
     * the step's own limit, each naming how far off she still is, how many thrusters she has left, how many of them
     * are starved of power and how fast she drifts.
     *
     * @param label the step label
     * @param side the ship turning
     * @param target the ship her mount is to bear on
     * @param meanwhile what goes on every tick while she turns, such as the other ships' fire
     * @return the step
     */
    public static ScenarioStep bearOn(String label, CrewedShip side, CrewedShip target,
            java.util.function.Consumer<ScenarioRun> meanwhile) {
        return bearOn(label, side, target, meanwhile, BEAR_TIMEOUT_TICKS);
    }

    /**
     * As {@link #bearOn(String, CrewedShip, CrewedShip, java.util.function.Consumer)}, with the step's own limit.
     *
     * @param timeoutTicks the longest the pilot is given
     * @return the step
     */
    static ScenarioStep bearOn(String label, CrewedShip side, CrewedShip target,
            java.util.function.Consumer<ScenarioRun> meanwhile, int timeoutTicks) {
        Holder<CrewAction> press = new Holder<>();
        Holder<String> pressed = new Holder<>();
        Holder<Integer> key = new Holder<>();
        Holder<TurnWatch> watch = new Holder<>();
        Holder<Double> started = new Holder<>();
        Holder<Integer> lever = new Holder<>();
        Deque<double[]> recent = new ArrayDeque<>();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label,
                side + "'s pilot to bring the spinal mount to bear on " + target, timeoutTicks,
                run -> {
                    press.value = null;
                    pressed.value = null;
                    key.value = 0;
                    watch.value = new TurnWatch(run.elapsedTicks());
                    started.value = null;
                    lever.value = 100;
                    recent.clear();
                },
                run -> {
                    ScenarioContext ctx = run.context();
                    meanwhile.accept(run);
                    ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
                    ScenarioShip ship = side.ship(ctx);
                    if (side.weapon(ctx).isEmpty()) {
                        return StepOutcome.fail(cannotBear(side, target, "her spinal mount is destroyed"));
                    }
                    if (press.value != null) {
                        Optional<CommandAcknowledgement> drained = ctx.crew().drainOf(press.value);
                        if (drained.isEmpty()) {
                            return StepOutcome.CONTINUE;
                        }
                        if (drained.orElseThrow().status() != CommandStatus.APPLIED) {
                            return StepOutcome.fail(cannotBear(side, target, "her pilot's " + pressed.value
                                    + " press was " + drained.orElseThrow().status()
                                    + drained.orElseThrow().reason().map(code -> " " + code).orElse("")));
                        }
                    }
                    Optional<Bearing> bearing = bearing(ctx, side, target);
                    if (bearing.isEmpty()) {
                        return StepOutcome.CONTINUE;
                    }
                    double elevation = bearing.orElseThrow().elevationDegrees();
                    if (Math.abs(elevation) > BEAR_MAX_ELEVATION_DEGREES) {
                        return StepOutcome.fail(cannotBear(side, target, String.format(Locale.ROOT,
                                "%s is %.1f degrees %s the plane her spinal mount turns in, and her yaw keys turn her"
                                        + " only about her own up", target, Math.abs(elevation),
                                elevation > 0 ? "above" : "below")));
                    }
                    double error = bearing.orElseThrow().yawDegrees();
                    long now = run.elapsedTicks();
                    if (started.value == null) {
                        started.value = error;
                    }
                    watch.value.observe(now, error);
                    recent.addLast(new double[] {now, error});
                    while (recent.size() > TURN_RATE_TICKS + 1) {
                        recent.removeFirst();
                    }
                    // How fast her error is changing, degrees a second: negative while she closes a positive one.
                    // A turn about up closes a positive error, so it is the engine's own yaw rate, less the line's
                    // own drift, which at these ranges is a tenth of a degree a second at most. A mean over her
                    // last frames reads it a few ticks late, and on a hull that gains a degree a second each tick a
                    // thruster burns that lag kept her hunting about the line (THREE_PHYSICS_STEPS, 2026-12-29); it
                    // is what she is flown on only when the engine cannot be asked.
                    OptionalDouble spin = read.yawRate(ship);
                    double closing;
                    if (spin.isPresent()) {
                        closing = -spin.getAsDouble();
                    } else if (recent.size() < 2) {
                        return StepOutcome.CONTINUE;
                    } else {
                        double[] first = recent.peekFirst();
                        closing = headingRate(first[1], error, (now - first[0]) / 20.0);
                    }
                    boolean on = Math.abs(error) <= BEARING_TOLERANCE_DEGREES;
                    if (on && Math.abs(closing) <= TURN_SETTLED_DEGREES_PER_SECOND) {
                        if (key.value != 0) {
                            press(run, side, HelmManeuvers.ALL_STOP, "ALL STOP", press, pressed);
                            watch.value.pressed(now, pressed.value);
                            key.value = 0;
                            return StepOutcome.CONTINUE;
                        }
                        if (lever.value < 100) {
                            throttle(run, side, 100, "and puts her throttle back to full", lever, press, pressed);
                            watch.value.pressed(now, pressed.value);
                            return StepOutcome.CONTINUE;
                        }
                        OptionalInt reach = reach(ctx, side);
                        double range = bearing.orElseThrow().rangeMetres();
                        if (reach.isPresent() && range > reach.getAsInt()) {
                            return StepOutcome.fail(cannotBear(side, target, String.format(Locale.ROOT,
                                    "%s is %.0f m from her spinal mount, past its %d m reach; she drifts at %.1f m/s",
                                    target, range, reach.getAsInt(), tenths(read.speed(ship)))));
                        }
                        run.beat(String.format(Locale.ROOT, "%s: spinal mount bears on %s (turned %.1f degrees,"
                                + " %.1f off its line, %.0f m out)", side, target, Math.abs(started.value - error),
                                error, range));
                        return StepOutcome.DONE;
                    }
                    if (!on && watch.value.stalled(now)) {
                        return StepOutcome.fail(cannotBear(side, target, String.format(Locale.ROOT,
                                "she came no nearer the line for %.0f s, %.1f degrees off, her pilot's last press %s;"
                                        + " %s", TURN_STALL_TICKS / 20.0, error,
                                pressed.value == null ? "none" : pressed.value, thrusters(read, ship))));
                    }
                    // A turn about up (Yaw Left) closes a positive error; the pilot wants it closing at a rate that
                    // falls as she comes onto the line.
                    double wanted = -Math.max(-TURN_MAX_DEGREES_PER_SECOND,
                            Math.min(TURN_MAX_DEGREES_PER_SECOND, TURN_RATE_PER_DEGREE * error));
                    int choice = closing > wanted + TURN_RATE_BAND ? 1 : closing < wanted - TURN_RATE_BAND ? -1 : 0;
                    if (choice == key.value) {
                        return StepOutcome.CONTINUE;
                    }
                    // One press holds until the next drains, two ticks, and on a hull that gains near a degree a
                    // second each tick a thruster burns that is more than the settled rate: she reverses on the line
                    // and never settles (THREE_PHYSICS_STEPS, 2026-12-29). So each reversal on the line halves the
                    // throttle, as a pilot would, and off it she has it back for the turn.
                    if (on && choice != 0 && choice == -key.value && lever.value > TURN_FINE_THROTTLE_PERCENT) {
                        throttle(run, side, Math.max(TURN_FINE_THROTTLE_PERCENT, lever.value / 2),
                                "to come onto the line", lever, press, pressed);
                        watch.value.pressed(now, pressed.value);
                        return StepOutcome.CONTINUE;
                    }
                    if (Math.abs(error) > 2 * BEARING_TOLERANCE_DEGREES && lever.value < 100) {
                        throttle(run, side, 100, "for the turn", lever, press, pressed);
                        watch.value.pressed(now, pressed.value);
                        return StepOutcome.CONTINUE;
                    }
                    boolean firstTurn = key.value == 0 && pressed.value == null;
                    press(run, side, choice > 0 ? HelmManeuvers.YAW_LEFT : choice < 0 ? HelmManeuvers.YAW_RIGHT
                            : HelmManeuvers.ALL_STOP, choice > 0 ? "YAW LEFT" : choice < 0 ? "YAW RIGHT" : "ALL STOP",
                            press, pressed);
                    watch.value.pressed(now, pressed.value);
                    key.value = choice;
                    // How fast she is coming round toward the line (closing) or swinging away from it (opening).
                    double toward = -Math.signum(error) * closing;
                    String line = String.format(Locale.ROOT, "%s: pilot presses %s to bring the spinal mount onto %s"
                            + " (%.1f degrees off, %s at %.1f degrees a second)", side, pressed.value, target,
                            tenths(error), toward >= 0.0 || tenths(toward) == 0.0 ? "closing" : "opening",
                            tenths(Math.abs(toward)));
                    if (firstTurn) {
                        run.beat(line);
                    } else {
                        run.note(line);
                    }
                    return StepOutcome.CONTINUE;
                },
                run -> {
                    ScenarioContext ctx = run.context();
                    String where = bearing(ctx, side, target)
                            .map(b -> String.format(Locale.ROOT, "still %.1f degrees off", b.yawDegrees()))
                            .orElseGet(() -> unread(ctx, side, target));
                    return cannotBear(side, target, where + " after " + timeoutTicks / 20 + " s; "
                            + thrusters(new ScenarioReadouts(ctx.systems()), side.ship(ctx)));
                });
    }

    /** A value to print to a tenth, without the "-0.0" a rate a hair below zero prints as. */
    private static double tenths(double value) {
        return Math.abs(value) < 0.05 ? 0.0 : value;
    }

    private static void throttle(ScenarioRun run, CrewedShip side, int percent, String why, Holder<Integer> lever,
            Holder<CrewAction> press, Holder<String> pressed) {
        press.value = run.context().crew().throttle(side.pilot(), percent);
        pressed.value = "THROTTLE " + percent + " %";
        lever.value = percent;
        if (press.value.refusedLocally().isPresent()) {
            throw new ScenarioException(cannotBear(side, null, "her pilot's " + pressed.value + " press was refused"
                    + " at the console: " + press.value.describe()));
        }
        run.note(side + ": pilot sets the throttle to " + percent + " % " + why);
    }

    private static void press(ScenarioRun run, CrewedShip side, HelmManeuvers.Key key, String name,
            Holder<CrewAction> press, Holder<String> pressed) {
        press.value = run.context().crew().helm(side.pilot(), key);
        pressed.value = name;
        if (press.value.refusedLocally().isPresent()) {
            throw new ScenarioException(cannotBear(side, null, "her pilot's " + name + " press was refused at the"
                    + " console: " + press.value.describe()));
        }
    }

    private static String cannotBear(CrewedShip side, CrewedShip target, String why) {
        return side + " cannot bring her spinal mount to bear" + (target == null ? "" : " on " + target) + ": " + why;
    }

    /** Her thrusters as the allocator sees them: how many are left, how many are starved, and how fast she drifts. */
    private static String thrusters(ScenarioReadouts read, ScenarioShip ship) {
        int engines = read.components(ship.key(), dev.voidcraft.domain.propulsion.ThrusterTypes.MAIN_ENGINE).size();
        int manoeuvring = read.components(ship.key(),
                dev.voidcraft.domain.propulsion.ThrusterTypes.MANEUVERING_THRUSTER).size();
        return String.format(Locale.ROOT, "%d main engines and %d manoeuvring thrusters left, %d starved of power;"
                + " she drifts at %.1f m/s", engines, manoeuvring, read.starved(ship.key()).size(),
                tenths(read.speed(ship)));
    }

    /** How far a ship's fixed mount reaches, from its own tuning; empty when it cannot be read. */
    private static OptionalInt reach(ScenarioContext ctx, CrewedShip side) {
        ScenarioShip ship = side.ship(ctx);
        return side.weapon(ctx).flatMap(key -> new ScenarioReadouts(ctx.systems()).component(ship.key(), key))
                .flatMap(record -> record.extension()
                        .filter(dev.voidcraft.model.weapon.WeaponExtension.class::isInstance)
                        .map(extension -> dev.voidcraft.model.weapon.WeaponTuning.forKind(
                                ((dev.voidcraft.model.weapon.WeaponExtension) extension).kind(), record.grade())
                                .maxRangeCells()))
                .map(OptionalInt::of).orElse(OptionalInt.empty());
    }

    /**
     * Where a fixed mount points against the line from its muzzle to a target's plotted position.
     *
     * @param yawDegrees signed degrees about the world's up, in the horizontal plane, from where the mount points to
     *     the line: positive is a turn about up (Yaw Left)
     * @param elevationDegrees how far the line rises above (positive) or falls below the plane the mount turns in:
     *     the line's own angle to the horizontal less the mount's, which no yaw can close
     * @param rangeMetres from the muzzle to the target's plotted position
     */
    record Bearing(double yawDegrees, double elevationDegrees, double rangeMetres) {

        /**
         * @param muzzle where the mount fires from
         * @param facing which way it points
         * @param at the target's plotted position
         * @return the bearing
         */
        static Bearing of(WorldPoint muzzle, dev.voidcraft.model.space.WorldVector facing, WorldPoint at) {
            double tx = at.x() - muzzle.x();
            double ty = at.y() - muzzle.y();
            double tz = at.z() - muzzle.z();
            // (facing x line) . up, and facing . line, in the horizontal plane.
            double cross = facing.z() * tx - facing.x() * tz;
            double dot = facing.x() * tx + facing.z() * tz;
            double line = Math.toDegrees(Math.atan2(ty, Math.hypot(tx, tz)));
            double mount = Math.toDegrees(Math.atan2(facing.y(), Math.hypot(facing.x(), facing.z())));
            return new Bearing(Math.toDegrees(Math.atan2(cross, dot)), line - mount,
                    Math.sqrt(tx * tx + ty * ty + tz * tz));
        }
    }

    /**
     * How fast a bearing changes, degrees a second, taking the short way round: from +179 to -179 is two degrees.
     *
     * @param fromDegrees the earlier bearing
     * @param toDegrees the later one
     * @param seconds between them
     * @return the rate
     */
    static double headingRate(double fromDegrees, double toDegrees, double seconds) {
        return Math.IEEEremainder(toDegrees - fromDegrees, 360.0) / seconds;
    }

    /**
     * Whether a turn is getting anywhere: the nearest she has come to the line, and when. Only coming
     * {@value #TURN_PROGRESS_DEGREES} degrees nearer counts; the keys pressed meanwhile do not, so a pilot switching
     * back and forth while she gets no nearer is a stall, not a turn.
     */
    static final class TurnWatch {
        private double nearest = Double.POSITIVE_INFINITY;
        private long nearestAt;
        private String lastPress = "none";

        /** @param now the tick the turn began */
        TurnWatch(long now) {
            nearestAt = now;
        }

        /** Her error this tick. */
        void observe(long now, double error) {
            if (Math.abs(error) < nearest - TURN_PROGRESS_DEGREES) {
                nearest = Math.abs(error);
                nearestAt = now;
            }
        }

        /** The pilot pressed a key; remembered for what the step says, and no progress. */
        void pressed(long now, String key) {
            lastPress = key;
        }

        /** @return the last key pressed */
        String lastPress() {
            return lastPress;
        }

        /** @return whether she has come no nearer the line for {@value #TURN_STALL_TICKS} ticks */
        boolean stalled(long now) {
            return now - nearestAt > TURN_STALL_TICKS;
        }
    }

    /**
     * Where a ship's primary weapon, a fixed mount, points against the line to a target's plotted position (its
     * frame's anchor, where a guided round steers too).
     *
     * @param ctx the context
     * @param side the ship whose mount it is
     * @param target the ship
     * @return the bearing, empty when the mount is gone or either frame cannot be read ({@link #unread} says which)
     */
    static Optional<Bearing> bearing(ScenarioContext ctx, CrewedShip side, CrewedShip target) {
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        ScenarioShip ship = side.ship(ctx);
        Optional<ComponentRecord> mount = side.weapon(ctx).flatMap(key -> read.component(ship.key(), key));
        Optional<dev.voidcraft.model.space.ShipFrame> frame = read.frame(ship);
        Optional<dev.voidcraft.model.space.ShipFrame> aim = read.frame(target.ship(ctx));
        if (mount.isEmpty() || frame.isEmpty() || aim.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(Bearing.of(frame.orElseThrow().toWorld(mount.orElseThrow().placement().cell()
                        .centreInModel()), frame.orElseThrow().toWorld(mount.orElseThrow().placement().forward()),
                aim.orElseThrow().worldAnchor()));
    }

    /** Which of a bearing's readings could not be had. */
    private static String unread(ScenarioContext ctx, CrewedShip side, CrewedShip target) {
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        ScenarioShip ship = side.ship(ctx);
        if (read.frame(ship).isEmpty()) {
            return "her frame could not be read";
        }
        if (read.frame(target.ship(ctx)).isEmpty()) {
            return target + "'s frame could not be read";
        }
        return "her spinal mount's line could not be read";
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
                            + ", array served " + side.array(ctx).map(array -> read.served(ship,
                                    array)).orElse(0) + " W";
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
                    return run.elapsedTicks() - lockedAt.value >= LOCK_HOLD_TICKS ? StepOutcome.DONE
                            : StepOutcome.CONTINUE;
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
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label, "every round at " + target + " to land",
                FLIGHT_TIMEOUT,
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
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label,
                side + "'s gunner to " + (torpedo ? "launch a torpedo at " : "fire the primary weapon at ") + target,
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
                        Set<ProjectileKey> earlier = new HashSet<>();
                        read.rounds(ship).forEach(round -> earlier.add(round.key()));
                        inFlight.value = earlier;
                        // The mount whose readiness was read, by its slot: W1 on a hull with one weapon.
                        press.value = torpedo ? ctx.crew().launch(side.gunner())
                                : side.weapon(ctx).map(mount -> ctx.crew().fire(side.gunner(), mount))
                                        .orElseGet(() -> ctx.crew().fire(side.gunner()));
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
                            return StepOutcome.fail(side + "'s " + weaponName(ctx, side, torpedo) + " press was "
                                    + drained.orElseThrow().status()
                                    + drained.orElseThrow().reason().map(code -> " " + code).orElse(""));
                        }
                        if (torpedo) {
                            // Only the round this press launched: one still in flight from an
                            // earlier press is not this launch.
                            Optional<ProjectileState> launched = read.rounds(ship).stream()
                                    .filter(round -> !inFlight.value.contains(round.key())).findFirst();
                            if (launched.isEmpty()) {
                                return StepOutcome.CONTINUE;
                            }
                            inFlight.value = Set.of(launched.orElseThrow().key());
                            side.causes.add("projectile:" + launched.orElseThrow().key());
                            launchRange.value = read.frame(target.ship(ctx))
                                    .map(frame -> distance(frame.worldAnchor(), launched.orElseThrow().position()))
                                    .orElse(0.0);
                            run.beat(String.format(Locale.ROOT, "%s: torpedo away at %s, %.0f m out",
                                    side, target, launchRange.value));
                        } else {
                            side.weapon(ctx).ifPresent(mount -> side.causes.add("weapon:" + mount));
                            // The shot's result line names the shooter, so the press is a log line.
                            run.note(side + ": " + weaponName(ctx, side, false) + " FIRED at " + target);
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
                    String line = side + " " + weaponName(ctx, side, torpedo) + " -> "
                            + before.value.describe(target.name(), after);
                    if (!after.touched(before.value)) {
                        // A face that is down stops nothing, so a beam whose line runs down a
                        // crater earlier shots cut through that face meets nothing at all. A charged
                        // face would have stopped it at the field.
                        boolean faceDown = after.regions().values().stream()
                                .anyMatch(state -> state.collapsed() && !state.emitters().isEmpty());
                        if (faceDown && !torpedo) {
                            line += " - the beam went through the downed face and down a clear line earlier hits"
                                    + " cut through the hull";
                        } else {
                            // Say what the frames can: a fixed mount's line leaves its target when
                            // either hull has turned or slid since the geometry was laid out.
                            List<String> drift = new ArrayList<>();
                            for (CrewedShip each : List.of(side, target)) {
                                ScenarioShip built = each.ship(ctx);
                                read.frame(built).flatMap(built::driftSinceFitted).ifPresent(drift::add);
                            }
                            line += " - the shot touched nothing on its line"
                                    + (drift.isEmpty() ? "" : " (" + String.join("; ", drift) + ")");
                        }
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
                                ? "tube " + side.launcher(ctx).map(tube -> read.launcherReady(ship,
                                        tube) ? "ready" : "not ready")
                                        .orElse("gone") + ", " + read.roundsLoaded(ship) + " rounds loaded"
                                : "mount " + side.weapon(ctx).map(mount -> read.weaponState(ship,
                                        mount)).orElse("gone");
                    }
                    return "press " + press.value.describe() + ", drain "
                            + ctx.crew().drainOf(press.value).map(ack -> ack.status().name()).orElse("pending")
                            + ", rounds in flight " + read.rounds(ship).size();
                });
    }

    /**
     * What a ship fires, as a watcher would name it.
     *
     * @param ctx the context
     * @param side the firing ship
     * @param torpedo whether it is the launcher rather than the primary weapon
     * @return {@code torpedo}, {@code beam} or {@code spinal mount}
     */
    static String weaponName(ScenarioContext ctx, CrewedShip side, boolean torpedo) {
        if (torpedo) {
            return "torpedo";
        }
        return side.weapon(ctx)
                .flatMap(mount -> new ScenarioReadouts(ctx.systems()).component(side.ship(ctx).key(), mount))
                .map(record -> record.typeId().equals(dev.voidcraft.domain.weapon.WeaponTypes.BEAM_MOUNT) ? "beam"
                        : "spinal mount")
                .orElse("weapon");
    }

    /**
     * A target's shield bank and hull at one moment, to report what a shot changed.
     *
     * @param regions every region
     * @param lastHit the bank's last committed hit
     * @param shieldTally the shield impacts committed so far, with what each face absorbed
     * @param tally committed damage so far
     */
    record Impact(Map<ShieldRegion, ShieldRegionState> regions, Optional<ShieldHitResult> lastHit,
            ScenarioDamageLedger.ShieldTally shieldTally, ScenarioDamageLedger.Tally tally) {

        static Impact read(ScenarioReadouts read, ShipKey ship) {
            Map<ShieldRegion, ShieldRegionState> regions = new EnumMap<>(ShieldRegion.class);
            read.shields(ship).ifPresent(bank -> regions.putAll(bank.regions()));
            return new Impact(regions, read.lastShieldHit(ship), read.shieldTally(ship), read.damage(ship));
        }

        /**
         * @param before the reading before the shot
         * @return whether anything changed between the two readings: a shield hit or hull damage
         */
        boolean touched(Impact before) {
            return !lastHit.equals(before.lastHit)
                    || tally.blocksRemoved() != before.tally.blocksRemoved()
                    || tally.componentStrikes() != before.tally.componentStrikes()
                    || tally.cellsDamaged() != before.tally.cellsDamaged();
        }

        /**
         * What a shot did, in the shield system's and damage engine's own numbers: which face took
         * it, how much that face absorbed, whether the hit collapsed it, where its charge stands as
         * a share of its capacity, and whether anything reached the hull.
         */
        String describe(String target, Impact after) {
            StringBuilder line = new StringBuilder(target).append(": ");
            Optional<ShieldHitResult> hit = after.lastHit.filter(result -> !after.lastHit.equals(lastHit));
            int hits = after.shieldTally.hits() - shieldTally.hits();
            long absorbed = after.shieldTally.absorbed() - shieldTally.absorbed();
            int collapses = after.shieldTally.collapses() - shieldTally.collapses();
            if (hit.isPresent()) {
                ShieldRegion region = hit.orElseThrow().region();
                ShieldRegionState was = regions.get(region);
                ShieldRegionState now = after.regions.get(region);
                line.append(region).append(" shield");
                if (hits > 1) {
                    line.append(" took ").append(hits).append(" hits,");
                }
                if (absorbed > 0) {
                    line.append(" absorbed ").append(absorbed);
                } else {
                    line.append(" absorbed nothing");
                }
                if (collapses > 0) {
                    line.append(" and COLLAPSED");
                } else if (was != null && was.collapsed()) {
                    line.append(" (face already down)");
                }
                if (now != null) {
                    line.append(state(now));
                }
            } else {
                line.append("no shield contact");
            }
            int blocks = after.tally.blocksRemoved() - tally.blocksRemoved();
            int strikes = after.tally.componentStrikes() - tally.componentStrikes();
            int chipped = after.tally.cellsDamaged() - tally.cellsDamaged();
            if (blocks > 0 || strikes > 0) {
                line.append("; through to the hull: ").append(blocks).append(" blocks destroyed, ")
                        .append(strikes).append(" components struck");
            } else if (chipped > 0) {
                line.append("; through to the hull: armour chipped, no block destroyed");
            } else {
                line.append("; no hull damage committed");
            }
            return line.toString();
        }

        /**
         * One face's standing after a shot, as a watcher reads it.
         *
         * @param state the face
         * @return {@code " - now 750/1000 (75%)"}, or that it is down and how long until it recovers
         */
        static String state(ShieldRegionState state) {
            return (state.collapsed() || state.capacity() <= 0.0 ? " - " : " - now ") + standing(state);
        }

        /**
         * One face's standing: its charge against its capacity, or that it is down.
         *
         * @param state the face
         * @return {@code "750/1000 (75%)"}, {@code "DOWN, 7.5 s to recovery"} or {@code "no emitters"}
         */
        static String standing(ShieldRegionState state) {
            if (state.collapsed()) {
                return String.format(Locale.ROOT, "DOWN, %.1f s to recovery", state.recoveryTicksRemaining() / 20.0);
            }
            if (state.capacity() <= 0.0) {
                return "no emitters";
            }
            return String.format(Locale.ROOT, "%.0f/%.0f (%.0f%%)", state.charge(), state.capacity(),
                    100.0 * state.charge() / state.capacity());
        }
    }

    // ------------------------------------------------------------------ consequences and repair

    /**
     * Waits for a real subsystem consequence on a ship: a thruster starved of power by destroyed
     * conduit or components, with repair orders raised for them.
     *
     * @param label the step label
     * @param side the ship
     * @param settleTicks how long to wait after the hit before calling it none
     * @param otherwise where to go when nothing happened; null to fail
     * @return the step
     */
    public static ScenarioStep awaitConsequence(String label, CrewedShip side, int settleTicks, String otherwise) {
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label, "a subsystem consequence aboard " + side,
                settleTicks + 1,
                run -> { },
                run -> {
                    ScenarioContext ctx = run.context();
                    ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
                    ShipKey ship = side.ship(ctx).key();
                    Set<ComponentKey> starved = new LinkedHashSet<>(read.starved(ship));
                    starved.removeAll(side.starvedAtStart);
                    List<RepairTask> conduits = tasks(ctx, side, EnumSet.of(RepairKind.CONDUIT, RepairKind.COMPONENT));
                    // A subsystem consequence is committed state a crew has to act on: a thruster
                    // the allocator can no longer feed because the damage commit destroyed what fed
                    // it, with the repair system's work orders for that damage. Hull loss, or a
                    // broken component nothing depends on, is not one.
                    if (!starved.isEmpty() && !conduits.isEmpty()) {
                        side.starved.clear();
                        side.starved.addAll(starved);
                        run.beat(side + ": " + starved.size() + " thruster(s) POWER_STARVED; "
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
                    ShipKey fed = side.ship(ctx).key();
                    // Only a solution the allocator actually published can say nothing is starved.
                    boolean powered = ctx.systems().propulsion().solutionOf(fed).isPresent()
                            && read.starved(fed).isEmpty();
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
                        for (var material : task.recipe().materials()) {
                            ctx.systems().roster().stock(controller.actor(), material.type(), Math.max(1,
                                    material.count()));
                        }
                        RepairResult started = ctx.crew().startRepair(controller, task);
                        if (started.status() == RepairStatus.STARTED
                                || started.status() == RepairStatus.READY_TO_COMMIT) {
                            working.value = started;
                            workingTask.value = task;
                            if (done.value == 0) {
                                run.beat(side + ": damage control repairing " + describe(task));
                            }
                            return StepOutcome.CONTINUE;
                        }
                    }
                    if (powered) {
                        run.beat(side + ": " + (side.starved.isEmpty() ? "no thruster starved; " + done.value
                                + " repair(s) done" : "power restored - every thruster is fed again (" + done.value
                                + " repairs)"));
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

    /**
     * A ship's damage control crew at work while another step is the one being waited on, such as a turn under fire:
     * each tick it follows the repair in hand, and when that ends takes the open order it is given that
     * {@link #repair} would take first (conduits, then components, then rebuilt blocks, nearest a cell), through the
     * same station pipeline and with the same stocked materials. An order once tried is not tried again, so one that
     * cannot be done is not pressed every tick; one that would not start is a note saying why. Each finished repair
     * is a beat ending "under fire".
     *
     * @param side the ship
     * @param which the orders it takes
     * @param near the hull-relative cell it works outward from
     * @return what the crew does each tick
     */
    public static java.util.function.Consumer<ScenarioRun> damageControl(CrewedShip side,
            java.util.function.Predicate<RepairTask> which, BlockCell near) {
        Set<Object> attempted = new HashSet<>();
        Holder<RepairResult> working = new Holder<>();
        Holder<RepairTask> workingTask = new Holder<>();
        return run -> {
            ScenarioContext ctx = run.context();
            if (working.value != null) {
                RepairStatus status = ctx.systems().repairs().resultOf(working.value.key()).map(RepairResult::status)
                        .orElse(RepairStatus.STARTED);
                if (status == RepairStatus.STARTED || status == RepairStatus.READY_TO_COMMIT) {
                    return;
                }
                if (status == RepairStatus.COMPLETED) {
                    run.beat(side + ": damage control repaired " + describe(workingTask.value) + " under fire");
                } else {
                    run.note(side + " repair " + working.value.task() + " ended " + status);
                }
                working.value = null;
            }
            CrewSeat controller = side.damageControl();
            BlockCell centre = side.ship(ctx).local(near);
            List<RepairTask> open = side.ship(ctx).handle(ctx.systems().directory())
                    .map(handle -> ctx.systems().repairs().tasks(handle)).orElse(List.of()).stream()
                    .filter(which)
                    .filter(task -> !attempted.contains(task.id()))
                    .sorted(Comparator.<RepairTask>comparingInt(task -> priority(task.kind()))
                            .thenComparingDouble(task -> distanceSq(cellOf(task), centre)))
                    .toList();
            for (RepairTask task : open) {
                attempted.add(task.id());
                for (var material : task.recipe().materials()) {
                    ctx.systems().roster().stock(controller.actor(), material.type(), Math.max(1, material.count()));
                }
                RepairResult started = ctx.crew().startRepair(controller, task);
                if (started.status() == RepairStatus.STARTED || started.status() == RepairStatus.READY_TO_COMMIT) {
                    working.value = started;
                    workingTask.value = task;
                    return;
                }
                run.note(side + ": damage control could not start on " + describe(task) + ": " + started.status()
                        + started.fault().map(code -> " " + code).orElse(""));
            }
        };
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
     * Whether a ship's launcher and array are dark, read from its own committed allocation: each is
     * destroyed or served nothing, no generation serves the launcher's network, and the allocation
     * was actually read — a ship whose allocation cannot be read is not dark, it is unknown.
     *
     * <p>"Unpowered" alone is not "cannot fire": a spinal mount keeps the charge it already holds.
     * (A tube no longer launches unpowered since Issue #239.) So this is only the first half of disabled;
     * {@link #awaitDisabled} adds the halves that actually stop the next round and the next beam.
     *
     * @param ctx the context
     * @param side the ship
     * @return true when its launcher and sensors are dark
     */
    public static boolean dark(ScenarioContext ctx, CrewedShip side) {
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        ShipKey ship = side.ship(ctx).key();
        if (!read.allocationReadable(ship)) {
            return false;
        }
        int launcher = side.launcher(ctx).map(tube -> read.served(ship, tube) + read.generationServing(ship,
                tube)).orElse(0);
        int array = side.array(ctx).map(dish -> read.served(ship, dish)).orElse(0);
        return launcher == 0 && array == 0;
    }

    /**
     * The disabled outcome, every part read from committed state or a real console press:
     *
     * <ol>
     *   <li>the ship's launcher and array are dark ({@link #dark});
     *   <li>its spinal mount cannot fire: it is destroyed, or it is unpowered and whatever charge it
     *       still held has been spent — by its own gunner pressing Fire, through the pipeline — and a
     *       last Fire press is rejected;
     *   <li>its gunner's contact on the enemy has aged out of the plot;
     *   <li>its gunner's Launch press is refused at the console for want of a designation;
     *   <li>and the server's own combat status (Issue #312) says it is out of the fight, which is what the
     *       outcome names.
     * </ol>
     *
     * @param label the step label
     * @param side the ship that should be disabled
     * @param enemy the ship it was fighting
     * @return the step
     */
    public static ScenarioStep awaitDisabled(String label, CrewedShip side, CrewedShip enemy) {
        Holder<Boolean> announcedDark = new Holder<>();
        Holder<CrewAction> firePress = new Holder<>();
        Holder<String> beam = new Holder<>();
        Holder<CrewAction> launchPress = new Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label, side + " to be unable to fight", 2_400,
                run -> {
                    announcedDark.value = false;
                    firePress.value = null;
                    beam.value = null;
                    launchPress.value = null;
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
                    if (beam.value == null) {
                        Optional<ComponentKey> mount = side.weapon(ctx);
                        if (mount.isEmpty()) {
                            beam.value = "spinal mount destroyed";
                        } else if (firePress.value == null) {
                            if (read.served(ship, mount.orElseThrow()) > 0) {
                                return StepOutcome.CONTINUE;
                            }
                            // Unpowered, but a capacitor keeps what it holds: the gunner presses
                            // Fire, and whatever is left goes where the mount points.
                            if (read.weaponCooling(ship, mount.orElseThrow())) {
                                return StepOutcome.CONTINUE;
                            }
                            boolean charged = read.weaponReady(ship, mount.orElseThrow());
                            firePress.value = ctx.crew().fire(side.gunner());
                            if (firePress.value.refusedLocally().isPresent()) {
                                if (charged) {
                                    return StepOutcome.fail(side + "'s spinal mount is charged but its Fire press was"
                                            + " refused for another reason: " + firePress.value.describe());
                                }
                                beam.value = "Fire refused " + firePress.value.refusedLocally().orElseThrow();
                            } else if (charged) {
                                run.beat(side + ": gunner fires the spinal mount's last stored charge");
                            }
                            return StepOutcome.CONTINUE;
                        } else {
                            Optional<CommandAcknowledgement> drained = ctx.crew().drainOf(firePress.value);
                            if (drained.isEmpty()) {
                                return StepOutcome.CONTINUE;
                            }
                            if (drained.orElseThrow().status() == CommandStatus.APPLIED) {
                                // It fired. Press again once it has cooled, until the mount refuses.
                                if (!read.weaponCooling(ship, mount.orElseThrow())) {
                                    firePress.value = null;
                                }
                                return StepOutcome.CONTINUE;
                            }
                            // Only an empty capacitor counts: a Fire refused for any other reason
                            // (a lost station, a lease) says nothing about whether the mount can fire.
                            boolean empty = drained.orElseThrow().reason()
                                    .filter(code -> code == StationFaultCode.INSUFFICIENT_RESOURCE).isPresent();
                            if (!empty) {
                                return StepOutcome.fail(side + "'s last Fire press was refused for a reason other than"
                                        + " an empty capacitor: " + firePress.value.describe() + " -> "
                                        + drained.orElseThrow().status()
                                        + drained.orElseThrow().reason().map(code -> " " + code).orElse(""));
                            }
                            beam.value = "Fire " + drained.orElseThrow().status()
                                    + drained.orElseThrow().reason().map(code -> " " + code).orElse("");
                            run.beat(side + ": gunner presses Fire - " + beam.value + "; the capacitor is empty");
                        }
                    }
                    if (read.plots(side.gunner(), enemy.ship(ctx).key())) {
                        return StepOutcome.CONTINUE;
                    }
                    if (launchPress.value == null) {
                        launchPress.value = ctx.crew().launch(side.gunner());
                        run.beat(side + ": gunner presses Launch - " + launchPress.value.refusedLocally()
                                .map(reason -> "refused at the console, " + reason).orElse("submitted"));
                    }
                    String refusal = launchPress.value.refusedLocally().orElse("");
                    if (!refusal.equals("NO_DESIGNATION")) {
                        return StepOutcome.fail(side + " is dark but its gunner's Launch was not refused for want of a"
                                + " designation: " + launchPress.value.describe());
                    }
                    // Issue #312: the outcome is the server's own answer. Everything above is what the crew
                    // saw; the ship is called disabled once her combat status says she is out of the fight.
                    Optional<ShipCombatRecord> status = ctx.systems().combat().record(ship);
                    if (status.isEmpty() || status.orElseThrow().status().inTheFight()) {
                        return StepOutcome.CONTINUE;
                    }
                    run.outcome(side + " DISABLED: " + status.orElseThrow().status() + ", "
                            + status.orElseThrow().cause().describe() + "; launcher and array unpowered ("
                            + read.generators(ship).size() + " warp core(s) left), " + beam.value
                            + ", contact on " + enemy + " lost, Launch refused NO_DESIGNATION");
                    return StepOutcome.DONE;
                },
                run -> {
                    ScenarioContext ctx = run.context();
                    ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
                    ShipKey ship = side.ship(ctx).key();
                    return "allocation " + (read.allocationReadable(ship) ? "read" : "UNREADABLE")
                            + ", launcher served " + side.launcher(ctx).map(t -> read.served(ship, t)).orElse(0)
                            + " W, generation " + side.launcher(ctx).map(t -> read.generationServing(ship, t)).orElse(0)
                            + " W, array " + side.array(ctx).map(a -> read.served(ship, a)).orElse(0)
                            + " W, spinal " + side.weapon(ctx).map(m -> read.weaponState(ship, m)).orElse("destroyed")
                            + ", beam " + (beam.value == null ? "not yet refused" : beam.value)
                            + ", still plots " + enemy + ": " + read.plots(side.gunner(), enemy.ship(ctx).key())
                            + ", combat status " + ctx.systems().combat().status(ship);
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
        Holder<Long> appliedAt = new Holder<>();
        Holder<CrewAction> stop = new Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label,
                side + "'s repaired thrusters to fire on a Forward press", 400,
                run -> {
                    if (side.starved.isEmpty()) {
                        throw new ScenarioException(side + " had no starved thruster to prove");
                    }
                    appliedAt.value = null;
                    stop.value = null;
                    forward.value = run.context().crew().helm(side.pilot(), HelmManeuvers.FORWARD);
                    if (forward.value.refusedLocally().isPresent()) {
                        throw new ScenarioException(forward.value.describe());
                    }
                    run.beat(side + ": pilot presses FORWARD to test the repaired thrusters");
                },
                run -> {
                    ScenarioContext ctx = run.context();
                    ShipKey ship = side.ship(ctx).key();
                    if (stop.value != null) {
                        Optional<CommandAcknowledgement> stopped = ctx.crew().drainOf(stop.value);
                        if (stopped.isEmpty()) {
                            return StepOutcome.CONTINUE;
                        }
                        return stopped.orElseThrow().status() == CommandStatus.APPLIED ? StepOutcome.DONE
                                : StepOutcome.fail(side + "'s All Stop press was " + stopped.orElseThrow().status());
                    }
                    if (appliedAt.value == null) {
                        Optional<CommandAcknowledgement> drained = ctx.crew().drainOf(forward.value);
                        if (drained.isEmpty()) {
                            return StepOutcome.CONTINUE;
                        }
                        if (drained.orElseThrow().status() != CommandStatus.APPLIED) {
                            return StepOutcome.fail(side + "'s Forward press was " + drained.orElseThrow().status()
                                    + drained.orElseThrow().reason().map(code -> " " + code).orElse(""));
                        }
                        appliedAt.value = run.elapsedTicks();
                        return StepOutcome.CONTINUE;
                    }
                    // The scenario reads last tick's solution, so give the press a full solve first.
                    if (run.elapsedTicks() - appliedAt.value < 2) {
                        return StepOutcome.CONTINUE;
                    }
                    Map<ComponentKey, Double> throttles = new HashMap<>();
                    ctx.systems().propulsion().solutionOf(ship).ifPresent(solution -> solution.allocation().commands()
                            .forEach(command -> throttles.put(command.key(), command.throttle())));
                    // Every repaired thruster is fed again (no longer excluded POWER_STARVED), and the
                    // ones Forward uses take throttle. A lateral thruster Forward never commands is
                    // judged by the first half alone.
                    Set<ComponentKey> stillStarved = new ScenarioReadouts(ctx.systems()).starved(ship);
                    boolean firing = side.starved.stream().noneMatch(stillStarved::contains)
                            && side.starved.stream().anyMatch(actuator -> throttles.getOrDefault(actuator, 0.0) > 0.01);
                    if (!firing) {
                        return StepOutcome.CONTINUE;
                    }
                    run.beat(side + ": " + side.starved.size() + " repaired thruster(s) firing again under the Helm");
                    stop.value = ctx.crew().helm(side.pilot(), HelmManeuvers.ALL_STOP);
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
        Holder<Integer> scannedAtPlans = new Holder<>();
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
            read.shields(ship.key()).map(ShieldBankSnapshot::regions).ifPresent(regions -> regions.forEach((region,
                    state) -> {
                if (state.collapsed() && collapsed.add(region)) {
                    run.beat(side + " " + region + " shield COLLAPSED");
                } else if (!state.collapsed() && state.charge() > 0.0 && collapsed.remove(region)) {
                    run.beat(String.format(Locale.ROOT, "%s %s shield back up (%.0f)", side, region, state.charge()));
                }
            }));
            Optional<ShieldHitResult> hit = read.lastShieldHit(ship.key());
            if (lastHit.value != null && hit.isPresent() && !hit.equals(lastHit.value)) {
                side.shieldHitBy(hit.orElseThrow().causeRef(), hit.orElseThrow().region());
                if (everyHit) {
                    run.beat(side + " " + hit.orElseThrow().region() + " shield struck by "
                            + hit.orElseThrow().causeRef().replaceAll(":.*", ""));
                }
            }
            lastHit.value = hit;
            Set<ShipAlertKind> showing = read.alerts(ship.key());
            for (ShipAlertKind kind : showing) {
                if (alerted.add(kind)) {
                    // The alert panel shows it; chat need not repeat it every second (ADR-0094).
                    run.quietBeat(side + " alert: " + kind);
                }
            }
            // A condition alert lives exactly as long as its condition, so its clearing is news:
            // the breach sealed, the thrusters fed again. An event alert just expires.
            for (ShipAlertKind kind : List.copyOf(alerted)) {
                if (!showing.contains(kind)) {
                    alerted.remove(kind);
                    if (kind.lifetimeTicks() == 0) {
                        run.quietBeat(side + " alert cleared: " + kind);
                    }
                }
            }
            // Components are only destroyed by committed damage, so the census is taken once and
            // then again only after a damage plan commits against this ship, not every tick.
            int plans = read.damage(ship.key()).plans();
            if (scannedAtPlans.value != null && scannedAtPlans.value == plans) {
                return;
            }
            scannedAtPlans.value = plans;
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
                                + " destroyed" + (was.getKey().equals(PowerTypes.GENERATOR) ? " (" + left + " left)"
                                        : ""));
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
