package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.tractor.TractorBehaviour;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.helm.FlightEnvironment;
import dev.voidcraft.model.space.DimensionKey;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * {@code /voidcraftdev scenario tow}: a tug's tractor beams, end to end on production systems
 * (ADR-0072, issue #278).
 *
 * <p>The <i>Tug</i> carries three placed tractor emitters — astern, ahead and to port — two reactor
 * cores, two main engines and maneuvering thrusters astern and a pair at the bow, and Helm, Tactical
 * and Engineering consoles. Around it
 * stand the three things a beam meets:
 *
 * <ol>
 *   <li>the <i>Bastion</i> (the shield-stress target) off her port side, shields up: the port beam is
 *       refused {@code TARGET_SHIELDED}, because a beam does not reach through a holding face;
 *   <li>the <i>Corvette</i> ahead, crewed at its Helm: the gunner eases the forward beam to a light hold
 *       ({@link #LIGHT_HOLD_PERMILLE}), it latches, the corvette runs on its main engine, and the beam is
 *       torn off {@code OVERSTRAINED} — the engine out-pulls the emitter — and the Tug's crew is told
 *       {@code TRACTOR BEAM LOST};
 *   <li>the <i>Drone</i> astern, dead: the stern beam latches it on HOLD, reels it in on PULL to the
 *       standoff, holds it while the Tug's pilot flies a Helm burn with it in tow, and pushes it clear on
 *       PUSH until the beam lets go {@code PUSHED_CLEAR}.
 * </ol>
 *
 * <p>Every one of those outcomes is the tractor system's: the scenario presses Tactical's tractor keys
 * through {@link ScriptedCrew#tractor} and the Helm's through {@link ScriptedCrew#helm}, exactly as a
 * crew would, and waits on the committed links, faults and frames. It decides nothing.
 */
public final class TowScenario implements ScenarioDefinition {

    static final String TUG = "Tug";
    static final String DRONE = "Drone";
    static final String CORVETTE = "Corvette";
    static final String BASTION = "Bastion";

    /** The target the Tug's warp cores are capped at, below what one can shed (#241). */
    static final int CORE_CAP_WATTS = 450;

    /** Where each ship's plate stands, from the arena origin (the Tug's plate). */
    static final int DRONE_DZ = -30;
    static final int CORVETTE_DZ = 32;
    static final int BASTION_DX = 34;

    /** The Tug's three emitters, plate-relative: astern (north), ahead (south) and to port (east). */
    public static final BlockCell TUG_STERN_EMITTER = new BlockCell(0, 1, -7);
    public static final BlockCell TUG_BOW_EMITTER = new BlockCell(0, 1, 7);
    public static final BlockCell TUG_PORT_EMITTER = new BlockCell(5, 1, 0);

    /**
     * The Endeavour's tow refit (ADR-0138), plate-relative, each emitter at deck level ({@code y = 1}) beside the
     * trunk: astern against the aft wall's conduit course, between her main engines; ahead under the nose, fed by a
     * conduit run out from the trunk's last cell; and to port beside a cross branch amidships.
     */
    public static final BlockCell ENDEAVOUR_STERN_EMITTER = new BlockCell(0, 1, EndeavourHull.STERN - 1);
    public static final BlockCell ENDEAVOUR_BOW_EMITTER = new BlockCell(0, 1, 23);
    public static final BlockCell ENDEAVOUR_PORT_EMITTER = new BlockCell(8, 1, 2);

    /**
     * The strength the forward beam holds the Corvette at: a light hold, one tenth of the emitter's
     * 1.5 MN. At full strength a standard beam holds anything a Helm stick can accelerate — its cap is
     * the lighter hull's mass at the stick's own 20 m/s² — and a runner leaves by range
     * ({@code OUT_OF_RANGE}) before the soft spring asks for more than that; at a tenth the corvette's
     * engine out-pulls it within a few seconds, which is the overstrain the script shows.
     */
    static final int LIGHT_HOLD_PERMILLE = 100;

    /**
     * The throttle the Corvette's pilot first runs at, which the light hold holds: she strains against the beam
     * for {@link #STRAINING_TICKS} before the pilot opens it and she tears free, so the hold lasts long enough to
     * watch (the owner: about six seconds; at full thrust from the start a beam in space gave in two ticks).
     */
    static final int STRAINING_THROTTLE_PERCENT = 5;

    /** How long the Corvette strains at {@link #STRAINING_THROTTLE_PERCENT} before her pilot opens the throttle. */
    static final long STRAINING_TICKS = 100;

    /** How far the Helm burn carries the Tug with the Drone in tow before All Stop. */
    static final double TOW_BURN_METRES = 8.0;

    /** How far the Drone must have moved with the Tug for the tow to count. */
    static final double TOWED_METRES = 5.0;

    private static final BlockTypeId STONE = ScenarioHulls.STONE;
    private static final TractorBehaviour BEHAVIOUR = TractorBehaviour.DEFAULT;

    @Override
    public String id() {
        return "tow";
    }

    @Override
    public String title() {
        return "TOW";
    }

    @Override
    public String summary() {
        return "a tug's tractor beams: refused by a raised shield, torn off by a fleeing corvette, then a dead"
                + " drone held, reeled in, towed under Helm and pushed clear";
    }

    @Override
    public ArenaPlan arena() {
        return new ArenaPlan(-14, 46, -112, 120, 24);
    }

    @Override
    public ArenaPlan arena(ScenarioRun run) {
        return Layout.of(Cast.of(run), run.context().dimension()).arena();
    }

    /** The tower: the ship whose three beams act on the others. */
    static final String TOWER_ROLE = "tower";
    /** The dead hull the stern beam holds, reels in, tows and pushes clear. */
    static final String TOWED_ROLE = "towed";
    /** The crewed hull ahead that runs and tears the forward beam off. */
    static final String RUNNER_ROLE = "runner";
    /** The shielded hull to port whose face refuses the port beam. */
    static final String SHIELDED_ROLE = "shielded";

    @Override
    public List<ScenarioRole> roles() {
        return List.of(
                new ScenarioRole(TOWER_ROLE, "Tower", CastHull.options(CastHull.TUG, CastHull.ENDEAVOUR)),
                new ScenarioRole(TOWED_ROLE, "Towed (dead)", CastHull.options(CastHull.DRONE)),
                new ScenarioRole(RUNNER_ROLE, "Runner", CastHull.options(CastHull.CORVETTE, CastHull.ENDEAVOUR)),
                new ScenarioRole(SHIELDED_ROLE, "Shielded target", CastHull.options(CastHull.BASTION,
                        CastHull.HALCYON, CastHull.ENDEAVOUR, CastHull.STRAKE)));
    }

    @Override
    public List<ScenarioStep> script(ScenarioRun run) {
        Cast cast = Cast.of(run);
        TowerFit fit = TowerFit.of(cast.tower(), run.context().dimension());
        Layout layout = Layout.of(cast, run.context().dimension());
        boolean inSpace = FlightEnvironment.of(run.context().dimension()) == FlightEnvironment.SPACE;
        List<String> names = cast.names();
        String towerName = names.get(0);
        String towedName = names.get(1);
        String runnerName = names.get(2);
        String shieldedName = names.get(3);
        CrewedShip tug = new CrewedShip(towerName);
        CrewedShip drone = new CrewedShip(towedName);
        CrewedShip corvette = new CrewedShip(runnerName);
        CrewedShip bastion = new CrewedShip(shieldedName);
        Tally tally = new Tally();
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.survey());

        // Pads: one long lane for the Tug and the Drone it pushes astern, one for the Corvette's run
        // ahead, and the Bastion's own to port.
        steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "tug-pad", r -> region(r, layout.towerPad())));
        steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "corvette-pad", r -> region(r, layout.runnerPad())));
        steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "bastion-pad", r -> region(r, layout.shieldedPad())));

        steps.addAll(cast.tower().build(tug, TOWER_ROLE, 0, 0, fit.blueprint(), fit.fitted(), false));
        steps.addAll(cast.towed().build(drone, TOWED_ROLE, 0, layout.towedDz(),
                CastHull.unshielded(cast.towed().blueprint()), CastHull.withoutShields(cast.towed().fitted()), false));
        steps.addAll(cast.runner().build(corvette, RUNNER_ROLE, 0, layout.runnerDz(),
                CastHull.unshielded(cast.runner().blueprint()), CastHull.withoutShields(cast.runner().fitted()),
                false));
        steps.addAll(cast.shielded().build(bastion, SHIELDED_ROLE, layout.shieldedDx(), layout.shieldedDz(),
                cast.shielded().blueprint(), cast.shielded().fitted(), false));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "built", "announce the ships", r -> r.beat(
                towerName + " built with three tractor emitters (astern, ahead, to port); " + towedName
                        + " dead astern, " + runnerName + " ahead, " + shieldedName + " to port")));

        steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, "tug-board", tug,
                EnumSet.of(CombatSteps.Station.HELM, CombatSteps.Station.TACTICAL, CombatSteps.Station.ENGINEERING)));
        cast.tower().capWatts().ifPresent(watts ->
                steps.add(CombatSteps.capReactors(ScenarioLifecycle.SETUP, "tug-cores", tug, watts)));
        steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, "corvette-board", corvette,
                EnumSet.of(CombatSteps.Station.HELM)));
        // Who may put a beam on whom is the damage policy's question (ADR-0072 D9): the Tug's gunner owns
        // the three targets for this run.
        steps.add(CombatSteps.claims(ScenarioLifecycle.SETUP, "claims", List.of(drone, corvette, bastion),
                List.of(tug)));
        steps.add(ScenarioStep.await(ScenarioLifecycle.SETUP, "bastion-shields",
                "the " + shieldedName + "'s starboard face, which looks at the " + towerName + ", to charge", 1_200,
                r -> starboardUp(r.context(), bastion),
                r -> new ScenarioReadouts(r.context().systems()).shieldSummary(bastion.ship(r.context()).key())));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "where", "say where to watch from", r -> {
            WorldPoint at = towerAt(r, tug);
            WorldPoint eye = watchFrom(at);
            r.beat(String.format(Locale.ROOT, "%s is at %.0f %.0f %.0f. Watch from about %.0f %.0f %.0f, above"
                    + " her port quarter.", towerName, at.x(), at.y(), at.z(), eye.x(), eye.y(), eye.z()));
        }));
        // Tractor v2: whoever started it is put there, with all three emitters still cold, to see them wake.
        steps.add(ScenarioBuild.watch("watch", r -> watchFrom(towerAt(r, tug)), r -> towerAt(r, tug)));

        // 1. A beam does not reach through a holding face.
        steps.add(engage("shield-refused", tug, fit.port(), "port", TractorMode.HOLD, bastion,
                Expect.refused(TractorFaultCode.TARGET_SHIELDED), tally));

        // 2. A corvette that runs harder than the beam holds tears it off.
        steps.add(strength("corvette-light", tug, fit.bow(), "forward", LIGHT_HOLD_PERMILLE));
        steps.add(engage("corvette-hold", tug, fit.bow(), "forward", TractorMode.HOLD, corvette,
                Expect.latched(), tally));
        steps.add(flee("corvette-runs", tug, fit.bow(), corvette, tally));
        steps.add(ScenarioStep.await(ScenarioLifecycle.RUNNING, "beam-lost-alert",
                "the " + towerName + "'s crew to be told the beam was lost", 40,
                r -> (tally.lostTold || new ScenarioReadouts(r.context().systems()).alerts(tug.ship(r.context()).key())
                        .contains(ShipAlertKind.TRACTOR_LOST))
                        && beat(r, towerName + ": TRACTOR BEAM LOST on the bridge board"),
                r -> "alerts " + new ScenarioReadouts(r.context().systems()).alerts(tug.ship(r.context()).key())));
        steps.add(settle("corvette-stops", corvette));
        // In space nothing but her own thrusters stops the turn the Corvette's yank left her with; on the ground her
        // weight on the pad does, and the ground run is the one the films were measured on.
        steps.add(inSpace ? steady("tug-steadies", tug) : settle("tug-steadies", tug));

        // 3. The tow.
        steps.add(engage("tow-hold", tug, fit.stern(), "stern", TractorMode.HOLD, drone, Expect.latched(),
                tally));
        steps.add(engage("tow-pull", tug, fit.stern(), "stern", TractorMode.PULL, drone,
                Expect.link(link -> link.beamLength() <= BEHAVIOUR.minStandoffMetres() + 1.0,
                        "reeled in to the standoff"), tally));
        Mark mark = new Mark();
        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "tow-mark", "note where the " + towedName + " is", r ->
                mark.at = anchor(r, drone)));
        steps.add(CombatSteps.helmBurn("tow-burn", tug, TOW_BURN_METRES, 100));
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "tow-follows",
                "the " + towedName + " to follow the " + towerName + " under tow", 600, r -> { },
                r -> {
                    Optional<TractorViews.Link> link = link(r.context(), tug, fit.stern());
                    if (link.isEmpty()) {
                        return StepOutcome.fail(towedName + " was lost during the tow: "
                                + emitter(r.context(), tug, fit.stern()).flatMap(TractorViews.Emitter::lastFault)
                                        .map(Enum::name).orElse("no fault recorded"));
                    }
                    double moved = CombatSteps.distance(anchor(r, drone), mark.at);
                    if (moved < TOWED_METRES) {
                        return StepOutcome.CONTINUE;
                    }
                    tally.towedMetres = moved;
                    r.beat(String.format(Locale.ROOT, "%s: %s followed under tow, %.1f m, beam %.1f m, strain %.0f%%",
                            towerName, towedName, moved, link.get().beamLength(),
                            100.0 * link.get().strain() / link.get().strainLimit()));
                    return StepOutcome.DONE;
                },
                r -> String.format(Locale.ROOT, "%s has moved %.1f m; %s", towedName,
                        CombatSteps.distance(anchor(r, drone), mark.at),
                        describe(r.context(), tug, fit.stern()))));
        steps.add(engage("tow-push", tug, fit.stern(), "stern", TractorMode.PUSH, drone,
                Expect.ended(TractorFaultCode.PUSHED_CLEAR), tally));
        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "outcome", "tally the tow", r -> r.outcome(
                String.format(Locale.ROOT, "TOW COMPLETE: %s refused TARGET_SHIELDED; %s broke free OVERSTRAINED at"
                        + " %.0f m; %s held, reeled in to %.1f m, towed %.1f m and pushed clear at %.0f m",
                        shieldedName, runnerName, tally.brokeAtMetres, towedName, tally.reeledToMetres,
                        tally.towedMetres, tally.clearedAtMetres))));
        return steps;
    }

    private static WorldPoint towerAt(ScenarioRun run, CrewedShip tower) {
        return new ScenarioReadouts(run.context().systems()).frame(tower.ship(run.context()))
                .map(frame -> frame.worldAnchor()).orElse(WorldPoint.ORIGIN);
    }

    /** Above the tower's port quarter, where all three of her beams and the hulls they meet are in sight. */
    static WorldPoint watchFrom(WorldPoint tower) {
        return new WorldPoint(tower.x() + 30, tower.y() + 25, tower.z() - 20);
    }

    // ------------------------------------------------------------------ the cast (ADR-0138)

    /**
     * The hull in each of the tow's roles.
     *
     * @param tower the hull whose three beams act on the others
     * @param towed the dead hull astern
     * @param runner the crewed hull ahead
     * @param shielded the shielded hull to port
     */
    record Cast(CastHull tower, CastHull towed, CastHull runner, CastHull shielded) {

        /** The tow as it was written: the Tug, the Drone, the Corvette and the Bastion. */
        static final Cast DEFAULT = new Cast(CastHull.TUG, CastHull.DRONE, CastHull.CORVETTE, CastHull.BASTION);

        static Cast of(ScenarioRun run) {
            return new Cast(CastHull.cast(run, TOWER_ROLE, DEFAULT.tower()),
                    CastHull.cast(run, TOWED_ROLE, DEFAULT.towed()),
                    CastHull.cast(run, RUNNER_ROLE, DEFAULT.runner()),
                    CastHull.cast(run, SHIELDED_ROLE, DEFAULT.shielded()));
        }

        /** @return each hull's name in the run, in role order */
        List<String> names() {
            return CastHull.names(List.of(tower, towed, runner, shielded));
        }
    }

    /**
     * The tower as the tow builds it: where its three emitters are, plate-relative, and its blocks and fitting.
     *
     * @param stern the emitter looking astern ({@code -Z}), at the towed hull
     * @param bow the emitter looking ahead ({@code +Z}), at the runner
     * @param port the emitter looking to port ({@code +X}), at the shielded hull
     * @param blueprint the tower's blocks, with its emitters
     * @param fitted what discovery must author on it
     */
    record TowerFit(BlockCell stern, BlockCell bow, BlockCell port, Blueprint blueprint,
            ScenarioBuild.Fitted fitted) {

        static TowerFit of(CastHull tower, DimensionKey dimension) {
            boolean space = FlightEnvironment.of(dimension) == FlightEnvironment.SPACE;
            return switch (tower) {
                case TUG -> space
                        ? new TowerFit(TUG_STERN_EMITTER, TUG_BOW_EMITTER, TUG_PORT_EMITTER, spaceTug(),
                                CastHull.plus(CastHull.TUG.fitted(), ThrusterTypes.MANEUVERING_THRUSTER,
                                        SPACE_TUG_EXTRA_THRUSTERS))
                        : new TowerFit(TUG_STERN_EMITTER, TUG_BOW_EMITTER, TUG_PORT_EMITTER, tug(),
                                CastHull.TUG.fitted());
                case ENDEAVOUR -> new TowerFit(ENDEAVOUR_STERN_EMITTER, ENDEAVOUR_BOW_EMITTER,
                        ENDEAVOUR_PORT_EMITTER, towEndeavour(), refitted(CastHull.ENDEAVOUR));
                default -> throw new ScenarioException(tower.shipName() + " cannot tow: it has no emitter refit");
            };
        }

        private static ScenarioBuild.Fitted refitted(CastHull tower) {
            return CastHull.plus(CastHull.plus(tower.fitted(), TractorTypes.EMITTER, 3), PowerTypes.GENERATOR, 1);
        }
    }

    /**
     * Where each ship and pad stands, from the arena origin (the tower's plate). Every gap is the one the tow was
     * written with, measured from the tower's emitter to the near face of the hull it looks at, so the default cast
     * lays out exactly as before: the Drone's plate {@value #DRONE_DZ}, the Corvette's {@value #CORVETTE_DZ} and the
     * Bastion's {@value #BASTION_DX} east.
     *
     * @param towedDz the towed hull's plate, south of the origin
     * @param runnerDz the runner's plate, south of the origin
     * @param shieldedDx the shielded hull's plate, east of the origin
     * @param shieldedDz the shielded hull's plate, south of the origin: level with the port emitter
     * @param towerPad the lane the tower stands on and the towed hull is pushed down: min x, min z, max x, max z
     * @param runnerPad the runner's lane
     * @param shieldedPad the shielded hull's pad
     * @param height the arena's height
     */
    record Layout(int towedDz, int runnerDz, int shieldedDx, int shieldedDz, int[] towerPad, int[] runnerPad,
            int[] shieldedPad, int height) {

        /** Blocks of air between the stern emitter and the towed hull's near face, as the Tug and Drone stand. */
        static final int TOWED_GAP = 22;
        /** Blocks between the bow emitter and the runner's near face. */
        static final int RUNNER_GAP = 20;
        /** Blocks between the port emitter and the shielded hull's near face. */
        static final int SHIELDED_GAP = 22;
        /** How far down the lane the towed hull may be pushed clear. */
        static final int PUSH_ROOM = 79;
        /** How far the runner's lane reaches beyond its plate. */
        static final int RUN_ROOM = 86;

        /** The layout on the ground, where the tower is fitted as {@link #tug()} and the others are. */
        static Layout of(Cast cast) {
            return of(cast, new DimensionKey("minecraft", "overworld"));
        }

        static Layout of(Cast cast, DimensionKey dimension) {
            TowerFit fit = TowerFit.of(cast.tower(), dimension);
            BlockRegion tower = CastHull.boundsOf(fit.blueprint());
            BlockRegion towed = cast.towed().bounds();
            BlockRegion runner = cast.runner().bounds();
            BlockRegion shielded = cast.shielded().bounds();
            int towedDz = fit.stern().z() - TOWED_GAP - towed.max().z();
            int runnerDz = fit.bow().z() + RUNNER_GAP - runner.min().z();
            int shieldedDx = fit.port().x() + SHIELDED_GAP - shielded.min().x();
            int shieldedDz = fit.port().z();
            int[] runnerPad = {Math.min(-8, runner.min().x() - 6), runnerDz + runner.min().z() - 1,
                Math.max(8, runner.max().x() + 6), runnerDz + RUN_ROOM};
            int[] towerPad = {Math.min(-12, tower.min().x() - 4), towedDz + towed.min().z() - PUSH_ROOM,
                Math.max(12, tower.max().x() + 4), runnerPad[1] - 2};
            int[] shieldedPad = {shieldedDx + Math.min(-10, shielded.min().x() - 3),
                shieldedDz + Math.min(-11, shielded.min().z() - 3), shieldedDx + Math.max(10, shielded.max().x() + 3),
                shieldedDz + Math.max(11, shielded.max().z() + 3)};
            int top = Math.max(tower.max().y(), Math.max(towed.max().y(), Math.max(runner.max().y(),
                    shielded.max().y())));
            return new Layout(towedDz, runnerDz, shieldedDx, shieldedDz, towerPad, runnerPad, shieldedPad,
                    Math.max(24, top + 9));
        }

        /** @return the room every pad needs, and two blocks round them */
        ArenaPlan arena() {
            int[][] pads = {towerPad, runnerPad, shieldedPad};
            int minX = Integer.MAX_VALUE;
            int minZ = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE;
            int maxZ = Integer.MIN_VALUE;
            for (int[] pad : pads) {
                minX = Math.min(minX, pad[0]);
                minZ = Math.min(minZ, pad[1]);
                maxX = Math.max(maxX, pad[2]);
                maxZ = Math.max(maxZ, pad[3]);
            }
            return new ArenaPlan(minX - 2, maxX + 2, minZ - 2, maxZ + 2, height);
        }
    }

    // ------------------------------------------------------------------ steps

    /** What a tractor key press must come to. */
    record Expect(String words, Predicate<TractorViews.Link> held, Optional<TractorFaultCode> fault, boolean ends) {

        static Expect latched() {
            return new Expect("latched", link -> true, Optional.empty(), false);
        }

        static Expect link(Predicate<TractorViews.Link> condition, String words) {
            return new Expect(words, condition, Optional.empty(), false);
        }

        static Expect refused(TractorFaultCode code) {
            return new Expect("refused " + code, link -> false, Optional.of(code), false);
        }

        static Expect ended(TractorFaultCode code) {
            return new Expect("let go " + code, link -> false, Optional.of(code), true);
        }
    }

    /**
     * The Tug's gunner presses one tractor key for one emitter, and the step waits for the tractor
     * system's answer: a latch on the right hull, a condition on the held link, a refusal or an end by
     * name. Anything else it answers fails the run with that answer.
     */
    static ScenarioStep engage(String label, CrewedShip side, BlockCell emitterCell, String which, TractorMode mode,
            CrewedShip target, Expect expect, Tally tally) {
        ScenarioBuild.Holder<CrewAction> press = new ScenarioBuild.Holder<>();
        ScenarioBuild.Holder<Long> pressedAt = new ScenarioBuild.Holder<>();
        // A reel moves the commanded length at 2 m/s; the hull follows on a soft spring, so a pull or a
        // push takes as long as the hull takes to arrive, not as long as the reel.
        int timeout = mode == TractorMode.PUSH ? 5_000 : mode == TractorMode.PULL ? 2_400 : 200;
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label,
                side + "'s gunner to press " + mode + " on the " + which + " beam and it to be " + expect.words(),
                timeout,
                r -> {
                    ScenarioContext ctx = r.context();
                    int slot = slotOf(ctx, side, emitterCell);
                    pressedAt.value = ctx.systems().now().tick();
                    press.value = ctx.crew().tractor(side.gunner(), slot, mode);
                    if (press.value.refusedLocally().isPresent()) {
                        throw new ScenarioException(press.value.describe());
                    }
                    r.beat(side + ": gunner presses " + mode + " on T" + slot + " (" + which + ") at " + target);
                },
                r -> {
                    ScenarioContext ctx = r.context();
                    Optional<CommandAcknowledgement> drained = ctx.crew().drainOf(press.value);
                    if (drained.isEmpty()) {
                        return StepOutcome.CONTINUE;
                    }
                    if (drained.orElseThrow().status() != CommandStatus.APPLIED) {
                        return StepOutcome.fail(press.value.describe() + " -> " + drained.orElseThrow().status()
                                + drained.orElseThrow().reason().map(code -> " " + code).orElse(""));
                    }
                    TractorViews.Emitter emitter = emitter(ctx, side, emitterCell).orElse(null);
                    if (emitter == null) {
                        return StepOutcome.fail(side + "'s " + which + " emitter is gone");
                    }
                    Optional<TractorFaultCode> fresh = emitter.lastFault()
                            .filter(code -> emitter.lastFaultTick() >= pressedAt.value);
                    Optional<TractorViews.Link> link = emitter.link();
                    if (expect.fault().isPresent()) {
                        if (fresh.equals(expect.fault()) && link.isEmpty()) {
                            recordEnd(r, side, target, which, expect, tally);
                            return StepOutcome.DONE;
                        }
                    } else if (link.isPresent()) {
                        if (!link.get().target().equals(target.ship(ctx).key())) {
                            return StepOutcome.fail(side + "'s " + which + " beam latched the wrong hull: "
                                    + link.get().target());
                        }
                        if (expect.held().test(link.get())) {
                            if (mode == TractorMode.PULL) {
                                tally.reeledToMetres = link.get().beamLength();
                            }
                            r.beat(String.format(Locale.ROOT, "%s: %s beam %s %s - %s, beam %.1f m", side, which,
                                    mode == TractorMode.HOLD ? "LATCHED" : link.get().mode().name(), target,
                                    expect.words(), link.get().beamLength()));
                            return StepOutcome.DONE;
                        }
                        return StepOutcome.CONTINUE;
                    }
                    if (fresh.isPresent() && !fresh.equals(expect.fault())) {
                        return StepOutcome.fail(side + "'s " + which + " beam answered " + fresh.orElseThrow()
                                + " where it should have " + expect.words());
                    }
                    return StepOutcome.CONTINUE;
                },
                r -> describe(r.context(), side, emitterCell) + "; " + r.context().crew().drainReport(press.value));
    }

    private static void recordEnd(ScenarioRun r, CrewedShip side, CrewedShip target, String which, Expect expect,
            Tally tally) {
        if (expect.ends()) {
            tally.clearedAtMetres = distance(r, side, target);
        }
        r.beat(String.format(Locale.ROOT, "%s: %s beam %s %s (%.0f m)", side, which,
                expect.ends() ? "LET GO" : "REFUSED", expect.fault().orElseThrow(), distance(r, side, target)));
    }

    /** The Tug's gunner sets one emitter's strength and the step waits for the emitter to carry it. */
    static ScenarioStep strength(String label, CrewedShip side, BlockCell emitterCell, String which, int permille) {
        ScenarioBuild.Holder<CrewAction> press = new ScenarioBuild.Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label,
                side + "'s gunner to set the " + which + " beam to " + permille / 10 + " % strength", 200,
                r -> {
                    ScenarioContext ctx = r.context();
                    int slot = slotOf(ctx, side, emitterCell);
                    press.value = ctx.crew().tractorStrength(side.gunner(), slot, permille);
                    if (press.value.refusedLocally().isPresent()) {
                        throw new ScenarioException(press.value.describe());
                    }
                },
                r -> {
                    ScenarioContext ctx = r.context();
                    Optional<CommandAcknowledgement> drained = ctx.crew().drainOf(press.value);
                    if (drained.isEmpty()) {
                        return StepOutcome.CONTINUE;
                    }
                    if (drained.orElseThrow().status() != CommandStatus.APPLIED) {
                        return StepOutcome.fail(press.value.describe() + " -> " + drained.orElseThrow().status()
                                + drained.orElseThrow().reason().map(code -> " " + code).orElse(""));
                    }
                    if (emitter(ctx, side, emitterCell).map(TractorViews.Emitter::strengthPermille)
                            .filter(value -> value == permille).isEmpty()) {
                        return StepOutcome.CONTINUE;
                    }
                    r.beat(side + ": gunner sets the " + which + " beam to " + permille / 10 + " % strength");
                    return StepOutcome.DONE;
                },
                r -> describe(r.context(), side, emitterCell) + "; " + r.context().crew().drainReport(press.value));
    }

    /**
     * The Corvette's pilot runs at full thrust while the forward beam holds it, until the beam is torn
     * off, and then brakes.
     */
    static ScenarioStep flee(String label, CrewedShip tug, BlockCell bowEmitter, CrewedShip corvette, Tally tally) {
        ScenarioBuild.Holder<CrewAction> forward = new ScenarioBuild.Holder<>();
        ScenarioBuild.Holder<Long> pressedAt = new ScenarioBuild.Holder<>();
        ScenarioBuild.Holder<Long> appliedAt = new ScenarioBuild.Holder<>();
        ScenarioBuild.Holder<Boolean> opened = new ScenarioBuild.Holder<>();
        ScenarioBuild.Holder<Boolean> torn = new ScenarioBuild.Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label,
                corvette + "'s pilot to run against the beam, then at full thrust until the " + tug
                        + "'s beam gives her up", 1_200,
                r -> {
                    ScenarioContext ctx = r.context();
                    pressedAt.value = ctx.systems().now().tick();
                    opened.value = false;
                    torn.value = false;
                    ctx.crew().throttle(corvette.pilot(), STRAINING_THROTTLE_PERCENT);
                    forward.value = ctx.crew().helm(corvette.pilot(), HelmManeuvers.FORWARD);
                    if (forward.value.refusedLocally().isPresent()) {
                        throw new ScenarioException(forward.value.describe());
                    }
                    r.beat(corvette + ": pilot presses FORWARD at " + STRAINING_THROTTLE_PERCENT
                            + " % throttle and strains against the beam");
                },
                r -> {
                    ScenarioContext ctx = r.context();
                    Optional<CommandAcknowledgement> drained = ctx.crew().drainOf(forward.value);
                    if (drained.isEmpty()) {
                        return StepOutcome.CONTINUE;
                    }
                    if (drained.orElseThrow().status() != CommandStatus.APPLIED) {
                        return StepOutcome.fail(forward.value.describe() + " -> " + drained.orElseThrow().status());
                    }
                    if (appliedAt.value == null) {
                        appliedAt.value = ctx.systems().now().tick();
                    }
                    TractorViews.Emitter emitter = emitter(ctx, tug, bowEmitter).orElse(null);
                    if (emitter == null) {
                        return StepOutcome.fail(tug + "'s forward emitter is gone");
                    }
                    if (torn.value && new ScenarioReadouts(ctx.systems()).alerts(tug.ship(ctx).key())
                            .contains(ShipAlertKind.TRACTOR_LOST)) {
                        tally.lostTold = true;
                    }
                    if (emitter.link().isPresent()) {
                        if (torn.value) {
                            // The warm beam took her again by itself; she runs on until it gives her up.
                            return StepOutcome.CONTINUE;
                        }
                        if (!opened.value && ctx.systems().now().tick() - appliedAt.value >= STRAINING_TICKS) {
                            opened.value = true;
                            ctx.crew().throttle(corvette.pilot(), 100);
                            r.beat(corvette + ": pilot opens the throttle and runs");
                        }
                        return StepOutcome.CONTINUE;
                    }
                    Optional<TractorFaultCode> code = emitter.lastFault()
                            .filter(fault -> emitter.lastFaultTick() >= pressedAt.value);
                    if (code.isEmpty()) {
                        return StepOutcome.CONTINUE;
                    }
                    if (!torn.value) {
                        if (code.orElseThrow() != TractorFaultCode.OVERSTRAINED) {
                            return StepOutcome.fail(tug + "'s forward beam ended " + code.orElseThrow()
                                    + " where the running corvette should have overstrained it");
                        }
                        torn.value = true;
                        // The Tug's pilot stops her the moment the yank ends: in space nothing else would, and she
                        // would drift on at the speed the Corvette dragged her to.
                        ctx.crew().helm(tug.pilot(), HelmManeuvers.ALL_STOP);
                        tally.brokeAtMetres = distance(r, tug, corvette);
                        r.beat(String.format(Locale.ROOT, "%s: forward beam BROKE OVERSTRAINED - %s tore free at"
                                + " %.0f m and runs on", tug, corvette, tally.brokeAtMetres));
                    }
                    // The Corvette runs on while the warm beam may still take her again: it gives her up when she
                    // strains it off a second time ("can't hold her") or when it closes with her out of its reach.
                    boolean givenUp = code.orElseThrow() == TractorFaultCode.CANT_HOLD
                            || emitter.phase() != TractorEmitterPhase.WARM
                                    && emitter.phase() != TractorEmitterPhase.LATCHING;
                    if (!givenUp) {
                        return StepOutcome.CONTINUE;
                    }
                    ctx.crew().helm(corvette.pilot(), HelmManeuvers.ALL_STOP);
                    r.beat(String.format(Locale.ROOT, "%s: the forward beam gave her up (%s); her pilot presses ALL"
                            + " STOP", corvette, code.orElseThrow()));
                    return StepOutcome.DONE;
                },
                r -> describe(r.context(), tug, bowEmitter) + "; "
                        + r.context().crew().drainReport(forward.value));
    }

    /**
     * The ship's pilot presses All Stop and the step waits for the hull to come to rest, or, where nothing aboard
     * her can brake the drift she is left with (the Corvette has one main engine astern, and in
     * {@code voidcraft:space} nothing else slows her), to stop slowing: then a beat says she drifts on.
     */
    static ScenarioStep settle(String label, CrewedShip side) {
        ScenarioBuild.Holder<CrewAction> stop = new ScenarioBuild.Holder<>();
        Settling settling = new Settling();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label, side + " to come to rest", 1_200,
                r -> stop.value = r.context().crew().helm(side.pilot(), HelmManeuvers.ALL_STOP),
                r -> {
                    double speed = new ScenarioReadouts(r.context().systems()).speed(side.ship(r.context()));
                    boolean stopped = r.context().crew().drainOf(stop.value)
                            .filter(ack -> ack.status() == CommandStatus.APPLIED).isPresent();
                    if (!settling.done(speed, r.context().now().tick(), stopped)) {
                        return StepOutcome.CONTINUE;
                    }
                    if (settling.coasting()) {
                        r.beat(String.format(Locale.ROOT, "%s drifts on at %.2f m/s: nothing aboard her brakes it",
                                side, settling.speed()));
                    }
                    return StepOutcome.DONE;
                },
                r -> String.format(Locale.ROOT, "%s is still moving at %.2f m/s; %s", side,
                        new ScenarioReadouts(r.context().systems()).speed(side.ship(r.context())),
                        r.context().crew().drainReport(stop.value)));
    }

    /**
     * {@link #settle}, and then until she is level and no longer turning: her stern beam looks along her deck, so a
     * Tug left pitched by the Corvette's yank points it over or under the Drone ({@code NO_HULL_ON_LINE}, the
     * windowless run in {@code voidcraft:space} of 31 December). A hull that cannot level herself times out here,
     * by name, instead of at the latch.
     */
    static ScenarioStep steady(String label, CrewedShip side) {
        ScenarioBuild.Holder<CrewAction> stop = new ScenarioBuild.Holder<>();
        Settling settling = new Settling();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label, side + " to come to rest, level and still", 1_200,
                r -> stop.value = r.context().crew().helm(side.pilot(), HelmManeuvers.ALL_STOP),
                r -> {
                    ScenarioReadouts read = new ScenarioReadouts(r.context().systems());
                    ScenarioShip ship = side.ship(r.context());
                    boolean stopped = r.context().crew().drainOf(stop.value)
                            .filter(ack -> ack.status() == CommandStatus.APPLIED).isPresent();
                    if (!settling.done(read.speed(ship), r.context().now().tick(), stopped)) {
                        return StepOutcome.CONTINUE;
                    }
                    boolean still = read.restReading(ship).map(reading -> reading.spin() < STEADY_SPIN).orElse(false);
                    boolean level = read.restPose(ship).map(RestPose::isLevel).orElse(false);
                    if (!still || !level) {
                        return StepOutcome.CONTINUE;
                    }
                    if (settling.coasting()) {
                        r.beat(String.format(Locale.ROOT, "%s drifts on at %.2f m/s: nothing aboard her brakes it",
                                side, settling.speed()));
                    }
                    return StepOutcome.DONE;
                },
                r -> {
                    ScenarioReadouts read = new ScenarioReadouts(r.context().systems());
                    ScenarioShip ship = side.ship(r.context());
                    return String.format(Locale.ROOT, "%s is at %.2f m/s, turning at %.4f rad/s, %s; %s", side,
                            read.speed(ship), read.restReading(ship).map(RestWatch.Reading::spin).orElse(Double.NaN),
                            read.restPose(ship).map(RestPose::toString).orElse("pose unreadable"),
                            r.context().crew().drainReport(stop.value));
                });
    }

    /** How slowly a hull must turn, rad/s, for {@link #steady} to call her still: a degree in about six seconds. */
    static final double STEADY_SPIN = 0.003;

    /**
     * When a hull let go has done all she can to stop: under {@link #REST} m/s, or no slower, by more than
     * {@link #COAST_SLOWING} m/s, than {@link #COAST_TICKS} ticks before. Under {@link #COAST_LIMIT} m/s that is
     * enough; faster, only once her All Stop has been applied, so a hull still running is never taken for one
     * coasting, while a Corvette torn free in space drifts on at whatever speed she had. A hull still braking
     * slows by more than that; one coasting or tumbling (her speed swinging as she turns) does not.
     */
    static final class Settling {
        static final double REST = 0.3;
        static final double COAST_LIMIT = 2.0;
        static final double COAST_SLOWING = 0.1;
        static final long COAST_TICKS = 100;

        private boolean coasting;
        private double speed;
        private double from;
        private long since = Long.MIN_VALUE;

        boolean done(double speed, long tick) {
            return done(speed, tick, false);
        }

        boolean done(double speed, long tick, boolean stopApplied) {
            this.speed = speed;
            if (speed < REST) {
                return true;
            }
            if (speed >= COAST_LIMIT && !stopApplied) {
                since = Long.MIN_VALUE;
                return false;
            }
            if (since == Long.MIN_VALUE) {
                since = tick;
                from = speed;
                return false;
            }
            if (tick - since < COAST_TICKS) {
                return false;
            }
            if (from - speed <= COAST_SLOWING) {
                coasting = true;
                return true;
            }
            since = tick;
            from = speed;
            return false;
        }

        boolean coasting() {
            return coasting;
        }

        double speed() {
            return speed;
        }
    }

    // ------------------------------------------------------------------ reads

    /**
     * Which of Tactical's tractor slots drives the emitter at a blueprint cell: T1, T2, ... in component
     * key order, as the console, {@code inspect tractor} and {@code TractorPresets} number them.
     */
    static int slotOf(ScenarioContext ctx, CrewedShip side, BlockCell cell) {
        ScenarioShip ship = side.ship(ctx);
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        ComponentKey wanted = read.componentAt(ship.key(), TractorTypes.EMITTER, ship.local(cell))
                .map(ComponentRecord::key)
                .orElseThrow(() -> new ScenarioException(side + " has no tractor emitter at " + cell));
        List<Long> keys = new ArrayList<>();
        for (ComponentRecord record : read.components(ship.key(), TractorTypes.EMITTER)) {
            keys.add(record.key().value());
        }
        keys.sort(Long::compare);
        return keys.indexOf(wanted.value()) + 1;
    }

    static Optional<TractorViews.Emitter> emitter(ScenarioContext ctx, CrewedShip side, BlockCell cell) {
        ScenarioShip ship = side.ship(ctx);
        BlockCell local = ship.local(cell);
        return ctx.systems().tractors().emittersOf(ship.key()).stream()
                .filter(emitter -> emitter.cell().equals(local))
                .findFirst();
    }

    static Optional<TractorViews.Link> link(ScenarioContext ctx, CrewedShip side, BlockCell cell) {
        return emitter(ctx, side, cell).flatMap(TractorViews.Emitter::link);
    }

    /**
     * One emitter as a timed-out step reports it: its power and heat, any engage still pending, and its
     * link — the beam's own length beside the length the reel commands, and the force the beam is
     * pulling with beside the most it may, which together tell a reel that has finished with a hull
     * that did not follow (ADR-0072 D13) from a mode that never changed.
     */
    static String describe(ScenarioContext ctx, CrewedShip side, BlockCell cell) {
        return emitter(ctx, side, cell).map(emitter -> "emitter " + emitter.state() + ", served "
                + emitter.servedWatts() + "/" + emitter.demandWatts() + " W, heat " + Math.round(emitter.heat())
                + emitter.pendingMode().map(mode -> ", " + mode + " pending").orElse("")
                + emitter.link().map(link -> String.format(Locale.ROOT,
                        ", %s %s at %.1f m (commanded %.1f m), force %.0f of %.0f kN, strain %.1f/%.0f",
                        link.mode(), link.target(), link.beamLength(), link.holdLength(),
                        link.force().length() / 1_000.0, link.forceCap() / 1_000.0, link.strain(),
                        link.strainLimit()))
                        .orElse(", no link")
                + emitter.lastFault().map(code -> ", last " + code + " at tick " + emitter.lastFaultTick())
                        .orElse(""))
                .orElse("no emitter at " + cell);
    }

    private static WorldPoint anchor(ScenarioRun r, CrewedShip side) {
        return new ScenarioReadouts(r.context().systems()).frame(side.ship(r.context()))
                .map(frame -> frame.worldAnchor())
                .orElseThrow(() -> new ScenarioException(side + " has no readable frame"));
    }

    static double distance(ScenarioRun r, CrewedShip a, CrewedShip b) {
        return CombatSteps.distance(anchor(r, a), anchor(r, b));
    }

    private static boolean starboardUp(ScenarioContext ctx, CrewedShip bastion) {
        Optional<ShieldRegionState> face = new ScenarioReadouts(ctx.systems())
                .region(bastion.ship(ctx).key(), ShieldRegion.STARBOARD);
        return face.filter(state -> !state.emitters().isEmpty() && !state.collapsed() && state.capacity() > 0.0
                && state.charge() >= state.capacity() * 0.99).isPresent();
    }

    private static boolean beat(ScenarioRun r, String text) {
        r.beat(text);
        return true;
    }

    private static BlockRegion region(ScenarioRun r, int[] pad) {
        ArenaSite site = r.context().requireSite();
        return BlockRegion.between(site.cell(pad[0], 0, pad[1]), site.cell(pad[2], 0, pad[3]));
    }

    /** What the run measured, for its outcome line. */
    static final class Tally {
        double brokeAtMetres;
        double reeledToMetres;
        double towedMetres;
        double clearedAtMetres;
        /** Whether the tower's board showed TRACTOR BEAM LOST while the runner ran on. */
        boolean lostTold;
    }

    /** Where the Drone stood before the burn. */
    private static final class Mark {
        WorldPoint at;
    }

    // ------------------------------------------------------------------ the ships

    /**
     * The Tug: a one-deck hull on its plate with a conduit spine fed by two reactor cores, a tractor
     * emitter at each end of the spine and one on a run out to port, two main engines and four
     * maneuvering thrusters astern pushing her ahead and two at the bow for All Stop, and Helm, Tactical
     * and Engineering consoles on deck. Every emitter stands proud of the hull, so nothing of hers is on
     * its line.

     *
     * <p><b>Why main engines.</b> Weighed as Valkyrien Skies weighs her (stone 2,500 kg a block, a
     * Voidcraft block 1,000 kg) she is 326 t, and on a packed-ice pad her static friction is about
     * 0.31 × 10 m/s² × 326 t ≈ 1.0 MN — what four 250 kN maneuvering thrusters give. She could
     * not start a burn at all, let alone with the Drone in tow (ADR-0072 D13). The two 2.5 MN engines
     * stand either side of the stern emitter, symmetric about her centre line.
     *
     * @return the blueprint, relative to the plate centre ({@code y = 0} is the plate layer)
     */
    public static Blueprint tug() {
        Blueprint ship = new Blueprint();
        ship.fill(new BlockCell(-3, 1, -6), new BlockCell(3, 1, 6), STONE);
        for (int z = -6; z <= 6; z++) {
            ship.set(new BlockCell(0, 1, z), PowerTypes.CONDUIT_BLOCK);
        }
        for (int x = -3; x <= 3; x++) {
            ship.set(new BlockCell(x, 1, -6), PowerTypes.CONDUIT_BLOCK);
        }
        ship.set(new BlockCell(-1, 1, 6), PowerTypes.CONDUIT_BLOCK);
        ship.set(new BlockCell(1, 1, 6), PowerTypes.CONDUIT_BLOCK);
        for (int x = 1; x <= 4; x++) {
            ship.set(new BlockCell(x, 1, 0), PowerTypes.CONDUIT_BLOCK);
        }
        ship.set(new BlockCell(-1, 1, 1), PowerTypes.REACTOR_CORE_BLOCK);
        ship.set(new BlockCell(1, 1, 1), PowerTypes.REACTOR_CORE_BLOCK);
        ship.set(TUG_STERN_EMITTER, TractorTypes.EMITTER_BLOCK, BlockFacing.NORTH);
        ship.set(TUG_BOW_EMITTER, TractorTypes.EMITTER_BLOCK, BlockFacing.SOUTH);
        ship.set(TUG_PORT_EMITTER, TractorTypes.EMITTER_BLOCK, BlockFacing.EAST);
        // Thrusters exhaust along their facing and push the other way (ADR-0046): astern ones face
        // north and push her ahead (+Z), the bow pair faces south to stop her.
        for (int x : new int[] {-2, -1, 1, 2}) {
            ship.set(new BlockCell(x, 1, -7), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.NORTH);
        }
        for (int x : new int[] {-3, 3}) {
            ship.set(new BlockCell(x, 1, -7), ThrusterTypes.MAIN_ENGINE_BLOCK, BlockFacing.NORTH);
        }
        for (int x : new int[] {-1, 1}) {
            ship.set(new BlockCell(x, 1, 7), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.SOUTH);
        }
        ship.set(new BlockCell(-2, 2, 3), ScenarioHulls.HELM_CONSOLE);
        ship.set(new BlockCell(-2, 2, 2), ScenarioHulls.TACTICAL_CONSOLE);
        ship.set(new BlockCell(-2, 2, 1), ScenarioHulls.ENGINEERING_CONSOLE);
        return ship;
    }

    /**
     * The Tug as she is fitted for {@code voidcraft:space}: {@link #tug()} with thrusters on every axis. At each corner
     * of her deck a thruster pushes up and its neighbour pushes down, and one each side of her bow and stern pushes her
     * across, on a conduit row across her bow like the one across her stern: twelve more maneuvering thrusters.
     *
     * <p>Live in space (31 December) the Corvette's yank left the {@link #tug()} pitching slowly for ever, and her
     * stern beam then found no hull on its line ({@code NO_HULL_ON_LINE} at {@code tow-hold}). All Stop asked her to
     * stop and level (the ambush session's control runs, {@code snapshots/chase/allstop-notes.md}, bring every hull
     * that can do it to rest and level within seconds), and every nozzle she had pushed fore or aft along her deck: so
     * it was her fittings, not the Helm. On the ground she keeps the plain {@link #tug()}: her pad holds her attitude,
     * and a thruster that lifts would there be asked to carry her weight (the hover's support), which scales her whole
     * thrust down to what it can lift and halves the Helm burn with the Drone in tow.
     *
     * @return the blueprint, relative to the plate centre
     */
    public static Blueprint spaceTug() {
        Blueprint ship = tug();
        for (int x = -3; x <= 3; x++) {
            ship.set(new BlockCell(x, 1, 6), PowerTypes.CONDUIT_BLOCK);
        }
        for (int z : new int[] {-6, 6}) {
            for (int side : new int[] {-1, 1}) {
                // The outer one faces down and lifts, the inner one faces up and presses down: pitch, roll, heave.
                ship.set(new BlockCell(3 * side, 2, z), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.DOWN);
                ship.set(new BlockCell(2 * side, 2, z), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.UP);
            }
            // Facing out, each pushes her the other way: sway and yaw.
            ship.set(new BlockCell(-4, 1, z), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.WEST);
            ship.set(new BlockCell(4, 1, z), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.EAST);
        }
        return ship;
    }

    /** The maneuvering thrusters {@link #spaceTug()} adds to {@link #tug()}. */
    static final int SPACE_TUG_EXTRA_THRUSTERS = 12;

    /**
     * The Corvette as she is fitted for {@code voidcraft:space}: {@link #corvette()} balanced and given thrusters on
     * every axis.
     *
     * <p>On Valkyrien Skies' masses (stone 2,500 kg, every other block 1,000 kg) her centre of mass is 0.6 m under
     * her main engine's line, down in her plate, so at full thrust the engine pitches her at about 1 rad/s^2: on the
     * ground her pad holds her level, and in space nothing did (the tow line in space, 31 December: she turned over
     * running free between the two catches). Stone ballast over her deck amidships, a course of 34 round her Helm
     * console and eight more above it, lifts her centre of mass onto the engine's line (to 4 mm, by those masses). Then
     * {@link #spaceTug()}'s twelve more maneuvering thrusters, on a conduit row across her bow and her stern, give her
     * Helm a couple about every axis, and two more generators carry them (fifteen thrusters at 8 W are more than her
     * two generators' 128 W).
     *
     * @return the blueprint, relative to the plate centre
     */
    public static Blueprint spaceCorvette() {
        Blueprint ship = corvette();
        ship.fill(new BlockCell(-2, 2, -3), new BlockCell(2, 2, 3), STONE);
        ship.set(new BlockCell(0, 2, 0), ScenarioHulls.HELM_CONSOLE);
        for (int x : new int[] {-1, 1}) {
            for (int z : new int[] {-2, -1, 1, 2}) {
                ship.set(new BlockCell(x, 3, z), STONE);
            }
            ship.set(new BlockCell(x, 1, 2), PowerTypes.GENERATOR_BLOCK);
        }
        for (int z : new int[] {-4, 4}) {
            for (int x = -2; x <= 2; x++) {
                ship.set(new BlockCell(x, 1, z), PowerTypes.CONDUIT_BLOCK);
            }
            for (int side : new int[] {-1, 1}) {
                // The outer one faces down and lifts, the inner one faces up and presses down: pitch, roll, heave.
                ship.set(new BlockCell(2 * side, 2, z), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.DOWN);
                ship.set(new BlockCell(side, 2, z), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.UP);
            }
            // Facing out, each pushes her the other way: sway and yaw.
            ship.set(new BlockCell(-3, 1, z), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.WEST);
            ship.set(new BlockCell(3, 1, z), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.EAST);
        }
        return ship;
    }

    /** The generators {@link #spaceCorvette()} adds to {@link #corvette()}. */
    static final int SPACE_CORVETTE_EXTRA_GENERATORS = 2;

    /**
     * The Endeavour refitted to tow (ADR-0138): {@link EndeavourHull#blueprint()} with three tractor emitters at deck
     * level, looking astern, ahead and to port, and the capture refit's capital core in her deck beside the trunk to
     * feed them, since her four capped warp cores have nothing to spare. The forward and port emitters are standard,
     * as the Tug's are, so the runner and the shield meet the beams they meet from her; the stern one is capital,
     * because a standard beam's spring is tuned to a hull of the Tug's mass, and against hers it heats past its
     * rating reeling the Drone in off the pad. The two plating cells under the nose between the trunk and the bow
     * emitter become conduit; nothing else of hers moves.
     *
     * @return the blueprint, relative to the plate centre
     */
    public static Blueprint towEndeavour() {
        Blueprint ship = EndeavourHull.blueprint();
        for (int z = 21; z < ENDEAVOUR_BOW_EMITTER.z(); z++) {
            ship.set(new BlockCell(0, 1, z), PowerTypes.CONDUIT_BLOCK);
        }
        ship.set(ENDEAVOUR_STERN_EMITTER, TractorTypes.EMITTER_CAPITAL_BLOCK, BlockFacing.NORTH);
        ship.set(ENDEAVOUR_BOW_EMITTER, TractorTypes.EMITTER_BLOCK, BlockFacing.SOUTH);
        ship.set(ENDEAVOUR_PORT_EMITTER, TractorTypes.EMITTER_BLOCK, BlockFacing.EAST);
        ship.set(CaptureScenario.CAPITAL_CORE, GradedBlocks.variant(PowerTypes.REACTOR_CORE_BLOCK,
                ComponentGrade.CAPITAL));
        return ship;
    }

    /**
     * The Drone: a dead block of stone on its plate, no power and nobody aboard.
     *
     * @return the blueprint, relative to the plate centre
     */
    public static Blueprint drone() {
        return new Blueprint().fill(new BlockCell(-1, 1, -1), new BlockCell(1, 2, 1), STONE);
    }

    /**
     * The Corvette: a light hull with one main engine astern — more thrust than a standard emitter's
     * 1.5 MN — two maneuvering thrusters at the bow to stop her, two generators and a Helm console.
     *
     * @return the blueprint, relative to the plate centre
     */
    public static Blueprint corvette() {
        Blueprint ship = new Blueprint();
        ship.fill(new BlockCell(-2, 1, -4), new BlockCell(2, 1, 4), STONE);
        for (int z = -4; z <= 4; z++) {
            ship.set(new BlockCell(0, 1, z), PowerTypes.CONDUIT_BLOCK);
        }
        ship.set(new BlockCell(-1, 1, 0), PowerTypes.GENERATOR_BLOCK);
        ship.set(new BlockCell(1, 1, 0), PowerTypes.GENERATOR_BLOCK);
        ship.set(new BlockCell(0, 1, -5), ThrusterTypes.MAIN_ENGINE_BLOCK, BlockFacing.NORTH);
        ship.set(new BlockCell(-1, 1, 4), PowerTypes.CONDUIT_BLOCK);
        ship.set(new BlockCell(1, 1, 4), PowerTypes.CONDUIT_BLOCK);
        ship.set(new BlockCell(-1, 1, 5), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.SOUTH);
        ship.set(new BlockCell(1, 1, 5), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.SOUTH);
        ship.set(new BlockCell(0, 2, 0), ScenarioHulls.HELM_CONSOLE);
        return ship;
    }
}
