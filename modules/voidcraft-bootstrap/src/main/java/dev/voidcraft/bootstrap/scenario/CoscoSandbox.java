package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.bootstrap.scenario.cosco.AirlockModule;
import dev.voidcraft.bootstrap.scenario.cosco.CoscoBlocks;
import dev.voidcraft.bootstrap.scenario.cosco.CoscoHull;
import dev.voidcraft.bootstrap.scenario.cosco.CoscoLayout;
import dev.voidcraft.bootstrap.scenario.cosco.CoscoRooms;
import dev.voidcraft.bootstrap.scenario.cosco.CoscoShape;
import dev.voidcraft.bootstrap.scenario.cosco.HullProfile;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.DoorExtension;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.atmosphere.DoorControlCommand;
import dev.voidcraft.model.atmosphere.DoorControlMode;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.hull.HoldOwner;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

/**
 * {@code /voidcraftdev scenario sandbox ship cosco}: the USS Cosco (Issue #279) — every console on both
 * her bridges and nobody at any of them, her interior blast doors on their automatic policy, and a
 * shielded target drone off her bow — for a player to board, walk, fly and fight by hand.
 *
 * <p><b>One build, two hulls.</b> The same steps build the USS Tempest (Issue #337, {@code sandbox ship
 * tempest}): every method here takes the {@link HullProfile} of the capital hull it builds, and the ship's
 * name, plan, arena, pad and briefing all follow from it. The Cosco is the default every overload without
 * a profile answers, so nothing that named her before is changed. In the prose below "she" is whichever
 * of the two the run was asked for.
 *
 * <p><b>Her plan is made off the server thread.</b> Planning her ({@link CoscoHull}) takes seconds, so
 * the run starts it on a daemon thread the moment it begins, while the survey looks for room, and the
 * server thread only polls the future. The plan is a pure function of her design length and immutable
 * once made; it touches no world state, and it reaches the server thread through the future's
 * completion. Every block she is made of is then committed on the server thread through
 * {@link ScenarioBuild#streamedShip}, a bounded number a tick. The plan is kept for the next run, so a
 * second {@code sandbox ship cosco} on the same server starts streaming at once; a failed plan is
 * forgotten and made again on the next run.
 *
 * <p><b>Nobody is aboard.</b> For the moment it takes, damage controllers sit at her Damage Control
 * console, put every interior blast door on its automatic policy through the console's own door key, and
 * then stand down. An automatic door rests shut, opens for whoever walks up to it and shuts behind them
 * (ADR-0049 D8), and shuts itself on a pressure hazard. Her airlocks' pressure doors and her great hangar
 * doors are left as they were built: shut. Her capital reactor cores are coolable flat out (ADR-0070), so
 * nobody caps them.
 *
 * <p><b>Boarding.</b> The keeper ({@link SandboxScenario.Keeper}) minds all eight of her airlocks the
 * way the Endeavour's keeper minds her one: walk up to an outer door and that lock cycles you in.
 *
 * <p><b>On her drydock.</b> She is built held still on six pylons. The Cosco is let go once she is whole and left to
 * settle ({@link RestWatch}); her pylons hold her level, and a rest over {@link RestPose#LEVEL_TOLERANCE_DEGREES}
 * degrees of pitch or roll is reported to the player. The Tempest, with a fifth of the mass on the same kind of
 * column, does not rest the same way twice when she is let go (she slides, and on a server that falls behind she is
 * left tilted and metres off), so she is not let go: she stays held, level, where her build left her, until the
 * first push published for her frees her ({@link DrydockClamp}, Issue #340, ADR-0110 D9).
 */
final class CoscoSandbox {

    static final String COSCO = HullProfile.COSCO.shipKey();

    /** Metres from her bow beam mount to the drone's face: inside a capital beam's 192 cells. */
    static final int DRONE_RANGE = 90;

    /** Room left round her in the arena. */
    static final int ARENA_MARGIN = 24;

    /** How many damage controllers arm her doors, each with the station's own submission budget. */
    static final int DOOR_CREW = 8;

    /** How long a door press may go unanswered before it is pressed again. */
    static final int DOOR_RETRY_TICKS = 40;

    /**
     * How long the doors may make no progress before the rest are reported and left held shut. A compartment
     * topology still publishing is progress: the crew waits for it rather than pressing against it.
     */
    static final int DOOR_STALL_TICKS = 600;

    /**
     * Below this largest single-room pressure change in a tick, with life support making nothing, her gas
     * is settled: a refusal then is an answer rather than "not yet".
     */
    static final double AIR_SETTLED_PASCALS_PER_TICK = 1.0;

    /**
     * The longest the door crew works however much is still moving: a room life support can never fill
     * must not keep them at it forever. Five minutes of server ticks.
     */
    static final int DOOR_LIMIT_TICKS = 6_000;

    /**
     * When she counts as at rest on her drydock after she is let go: slower than this, and turning more slowly
     * than the spin below, for three seconds. A light hull bounces, rises a few metres, tilts and slides on her
     * pylons for the better part of a minute (the Tempest: 3 m of rise and 7° of pitch, and in some runs not
     * moving at all for the first minute, Issue #337); the briefing is read after, so the places it names are where
     * she stands. A hull still creeping at a centimetre a second has not come to rest.
     */
    static final double REST_SPEED_METRES_PER_SECOND = 0.01;

    /** See {@link #REST_SPEED_METRES_PER_SECOND}. */
    static final double REST_SPIN_RADIANS_PER_SECOND = 0.0005;

    /**
     * How far her anchor must have moved from where she was first read for her to count as having started: two
     * centimetres. A body the engine has not yet taken does not move at all.
     */
    static final double REST_STARTED_METRES = 0.02;

    /** Consecutive ticks under both rest limits: three seconds of server ticks... */
    static final int REST_TICKS = 60;

    /** ...and three seconds of the wall clock, because a server that is behind replays ticks faster than that. */
    static final long REST_QUIET_NANOS = 3_000_000_000L;

    /**
     * The longest the run waits for her to come to rest: sixty seconds of server ticks, after which it goes on. The
     * Tempest came to rest 14.7 to 41.2 seconds after the release in the runs that did (Issue #337); waiting
     * longer for one that rocks on her pylons only lengthens her setup.
     */
    static final int REST_LIMIT_TICKS = 1_200;

    /**
     * How many blocks short of her plating the pylons of a hull the drydock clamps hold stop (Issue #340, ADR-0110 D9).
     * A Tempest held level on pylons that touch her does not answer her Helm on a dedicated server: the force reaches
     * the engine (1.8 times her weight) and she does not move. Held clear of them she lifts straight up at the Helm's
     * ten metres a second. Measured on a dedicated server, one run per clearance unless said: touching (0 blocks),
     * she rose 0.2 m in 24 s, held or free (two runs); 2 blocks, she lifts but is rolled by two degrees and kicked 36 m
     * aside by the pylons as she leaves; 4 (two runs) and 6, she lifts with no roll and no sideways motion. Three runs
     * in which the engine's physics thread was so far behind the server that it still read her static after 24 s of
     * {@code up} are not counted. See {@code docs/uss-tempest.md}, "Her rest pose", and
     * {@code verification/capital-rest-pose/clearance-experiments.txt}.
     */
    static final int CLAMP_CLEARANCE_BLOCKS = 4;

    /** The longest the bus step waits, after the last cross-tie is thrown, for her power to settle. */
    static final int BUS_SETTLE_TICKS = 600;

    /** The longest her plan may take, in wall-clock time: the planner is off the server's clock. */
    static final long PLAN_LIMIT_MILLIS = 10L * 60L * 1_000L;

    /** One kept plan per capital hull; the map is filled once and only read afterwards. */
    private static final Map<HullProfile, AtomicReference<CompletableFuture<CoscoHull>>> PLANS = plans();

    private CoscoSandbox() {
    }

    private static Map<HullProfile, AtomicReference<CompletableFuture<CoscoHull>>> plans() {
        Map<HullProfile, AtomicReference<CompletableFuture<CoscoHull>>> plans = new EnumMap<>(HullProfile.class);
        for (HullProfile profile : HullProfile.values()) {
            plans.put(profile, new AtomicReference<>());
        }
        return plans;
    }

    /**
     * The USS Cosco's plan: started on a daemon thread the first time it is asked for, then kept. A plan
     * that failed is replaced by a fresh attempt.
     *
     * @return the plan, done or in progress
     */
    static CompletableFuture<CoscoHull> plan() {
        return plan(HullProfile.COSCO);
    }

    /**
     * A capital hull's plan: started on a daemon thread the first time it is asked for, then kept for the
     * next run. A plan that failed is replaced by a fresh attempt.
     *
     * @param profile which hull
     * @return the plan, done or in progress
     */
    static CompletableFuture<CoscoHull> plan(HullProfile profile) {
        AtomicReference<CompletableFuture<CoscoHull>> kept = PLANS.get(profile);
        while (true) {
            CompletableFuture<CoscoHull> current = kept.get();
            if (current != null && !current.isCompletedExceptionally()) {
                return current;
            }
            CompletableFuture<CoscoHull> next = new CompletableFuture<>();
            if (kept.compareAndSet(current, next)) {
                Thread planner = new Thread(() -> {
                    try {
                        next.complete(new CoscoHull(profile.length(), profile));
                    } catch (RuntimeException | Error failed) {
                        next.completeExceptionally(failed);
                    }
                }, "voidcraft-" + profile.id() + "-plan");
                planner.setDaemon(true);
                planner.start();
                return next;
            }
        }
    }

    /**
     * The room she needs: her silhouette's bounds with a margin, and the drone's line off her bow.
     *
     * @return the arena
     */
    static ArenaPlan arena() {
        return arena(HullProfile.COSCO);
    }

    /**
     * The room a capital hull needs: her silhouette's bounds with a margin, and the drone's line off her bow.
     *
     * @param profile which hull
     * @return the arena
     */
    static ArenaPlan arena(HullProfile profile) {
        BlockRegion b = shape(profile).bounds();
        return new ArenaPlan(b.min().x() - ARENA_MARGIN, b.max().x() + ARENA_MARGIN, b.min().z() - ARENA_MARGIN,
                b.max().z() + DRONE_RANGE + 2 * ARENA_MARGIN, Math.min(ArenaPlan.MAX_HEIGHT, b.max().y() + 16));
    }

    /**
     * The room {@code scenario fleet ship cosco} needs: her silhouette's bounds, with room on every side
     * for corvettes laid on her rim at their standoff and their pads.
     *
     * @param standoff the farthest a corvette stands from the point of hers it is laid on
     * @return the arena
     */
    static ArenaPlan fleetArena(double standoff) {
        return fleetArena(HullProfile.COSCO, standoff);
    }

    /**
     * The room {@code scenario fleet ship <hull>} needs: her silhouette's bounds, with room on every side
     * for corvettes laid on her rim at their standoff and their pads.
     *
     * @param profile which hull
     * @param standoff the farthest a corvette stands from the point of hers it is laid on
     * @return the arena
     */
    static ArenaPlan fleetArena(HullProfile profile, double standoff) {
        BlockRegion b = shape(profile).bounds();
        int reach = ARENA_MARGIN + (int) Math.ceil(standoff) + 24;
        return new ArenaPlan(b.min().x() - reach, b.max().x() + reach, b.min().z() - reach, b.max().z() + reach,
                Math.min(ArenaPlan.MAX_HEIGHT, b.max().y() + 16));
    }

    /**
     * The room {@code ship spawn} needs for a capital hull alone: her silhouette's bounds with a margin, and
     * no line off her bow for a drone.
     *
     * @param profile which hull
     * @return the arena
     */
    static ArenaPlan hullArena(HullProfile profile) {
        BlockRegion b = shape(profile).bounds();
        return new ArenaPlan(b.min().x() - ARENA_MARGIN, b.max().x() + ARENA_MARGIN, b.min().z() - ARENA_MARGIN,
                b.max().z() + ARENA_MARGIN, Math.min(ArenaPlan.MAX_HEIGHT, b.max().y() + 16));
    }

    private static CoscoShape shape(HullProfile profile) {
        return new CoscoShape(profile.length(), profile.tuning());
    }

    /**
     * The point of her hull farthest along a horizontal direction: of her outward mounts and emitters,
     * the one that reaches farthest that way, so a ship laid on it from that side is laid on her skin.
     *
     * @param hull her plan
     * @param dx the direction's x, in her hull's frame
     * @param dz the direction's z
     * @return the cell, in hull coordinates
     */
    static BlockCell outermost(CoscoHull hull, double dx, double dz) {
        return outwardMounts(hull).stream()
                .max(Comparator.comparingDouble(c -> c.x() * dx + c.z() * dz))
                .orElseThrow(() -> new ScenarioException("the " + hull.profile().shipKey() + " has no outward mount"));
    }

    /**
     * Every mount on her skin a corvette may be laid on: her phaser arrays, beam mounts and shield emitters.
     *
     * @param hull her plan
     * @return their cells in her plan
     */
    static List<BlockCell> outwardMounts(CoscoHull hull) {
        return java.util.stream.Stream.of(CoscoBlocks.Block.PHASER_ARRAY, CoscoBlocks.Block.BEAM_MOUNT,
                        CoscoBlocks.Block.SHIELD_EMITTER)
                .flatMap(kind -> hull.systemBlocks(kind).stream())
                .map(CoscoHull.SystemBlock::cell)
                .toList();
    }

    /**
     * What discovery must author before she counts as fitted: every component her blocks declare, and
     * a bound console of every role.
     *
     * @param hull her plan
     * @return the promise
     */
    static ScenarioBuild.Fitted fitted(CoscoHull hull) {
        Map<ComponentTypeId, Integer> components = new LinkedHashMap<>();
        hull.componentCounts().forEach((type, count) -> components.put(type, Math.toIntExact(count)));
        return new ScenarioBuild.Fitted(components, List.of(StationRoles.HELM, StationRoles.TACTICAL,
                StationRoles.ENGINEERING, StationRoles.SCIENCE, StationRoles.CAPTAIN, StationRoles.DAMAGE_CONTROL,
                StationRoles.VIEWSCREEN, StationRoles.COMPUTER));
    }

    /**
     * The Cosco sandbox's steps.
     *
     * @param run the run
     * @return the steps
     */
    static List<ScenarioStep> script(ScenarioRun run) {
        return script(run, HullProfile.COSCO);
    }

    /**
     * A capital hull's sandbox steps.
     *
     * @param run the run
     * @param profile which hull
     * @return the steps
     */
    static List<ScenarioStep> script(ScenarioRun run, HullProfile profile) {
        String name = profile.shipKey();
        CrewedShip cosco = new CrewedShip(name);
        CoscoHull[] hull = new CoscoHull[1];
        SandboxScenario.Keeper[] keeper = new SandboxScenario.Keeper[1];
        List<ScenarioStep> steps = new ArrayList<>(build(run, profile, cosco, hull, keeper));
        steps.addAll(drone(profile, hull));
        // Task #54: she and the drone stand on their pads and pylons now; the open arena need not tick.
        steps.add(ScenarioBuild.keepGroundLoaded());
        steps.add(SandboxScenario.claims(name));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "airlock-keeper", "find her airlock controllers",
                r -> keeper[0].locate(r, cosco)));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "briefing", "tell the player where everything is",
                r -> briefing(r, profile, hull[0])));
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "yours", "you to fly and fight the " + name,
                SandboxScenario.HOLD_TICKS + 1, held -> { },
                held -> held.stepElapsedTicks() >= SandboxScenario.HOLD_TICKS ? StepOutcome.goTo("yours")
                        : StepOutcome.CONTINUE,
                held -> "the " + name + " is yours; /voidcraftdev scenario stop takes her away"));
        return steps;
    }

    /**
     * What every scenario that gives the player the USS Cosco starts with: her plan, the survey, her pad
     * and pylons, her streamed build, the wait for her topology to settle, her doors opened and her buses
     * split. It adds the monitors that narrate her and mind her airlocks. The keeper is made once her
     * plan is known; a script finds its controllers with {@link SandboxScenario.Keeper#locate} after
     * these steps.
     *
     * @param run the run
     * @param cosco her crew record
     * @param hull receives her plan
     * @param keeper receives her airlock keeper
     * @return the steps
     */
    static List<ScenarioStep> build(ScenarioRun run, CrewedShip cosco, CoscoHull[] hull,
            SandboxScenario.Keeper[] keeper) {
        return build(run, HullProfile.COSCO, cosco, hull, keeper);
    }

    /**
     * What every scenario that gives the player a capital hull starts with; see
     * {@link #build(ScenarioRun, CrewedShip, CoscoHull[], SandboxScenario.Keeper[])}.
     *
     * @param run the run
     * @param profile which hull
     * @param cosco her crew record
     * @param hull receives her plan
     * @param keeper receives her airlock keeper
     * @return the steps
     */
    static List<ScenarioStep> build(ScenarioRun run, HullProfile profile, CrewedShip cosco, CoscoHull[] hull,
            SandboxScenario.Keeper[] keeper) {
        return build(run, profile, cosco, hull, keeper, ScenarioBuild.survey());
    }

    /**
     * What every scenario that gives the player a capital hull starts with, surveying for ground with a step
     * of the caller's choosing ({@code ship spawn} surveys at several distances from the player).
     *
     * @param run the run
     * @param profile which hull
     * @param cosco her crew record
     * @param hull receives her plan
     * @param keeper receives her airlock keeper
     * @param survey the step that finds her ground
     * @return the steps
     */
    static List<ScenarioStep> build(ScenarioRun run, HullProfile profile, CrewedShip cosco, CoscoHull[] hull,
            SandboxScenario.Keeper[] keeper, ScenarioStep survey) {
        return build(run, profile, cosco, hull, keeper, survey, profile.clampedOnDrydock());
    }

    /**
     * What every scenario that gives the player a capital hull starts with, choosing whether her drydock clamps hold
     * her: {@code ship spawn} holds the Cosco as it holds the Tempest (Issue #999's gallery, 2026-12-28: a Cosco let go
     * freely among four other ships on a server that kept falling behind left her drydock upwards at hundreds of
     * metres a second). The sandbox keeps her profile's choice, whose free rest is the measured one.
     *
     * @param run the run
     * @param profile which hull
     * @param cosco her crew record
     * @param hull receives her plan
     * @param keeper receives her airlock keeper
     * @param survey the step that finds her ground
     * @param clampOnDrydock whether her drydock clamps hold her (unless they are switched off for the server)
     * @return the steps
     */
    static List<ScenarioStep> build(ScenarioRun run, HullProfile profile, CrewedShip cosco, CoscoHull[] hull,
            SandboxScenario.Keeper[] keeper, ScenarioStep survey, boolean clampOnDrydock) {
        String name = profile.shipKey();
        run.monitor(CombatSteps.narrator(cosco));
        run.monitor(r -> {
            if (keeper[0] != null) {
                keeper[0].observe(r);
            }
        });
        // Issue #340: the drydock clamps keep a hull held on her pylons until the first push is published for her.
        DrydockClamp clamp = DrydockClamp.of(name, run.context().systems());
        run.monitor(clamp::observe);
        run.beforeActuatorFrame(frame -> clamp.beforeActuatorFrame(run, frame));
        List<ScenarioStep> steps = new ArrayList<>();
        long[] planStarted = new long[1];
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "cosco-plan-start", "start planning the " + name,
                r -> {
                    planStarted[0] = System.currentTimeMillis();
                    plan(profile);
                }));
        steps.add(survey);
        steps.add(new ScenarioStep("cosco-plan", "the " + name + "'s plan, made off the server thread",
                ScenarioLifecycle.SETUP, 1_200, r -> { },
                r -> planned(r, profile, hull, keeper, planStarted[0]),
                r -> "her plan is still being made after "
                        + (System.currentTimeMillis() - planStarted[0]) / 1_000 + " s", true));
        steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "cosco-pad", r -> {
            BlockCell at = r.context().requireSite().cell(0, 1, 0);
            int keel = (int) Math.round(0.22 * profile.length());
            return BlockRegion.between(new BlockCell(at.x() - 6, at.y() - 1, at.z() - keel),
                    new BlockCell(at.x() + 6, at.y() - 1, at.z() + keel));
        }));
        boolean clamped = clampOnDrydock && DrydockClamp.enabled();
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "cosco-pylons", "raise her drydock pylons",
                r -> pylons(r, hull[0], clamped ? CLAMP_CLEARANCE_BLOCKS : 0)).asStaging());
        steps.addAll(ScenarioBuild.streamedShip(ScenarioLifecycle.SETUP, name,
                r -> r.context().requireSite().cell(0, 1, 0), (r, ship) -> ship.plateCentre(), (r, ship) -> hull[0],
                r -> fitted(hull[0])));
        steps.add(settle(name));
        steps.add(doors(name, hull));
        steps.add(buses(name));
        steps.add(letGo(profile, clamp, clamped, System::nanoTime));
        return steps;
    }

    /**
     * Lets her go once she is whole (task #54): her streamed build held her still, and her weight now stands over
     * the pylons raised for it. Then she is told how she stands. A hull the drydock clamps hold (the Tempest:
     * {@link HullProfile#clampedOnDrydock}) is not let go at all: she stays held, level, exactly where her build left
     * her, until something pushes her (Issue #340, {@link DrydockClamp}, ADR-0110 D9).
     *
     * @param profile which hull
     * @param clamp the drydock clamps of this run
     * @param clamped whether this run's clamps hold her: her profile asks for them and they are not switched off
     * @param nanos the wall clock the rest watch counts its quiet seconds on
     * @return the step
     */
    static ScenarioStep letGo(HullProfile profile, DrydockClamp clamp, boolean clamped,
            java.util.function.LongSupplier nanos) {
        String name = profile.shipKey();
        if (clamped) {
            return ScenarioStep.act(ScenarioLifecycle.SETUP, "cosco-let-go", "hold her on her drydock clamps, whole",
                    r -> {
                        ScenarioShip ship = r.context().ship(name);
                        // The player is told: a hull that is held does not move by herself until she is flown.
                        r.beat(name + " " + clamp.engage(r, ship, new ScenarioReadouts(r.context().systems())
                                .restPose(ship)));
                    }).asStaging();
        }
        RestWatch watch = new RestWatch(REST_SPEED_METRES_PER_SECOND, REST_SPIN_RADIANS_PER_SECOND, REST_TICKS,
                REST_STARTED_METRES, REST_QUIET_NANOS, nanos);
        return new ScenarioStep("cosco-let-go", "let her settle on her drydock, whole", ScenarioLifecycle.SETUP,
                REST_LIMIT_TICKS + 200, r -> {
                    ScenarioShip ship = r.context().ship(name);
                    boolean released = r.context().stage().holdStill(ship.key(), HoldOwner.BUILD, false);
                    r.note(name + " let go on her drydock" + (released ? "" : " (the engine no longer had her)"));
                },
                r -> {
                    ScenarioReadouts read = new ScenarioReadouts(r.context().systems());
                    ScenarioShip ship = r.context().ship(name);
                    boolean rested = watch.observe(read.restReading(ship).orElse(null));
                    if (!rested && r.stepElapsedTicks() < REST_LIMIT_TICKS) {
                        return StepOutcome.CONTINUE;
                    }
                    Optional<RestPose> pose = read.restPose(ship);
                    // Whether she came to rest or not, the run goes on: a hull that creeps, or that the engine has
                    // not yet moved, is told where she is as she stands, and the beat says so.
                    r.quietBeat(name + (rested ? " at rest on her drydock after "
                            : watch.hasStarted() ? " still moving on her drydock after "
                            : " never seen to move after being let go, after ")
                            + String.format(Locale.ROOT, "%.1f s", r.stepElapsedTicks() / 20.0)
                            + pose.map(p -> " (" + p + ")").orElse(""));
                    if (pose.isPresent() && !pose.get().isLevel()) {
                        r.beat(String.format(Locale.ROOT, "%s rests tilted by %.2f deg (%s), over the %.1f deg a level"
                                + " rest is allowed; the engine has her, as it always did", name,
                                pose.get().tiltDegrees(), pose.get(), RestPose.LEVEL_TOLERANCE_DEGREES));
                    }
                    return StepOutcome.DONE;
                },
                r -> name + " settling on her drydock", true).asStaging();
    }

    private static StepOutcome planned(ScenarioRun run, HullProfile profile, CoscoHull[] hull,
            SandboxScenario.Keeper[] keeper, long started) {
        String name = profile.shipKey();
        CompletableFuture<CoscoHull> plan = plan(profile);
        if (!plan.isDone()) {
            if (System.currentTimeMillis() - started > PLAN_LIMIT_MILLIS) {
                return StepOutcome.fail("her plan took more than " + PLAN_LIMIT_MILLIS / 1_000 + " s");
            }
            // The planner is working; the server's clock is not what it runs on.
            return StepOutcome.PROGRESS;
        }
        try {
            hull[0] = plan.join();
        } catch (RuntimeException failed) {
            Throwable cause = failed.getCause() == null ? failed : failed.getCause();
            return StepOutcome.fail("her plan failed: " + cause);
        }
        List<SandboxScenario.AirlockSite> sites = new ArrayList<>();
        for (AirlockModule lock : hull[0].layout().airlocks()) {
            sites.add(new SandboxScenario.AirlockSite(lock.name(), lock.controller(), p -> zoneOf(lock, p)));
        }
        keeper[0] = new SandboxScenario.Keeper(name, sites);
        BlockRegion b = hull[0].bounds();
        run.beat(String.format(Locale.ROOT, "%s planned in %.1f s: %d blocks, %d x %d x %d, %d decks, %d"
                        + " components", name, (System.currentTimeMillis() - started) / 1_000.0, hull[0].blockCount(),
                b.max().x() - b.min().x() + 1, b.max().y() - b.min().y() + 1, b.max().z() - b.min().z() + 1,
                hull[0].layout().decks().size(),
                hull[0].componentCounts().values().stream().mapToLong(Long::longValue).sum()));
        return StepOutcome.DONE;
    }

    /**
     * Where a hull-relative position stands about one of her airlocks, with the Endeavour's boxes
     * turned into the lock's own frame: the outer doorway and the boarding pad beyond it are outside,
     * the lock's four columns are the lock, and the inner doorway and the corridor inside it are inside.
     */
    static SandboxScenario.Zone zoneOf(AirlockModule lock, ModelPoint hull) {
        double[] f = lock.frameOf(hull.x(), hull.y(), hull.z());
        double u = f[0];
        double v = f[1];
        double w = f[2];
        if (u >= -2.5 && u < -0.5 && v >= -0.5 && v < 1.5 && w >= -0.5 && w < 2.0) {
            return SandboxScenario.Zone.LOCK;
        }
        if (u >= -0.5 && u < 4.5 && v >= -1.5 && v < 1.5 && w >= -1.5 && w < 2.5) {
            return SandboxScenario.Zone.OUTSIDE;
        }
        if (u >= -5.5 && u < -2.5 && v >= -1.5 && v < 1.5 && w >= -0.5 && w < 2.5) {
            return SandboxScenario.Zone.INSIDE;
        }
        return SandboxScenario.Zone.ELSEWHERE;
    }

    /**
     * Where a drydock pylon ends.
     *
     * @param originY the world height of the cell her plan's origin stands on
     * @param columnTopY the plan's height for the column's top, her plating
     * @param clearance how many blocks short of her plating the pylon stops: {@link #CLAMP_CLEARANCE_BLOCKS} for a hull
     *         the drydock clamps hold, 0 for every other
     * @return the world height of the pylon's top block, below {@code originY} when the pylon is shorter than the
     *         clearance and is not raised at all
     */
    static int pylonTop(int originY, int columnTopY, int clearance) {
        return originY + columnTopY - clearance;
    }

    /**
     * Whether a hull built in this world is raised drydock pylons: only where she has weight for them to carry. In
     * {@code voidcraft:space} she has none, and her pylons (two of the Cosco's stand 108 blocks tall under her saucer)
     * only stood in the way of the one thing that turns her in place there, a warp's turn onto its lane (the Cosco
     * crash, 2026-12-30: swung through them, she was pushed off at 16 m/s and her ENGAGE was refused as TOO_FAST).
     *
     * @param dimension the world she is built in
     * @return whether her pylons are raised
     */
    static boolean raisesPylons(dev.voidcraft.model.space.DimensionKey dimension) {
        return dev.voidcraft.model.helm.DimensionGravity.metresPerSecondSquared(dimension) > 0.0;
    }

    /**
     * Raises her drydock pylons: world columns under her saucer and keel, from the pad to her plating, or to
     * {@code clearance} blocks short of it for a hull the clamps hold (Issue #340): she stands over them rather than
     * on them, so the first thrust that frees her lifts her clear of them instead of asking her weight to rise
     * through six columns of ice. None in a world with no weight ({@link #raisesPylons}).
     */
    private static void pylons(ScenarioRun run, CoscoHull hull, int clearance) {
        ScenarioContext ctx = run.context();
        if (!raisesPylons(ctx.dimension())) {
            run.note("no drydock pylons raised: she has no weight here for them to carry, and a warp turns her in"
                    + " place");
            return;
        }
        BlockCell origin = ctx.requireSite().cell(0, 1, 0);
        int laid = 0;
        for (CoscoHull.SupportColumn column : hull.supportColumns()) {
            int top = pylonTop(origin.y(), column.top().y(), clearance);
            if (top < origin.y()) {
                continue;
            }
            BlockCell at = new BlockCell(origin.x() + column.top().x(), 0, origin.z() + column.top().z());
            BlockRegion region = BlockRegion.between(new BlockCell(at.x(), origin.y(), at.z()),
                    new BlockCell(at.x(), top, at.z()));
            try {
                var pad = ctx.stage().layPad(ctx.dimension(), region, ScenarioBuild.PAD_BLOCK);
                ctx.resources().hold("pylon " + region.min() + ".." + region.max(), () -> ctx.stage().removePad(pad));
                ctx.laidGround(region);
                laid++;
            } catch (dev.voidcraft.application.scenario.ScenarioStageException refused) {
                throw new ScenarioException(refused.getMessage());
            }
        }
        run.note(laid + " drydock pylons raised under her saucer and keel"
                + (clearance > 0 ? ", each stopping " + clearance + " blocks short of her plating" : ""));
    }

    /** How often the settle step says what it is still waiting for. */
    private static final long SETTLE_REPORT_TICKS = 200;

    /** Discovery, the atmosphere mirror and her compartment topology have all caught up with her. */
    private static ScenarioStep settle(String name) {
        String[] last = new String[1];
        long[] reported = {Long.MIN_VALUE};
        return new ScenarioStep("cosco-settle", "the atmosphere mirror and compartment topology to catch up with her",
                ScenarioLifecycle.SETUP, 2_400, r -> { },
                r -> {
                    ScenarioContext ctx = r.context();
                    ShipKey ship = ctx.ship(name).key();
                    ShipBuildProgress build = ctx.systems().build();
                    ShipBuildProgress.Topology compartments = build.compartments(ship);
                    ShipBuildProgress.Topology power = build.power(ship);
                    String snapshot = build.discoveryPendingCells(ship) + "/" + build.atmospherePendingCells(ship)
                            + "/" + build.atmosphereWholeShipPending(ship) + "/" + compartments + "/" + power;
                    if (build.discoveryPendingCells(ship) == 0 && build.atmospherePendingCells(ship) == 0
                            && !build.atmosphereWholeShipPending(ship) && compartments.current() && power.current()) {
                        r.beat(name + " settled: compartments " + compartments + ", power " + power);
                        return StepOutcome.DONE;
                    }
                    boolean moved = !snapshot.equals(last[0]);
                    last[0] = snapshot;
                    long now = ctx.now().tick();
                    if (now - reported[0] >= SETTLE_REPORT_TICKS) {
                        // Task #54: what she is still waiting for, every ten seconds, in scenario status and the log.
                        reported[0] = now;
                        r.quietBeat(name + " settling: discovery " + build.discoveryPendingCells(ship)
                                + " cells, atmosphere " + build.atmospherePendingCells(ship) + " cells"
                                + (build.atmosphereWholeShipPending(ship) ? " and a whole-ship pass" : "")
                                + ", compartments " + (compartments.current() ? "ready" : "pending " + compartments)
                                + ", power " + (power.current() ? "ready" : "pending " + power));
                    }
                    return moved ? StepOutcome.PROGRESS : StepOutcome.CONTINUE;
                },
                r -> "last readings (discovery/atmosphere/whole-ship/compartments/power) " + last[0], true)
                .asStaging();
    }

    /**
     * Puts every interior blast door on its automatic policy through her Damage Control console's door key,
     * then stands the damage controllers down. The doors stay shut: an automatic door opens for whoever walks
     * up to it (ADR-0049 D8).
     */
    private static ScenarioStep doors(String name, CoscoHull[] hull) {
        DoorWork work = new DoorWork(name);
        return new ScenarioStep("cosco-doors", "her damage controllers to put every interior door on automatic",
                ScenarioLifecycle.SETUP, DOOR_STALL_TICKS + 200,
                r -> work.start(r, hull[0]),
                r -> work.poll(r),
                r -> work.describe(), true).asStaging();
    }

    /** The door step's state: who is pressing, which doors are left, and what each was last asked. */
    private static final class DoorWork {
        private final String name;
        private final List<CrewSeat> crew = new ArrayList<>();
        private final List<ComponentKey> doors = new ArrayList<>();
        private final Map<ComponentKey, Long> pressed = new HashMap<>();
        private final Map<ComponentKey, CrewAction> answered = new HashMap<>();
        private int done;
        private long lastProgress;
        private int presses;
        private long lastVersion = Long.MIN_VALUE;
        private int waited;
        private long startTick;

        DoorWork(String name) {
            this.name = name;
        }

        /** A door whose motor can answer: not wrecked, not inoperative. */
        private static boolean working(ComponentRecord record) {
            return record.operatingState() != dev.voidcraft.model.component.ComponentOperatingState.DESTROYED
                    && record.operatingState() != dev.voidcraft.model.component.ComponentOperatingState.INOPERATIVE;
        }

        void start(ScenarioRun run, CoscoHull hull) {
            ScenarioContext ctx = run.context();
            ScenarioShip ship = ctx.ship(name);
            List<BlockCell> shut = new ArrayList<>();
            for (AirlockModule lock : hull.layout().airlocks()) {
                shut.addAll(lock.outerDoor());
                shut.addAll(lock.innerDoor());
            }
            List<BlockRegion> great = hull.layout().hullDoors();
            for (ComponentRecord record : new ScenarioReadouts(ctx.systems()).components(ship.key(),
                    AtmosphereTypes.DOOR)) {
                BlockCell c = record.placement().cell();
                BlockCell h = new BlockCell(c.x() - ship.hullOrigin().x(), c.y() - ship.hullOrigin().y(),
                        c.z() - ship.hullOrigin().z());
                if (shut.contains(h) || great.stream().anyMatch(region -> region.contains(h))) {
                    continue;
                }
                doors.add(record.key());
            }
            doors.sort(Comparator.comparingLong(ComponentKey::value));
            for (int i = 0; i < DOOR_CREW; i++) {
                crew.add(ctx.crew().seat(name + " damage controller " + (i + 1), ship, StationRoles.DAMAGE_CONTROL,
                        true));
            }
            ctx.resources().hold(name + " door crew", () -> crew.forEach(seat -> ctx.crew().release(seat, ctx.now())));
            lastProgress = run.elapsedTicks();
            startTick = run.elapsedTicks();
            run.note(name + ": " + DOOR_CREW + " damage controllers put " + doors.size()
                    + " interior doors on automatic");
        }

        StepOutcome poll(ScenarioRun run) {
            ScenarioContext ctx = run.context();
            ScenarioShip ship = ctx.ship(name);
            ShipBuildProgress build = ctx.systems().build();
            int budget = StationPolicy.standard().maxSubmissionsPerTick();
            // A press is answered against her compartment topology: Automatic needs it settled, to know the
            // door is a bulkhead. Her topology is many ticks behind her blocks on a slow server, so the crew
            // presses only against a settled topology and a solved atmosphere, and a refusal is "not yet" for
            // as long as either is still moving: a topology still publishing, or gas still flowing or being
            // made by life support, counts as progress, not as a stall. Nothing is opened: an automatic door
            // rests shut until somebody walks up to it (ADR-0049 D8), so no press meets the interlock.
            long version = build.compartmentsVersion(ship.key());
            boolean topologyMoved = version != lastVersion;
            lastVersion = version;
            var air = ctx.systems().atmosphere().last(ship.key());
            boolean airSolved = air.map(view -> view.solvable()).orElse(false);
            boolean airMoving = air.map(view -> !view.solvable()
                    || view.maxPressureChangePascals() > AIR_SETTLED_PASCALS_PER_TICK
                    || view.lifeSupportAddedMoles() > 0.0).orElse(true);
            boolean pressable = build.compartments(ship.key()).current() && airSolved;
            int seat = 0;
            int usedBySeat = 0;
            int settled = 0;
            for (ComponentKey door : doors) {
                var record = ctx.systems().registry().get(door, ship.key());
                DoorExtension state = record.isAvailable()
                        ? record.orElseThrow().extension().filter(DoorExtension.class::isInstance)
                                .map(DoorExtension.class::cast).orElse(DoorExtension.CLOSED)
                        : DoorExtension.CLOSED;
                if (state.controlMode() == DoorControlMode.AUTOMATIC) {
                    settled++;
                    continue;
                }
                if (!pressable || !record.isAvailable() || !working(record.orElseThrow())) {
                    // Not yet: a door that is not working, or a topology still catching up, is waited for.
                    continue;
                }
                long last = pressed.getOrDefault(door, Long.MIN_VALUE / 2);
                if (seat >= crew.size() || run.elapsedTicks() - last < DOOR_RETRY_TICKS) {
                    continue;
                }
                answered.put(door, ctx.crew().door(crew.get(seat), door, DoorControlCommand.AUTOMATIC));
                pressed.put(door, run.elapsedTicks());
                presses++;
                if (++usedBySeat >= budget) {
                    seat++;
                    usedBySeat = 0;
                }
            }
            if (!pressable) {
                waited++;
            }
            if (settled > done || topologyMoved || airMoving) {
                done = Math.max(done, settled);
                lastProgress = run.elapsedTicks();
            }
            if (done == doors.size() || run.elapsedTicks() - lastProgress >= DOOR_STALL_TICKS
                    || run.elapsedTicks() - startTick >= DOOR_LIMIT_TICKS) {
                String unsettled = unsettled(ctx, ship);
                crew.forEach(held -> ctx.crew().release(held, ctx.now()));
                crew.clear();
                run.beat(name + ": " + done + " of " + doors.size() + " interior doors automatic ("
                        + presses + " presses, " + waited + " ticks waiting for her compartments)"
                        + (done == doors.size() ? ""
                        : "; not settled: " + unsettled + " - /voidcraftdev door works one by hand"));
                return StepOutcome.DONE;
            }
            return run.elapsedTicks() == lastProgress ? StepOutcome.PROGRESS : StepOutcome.CONTINUE;
        }

        String describe() {
            return done + " of " + doors.size() + " doors automatic after " + presses + " presses";
        }

        /** The first few doors left unsettled: where (hull-relative), what state, and the last answer. */
        private String unsettled(ScenarioContext ctx, ScenarioShip ship) {
            List<String> left = new ArrayList<>();
            for (ComponentKey door : doors) {
                var record = ctx.systems().registry().get(door, ship.key());
                if (!record.isAvailable()) {
                    left.add("component#" + door.value() + " gone");
                    continue;
                }
                DoorExtension state = record.orElseThrow().extension().filter(DoorExtension.class::isInstance)
                        .map(DoorExtension.class::cast).orElse(DoorExtension.CLOSED);
                if (state.controlMode() == DoorControlMode.AUTOMATIC) {
                    continue;
                }
                BlockCell c = record.orElseThrow().placement().cell();
                String answer = java.util.Optional.ofNullable(answered.get(door)).flatMap(ctx.crew()::drainOf)
                        .map(ack -> ack.status() + ack.reason().map(reason -> " " + reason).orElse(""))
                        .orElse("unanswered");
                left.add(String.format(Locale.ROOT, "component#%d at %d %d %d %s %s (%s)", door.value(),
                        c.x() - ship.hullOrigin().x(), c.y() - ship.hullOrigin().y(), c.z() - ship.hullOrigin().z(),
                        state.open() ? "open" : "shut", state.controlMode(), answer));
                if (left.size() == 4) {
                    break;
                }
            }
            return String.join("; ", left);
        }
    }

    /**
     * Opens every cross-tie between her A and B buses through her Engineering console's breaker key, so
     * her buses run apart in service (Issue #279), then stands the engineer down. Discovery places a
     * breaker closed; a cross-tie is normally open.
     */
    private static ScenarioStep buses(String name) {
        BusWork work = new BusWork(name);
        return new ScenarioStep("cosco-buses", "her engineer to open every cross-tie between her two buses",
                ScenarioLifecycle.SETUP, DOOR_STALL_TICKS + BUS_SETTLE_TICKS + 200,
                r -> work.start(r),
                r -> work.poll(r),
                r -> work.describe(), true).asStaging();
    }

    /** The cross-tie step's state: the engineer, the ties, and when each was last thrown. */
    private static final class BusWork {
        private final String name;
        private CrewSeat engineer;
        private final List<ComponentKey> ties = new ArrayList<>();
        private final Map<ComponentKey, Long> thrown = new HashMap<>();
        private int open;
        private long lastProgress;
        private int presses;
        /** When her engineer stood down, or null while the ties are still being thrown. */
        private Long stoodDown;

        BusWork(String name) {
            this.name = name;
        }

        void start(ScenarioRun run) {
            ScenarioContext ctx = run.context();
            ScenarioShip ship = ctx.ship(name);
            for (ComponentRecord record : new ScenarioReadouts(ctx.systems()).components(ship.key(),
                    PowerTypes.BREAKER)) {
                ties.add(record.key());
            }
            ties.sort(Comparator.comparingLong(ComponentKey::value));
            engineer = ctx.crew().seat(name + " engineer", ship, StationRoles.ENGINEERING, true);
            CrewSeat seat = engineer;
            ctx.resources().hold(name + " engineer", () -> ctx.crew().release(seat, ctx.now()));
            lastProgress = run.elapsedTicks();
            run.note(name + ": her engineer opens " + ties.size() + " cross-ties between bus A and bus B");
        }

        StepOutcome poll(ScenarioRun run) {
            ScenarioContext ctx = run.context();
            ScenarioShip ship = ctx.ship(name);
            int budget = StationPolicy.standard().maxSubmissionsPerTick();
            int used = 0;
            int opened = 0;
            for (ComponentKey tie : ties) {
                boolean closed = ctx.systems().registry().get(tie, ship.key()).isAvailable()
                        && ctx.systems().registry().get(tie, ship.key()).orElseThrow().extension()
                                .filter(PowerLinkExtension.class::isInstance).map(PowerLinkExtension.class::cast)
                                .map(PowerLinkExtension::closed).orElse(true);
                if (!closed) {
                    opened++;
                    continue;
                }
                long last = thrown.getOrDefault(tie, Long.MIN_VALUE / 2);
                if (stoodDown != null || used >= budget || run.elapsedTicks() - last < DOOR_RETRY_TICKS) {
                    continue;
                }
                ctx.crew().breaker(engineer, tie, false);
                thrown.put(tie, run.elapsedTicks());
                presses++;
                used++;
            }
            if (opened > open) {
                open = opened;
                lastProgress = run.elapsedTicks();
            }
            // Once she stands down the count is only read: a tie that closes itself again stays counted shut.
            open = Math.min(open, opened);
            if (stoodDown == null
                    && (open == ties.size() || run.elapsedTicks() - lastProgress >= DOOR_STALL_TICKS)) {
                ctx.crew().release(engineer, ctx.now());
                stoodDown = run.elapsedTicks();
            }
            if (stoodDown == null) {
                return run.elapsedTicks() == lastProgress ? StepOutcome.PROGRESS : StepOutcome.CONTINUE;
            }
            // Apart, each bus carries its own loads on its own plants, and a plant that was idling on the
            // shared grid is at its reactors' idle headroom: they ramp to the load a few hundred watts a tick
            // each. Her engines are reported fed only once the split topology is published and nothing of
            // hers is starved, so the beat says what she is, not what she was a moment after the throw.
            ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
            int starved = read.starved(ship.key()).size();
            boolean settled = ctx.systems().build().power(ship.key()).current() && starved == 0;
            if (!settled && run.elapsedTicks() - stoodDown < BUS_SETTLE_TICKS) {
                return StepOutcome.CONTINUE;
            }
            run.beat(name + ": bus A and bus B run apart, " + open + " of " + ties.size() + " cross-ties open ("
                    + presses + " throws); her power settled " + (run.elapsedTicks() - stoodDown) + " ticks after"
                    + (starved == 0 ? "" : ", with " + starved + " engines still starved")
                    + "; /voidcraftdev power breaker " + ship.key().value() + " <tie> true closes one.");
            return StepOutcome.DONE;
        }

        String describe() {
            return open + " of " + ties.size() + " cross-ties open after " + presses + " throws";
        }
    }

    /** The target drone, on the line of her foremost bow beam mount, at that mount's height. */
    private static List<ScenarioStep> drone(HullProfile profile, CoscoHull[] hull) {
        String name = profile.shipKey();
        BlockCell[] plate = new BlockCell[1];
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "drone-place", "measure where the drone stands", r -> {
            ScenarioContext ctx = r.context();
            ScenarioShip ship = ctx.ship(name);
            BlockCell mount = bowBeam(hull[0]);
            WorldPoint muzzle = new ScenarioReadouts(ctx.systems()).world(ship, ship.local(mount))
                    .orElseThrow(() -> new ScenarioException(name + " has no readable frame"));
            // The drone's face is three blocks above its plate (EndeavourHull.targetDrone).
            plate[0] = new BlockCell((int) Math.floor(muzzle.x()), (int) Math.floor(muzzle.y()) - 3,
                    (int) Math.floor(muzzle.z()) + DRONE_RANGE + 4);
        }));
        steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "drone-pad", r -> BlockRegion.between(
                new BlockCell(plate[0].x() - 8, plate[0].y() - 1, plate[0].z() - 6),
                new BlockCell(plate[0].x() + 8, plate[0].y() - 1, plate[0].z() + 6))));
        steps.addAll(ScenarioBuild.ship(ScenarioLifecycle.SETUP, SandboxScenario.DRONE, r -> plate[0],
                (r, ship) -> ship.plateCentre(), (r, ship) -> EndeavourHull.targetDrone(),
                ScenarioBuild.fitted(List.of(StationRoles.TACTICAL), PowerTypes.GENERATOR, 2,
                        ShieldEmitterTypes.EMITTER, 1, WeaponTypes.BEAM_MOUNT, 1)));
        return steps;
    }

    /** Her foremost bow-facing beam mount, nearest her centreline. */
    static BlockCell bowBeam(CoscoHull hull) {
        return hull.systemBlocks(CoscoBlocks.Block.BEAM_MOUNT).stream()
                .filter(b -> b.facing().filter(f -> f == BlockFacing.SOUTH).isPresent())
                .map(CoscoHull.SystemBlock::cell)
                .max(Comparator.comparingInt(BlockCell::z).thenComparingInt(c -> -Math.abs(c.x())))
                .orElseThrow(() -> new ScenarioException("the " + hull.profile().shipKey() + " has no bow beam mount"));
    }

    /**
     * Where to stand to see her, as world positions a player's feet go to ({@code /tp} them), and the
     * main bridge's Tactical console with the place its operator stands: one line a person reads and a
     * tour harness parses.
     */
    static String tour(ScenarioReadouts read, ScenarioShip ship, CoscoLayout layout) {
        List<String> places = new ArrayList<>();
        room(read, ship, layout, CoscoRooms.Kind.BRIDGE, "bridge", places);
        CoscoLayout.Reservation tactical = layout.reservations(CoscoLayout.ReservationKind.CONSOLE).stream()
                .filter(r -> r.label().equals("TACTICAL")).max(Comparator.comparingInt(r -> r.cell().y()))
                .orElseThrow();
        BlockCell stand = tactical.access().orElse(tactical.cell().offset(0, 0, -1));
        read.world(ship, ship.local(tactical.cell())).ifPresent(console -> read.world(ship, ship.local(stand))
                .ifPresent(feet -> places.add(String.format(Locale.ROOT, "tactical console %.1f %.1f %.1f from %s",
                        console.x(), console.y(), console.z(), feet(feet)))));
        room(read, ship, layout, CoscoRooms.Kind.BATTLE_BRIDGE, "battle bridge", places);
        room(read, ship, layout, CoscoRooms.Kind.MAIN_ENGINEERING, "engineering", places);
        room(read, ship, layout, CoscoRooms.Kind.SHUTTLE_BAY, "shuttle bay", places);
        layout.airlocks().stream().filter(lock -> lock.name().startsWith("Starboard rim")).findFirst()
                .flatMap(lock -> read.world(ship, ship.local(lock.innerThreshold())))
                .ifPresent(p -> places.add("corridor at " + feet(p)));
        layout.liftBanks().stream().flatMap(bank -> bank.pads().stream())
                .max(Comparator.comparingInt(pad -> pad.cell().y()))
                .flatMap(pad -> read.world(ship, ship.local(pad.cell().offset(0, 1, 0))))
                .ifPresent(p -> places.add("turbolift at " + feet(p)));
        return "Tour: " + String.join("; ", places) + ".";
    }

    private static void room(ScenarioReadouts read, ScenarioShip ship, CoscoLayout layout, CoscoRooms.Kind kind,
            String name, List<String> into) {
        layout.rooms().stream().filter(room -> room.kind() == kind).findFirst()
                .flatMap(room -> read.world(ship, ship.local(room.anchor())))
                .ifPresent(p -> into.add(name + " at " + feet(p)));
    }

    /** A cell centre in the world, as the position a player's feet take in that cell. */
    private static String feet(WorldPoint centre) {
        return String.format(Locale.ROOT, "%.1f %.1f %.1f", centre.x(), centre.y() - 0.5, centre.z());
    }

    private static void briefing(ScenarioRun run, HullProfile profile, CoscoHull hull) {
        String name = profile.shipKey();
        ScenarioContext ctx = run.context();
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        ScenarioShip ship = ctx.ship(name);
        CoscoLayout layout = hull.layout();
        List<String> locks = new ArrayList<>();
        for (AirlockModule lock : layout.airlocks()) {
            read.world(ship, ship.local(lock.padStanding())).ifPresent(p -> locks.add(String.format(Locale.ROOT,
                    "%s %.0f %.0f %.0f", lock.name(), p.x(), p.y(), p.z())));
        }
        run.beat("The " + name + " is yours: " + hull.blockCount() + " blocks, " + layout.decks().size()
                + " decks, ship " + ship.key().value() + " to /voidcraftdev. Board through any of her "
                + layout.airlocks().size() + " airlocks - walk onto a boarding pad and that lock cycles you in: "
                + String.join("; ", locks) + ".");
        List<CoscoLayout.Reservation> consoles = layout.reservations(CoscoLayout.ReservationKind.CONSOLE);
        CoscoLayout.Reservation top = consoles.stream().max(Comparator.comparingInt(c -> c.cell().y())).orElseThrow();
        CoscoLayout.Reservation low = consoles.stream().min(Comparator.comparingInt(c -> c.cell().y())).orElseThrow();
        WorldPoint bridge = read.world(ship, ship.local(top.cell())).orElseThrow(
                () -> new ScenarioException(name + " has no readable frame"));
        WorldPoint battle = read.world(ship, ship.local(low.cell())).orElseThrow(
                () -> new ScenarioException(name + " has no readable frame"));
        run.beat(String.format(Locale.ROOT, "Main bridge: deck %d, atop her saucer (%.0f %.0f %.0f). Battle"
                        + " bridge: deck %d, in her secondary hull (%.0f %.0f %.0f). Each carries all eight consoles:"
                        + " Helm and Tactical facing the main viewscreen, Captain and the viewscreen console behind"
                        + " them, Science, Engineering, Damage Control and the Computer Station round the walls.",
                layout.deckNumber(top.cell().y() - 1), bridge.x(), bridge.y(), bridge.z(),
                layout.deckNumber(low.cell().y() - 1), battle.x(), battle.y(), battle.z()));
        run.beat("Turbolifts ride between her decks (" + layout.liftBanks().size() + " banks); stairwells join every"
                + " deck as well. Her interior blast doors stand open on their automatic policy: they shut"
                + " themselves on a pressure hazard. Her capital reactor cores run uncapped.");
        run.beat(tour(read, ship, layout));
        run.beat("Make the drone shoot back: /voidcraftdev fire " + ctx.ship(SandboxScenario.DRONE).key().value()
                + " " + read.components(ctx.ship(SandboxScenario.DRONE).key(), WeaponTypes.BEAM_MOUNT).get(0).key()
                        .value() + "   The drone stands " + DRONE_RANGE + " m off her bow, level with her bow beams.");
    }
}
