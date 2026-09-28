package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.block.BlockTypeId;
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
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.tractor.TractorBehaviour;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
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
     * The strength the forward beam holds the Corvette at: a light hold, one tenth of the emitter's
     * 1.5 MN. At full strength a standard beam holds anything a Helm stick can accelerate — its cap is
     * the lighter hull's mass at the stick's own 20 m/s² — and a runner leaves by range
     * ({@code OUT_OF_RANGE}) before the soft spring asks for more than that; at a tenth the corvette's
     * engine out-pulls it within a few seconds, which is the overstrain the script shows.
     */
    static final int LIGHT_HOLD_PERMILLE = 100;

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
    public List<ScenarioStep> script(ScenarioRun run) {
        CrewedShip tug = new CrewedShip(TUG);
        CrewedShip drone = new CrewedShip(DRONE);
        CrewedShip corvette = new CrewedShip(CORVETTE);
        CrewedShip bastion = new CrewedShip(BASTION);
        Tally tally = new Tally();
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.survey());

        // Pads: one long lane for the Tug and the Drone it pushes astern, one for the Corvette's run
        // ahead, and the Bastion's own to port.
        steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "tug-pad", r -> region(r, -12, -110, 12, 24)));
        steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "corvette-pad", r -> region(r, -8, 26, 8, 118)));
        steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "bastion-pad",
                r -> region(r, BASTION_DX - 10, -11, BASTION_DX + 10, 11)));

        steps.addAll(ScenarioBuild.ship(ScenarioLifecycle.SETUP, TUG, r -> r.context().requireSite().cell(0, 1, 0),
                (r, ship) -> ship.plateCentre(), (r, ship) -> tug(),
                ScenarioBuild.fitted(List.of(StationRoles.HELM, StationRoles.TACTICAL, StationRoles.ENGINEERING),
                        TractorTypes.EMITTER, 3, PowerTypes.GENERATOR, 2, ThrusterTypes.MANEUVERING_THRUSTER, 6,
                        ThrusterTypes.MAIN_ENGINE, 2)));
        steps.addAll(ScenarioBuild.ship(ScenarioLifecycle.SETUP, DRONE,
                r -> r.context().requireSite().cell(0, 1, DRONE_DZ),
                (r, ship) -> ship.plateCentre(), (r, ship) -> drone(), ScenarioBuild.fitted(List.of())));
        steps.addAll(ScenarioBuild.ship(ScenarioLifecycle.SETUP, CORVETTE,
                r -> r.context().requireSite().cell(0, 1, CORVETTE_DZ),
                (r, ship) -> ship.plateCentre(), (r, ship) -> corvette(),
                ScenarioBuild.fitted(List.of(StationRoles.HELM), ThrusterTypes.MAIN_ENGINE, 1,
                        ThrusterTypes.MANEUVERING_THRUSTER, 2, PowerTypes.GENERATOR, 2)));
        steps.addAll(ScenarioBuild.ship(ScenarioLifecycle.SETUP, BASTION,
                r -> r.context().requireSite().cell(BASTION_DX, 1, 0),
                (r, ship) -> ship.plateCentre(), (r, ship) -> ScenarioHulls.bastion(),
                ScenarioBuild.fitted(List.of(), PowerTypes.GENERATOR, ScenarioHulls.BASTION_GENERATORS.size(),
                        ShieldEmitterTypes.EMITTER, 6)));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "built", "announce the ships", r -> r.beat(
                TUG + " built with three tractor emitters (astern, ahead, to port); " + DRONE + " dead astern, "
                        + CORVETTE + " ahead, " + BASTION + " to port")));

        steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, "tug-board", tug,
                EnumSet.of(CombatSteps.Station.HELM, CombatSteps.Station.TACTICAL, CombatSteps.Station.ENGINEERING)));
        steps.add(CombatSteps.capReactors(ScenarioLifecycle.SETUP, "tug-cores", tug, CORE_CAP_WATTS));
        steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, "corvette-board", corvette,
                EnumSet.of(CombatSteps.Station.HELM)));
        // Who may put a beam on whom is the damage policy's question (ADR-0072 D9): the Tug's gunner owns
        // the three targets for this run.
        steps.add(CombatSteps.claims(ScenarioLifecycle.SETUP, "claims", List.of(drone, corvette, bastion),
                List.of(tug)));
        steps.add(ScenarioStep.await(ScenarioLifecycle.SETUP, "bastion-shields",
                "the Bastion's starboard face, which looks at the Tug, to charge", 1_200,
                r -> starboardUp(r.context(), bastion),
                r -> new ScenarioReadouts(r.context().systems()).shieldSummary(bastion.ship(r.context()).key())));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "where", "say where to watch from", r -> {
            WorldPoint at = new ScenarioReadouts(r.context().systems()).frame(tug.ship(r.context()))
                    .map(frame -> frame.worldAnchor()).orElse(WorldPoint.ORIGIN);
            r.beat(String.format(Locale.ROOT, "%s is at %.0f %.0f %.0f. Watch from about %.0f %.0f %.0f, above"
                    + " her port quarter.", TUG, at.x(), at.y(), at.z(), at.x() + 30, at.y() + 25, at.z() - 20));
        }));

        // 1. A beam does not reach through a holding face.
        steps.add(engage("shield-refused", tug, TUG_PORT_EMITTER, "port", TractorMode.HOLD, bastion,
                Expect.refused(TractorFaultCode.TARGET_SHIELDED), tally));

        // 2. A corvette that runs harder than the beam holds tears it off.
        steps.add(strength("corvette-light", tug, TUG_BOW_EMITTER, "forward", LIGHT_HOLD_PERMILLE));
        steps.add(engage("corvette-hold", tug, TUG_BOW_EMITTER, "forward", TractorMode.HOLD, corvette,
                Expect.latched(), tally));
        steps.add(flee("corvette-runs", tug, corvette, tally));
        steps.add(ScenarioStep.await(ScenarioLifecycle.RUNNING, "beam-lost-alert",
                "the Tug's crew to be told the beam was lost", 40,
                r -> new ScenarioReadouts(r.context().systems()).alerts(tug.ship(r.context()).key())
                        .contains(ShipAlertKind.TRACTOR_LOST)
                        && beat(r, TUG + ": TRACTOR BEAM LOST on the bridge board"),
                r -> "alerts " + new ScenarioReadouts(r.context().systems()).alerts(tug.ship(r.context()).key())));
        steps.add(settle("corvette-stops", corvette));
        steps.add(settle("tug-steadies", tug));

        // 3. The tow.
        steps.add(engage("tow-hold", tug, TUG_STERN_EMITTER, "stern", TractorMode.HOLD, drone, Expect.latched(),
                tally));
        steps.add(engage("tow-pull", tug, TUG_STERN_EMITTER, "stern", TractorMode.PULL, drone,
                Expect.link(link -> link.beamLength() <= BEHAVIOUR.minStandoffMetres() + 1.0,
                        "reeled in to the standoff"), tally));
        Mark mark = new Mark();
        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "tow-mark", "note where the Drone is", r ->
                mark.at = anchor(r, drone)));
        steps.add(CombatSteps.helmBurn("tow-burn", tug, TOW_BURN_METRES, 100));
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "tow-follows", "the Drone to follow the Tug under tow",
                600, r -> { },
                r -> {
                    Optional<TractorViews.Link> link = link(r.context(), tug, TUG_STERN_EMITTER);
                    if (link.isEmpty()) {
                        return StepOutcome.fail(DRONE + " was lost during the tow: "
                                + emitter(r.context(), tug, TUG_STERN_EMITTER).flatMap(TractorViews.Emitter::lastFault)
                                        .map(Enum::name).orElse("no fault recorded"));
                    }
                    double moved = CombatSteps.distance(anchor(r, drone), mark.at);
                    if (moved < TOWED_METRES) {
                        return StepOutcome.CONTINUE;
                    }
                    tally.towedMetres = moved;
                    r.beat(String.format(Locale.ROOT, "%s: %s followed under tow, %.1f m, beam %.1f m, strain %.0f%%",
                            TUG, DRONE, moved, link.get().beamLength(),
                            100.0 * link.get().strain() / link.get().strainLimit()));
                    return StepOutcome.DONE;
                },
                r -> String.format(Locale.ROOT, "%s has moved %.1f m; %s", DRONE,
                        CombatSteps.distance(anchor(r, drone), mark.at),
                        describe(r.context(), tug, TUG_STERN_EMITTER))));
        steps.add(engage("tow-push", tug, TUG_STERN_EMITTER, "stern", TractorMode.PUSH, drone,
                Expect.ended(TractorFaultCode.PUSHED_CLEAR), tally));
        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "outcome", "tally the tow", r -> r.outcome(
                String.format(Locale.ROOT, "TOW COMPLETE: %s refused TARGET_SHIELDED; %s broke free OVERSTRAINED at"
                        + " %.0f m; %s held, reeled in to %.1f m, towed %.1f m and pushed clear at %.0f m", BASTION,
                        CORVETTE, tally.brokeAtMetres, DRONE, tally.reeledToMetres, tally.towedMetres,
                        tally.clearedAtMetres))));
        return steps;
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
    static ScenarioStep flee(String label, CrewedShip tug, CrewedShip corvette, Tally tally) {
        ScenarioBuild.Holder<CrewAction> forward = new ScenarioBuild.Holder<>();
        ScenarioBuild.Holder<Long> pressedAt = new ScenarioBuild.Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label,
                corvette + "'s pilot to run at full thrust until the Tug's beam gives", 1_200,
                r -> {
                    ScenarioContext ctx = r.context();
                    pressedAt.value = ctx.systems().now().tick();
                    forward.value = ctx.crew().helm(corvette.pilot(), HelmManeuvers.FORWARD);
                    if (forward.value.refusedLocally().isPresent()) {
                        throw new ScenarioException(forward.value.describe());
                    }
                    r.beat(corvette + ": pilot presses FORWARD and runs");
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
                    TractorViews.Emitter emitter = emitter(ctx, tug, TUG_BOW_EMITTER).orElse(null);
                    if (emitter == null) {
                        return StepOutcome.fail(tug + "'s forward emitter is gone");
                    }
                    if (emitter.link().isPresent()) {
                        return StepOutcome.CONTINUE;
                    }
                    Optional<TractorFaultCode> code = emitter.lastFault()
                            .filter(fault -> emitter.lastFaultTick() >= pressedAt.value);
                    if (code.isEmpty()) {
                        return StepOutcome.CONTINUE;
                    }
                    ctx.crew().helm(corvette.pilot(), HelmManeuvers.ALL_STOP);
                    if (code.orElseThrow() != TractorFaultCode.OVERSTRAINED) {
                        return StepOutcome.fail(tug + "'s forward beam ended " + code.orElseThrow()
                                + " where the running corvette should have overstrained it");
                    }
                    tally.brokeAtMetres = distance(r, tug, corvette);
                    r.beat(String.format(Locale.ROOT, "%s: forward beam BROKE OVERSTRAINED - %s tore free at %.0f m;"
                            + " pilot presses ALL STOP", tug, corvette, tally.brokeAtMetres));
                    return StepOutcome.DONE;
                },
                r -> describe(r.context(), tug, TUG_BOW_EMITTER) + "; "
                        + r.context().crew().drainReport(forward.value));
    }

    /** The ship's pilot presses All Stop and the step waits for the hull to come to rest. */
    static ScenarioStep settle(String label, CrewedShip side) {
        ScenarioBuild.Holder<CrewAction> stop = new ScenarioBuild.Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label, side + " to come to rest", 1_200,
                r -> stop.value = r.context().crew().helm(side.pilot(), HelmManeuvers.ALL_STOP),
                r -> new ScenarioReadouts(r.context().systems()).speed(side.ship(r.context())) < 0.3
                        ? StepOutcome.DONE : StepOutcome.CONTINUE,
                r -> String.format(Locale.ROOT, "%s is still moving at %.2f m/s; %s", side,
                        new ScenarioReadouts(r.context().systems()).speed(side.ship(r.context())),
                        r.context().crew().drainReport(stop.value)));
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
    private static String describe(ScenarioContext ctx, CrewedShip side, BlockCell cell) {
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

    private static double distance(ScenarioRun r, CrewedShip a, CrewedShip b) {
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

    private static BlockRegion region(ScenarioRun r, int minDx, int minDz, int maxDx, int maxDz) {
        ArenaSite site = r.context().requireSite();
        return BlockRegion.between(site.cell(minDx, 0, minDz), site.cell(maxDx, 0, maxDz));
    }

    /** What the run measured, for its outcome line. */
    static final class Tally {
        double brokeAtMetres;
        double reeledToMetres;
        double towedMetres;
        double clearedAtMetres;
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
