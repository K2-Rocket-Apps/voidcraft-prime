package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.helm.FlightEnvironment;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorBehaviour;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorEmitterSwitch;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Tractor v2's three movie scenarios (plan section 7): {@code /voidcraftdev scenario towline}, {@code pushoff} and
 * {@code bringin}. Each is the film's story played by the production tractor system, not a recording: the crew press
 * the console's keys through {@link ScriptedCrew}, the beams boot, charge, latch, call help, snap, latch together
 * again, reel and go warm by the emitter cycle's own rules, and every beat the scenario announces is read from the
 * committed links and the emitters' own samples. It decides nothing.
 *
 * <ul>
 *   <li><b>Tow line.</b> The film's strain shot, set by the crew's own settings: the tractors at Manual, E1 at
 *       {@link #FILM_STRAIN_PERMILLE}, E2 at {@link #FILM_HOLD_PERMILLE} and armed (open, waiting READY), E1's auto
 *       re-latch off. E1 holds the Corvette ahead; her pilot runs on her main engine, and E1 strains, warns and
 *       snaps with nobody called. Then the gunner sets E1 to full, the tractors to Auto group and E1's auto re-latch
 *       on: the group calls E2, and both latch on one tick and hold her.
 *       She cuts her engine; the crew reel her in to {@link #REEL_METRES} on both beams, hold her and let her go,
 *       and both beams go warm.
 *   <li><b>Push off.</b> The Tug holds the dead Drone ahead, reels her in to the standoff and pushes her clear. The
 *       beam lets go {@code PUSHED_CLEAR}, warm, and does not grab her back: auto re-latch is off for Push.
 *   <li><b>Bringing her in.</b> The Tug catches the dead Drone from cold, reels her in, carries her under a Helm burn
 *       and lets her go; the beam goes warm and closes.
 * </ul>
 *
 * <p>What the film shows that this does not: the Cosco (a Tug stands in for her, as {@code scenario tow}'s does),
 * the Halcyon and a bay dock in Bringing her in, and the warp arrival, which is a look only (owner question 3). The
 * camera is the client's ({@code =}); see {@code docs/tractor-beams.md}.
 */
public final class TractorFilmScenario implements ScenarioDefinition {

    /** The three films. */
    public enum Film {
        /** One beam loses to a running ship, two win. */
        TOWLINE("towline", "TOW LINE"),
        /** A dead hull held, reeled in and pushed clear, not grabbed back. */
        PUSHOFF("pushoff", "PUSH OFF"),
        /** A dead hull caught from cold, reeled in, towed and let go. */
        BRINGIN("bringin", "BRINGING HER IN");

        private final String id;
        private final String title;

        Film(String id, String title) {
            this.id = id;
            this.title = title;
        }

        /** @return the scenario's id */
        public String id() {
            return id;
        }
    }

    static final String TUG = "Tug";
    static final String CORVETTE = TowScenario.CORVETTE;
    static final String DRONE = TowScenario.DRONE;

    /**
     * The Tug's bow emitters, plate-relative, both looking ahead ({@code +Z}) over the spine, E1 a deck above her bow
     * row and E2 on top of it. On the bow row itself, between the bow thrusters, a beam on a hull reeled in close and
     * swung to one side passes through the thruster beside it and ends {@code OWN_HULL_OCCLUDED}; and side by side,
     * the outer beam sees that swing at a wider angle than the inner and leaves its arc first ({@code OUT_OF_ARC}).
     */
    public static final BlockCell E1 = new BlockCell(0, 2, 7);
    public static final BlockCell E2 = new BlockCell(0, 3, 7);

    /** Blocks of air between the bow emitters and the hull ahead's near face. */
    static final int GAP = 20;
    /** How far the lane ahead reaches beyond the hull's plate: room for a run or a push to clear. */
    static final int LANE = 96;
    /** How long both beams must hold the running Corvette together for the tow line to count. */
    static final int BOTH_HOLD_TICKS = 60;
    /** How long after a push clears the beam must stay off her. */
    static final int NO_GRAB_TICKS = 120;
    /** The strength the two beams hold the running Corvette at once E2 is called: full, 1.5 MN a standard beam. */
    static final int FILM_HOLD_PERMILLE = 1000;
    /**
     * E1's strength for the strain shot: 10 %, 150 kN. Her main engine (about 2.5 MN on Valkyrien Skies' masses) tears
     * it off within a second, about 34 m off and at 6 m/s; the help's quick charge and latch ramp then let her reach
     * about 16.5 m/s before the two beams catch her, which they hold. At 20 % E1 holds longer, she is caught at
     * 18.8 m/s and 50 m off, where falloff has taken a third of each beam, and the group gives up.
     */
    static final int FILM_STRAIN_PERMILLE = 100;
    /** The share of the strain limit at which the film shows the beam straining: the console's own warning line. */
    static final double STRAIN_SHOT_FRACTION = 0.5;
    /**
     * How far the crew reel the Corvette in on both beams before they hold her: well short of the 12 m standoff, where
     * a hull two beams pull in close is at steep angles to the bow and one beam or the other loses its line
     * ({@code OWN_HULL_OCCLUDED}) or its arc ({@code OUT_OF_ARC}) before the other.
     */
    static final double REEL_METRES = 30.0;

    private static final TractorBehaviour BEHAVIOUR = TractorBehaviour.DEFAULT;

    private final Film film;
    private final boolean watch;

    /**
     * @param film which film this is
     */
    public TractorFilmScenario(Film film) {
        this(film, false);
    }

    /**
     * @param film which film this is
     * @param watch whether whoever starts it is put above the Tug to watch, her emitters still cold ({@code
     *     scenario tractor <film> watch}, the film picker's start)
     */
    public TractorFilmScenario(Film film, boolean watch) {
        this.film = java.util.Objects.requireNonNull(film, "film");
        this.watch = watch;
    }

    @Override
    public String id() {
        return film.id() + (watch ? "-watch" : "");
    }

    @Override
    public String title() {
        return film.title;
    }

    @Override
    public String summary() {
        return switch (film) {
            case TOWLINE -> "the tractor film's tow line: one beam loses to a running corvette, the group calls the"
                    + " second and two hold her; reeled in and let go";
            case PUSHOFF -> "the tractor film's push off: a dead drone held, reeled in and pushed clear, and not"
                    + " grabbed back";
            case BRINGIN -> "the tractor film's bringing her in: a dead drone caught from cold, reeled in, towed under"
                    + " Helm and let go";
        };
    }

    @Override
    public ArenaPlan arena() {
        Layout layout = Layout.of(film);
        return new ArenaPlan(-14, 14, layout.tugPad()[1] - 2, layout.lanePad()[3] + 2, 24);
    }

    @Override
    public List<ScenarioStep> script(ScenarioRun run) {
        Layout layout = Layout.of(film);
        CrewedShip tug = new CrewedShip(TUG);
        CrewedShip ahead = new CrewedShip(film == Film.TOWLINE ? CORVETTE : DRONE);
        CastHull aheadHull = film == Film.TOWLINE ? CastHull.CORVETTE : CastHull.DRONE;
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.survey());
        steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "tug-pad", r -> region(r, layout.tugPad())));
        steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "lane-pad", r -> region(r, layout.lanePad())));
        // In space nothing but her own thrusters turns her: she carries the tow's space Tug's manoeuvring thrusters.
        boolean inSpace = FlightEnvironment.of(run.context().dimension()) == FlightEnvironment.SPACE;
        ScenarioBuild.Fitted tugFitted = CastHull.plus(CastHull.TUG.fitted(), TractorTypes.EMITTER, 1);
        steps.addAll(CastHull.TUG.build(tug, "tower", 0, 0, filmTug(inSpace), inSpace
                ? CastHull.plus(tugFitted, ThrusterTypes.MANEUVERING_THRUSTER, TowScenario.SPACE_TUG_EXTRA_THRUSTERS)
                : tugFitted, false));
        // So does the running Corvette: her main engine pitches her, and on the ground only her pad held her level.
        boolean spaceRunner = inSpace && aheadHull == CastHull.CORVETTE;
        ScenarioBuild.Fitted aheadFitted = CastHull.withoutShields(aheadHull.fitted());
        steps.addAll(aheadHull.build(ahead, "ahead", 0, layout.aheadDz(),
                CastHull.unshielded(spaceRunner ? TowScenario.spaceCorvette() : aheadHull.blueprint()),
                spaceRunner ? CastHull.plus(CastHull.plus(aheadFitted, ThrusterTypes.MANEUVERING_THRUSTER,
                        TowScenario.SPACE_TUG_EXTRA_THRUSTERS), PowerTypes.GENERATOR,
                        TowScenario.SPACE_CORVETTE_EXTRA_GENERATORS) : aheadFitted, false));
        steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, "tug-board", tug,
                EnumSet.of(CombatSteps.Station.HELM, CombatSteps.Station.TACTICAL, CombatSteps.Station.ENGINEERING)));
        steps.add(CombatSteps.capReactors(ScenarioLifecycle.SETUP, "tug-cores", tug, TowScenario.CORE_CAP_WATTS));
        if (film == Film.TOWLINE) {
            steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, "corvette-board", ahead,
                    EnumSet.of(CombatSteps.Station.HELM)));
        }
        steps.add(CombatSteps.claims(ScenarioLifecycle.SETUP, "claims", List.of(ahead), List.of(tug)));
        if (watch) {
            // Whoever started it is put above the Tug's port quarter, every emitter still cold, to see them wake.
            steps.add(ScenarioBuild.watch("watch", r -> TowScenario.watchFrom(anchorOf(r, tug)),
                    r -> anchorOf(r, tug)));
        }
        // The tow line's crew hold her at Manual, so nothing is called before the first beam lets go (the film's
        // strain shot); they set Auto group the moment it does. The other films run at Auto group throughout.
        steps.add(film == Film.TOWLINE ? level("manual", tug, TractorAutoLevel.MANUAL)
                : level("auto-group", tug, TractorAutoLevel.AUTO_GROUP));
        TowScenario.Tally tally = new TowScenario.Tally();
        switch (film) {
            case TOWLINE -> towLine(steps, tug, ahead, tally, inSpace);
            case PUSHOFF -> pushOff(steps, tug, ahead, tally);
            case BRINGIN -> bringIn(steps, tug, ahead, tally, inSpace);
        }
        return steps;
    }

    private static void towLine(List<ScenarioStep> steps, CrewedShip tug, CrewedShip corvette,
            TowScenario.Tally tally, boolean inSpace) {
        steps.add(TowScenario.strength("e1-strength", tug, E1, "E1", FILM_STRAIN_PERMILLE));
        steps.add(TowScenario.strength("e2-strength", tug, E2, "E2", FILM_HOLD_PERMILLE));
        steps.add(arm("e2-arm", tug, E2, "E2"));
        steps.add(relatch("e1-relatch-off", tug, E1, "E1", false));
        steps.add(TowScenario.engage("hold", tug, E1, "E1", TractorMode.HOLD, corvette,
                TowScenario.Expect.latched(), tally));
        steps.add(surge("surge", tug, corvette));
        steps.add(all("reel", tug, corvette, TractorMode.PULL, 2, link -> link.beamLength() <= REEL_METRES,
                "reeled in to " + (int) REEL_METRES + " m"));
        steps.add(all("hold-close", tug, corvette, TractorMode.HOLD, 2, link -> link.mode() == TractorMode.HOLD,
                "holding her close"));
        steps.add(releaseAll("release", tug, corvette));
        if (inSpace) {
            // Her bow beams pull above the Tug's centre of mass and left her pitching: in space nothing but her own
            // thrusters stops that, so both pilots press ALL STOP and the film waits until each is level and still.
            steps.add(TowScenario.steady("tug-steadies", tug));
            steps.add(TowScenario.steady("corvette-steadies", corvette));
        }
        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "outcome", "tally the tow line", r -> r.outcome(
                "TOWLINE COMPLETE: one beam held the Corvette, the group called the second, both held her running,"
                        + " reeled her in and let her go warm")));
    }

    private static void pushOff(List<ScenarioStep> steps, CrewedShip tug, CrewedShip drone,
            TowScenario.Tally tally) {
        steps.add(TowScenario.engage("hold", tug, E1, "E1", TractorMode.HOLD, drone, TowScenario.Expect.latched(),
                tally));
        steps.add(TowScenario.engage("reel", tug, E1, "E1", TractorMode.PULL, drone,
                TowScenario.Expect.link(link -> link.beamLength() <= BEHAVIOUR.minStandoffMetres() + 1.0,
                        "reeled in to the standoff"), tally));
        steps.add(TowScenario.engage("push", tug, E1, "E1", TractorMode.PUSH, drone,
                TowScenario.Expect.ended(TractorFaultCode.PUSHED_CLEAR), tally));
        steps.add(noGrab("not-grabbed-back", tug, drone));
        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "outcome", "tally the push off", r -> r.outcome(
                String.format(Locale.ROOT, "PUSHOFF COMPLETE: the Drone held, reeled in to %.1f m, pushed clear at"
                        + " %.0f m and not grabbed back", tally.reeledToMetres, tally.clearedAtMetres))));
    }

    private static void bringIn(List<ScenarioStep> steps, CrewedShip tug, CrewedShip drone,
            TowScenario.Tally tally, boolean inSpace) {
        steps.add(TowScenario.engage("catch", tug, E1, "E1", TractorMode.HOLD, drone, TowScenario.Expect.latched(),
                tally));
        steps.add(TowScenario.engage("reel", tug, E1, "E1", TractorMode.PULL, drone,
                TowScenario.Expect.link(link -> link.beamLength() <= BEHAVIOUR.minStandoffMetres() + 1.0,
                        "reeled in to the standoff"), tally));
        if (inSpace) {
            // The Drone is carried ahead, on the bow beam's spring. In space the Tug's two main engines give her about
            // 15 m/s^2, faster than the beam can push the 167 t Drone away, and she rammed it at 13 m/s (live, 31
            // December, every run in space): her pilot opens the throttle only as far as the beam can keep pace.
            steps.add(throttle("carry-throttle", tug, CARRY_THROTTLE_PERCENT));
        }
        steps.add(CombatSteps.helmBurn("carry", tug, TowScenario.TOW_BURN_METRES, 100));
        steps.add(TowScenario.settle("tug-steadies", tug));
        steps.add(releaseAll("release", tug, drone));
        steps.add(closes("closes", tug));
        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "outcome", "tally bringing her in", r -> r.outcome(
                String.format(Locale.ROOT, "BRINGIN COMPLETE: the Drone caught from cold, reeled in to %.1f m,"
                        + " carried under Helm and let go; the beam went warm and closed", tally.reeledToMetres))));
    }

    // ------------------------------------------------------------------ steps

    private static dev.voidcraft.model.space.WorldPoint anchorOf(ScenarioRun run, CrewedShip ship) {
        return new ScenarioReadouts(run.context().systems()).frame(ship.ship(run.context()))
                .map(frame -> frame.worldAnchor()).orElse(dev.voidcraft.model.space.WorldPoint.ORIGIN);
    }

    /** How far the Tug's pilot opens the throttle to carry the Drone ahead of her in space. */
    static final int CARRY_THROTTLE_PERCENT = 25;

    /** The pilot sets the Helm's throttle and the step waits for it to drain. */
    static ScenarioStep throttle(String label, CrewedShip side, int percent) {
        ScenarioBuild.Holder<CrewAction> press = new ScenarioBuild.Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label, side + "'s pilot to set the throttle to " + percent
                + " %", 40,
                r -> press.value = r.context().crew().throttle(side.pilot(), percent),
                r -> {
                    Optional<CommandAcknowledgement> drained = r.context().crew().drainOf(press.value);
                    if (drained.isEmpty()) {
                        return StepOutcome.CONTINUE;
                    }
                    if (drained.orElseThrow().status() != CommandStatus.APPLIED) {
                        return StepOutcome.fail(press.value.describe() + " -> " + drained.orElseThrow().status());
                    }
                    r.beat(side + ": pilot sets the throttle to " + percent + " %");
                    return StepOutcome.DONE;
                },
                r -> r.context().crew().drainReport(press.value));
    }

    /** The gunner sets the ship's tractor level and the step waits for the ship to carry it. */
    static ScenarioStep level(String label, CrewedShip tug, TractorAutoLevel level) {
        ScenarioBuild.Holder<CrewAction> press = new ScenarioBuild.Holder<>();
        String words = level == TractorAutoLevel.MANUAL ? "MANUAL" : "AUTO GROUP";
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label, tug + "'s gunner to set the tractors to " + words,
                40,
                r -> press.value = r.context().crew().tractorAutoLevel(tug.gunner(), level),
                r -> {
                    Optional<CommandAcknowledgement> drained = r.context().crew().drainOf(press.value);
                    if (drained.isEmpty()) {
                        return StepOutcome.CONTINUE;
                    }
                    if (drained.orElseThrow().status() != CommandStatus.APPLIED) {
                        return StepOutcome.fail(press.value.describe() + " -> " + drained.orElseThrow().status());
                    }
                    r.beat(tug + ": tractors at " + words);
                    return StepOutcome.DONE;
                },
                r -> r.context().crew().drainReport(press.value));
    }

    /**
     * The gunner arms an emitter: it boots and waits READY, open, so a call needs only its charge. The step waits for
     * the emitter's own sample to say READY.
     */
    static ScenarioStep arm(String label, CrewedShip tug, BlockCell cell, String which) {
        ScenarioBuild.Holder<CrewAction> press = new ScenarioBuild.Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label, tug + "'s gunner to arm " + which + " and it to wait"
                + " READY", 200,
                r -> {
                    ScenarioContext ctx = r.context();
                    press.value = ctx.crew().tractorSwitch(tug.gunner(), TowScenario.slotOf(ctx, tug, cell),
                            TractorEmitterSwitch.ARM, true);
                    if (press.value.refusedLocally().isPresent()) {
                        throw new ScenarioException(press.value.describe());
                    }
                },
                r -> {
                    Optional<CommandAcknowledgement> drained = r.context().crew().drainOf(press.value);
                    if (drained.isPresent() && drained.orElseThrow().status() != CommandStatus.APPLIED) {
                        return StepOutcome.fail(press.value.describe() + " -> " + drained.orElseThrow().status());
                    }
                    if (sample(r.context(), tug, cell).filter(sample -> sample.phase() == TractorEmitterPhase.READY)
                            .isEmpty()) {
                        return StepOutcome.CONTINUE;
                    }
                    return done(r, tug + ": gunner arms " + which + "; it waits READY");
                },
                r -> r.context().crew().drainReport(press.value));
    }

    /** The gunner switches an emitter's auto re-latch on or off; the step waits for the press to be applied. */
    static ScenarioStep relatch(String label, CrewedShip tug, BlockCell cell, String which, boolean on) {
        ScenarioBuild.Holder<CrewAction> press = new ScenarioBuild.Holder<>();
        String words = which + "'s auto re-latch " + (on ? "on" : "off");
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label, tug + "'s gunner to switch " + words, 40,
                r -> {
                    ScenarioContext ctx = r.context();
                    press.value = ctx.crew().tractorSwitch(tug.gunner(), TowScenario.slotOf(ctx, tug, cell),
                            TractorEmitterSwitch.AUTO_RELATCH, on);
                    if (press.value.refusedLocally().isPresent()) {
                        throw new ScenarioException(press.value.describe());
                    }
                },
                r -> {
                    Optional<CommandAcknowledgement> drained = r.context().crew().drainOf(press.value);
                    if (drained.isEmpty()) {
                        return StepOutcome.CONTINUE;
                    }
                    if (drained.orElseThrow().status() != CommandStatus.APPLIED) {
                        return StepOutcome.fail(press.value.describe() + " -> " + drained.orElseThrow().status());
                    }
                    return done(r, tug + ": gunner switches " + words);
                },
                r -> r.context().crew().drainReport(press.value));
    }

    /**
     * The film's tow line, beat by beat: the Corvette runs at full thrust while E1 alone holds her at Manual, at
     * {@link #FILM_STRAIN_PERMILLE} and its auto re-latch off; it strains, warns and snaps, and nothing is called
     * before it does; the gunner sets E1 to full, the tractors to Auto group and E1's auto re-latch on, the group calls
     * the armed E2 for the warm lead, and both latch on one tick (plan 3.3 steps 4 and 5) and hold her for
     * {@link #BOTH_HOLD_TICKS}; then her pilot cuts her engine.
     */
    static ScenarioStep surge(String label, CrewedShip tug, CrewedShip corvette) {
        ScenarioBuild.Holder<CrewAction> forward = new ScenarioBuild.Holder<>();
        ScenarioBuild.Holder<CrewAction> full = new ScenarioBuild.Holder<>();
        ScenarioBuild.Holder<CrewAction> auto = new ScenarioBuild.Holder<>();
        ScenarioBuild.Holder<CrewAction> relatchOn = new ScenarioBuild.Holder<>();
        ScenarioBuild.Holder<Long> together = new ScenarioBuild.Holder<>();
        ScenarioBuild.Holder<Boolean> warned = new ScenarioBuild.Holder<>();
        ScenarioBuild.Holder<Boolean> snapped = new ScenarioBuild.Holder<>();
        ScenarioBuild.Holder<Boolean> called = new ScenarioBuild.Holder<>();
        ScenarioBuild.Holder<Long> firstHeld = new ScenarioBuild.Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label,
                corvette + " to run, E1 to strain and snap, and both of the " + tug + "'s bow beams to take her on one"
                        + " tick and hold her", 1_200,
                r -> {
                    forward.value = r.context().crew().helm(corvette.pilot(), HelmManeuvers.FORWARD);
                    if (forward.value.refusedLocally().isPresent()) {
                        throw new ScenarioException(forward.value.describe());
                    }
                    warned.value = false;
                    snapped.value = false;
                    called.value = false;
                    r.beat(corvette + ": pilot presses FORWARD and runs on her main engine");
                },
                r -> {
                    ScenarioContext ctx = r.context();
                    ShipKey target = corvette.ship(ctx).key();
                    Optional<TractorViews.Emitter> first = TowScenario.emitter(ctx, tug, E1);
                    Optional<TractorViews.Emitter> second = TowScenario.emitter(ctx, tug, E2);
                    if (first.isEmpty() || second.isEmpty()) {
                        return StepOutcome.fail(tug + " lost a bow emitter");
                    }
                    for (TractorViews.Emitter emitter : List.of(first.get(), second.get())) {
                        if (emitter.lastFault().filter(code -> code == TractorFaultCode.CANT_HOLD).isPresent()) {
                            return StepOutcome.fail(tug + "'s group gave up: CANT_HOLD");
                        }
                    }
                    boolean secondBusy = sample(ctx, tug, E2).filter(sample -> sample.phase()
                            != TractorEmitterPhase.READY).isPresent();
                    if (!snapped.value) {
                        if (secondBusy || second.get().link().isPresent()) {
                            return StepOutcome.fail("E2 was called before E1 let go");
                        }
                        Optional<TractorViews.Link> held = first.get().link();
                        if (!warned.value && held.filter(link -> link.strain()
                                >= link.strainLimit() * STRAIN_SHOT_FRACTION).isPresent()) {
                            warned.value = true;
                            r.beat(String.format(Locale.ROOT, "%s: E1 STRAIN WARNING (%.0f/%.0f)", tug,
                                    held.orElseThrow().strain(), held.orElseThrow().strainLimit()));
                        }
                        if (held.isEmpty() && first.get().lastFault()
                                .filter(code -> code == TractorFaultCode.OVERSTRAINED).isPresent()) {
                            if (!warned.value) {
                                return StepOutcome.fail("E1 snapped with no strain warning first");
                            }
                            snapped.value = true;
                            r.beat(String.format(Locale.ROOT, "%s: E1 SNAPPED OVERSTRAINED; %s runs, %.0f m off",
                                    tug, corvette, TowScenario.distance(r, tug, corvette)));
                            // E1 to full, Auto group, then E1's auto re-latch: drained in that order, the group
                            // finds the warm lead and calls E2 for her before the lead may reach again alone.
                            full.value = ctx.crew().tractorStrength(tug.gunner(), TowScenario.slotOf(ctx, tug, E1),
                                    FILM_HOLD_PERMILLE);
                            auto.value = ctx.crew().tractorAutoLevel(tug.gunner(), TractorAutoLevel.AUTO_GROUP);
                            relatchOn.value = ctx.crew().tractorSwitch(tug.gunner(), TowScenario.slotOf(ctx, tug, E1),
                                    TractorEmitterSwitch.AUTO_RELATCH, true);
                            r.beat(tug + ": gunner sets E1 to full strength, the tractors to AUTO GROUP and E1's auto"
                                    + " re-latch on");
                        }
                        return StepOutcome.CONTINUE;
                    }
                    if (!called.value && secondBusy) {
                        called.value = true;
                        r.beat(tug + ": the group calls E2 in to help");
                    }
                    boolean e1 = holds(first.get(), target);
                    boolean e2 = holds(second.get(), target);
                    if (firstHeld.value == null && (e1 || e2)) {
                        firstHeld.value = r.elapsedTicks();
                        if (!(e1 && e2)) {
                            return StepOutcome.fail("E1 and E2 did not latch on one tick (" + (e1 ? "E1" : "E2")
                                    + " came first)");
                        }
                    }
                    if (!(e1 && e2)) {
                        together.value = null;
                        return StepOutcome.CONTINUE;
                    }
                    if (together.value == null) {
                        together.value = r.elapsedTicks();
                        r.beat(String.format(Locale.ROOT, "%s: E1 and E2 latch on one tick and HOLD %s together, %.0f"
                                + " m off", tug, corvette, TowScenario.distance(r, tug, corvette)));
                    }
                    if (r.elapsedTicks() - together.value < BOTH_HOLD_TICKS) {
                        return StepOutcome.CONTINUE;
                    }
                    ctx.crew().helm(corvette.pilot(), HelmManeuvers.ALL_STOP);
                    r.beat(String.format(Locale.ROOT, "%s: two beams held her %.0f m off; pilot cuts her engine",
                            corvette, TowScenario.distance(r, tug, corvette)));
                    return StepOutcome.DONE;
                },
                r -> "E1 " + TowScenario.describe(r.context(), tug, E1) + "; E2 "
                        + TowScenario.describe(r.context(), tug, E2) + "; "
                        + r.context().crew().drainReport(forward.value)
                        + (auto.value == null ? "" : "; " + r.context().crew().drainReport(full.value) + "; "
                                + r.context().crew().drainReport(auto.value) + "; "
                                + r.context().crew().drainReport(relatchOn.value)));
    }

    /**
     * The gunner presses a master key; the step waits until every beam on the hull meets the condition, and fails as
     * soon as fewer than {@code beams} are on her.
     */
    static ScenarioStep all(String label, CrewedShip tug, CrewedShip target, TractorMode mode, int beams,
            java.util.function.Predicate<TractorViews.Link> condition, String words) {
        ScenarioBuild.Holder<CrewAction> press = new ScenarioBuild.Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label,
                tug + "'s gunner to press " + mode + " on every emitter and the beams to be " + words, 2_400,
                r -> {
                    press.value = r.context().crew().tractorAll(tug.gunner(), mode);
                    if (press.value.refusedLocally().isPresent()) {
                        throw new ScenarioException(press.value.describe());
                    }
                    r.beat(tug + ": gunner presses " + mode + " ALL EMITTERS");
                },
                r -> {
                    ScenarioContext ctx = r.context();
                    List<TractorViews.Link> on = linksOn(ctx, tug, target);
                    if (on.size() < beams) {
                        return StepOutcome.fail(tug + " holds " + on.size() + " of " + beams + " beams on " + target
                                + ": E1 " + TowScenario.describe(ctx, tug, E1) + "; E2 "
                                + TowScenario.describe(ctx, tug, E2));
                    }
                    if (!on.stream().allMatch(link -> condition.test(link))) {
                        return StepOutcome.CONTINUE;
                    }
                    r.beat(String.format(Locale.ROOT, "%s: %d beams %s, %.1f m", tug, on.size(), words,
                            on.get(0).beamLength()));
                    return StepOutcome.DONE;
                },
                r -> "E1 " + TowScenario.describe(r.context(), tug, E1) + "; E2 "
                        + TowScenario.describe(r.context(), tug, E2));
    }

    /** The gunner presses Release on every emitter; the step waits until the hull is free and the beams warm. */
    static ScenarioStep releaseAll(String label, CrewedShip tug, CrewedShip target) {
        ScenarioBuild.Holder<CrewAction> press = new ScenarioBuild.Holder<>();
        ScenarioBuild.Holder<List<BlockCell>> held = new ScenarioBuild.Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label, tug + " to let " + target + " go and go warm", 200,
                r -> {
                    held.value = new ArrayList<>();
                    for (BlockCell cell : List.of(E1, E2)) {
                        if (TowScenario.link(r.context(), tug, cell).isPresent()) {
                            held.value.add(cell);
                        }
                    }
                    press.value = r.context().crew().tractorAll(tug.gunner(), TractorMode.RELEASE);
                    r.beat(tug + ": gunner presses RELEASE ALL EMITTERS");
                },
                r -> {
                    ScenarioContext ctx = r.context();
                    if (!linksOn(ctx, tug, target).isEmpty()) {
                        return StepOutcome.CONTINUE;
                    }
                    for (BlockCell cell : held.value) {
                        if (sample(ctx, tug, cell).filter(s -> s.phase() == TractorEmitterPhase.WARM).isEmpty()) {
                            return StepOutcome.CONTINUE;
                        }
                    }
                    r.beat(String.format(Locale.ROOT, "%s: %s free; %d beams WARM", tug, target, held.value.size()));
                    return StepOutcome.DONE;
                },
                r -> "E1 " + sample(r.context(), tug, E1).map(TractorEmitterSample::phase).orElse(null) + ", E2 "
                        + sample(r.context(), tug, E2).map(TractorEmitterSample::phase).orElse(null));
    }

    /** After a push clears, the beam must stay off the hull: auto re-latch is off for Push. */
    static ScenarioStep noGrab(String label, CrewedShip tug, CrewedShip target) {
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label,
                tug + " not to grab " + target + " back for " + NO_GRAB_TICKS + " ticks", NO_GRAB_TICKS + 20,
                r -> sample(r.context(), tug, E1).ifPresent(s -> r.beat(tug + ": E1 " + s.phase() + " after the push")),
                r -> {
                    if (!linksOn(r.context(), tug, target).isEmpty()) {
                        return StepOutcome.fail(tug + " grabbed " + target + " back after the push");
                    }
                    if (r.stepElapsedTicks() < NO_GRAB_TICKS) {
                        return StepOutcome.CONTINUE;
                    }
                    r.beat(tug + ": " + target + " left drifting; no beam went back to her");
                    return StepOutcome.DONE;
                },
                r -> "links on " + target + ": " + linksOn(r.context(), tug, target).size());
    }

    /** The warm beam's window runs out and it closes and goes cold by itself. */
    static ScenarioStep closes(String label, CrewedShip tug) {
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label, tug + "'s E1 to close and go cold", 400, r -> { },
                r -> sample(r.context(), tug, E1).filter(s -> s.phase() == TractorEmitterPhase.COLD).isPresent()
                        ? done(r, tug + ": E1 closed and COLD")
                        : StepOutcome.CONTINUE,
                r -> "E1 " + sample(r.context(), tug, E1).map(TractorEmitterSample::phase).orElse(null));
    }

    // ------------------------------------------------------------------ reads

    private static StepOutcome done(ScenarioRun r, String beat) {
        r.beat(beat);
        return StepOutcome.DONE;
    }

    private static boolean holds(TractorViews.Emitter emitter, ShipKey target) {
        return emitter.link().filter(link -> link.target().equals(target)).isPresent();
    }

    static List<TractorViews.Link> linksOn(ScenarioContext ctx, CrewedShip tug, CrewedShip target) {
        ShipKey wanted = target.ship(ctx).key();
        return ctx.systems().tractors().emittersOf(tug.ship(ctx).key()).stream()
                .flatMap(emitter -> emitter.link().stream()).filter(link -> link.target().equals(wanted)).toList();
    }

    static Optional<TractorEmitterSample> sample(ScenarioContext ctx, CrewedShip side, BlockCell cell) {
        ScenarioShip ship = side.ship(ctx);
        BlockCell local = ship.local(cell);
        return ctx.systems().tractors().emitterSamples(ship.key(), ctx.systems().now()).stream()
                .filter(sample -> sample.cell().equals(local)).findFirst();
    }

    private static BlockRegion region(ScenarioRun r, int[] pad) {
        ArenaSite site = r.context().requireSite();
        return BlockRegion.between(site.cell(pad[0], 0, pad[1]), site.cell(pad[2], 0, pad[3]));
    }

    /**
     * The film's Tug: {@link TowScenario#tug()} with her bow emitter lifted a deck to {@link #E1} and a second on top
     * of it at {@link #E2}, both looking ahead, fed by a conduit under E1 and a riser behind them off the bow run.
     *
     * @return the blueprint, relative to the plate centre
     */
    public static Blueprint filmTug() {
        return filmTug(false);
    }

    /**
     * The film's Tug, and in space the tow's {@link TowScenario#spaceTug()} under her: the plain Tug's thrusters all
     * push fore and aft, so nothing aboard her could stop a pitch or a roll once ALL STOP had let a burn go.
     *
     * @param inSpace whether she is built in {@code voidcraft:space}
     * @return her blueprint
     */
    static Blueprint filmTug(boolean inSpace) {
        Blueprint ship = inSpace ? TowScenario.spaceTug() : TowScenario.tug();
        ship.set(TowScenario.TUG_BOW_EMITTER, PowerTypes.CONDUIT_BLOCK);
        ship.set(E1, TractorTypes.EMITTER_BLOCK, BlockFacing.SOUTH);
        ship.set(new BlockCell(0, 2, 6), PowerTypes.CONDUIT_BLOCK);
        ship.set(new BlockCell(0, 3, 6), PowerTypes.CONDUIT_BLOCK);
        ship.set(E2, TractorTypes.EMITTER_BLOCK, BlockFacing.SOUTH);
        return ship;
    }

    /**
     * Where the hull ahead and the pads stand, from the arena origin (the Tug's plate).
     *
     * @param aheadDz the hull ahead's plate, south of the origin
     * @param tugPad the Tug's pad: min x, min z, max x, max z
     * @param lanePad the lane ahead
     */
    record Layout(int aheadDz, int[] tugPad, int[] lanePad) {

        static Layout of(Film film) {
            CastHull ahead = film == Film.TOWLINE ? CastHull.CORVETTE : CastHull.DRONE;
            BlockRegion bounds = ahead.bounds();
            int aheadDz = E1.z() + GAP - bounds.min().z();
            int[] lane = {Math.min(-8, bounds.min().x() - 6), aheadDz + bounds.min().z() - 1,
                Math.max(8, bounds.max().x() + 6), aheadDz + LANE};
            int[] tug = {-12, -14, 12, lane[1] - 2};
            return new Layout(aheadDz, tug, lane);
        }
    }
}
