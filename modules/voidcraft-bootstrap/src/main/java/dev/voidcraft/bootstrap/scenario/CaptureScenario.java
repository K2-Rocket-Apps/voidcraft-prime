package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.adapter.fabric.bridge.HelmNavKeys;
import dev.voidcraft.application.damage.DamageClaim;
import dev.voidcraft.bootstrap.devcommand.DevCommandException;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterDiscoveryRules;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.hangar.HangarBayState;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorBehaviour;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorEmitterSwitch;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * {@code /voidcraftdev scenario capture}: a capital ship drops in over a running corvette, grabs it, turns
 * round and carries it off on a tether, and a carrier's bay beam brings her shuttle home (ADR-0081,
 * issue #289).
 *
 * <p>The <i>Endeavour</i> is refitted for the run ({@link #endeavour()}) with three tractor emitters in her keel,
 * all looking straight down, and a capital reactor core to feed them: a light emitter aft
 * ({@link #LIGHT_EMITTER}), a capital one amidships ({@link #CAPITAL_EMITTER}) and a second capital one
 * forward ({@link #SECOND_CAPITAL_EMITTER}); her assembler plate is taken off her keel, and she stands on her
 * skids. Round her stand:
 *
 * <ol>
 *   <li>the <i>Corvette</i> ahead, ballasted, crewed at its Helm. The Endeavour's pilot flies over it on
 *       the autopilot. The light beam holds it, it runs at full thrust and tears the light beam off
 *       {@code OVERSTRAINED}. The capital beam then latches the running corvette in TOW, the second
 *       capital beam joins it and their forces add, and the second lets go again, because a beam at her
 *       bow towing astern would swing her round. The pilot turns her round on the autopilot while the
 *       capital beam's tether pays out to {@value #TOW_LENGTH_METRES} m against the corvette's engine,
 *       takes up the tow a throttle step at a time, and flies her {@value #CARRY_METRES} m or more the other
 *       way. The corvette trails on the tether against its own engine, within
 *       {@value #TOW_TOLERANCE_PERCENT} % of the tow length the whole way, and RELEASE lets it go at once;
 *   <li>the <i>Bastion</i> off to port, shields up: the pilot hovers over it and the capital beam is
 *       refused {@code TARGET_SHIELDED}, because a beam does not reach through a holding face;
 *   <li>the <i>Tender</i> off to starboard launches her shuttle, and her bay's capital beam DOCKs it: the
 *       shuttle is lifted over the bay's lip and led to her dock cell, aligned with the bay, reported DOCKED,
 *       and recovered in the beam's hold.
 * </ol>
 *
 * <p>Every one of those outcomes is the production systems'. The scenario presses Tactical's tractor keys
 * through {@link ScriptedCrew#tractor}, sets tow lengths through {@link ScriptedCrew#tractorLength}, flies
 * the Helm through {@link ScriptedCrew#goTo} and {@link ScriptedCrew#helm}, and launches and recovers the
 * shuttle through {@link HangarService} as {@code /voidcraftdev hangar} does. It waits on committed links,
 * faults and frames, and decides nothing.
 */
public final class CaptureScenario implements ScenarioDefinition {

    static final String ENDEAVOUR = "Endeavour";
    static final String CORVETTE = "Corvette";
    static final String BASTION = "Bastion";
    static final String TENDER = HangarScenario.CARRIER;

    /**
     * The Endeavour's refit, plate-relative: every emitter looking down, in a line along her keel a metre to
     * port of the centre line, each under one of the trunk's cross branches, which feeds it. Off the centre
     * line because her ventral shield emitter and gravity generators stand on it at the keel's own level,
     * where a beam leaving fore or aft at a shallow angle would meet them ({@code OWN_HULL_OCCLUDED}); in one
     * line so all three boresights cross a hull running along it.
     */
    public static final BlockCell LIGHT_EMITTER = new BlockCell(1, 0, -4);
    public static final BlockCell CAPITAL_EMITTER = new BlockCell(1, 0, 4);
    public static final BlockCell SECOND_CAPITAL_EMITTER = new BlockCell(1, 0, 13);
    /**
     * The capital core that feeds them, set flush into the deck beside the trunk, inside her, where no beam
     * leaving the keel below can meet it: coolable at its whole 4,096 W, so it needs no #241 cap.
     */
    public static final BlockCell CAPITAL_CORE = new BlockCell(-1, 1, 8);

    /** Where each ship's plate stands, from the arena origin (the Endeavour's plate). */
    static final int CORVETTE_DZ = 45;
    static final int TENDER_DX = -60;
    static final int BASTION_DX = 34;
    static final int BASTION_DZ = -40;

    /** How far above the corvette's deck the light emitter hovers: about 15 m of beam to its ballast. */
    static final double HOVER_METRES = 20.0;

    /** How far off the corvette's centre line the light emitter may hover and still hold it on its boresight. */
    static final double HOVER_TOLERANCE_METRES = 1.5;

    /** The top of the Bastion, its dorsal emitter's cell, plate-relative. */
    static final BlockCell BASTION_TOP = ScenarioHulls.BASTION_DORSAL_EMITTER;

    /**
     * How far above the Bastion's top the capital emitter hovers: clear of its shield field, which stands 1.5 m
     * off its mast, so the field is on the beam's line rather than round the emitter (a line that starts inside a
     * field ignores it, ADR-0072 D8).
     */
    static final double BASTION_HOVER_METRES = 17.0;

    /** How far off the Bastion's centre the capital emitter may hover: the Bastion is thirteen cells wide. */
    static final double BASTION_TOLERANCE_METRES = 3.0;

    /**
     * The tether both capital beams pay out to. Long, because a TOW beam's spring is soft (ADR-0072: ω = 1 rad/s,
     * so {@code k = μ}) and the corvette's friction turns round when it stops being held and starts being
     * dragged: the pull steps up by twice its friction, {@code 2·0.31·10 m/s²·m}, which the spring alone meets
     * with {@code 2·0.31·10/ω² ≈ 6 m} of stretch until the load integral takes it up, whatever the corvette
     * weighs. A TOW tether is stiffer than a hold for this reason ({@link TractorBehaviour#TETHER_FREQUENCY_RATIO}),
     * and the step is then 2.7 m; on a 60 m tether that is under a twentieth of it, inside the tolerance with the
     * load integral's help or without it, as at a quarter timescale, where the integral runs four times slower
     * against the hulls.
     */
    public static final double TOW_LENGTH_METRES = 60.0;

    /** How far the corvette may stray from the tow length while it is carried, per cent. */
    public static final int TOW_TOLERANCE_PERCENT = 15;

    /** How far the Endeavour must turn from her heading with the corvette in tow, degrees. */
    public static final double TURN_DEGREES = 150.0;

    /** How far she must carry it after turning, metres. */
    public static final double CARRY_METRES = 100.0;

    /**
     * The throttle the pilot turns at while the tether pays out: her four main engines at 30 % pull about 3 MN,
     * less than the 3.7 MN the corvette resists being dragged with (its engine and its friction together).
     */
    static final int TURN_THROTTLE_PERCENT = 30;

    /**
     * How the pilot then takes up the tow: {@value #THROTTLE_STEP_PERCENT} % more throttle every
     * {@value #THROTTLE_STEP_TICKS} ticks, up to {@value #CARRY_THROTTLE_PERCENT} %, each step about 1 MN more
     * on the tether. The tether's spring is soft (ADR-0072: {@code k = μω²}, ω = 1), so it meets each step with
     * stretch until the load integral takes it up; taken up a step at a time, the corvette stays within the
     * tolerance, where her full throttle at once would have stretched it by the whole difference.
     */
    static final int THROTTLE_STEP_PERCENT = 10;

    /** How long each throttle step is given to be taken up, ticks. */
    static final int THROTTLE_STEP_TICKS = 200;

    /** The throttle she carries the corvette at: 6 MN against its 3.7 MN. */
    static final int CARRY_THROTTLE_PERCENT = 60;

    /**
     * How far from the corvette the pilot's Go To sends her for the carry: well past {@link #CARRY_METRES}, since
     * the corvette drags her toward it while she turns, and the carry is measured from where the turn ends.
     */
    static final double CARRY_LEG_METRES = 150.0;


    /** The target the Endeavour's four warp cores are capped at, as in the sandbox (#241). */
    static final int CORE_CAP_WATTS = SandboxScenario.STANDARD_CORE_CAP_WATTS;

    /** How often an emitter's engage is pressed again while the running corvette is not yet on its boresight. */
    static final int REPRESS_TICKS = 1;

    private final HangarService hangars;

    /**
     * @param hangars the server's hangar service, which the Tender's bays are registered with
     */
    public CaptureScenario(HangarService hangars) {
        this.hangars = Objects.requireNonNull(hangars, "hangars");
    }

    @Override
    public String id() {
        return "capture";
    }

    @Override
    public String title() {
        return "CAPTURE";
    }

    @Override
    public String summary() {
        return "the Endeavour, refitted with capital tractor beams, grabs a running corvette, turns round and carries"
                + " it off on a tether; a shield refuses a beam; the Tender's bay beam docks her shuttle";
    }

    @Override
    public ArenaPlan arena() {
        return new ArenaPlan(-82, 50, -95, 160, 48);
    }

    @Override
    public ArenaPlan arena(ScenarioRun run) {
        return Layout.of(Cast.of(run)).arena();
    }

    /** The capturer: the ship whose keel beams grab, turn with and carry the runner. */
    static final String CAPTURER_ROLE = "capturer";
    /** The runner the capturer grabs and carries off. */
    static final String CAPTURED_ROLE = "captured";
    /** The shielded hull whose dorsal face refuses a capital beam. */
    static final String SHIELDED_ROLE = "shielded";

    @Override
    public List<ScenarioRole> roles() {
        return List.of(
                new ScenarioRole(CAPTURER_ROLE, "Capturer", CastHull.options(CastHull.ENDEAVOUR, CastHull.STRAKE)),
                new ScenarioRole(CAPTURED_ROLE, "Captured", CastHull.options(CastHull.CORVETTE)),
                new ScenarioRole(SHIELDED_ROLE, "Shielded target", CastHull.options(CastHull.BASTION,
                        CastHull.HALCYON, CastHull.ENDEAVOUR, CastHull.STRAKE)));
    }

    @Override
    public List<ScenarioStep> script(ScenarioRun run) {
        Cast cast = Cast.of(run);
        CapturerFit fit = CapturerFit.of(cast.capturer());
        Layout layout = Layout.of(cast);
        List<String> names = cast.names();
        String capturerName = names.get(0);
        String capturedName = names.get(1);
        String shieldedName = names.get(2);
        CrewedShip endeavour = new CrewedShip(capturerName);
        CrewedShip corvette = new CrewedShip(capturedName);
        CrewedShip bastion = new CrewedShip(shieldedName);
        CrewedShip tender = new CrewedShip(TENDER);
        TowScenario.Tally tally = new TowScenario.Tally();
        Carry carry = new Carry();
        run.monitor(CombatSteps.narrator(endeavour));
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.survey());

        // Pads: one long lane the Endeavour stands on and the corvette runs down and is carried back along, the
        // Bastion's to port of it, and the Tender's pad and the apron astern of her shuttle bay.
        steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "lane", r -> region(r, layout.lane()[0],
                layout.lane()[1], layout.lane()[2], layout.lane()[3])));
        steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "bastion-pad", r -> region(r, layout.shieldedPad()[0],
                layout.shieldedPad()[1], layout.shieldedPad()[2], layout.shieldedPad()[3])));
        steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "tender-pad",
                r -> region(r, TENDER_DX - 15, -19, TENDER_DX + 9, 5)));
        steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "tender-apron",
                r -> region(r, TENDER_DX - 10, -44, TENDER_DX + 10, -20)));

        List<ScenarioStep> build = ScenarioBuild.ship(ScenarioLifecycle.SETUP, capturerName,
                r -> r.context().requireSite().cell(0, 1, 0),
                (r, ship) -> ship.plateCentre(), (r, ship) -> fit.blueprint(), fit.fitted());
        steps.add(build.get(0));
        steps.add(build.get(1));
        steps.add(trimPlate("endeavour-plate", endeavour, fit));
        steps.add(build.get(2));
        steps.addAll(ScenarioBuild.ship(ScenarioLifecycle.SETUP, capturedName,
                r -> r.context().requireSite().cell(0, 1, layout.corvetteDz()),
                (r, ship) -> ship.plateCentre(), (r, ship) -> corvette(), CastHull.CORVETTE.fitted()));
        steps.addAll(cast.shielded().build(bastion, SHIELDED_ROLE, layout.shieldedDx(), layout.shieldedDz(),
                cast.shielded().blueprint(), cast.shielded().fitted(), false));
        steps.addAll(ScenarioBuild.ship(ScenarioLifecycle.SETUP, TENDER,
                r -> r.context().requireSite().cell(TENDER_DX, 1, 0),
                (r, ship) -> ship.plateCentre(), (r, ship) -> TenderHull.blueprint(), HangarScenario.fitted()));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "bays", "register the Tender's hangar bays", r -> {
            ScenarioContext ctx = r.context();
            ScenarioShip carrier = ctx.ship(TENDER);
            ctx.resources().hold(TENDER + "'s hangar bays", () -> {
                List<String> failures = hangars.unregisterScope(ctx.scope());
                if (!failures.isEmpty()) {
                    throw new dev.voidcraft.application.scenario.ScenarioStageException(String.join("; ", failures));
                }
            });
            try {
                carry.shuttleBay = hangars.register(ctx.scope(), carrier.key(),
                        TenderHull.SHUTTLE_BAY.at(carrier.hullOrigin()));
                hangars.register(ctx.scope(), carrier.key(), TenderHull.POD_BAY.at(carrier.hullOrigin()));
            } catch (IllegalStateException refused) {
                throw new ScenarioException(refused.getMessage());
            }
        }));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "built", "announce the ships", r -> r.beat(capturerName
                + " refitted with three tractor emitters in her keel (light aft, capital amidships and forward) and a"
                + " capital core; " + capturedName + " ahead, " + shieldedName + " to port, " + TENDER
                + " to starboard")));

        steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, "endeavour-board", endeavour,
                EnumSet.of(CombatSteps.Station.HELM, CombatSteps.Station.TACTICAL, CombatSteps.Station.ENGINEERING)));
        steps.add(CombatSteps.capReactors(ScenarioLifecycle.SETUP, "endeavour-cores", endeavour, fit.capWatts()));
        steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, "corvette-board", corvette,
                EnumSet.of(CombatSteps.Station.HELM)));
        steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, "tender-board", tender,
                EnumSet.of(CombatSteps.Station.TACTICAL)));
        // Who may put a beam on whom is the damage policy's question (ADR-0072 D9): the two gunners own the
        // corvette and the Bastion for this run; the shuttle, once she is out, is granted to the Tender's.
        steps.add(CombatSteps.claims(ScenarioLifecycle.SETUP, "claims", List.of(corvette, bastion),
                List.of(endeavour, tender)));
        steps.add(ScenarioStep.await(ScenarioLifecycle.SETUP, "bastion-shields",
                "the " + shieldedName + "'s dorsal face, which a beam from above meets, to charge", 1_200,
                r -> dorsalUp(r.context(), bastion),
                r -> new ScenarioReadouts(r.context().systems()).shieldSummary(bastion.ship(r.context()).key())));
        steps.add(towLength("tow-lengths", endeavour, fit));
        steps.add(arm("arm-capitals", endeavour, fit));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "where", "say where to watch from", r -> {
            WorldPoint at = new ScenarioReadouts(r.context().systems()).frame(endeavour.ship(r.context()))
                    .map(ShipFrame::worldAnchor).orElse(WorldPoint.ORIGIN);
            r.beat(String.format(Locale.ROOT, "%s is at %.0f %.0f %.0f. Watch from about %.0f %.0f %.0f, off her"
                    + " port bow.", capturerName, at.x(), at.y(), at.z(), at.x() + 45, at.y() + 30, at.z() + 45));
        }));

        // 1. Over the corvette, and a light beam that cannot hold it.
        steps.add(approach("approach", endeavour, fit.light(), corvette, new BlockCell(0, 1, 0), HOVER_METRES,
                HOVER_TOLERANCE_METRES));
        steps.add(TowScenario.engage("light-hold", endeavour, fit.light(), "light", TractorMode.HOLD, corvette,
                TowScenario.Expect.latched(), tally));
        steps.add(run("corvette-runs", endeavour, fit, corvette, tally));

        // 2. A capital beam that can, and a second one whose force adds to it, and lets go again.
        steps.add(capture("capital-tow", endeavour, fit.capital(), "capital", corvette, carry));
        steps.add(capture("second-tow", endeavour, fit.secondCapital(), "second capital", corvette, carry));
        steps.add(adds("forces-add", endeavour, fit, corvette));
        steps.add(letGo("second-lets-go", endeavour, fit.secondCapital(), "second capital", corvette,
                "the capital beam holds the " + capturedName + " alone"));

        // 3. Round she turns, and off she goes with it.
        steps.add(carry("turn-and-carry", endeavour, fit, corvette, carry));
        steps.add(release("release", endeavour, fit, corvette));

        // 4. Not even a capital beam reaches through a holding face.
        steps.add(approach("bastion-approach", endeavour, fit.capital(), bastion, layout.shieldedTop(),
                BASTION_HOVER_METRES, BASTION_TOLERANCE_METRES));
        steps.add(TowScenario.engage("shield-refused", endeavour, fit.capital(), "capital", TractorMode.HOLD,
                bastion, TowScenario.Expect.refused(TractorFaultCode.TARGET_SHIELDED), tally));

        // 5. The shuttle comes home on the bay's beam.
        steps.add(launch("shuttle-launch", tender, carry));
        steps.add(dock("shuttle-dock", tender, carry));
        steps.add(recover("shuttle-recover", tender, carry));

        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "outcome", "tally the capture", r -> r.outcome(
                String.format(Locale.ROOT, "CAPTURE COMPLETE: the light beam broke OVERSTRAINED at %.0f m; two"
                        + " capital beams' forces added on the running %s, and one held it on a %.0f m tether through a"
                        + " %.0f degree turn and %.0f m (%.1f to %.1f m); %s refused TARGET_SHIELDED; the %s DOCKED"
                        + " %.2f m and %.1f degrees off her dock cell and was recovered", tally.brokeAtMetres,
                        capturedName, TOW_LENGTH_METRES,
                        carry.turnedDegrees, carry.travelledMetres, carry.shortestMetres, carry.longestMetres,
                        shieldedName, HangarCraft.SHUTTLE.name(), carry.dockedMetres, carry.dockedDegrees))));
        return steps;
    }

    // ------------------------------------------------------------------ the Endeavour's refit

    /**
     * The Endeavour with the capture refit: {@link EndeavourHull#blueprint()} with three tractor emitters set
     * into her keel under the trunk's cross branches, each touching one, so the trunk feeds them, and a
     * capital core in her deck beside the trunk, which it feeds. The keel cells were empty and the deck cell
     * was plating; nothing else of hers moves.
     *
     * @return the blueprint, relative to the plate centre
     */
    public static Blueprint endeavour() {
        Blueprint ship = EndeavourHull.blueprint();
        ship.set(LIGHT_EMITTER, TractorTypes.EMITTER_LIGHT_BLOCK, BlockFacing.DOWN);
        ship.set(CAPITAL_EMITTER, TractorTypes.EMITTER_CAPITAL_BLOCK, BlockFacing.DOWN);
        ship.set(SECOND_CAPITAL_EMITTER, TractorTypes.EMITTER_CAPITAL_BLOCK, BlockFacing.DOWN);
        ship.set(CAPITAL_CORE, GradedBlocks.variant(PowerTypes.REACTOR_CORE_BLOCK, ComponentGrade.CAPITAL));
        return ship;
    }

    /**
     * The runner: {@link TowScenario#corvette()} with two courses of stone ballast over its deck amidships and
     * its Helm console moved on top of them. Weighed as Valkyrien Skies weighs it (stone 2,500 kg, every other
     * block 1,000 kg) it is about 395 t, and on ice its 2.5 MN main engine out-pulls its friction
     * ({@code 0.31 × 10 m/s² × 395 t ≈ 1.2 MN}) by about 1.3 MN: more than a light beam's 0.5 MN, so the
     * light beam overstrains, and slow enough off the mark (about 3 m/s²) that a beam looking straight down
     * can still catch it running. Dragged the other way it resists with its engine and its friction together,
     * about 3.7 MN: under a third of a capital beam's 12 MN, which it can hold for as long as it likes without
     * heating (a sustained 4.4 MN tripped one in a minute). The ballast stands clear of the engine's and the bow
     * thrusters' exhausts.
     *
     * @return the blueprint, relative to the plate centre
     */
    public static Blueprint corvette() {
        Blueprint ship = TowScenario.corvette();
        ship.fill(new BlockCell(-2, 2, -3), new BlockCell(2, 3, 3), ScenarioHulls.STONE);
        ship.set(new BlockCell(0, 4, 0), ScenarioHulls.HELM_CONSOLE);
        return ship;
    }

    /**
     * The Strake's capture refit (ADR-0138), plate-relative: three emitters looking down a cell under her keel, a metre
     * to port of her centre line, in one line along it — light aft, capital at her waist, second capital forward —
     * each under a keel cell turned to conduit, which joins a cross branch of the spine above it, six metres apart as
     * the Endeavour's are about nine, so both capital tethers are about as long on a hull running under them. Under
     * the keel rather than in it: her keel is solid plating, so a beam leaving a cell set into it at a tether's
     * shallow angle would meet the keel's next cell ({@code OWN_HULL_OCCLUDED}), where the Endeavour's keel layer is
     * open. (Set at her centre of mass, about {@code z = -6}, the capital beam held the corvette so squarely astern
     * of her pivot that she could not finish her turn against it.)
     */
    public static final BlockCell STRAKE_LIGHT_EMITTER = new BlockCell(1, -1, -2);
    public static final BlockCell STRAKE_CAPITAL_EMITTER = new BlockCell(1, -1, 4);
    public static final BlockCell STRAKE_SECOND_CAPITAL_EMITTER = new BlockCell(1, -1, 10);
    /** The capital core that feeds them, in her deck beside the spine. */
    public static final BlockCell STRAKE_CAPITAL_CORE = new BlockCell(1, 1, 0);

    /** The force the Endeavour's turning throttle pulls with: her four 2.5 MN main engines at 30 %. */
    static final double TURN_FORCE_NEWTONS = 3.0e6;
    /** The force her carrying throttle pulls with: 60 %. */
    static final double CARRY_FORCE_NEWTONS = 6.0e6;
    /**
     * How far the corvette may stray from the tow length while the Strake carries it, per cent. Her hull is about four
     * times the Endeavour's, and through the same turn and carry, at the same forces, her tether ran 60.2 to 69.4 m:
     * a sixth over, where the Endeavour's stays inside {@value #TOW_TOLERANCE_PERCENT} %.
     */
    static final int STRAKE_TOW_TOLERANCE_PERCENT = 20;

    /** The force each of her throttle steps adds to the tether: 10 %. */
    static final double STEP_FORCE_NEWTONS = 1.0e6;

    /**
     * The Strake with the capture refit: {@link StrakeHull#blueprint()} with three tractor emitters hung under her
     * keel, the keel cell over each turned to conduit, and a capital core in her deck beside the spine.
     *
     * @return the blueprint, relative to the plate centre
     */
    public static Blueprint strake() {
        Blueprint ship = StrakeHull.blueprint();
        for (BlockCell emitter : List.of(STRAKE_LIGHT_EMITTER, STRAKE_CAPITAL_EMITTER, STRAKE_SECOND_CAPITAL_EMITTER)) {
            ship.set(emitter.offset(0, 1, 0), PowerTypes.CONDUIT_BLOCK);
        }
        ship.set(STRAKE_LIGHT_EMITTER, TractorTypes.EMITTER_LIGHT_BLOCK, BlockFacing.DOWN);
        ship.set(STRAKE_CAPITAL_EMITTER, TractorTypes.EMITTER_CAPITAL_BLOCK, BlockFacing.DOWN);
        ship.set(STRAKE_SECOND_CAPITAL_EMITTER, TractorTypes.EMITTER_CAPITAL_BLOCK, BlockFacing.DOWN);
        ship.set(STRAKE_CAPITAL_CORE, GradedBlocks.variant(PowerTypes.REACTOR_CORE_BLOCK, ComponentGrade.CAPITAL));
        return ship;
    }

    /**
     * The throttle that makes a ship's main engines pull with a force: the Endeavour's turn and carry pull with fixed
     * forces against the corvette's resistance, so a capturer with more engines opens them less.
     *
     * @param forceNewtons the force wanted
     * @param mainEngines how many main engines she has
     * @return the throttle, per cent, 1..100
     */
    static int throttleFor(double forceNewtons, int mainEngines) {
        double thrust = mainEngines * ThrusterDiscoveryRules.MAIN_ENGINE_MAX_THRUST_NEWTONS;
        return (int) Math.max(1, Math.min(100, Math.round(100.0 * forceNewtons / thrust)));
    }

    // ------------------------------------------------------------------ the cast (ADR-0138)

    /**
     * The hull in each of the capture's roles. The Tender is not cast: she is the only hull whose bays are
     * registered with the hangar service, and the dock is hers.
     *
     * @param capturer the hull whose keel beams grab and carry the runner
     * @param captured the runner
     * @param shielded the shielded hull to port
     */
    record Cast(CastHull capturer, CastHull captured, CastHull shielded) {

        /** The capture as it was written: the Endeavour, the Corvette and the Bastion. */
        static final Cast DEFAULT = new Cast(CastHull.ENDEAVOUR, CastHull.CORVETTE, CastHull.BASTION);

        static Cast of(ScenarioRun run) {
            return new Cast(CastHull.cast(run, CAPTURER_ROLE, DEFAULT.capturer()),
                    CastHull.cast(run, CAPTURED_ROLE, DEFAULT.captured()),
                    CastHull.cast(run, SHIELDED_ROLE, DEFAULT.shielded()));
        }

        /** @return each hull's name in the run, in role order */
        List<String> names() {
            return CastHull.names(List.of(capturer, captured, shielded));
        }
    }

    /**
     * The capturer as the capture builds it.
     *
     * @param light the light emitter, plate-relative, looking down
     * @param capital the capital emitter at her waist
     * @param secondCapital the second capital emitter, forward
     * @param blueprint her blocks, refitted
     * @param fitted what discovery must author on her
     * @param turnThrottle the throttle she turns at while the tether pays out
     * @param carryThrottle the throttle she carries at
     * @param throttleStep how much more throttle she takes up the tow with at each step
     * @param towTolerance how far the runner may stray from the tow length while she carries it, per cent
     * @param capWatts the cap her engineer puts on her standard cores (#241)
     */
    record CapturerFit(BlockCell light, BlockCell capital, BlockCell secondCapital, Blueprint blueprint,
            ScenarioBuild.Fitted fitted, int turnThrottle, int carryThrottle, int throttleStep, int towTolerance,
            int capWatts) {

        static CapturerFit of(CastHull capturer) {
            return switch (capturer) {
                case ENDEAVOUR -> new CapturerFit(LIGHT_EMITTER, CAPITAL_EMITTER, SECOND_CAPITAL_EMITTER, endeavour(),
                        CaptureScenario.fitted(), TURN_THROTTLE_PERCENT, CARRY_THROTTLE_PERCENT, THROTTLE_STEP_PERCENT,
                        TOW_TOLERANCE_PERCENT, CORE_CAP_WATTS);
                case STRAKE -> new CapturerFit(STRAKE_LIGHT_EMITTER, STRAKE_CAPITAL_EMITTER,
                        STRAKE_SECOND_CAPITAL_EMITTER, strake(),
                        CastHull.plus(CastHull.plus(StrakeHull.fitted(), TractorTypes.EMITTER, 3),
                                PowerTypes.GENERATOR, 1),
                        throttleFor(TURN_FORCE_NEWTONS, StrakeHull.MAIN_ENGINES.size()),
                        throttleFor(CARRY_FORCE_NEWTONS, StrakeHull.MAIN_ENGINES.size()),
                        throttleFor(STEP_FORCE_NEWTONS, StrakeHull.MAIN_ENGINES.size()), STRAKE_TOW_TOLERANCE_PERCENT,
                        SandboxScenario.STRAKE_CORE_CAP_WATTS);
                default -> throw new ScenarioException(capturer.shipName() + " has no capture refit");
            };
        }
    }

    /**
     * Where each ship and pad stands, from the arena origin (the capturer's plate). Every distance is the one the
     * capture was written with, widened only as far as a larger hull needs, so the default cast lays out exactly as
     * before.
     *
     * @param corvetteDz the runner's plate, south of the origin
     * @param lane the lane the capturer stands on and the runner runs down: min x, min z, max x, max z
     * @param shieldedDx the shielded hull's plate, east of the origin
     * @param shieldedDz the shielded hull's plate, south of the origin
     * @param shieldedPad its pad
     * @param shieldedTop the cell of it the capital emitter hovers over, plate-relative
     * @param height the arena's height
     */
    record Layout(int corvetteDz, int[] lane, int shieldedDx, int shieldedDz, int[] shieldedPad,
            BlockCell shieldedTop, int height) {

        static Layout of(Cast cast) {
            BlockRegion capturer = CastHull.boundsOf(CapturerFit.of(cast.capturer()).blueprint());
            BlockRegion shielded = cast.shielded().bounds();
            int laneHalf = Math.max(14, Math.max(-capturer.min().x(), capturer.max().x()) + 1);
            int corvetteDz = Math.max(CORVETTE_DZ, capturer.max().z() + 19);
            int[] lane = {-laneHalf, -90 - (corvetteDz - CORVETTE_DZ), laneHalf, corvetteDz + 113};
            int shieldedDx = Math.max(BASTION_DX, laneHalf + 3 + Math.max(10, 3 - shielded.min().x()));
            int[] shieldedPad = {shieldedDx + Math.min(-10, shielded.min().x() - 3),
                BASTION_DZ + Math.min(-11, shielded.min().z() - 3), shieldedDx + Math.max(10, shielded.max().x() + 3),
                BASTION_DZ + Math.max(11, shielded.max().z() + 3)};
            BlockCell top = cast.shielded() == CastHull.BASTION ? BASTION_TOP : topOf(cast.shielded().blueprint());
            int height = Math.max(48, top.y() + (int) BASTION_HOVER_METRES + capturer.max().y() - capturer.min().y()
                    + 8);
            return new Layout(corvetteDz, lane, shieldedDx, BASTION_DZ, shieldedPad, top, height);
        }

        /** @return the room every pad and the hover over the shielded hull need */
        ArenaPlan arena() {
            return new ArenaPlan(Math.min(-82, lane[0] - 7), Math.max(50, shieldedPad[2] + 6),
                    Math.min(-95, Math.min(lane[1], shieldedPad[1]) - 5), Math.max(160, lane[3] + 2), height);
        }

        /** The highest cell of a hull, nearest its centre line. */
        private static BlockCell topOf(Blueprint blueprint) {
            BlockCell best = null;
            for (BlockCell cell : blueprint.blocks().keySet()) {
                if (best == null || cell.y() > best.y() || cell.y() == best.y()
                        && cell.x() * cell.x() + cell.z() * cell.z() < best.x() * best.x() + best.z() * best.z()) {
                    best = cell;
                }
            }
            return best;
        }
    }

    /** The sandbox's fitting, with the refit's core and three emitters. */
    static ScenarioBuild.Fitted fitted() {
        ScenarioBuild.Fitted base = SandboxScenario.fitted();
        Map<ComponentTypeId, Integer> components = new LinkedHashMap<>(base.components());
        components.put(PowerTypes.GENERATOR, EndeavourHull.WARP_CORE.size() + 1);
        components.put(TractorTypes.EMITTER, 3);
        return new ScenarioBuild.Fitted(components, base.stations());
    }

    // ------------------------------------------------------------------ steps

    /**
     * Takes the assembler plate's stone off the Endeavour's keel, as a hangar trims a launched craft's plate:
     * she stands on her landing skids, and a beam leaving her keel at a shallow angle would otherwise meet her
     * own plate ({@code OWN_HULL_OCCLUDED}). Every cell of the plate her blueprint does not use is removed.
     */
    static ScenarioStep trimPlate(String label, CrewedShip side, CapturerFit fit) {
        return new ScenarioStep(label, "the " + side + "'s assembler plate to be taken off her keel",
                ScenarioLifecycle.SETUP, 200, r -> { },
                r -> {
                    ScenarioContext ctx = r.context();
                    ScenarioShip ship = side.ship(ctx);
                    Optional<ShipHandle> handle = ship.handle(ctx.systems().directory());
                    if (handle.isEmpty()) {
                        return StepOutcome.CONTINUE;
                    }
                    BlockCell centre = ship.plateCentre();
                    int half = HangarCraft.PLATE_HALF;
                    var samples = ctx.systems().blocks().sampleRegion(handle.orElseThrow(),
                            BlockRegion.between(centre.offset(-half, 0, -half), centre.offset(half, 0, half)));
                    if (!samples.isAvailable()) {
                        return samples.fault().orElseThrow().code() == FaultCode.REGION_NOT_RESIDENT
                                ? StepOutcome.CONTINUE
                                : StepOutcome.fail("her plate cannot be read: " + samples.fault().orElseThrow().code());
                    }
                    Set<BlockCell> used = fit.blueprint().blocks().keySet();
                    List<BlockMutation> removals = new ArrayList<>();
                    for (BlockSample sample : samples.orElseThrow()) {
                        BlockCell relative = new BlockCell(sample.cell().x() - centre.x(), 0,
                                sample.cell().z() - centre.z());
                        if (!used.contains(relative) && !BlockTypeId.AIR.equals(sample.type())) {
                            removals.add(new BlockMutation.RemoveBlock(sample.cell()));
                        }
                    }
                    if (!removals.isEmpty()) {
                        var committed = ctx.systems().blocks().commit(new BlockMutationPlan(handle.orElseThrow(),
                                new PlanId(ScenarioBuild.PLAN_ID - 3L * HangarService.RUN_BASE - ctx.runNumber()),
                                removals));
                        if (!committed.isAvailable()) {
                            FaultCode code = committed.fault().orElseThrow().code();
                            return code == FaultCode.REGION_NOT_RESIDENT ? StepOutcome.CONTINUE
                                    : StepOutcome.fail("her plate was refused: " + code);
                        }
                    }
                    r.note(side + ": " + removals.size() + " assembler plate cells taken off her keel");
                    return StepOutcome.DONE;
                },
                r -> "her plate's cells were never resident", true);
    }

    /** The gunner presses RELEASE on one emitter, and the step waits for it to let go {@code RELEASED_BY_CREW}. */
    static ScenarioStep letGo(String label, CrewedShip side, BlockCell cell, String which, CrewedShip target,
            String after) {
        ScenarioBuild.Holder<CrewAction> press = new ScenarioBuild.Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label, side + "'s gunner to release the " + which + " beam",
                200,
                r -> {
                    ScenarioContext ctx = r.context();
                    press.value = ctx.crew().tractor(side.gunner(), TowScenario.slotOf(ctx, side, cell),
                            TractorMode.RELEASE);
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
                        return StepOutcome.fail(press.value.describe() + " -> " + drained.orElseThrow().status());
                    }
                    TractorViews.Emitter emitter = TowScenario.emitter(ctx, side, cell).orElse(null);
                    if (emitter == null) {
                        return StepOutcome.fail(side + "'s " + which + " emitter is gone");
                    }
                    if (emitter.link().isPresent()) {
                        return StepOutcome.fail("RELEASE was drained and the " + which + " beam still holds: "
                                + TowScenario.describe(ctx, side, cell));
                    }
                    if (!emitter.lastFault().equals(Optional.of(TractorFaultCode.RELEASED_BY_CREW))) {
                        return StepOutcome.fail("the " + which + " beam ended " + emitter.lastFault()
                                + ", not RELEASED_BY_CREW");
                    }
                    r.beat(side + ": gunner presses RELEASE - " + which + " beam LET GO RELEASED_BY_CREW; " + after);
                    return StepOutcome.DONE;
                },
                r -> TowScenario.describe(r.context(), side, cell) + "; "
                        + r.context().crew().drainReport(press.value));
    }

    /**
     * Tractor v2: the gunner arms both capital beams before the run, so each waits READY and a catch needs only the
     * charge. A capital beam from cold takes four seconds, and a running corvette is gone by then.
     */
    static ScenarioStep arm(String label, CrewedShip side, CapturerFit fit) {
        ScenarioBuild.Holder<List<CrewAction>> presses = new ScenarioBuild.Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.SETUP, label,
                side + "'s gunner to set her tractors to Manual, arm both capital beams and see them READY", 400,
                r -> {
                    ScenarioContext ctx = r.context();
                    presses.value = new ArrayList<>();
                    // Tractor v2: this scene is played key by key. At Auto group her armed capitals would answer
                    // the light beam's strain by themselves, and the light beam's break is the scene's first beat.
                    CrewAction manual = ctx.crew().tractorAutoLevel(side.gunner(), TractorAutoLevel.MANUAL);
                    if (manual.refusedLocally().isPresent()) {
                        throw new ScenarioException(manual.describe());
                    }
                    presses.value.add(manual);
                    for (BlockCell cell : List.of(fit.capital(), fit.secondCapital())) {
                        CrewAction press = ctx.crew().tractorSwitch(side.gunner(), TowScenario.slotOf(ctx, side, cell),
                                TractorEmitterSwitch.ARM, true);
                        if (press.refusedLocally().isPresent()) {
                            throw new ScenarioException(press.describe());
                        }
                        presses.value.add(press);
                    }
                },
                r -> {
                    ScenarioContext ctx = r.context();
                    for (CrewAction press : presses.value) {
                        Optional<CommandAcknowledgement> drained = ctx.crew().drainOf(press);
                        if (drained.isEmpty()) {
                            return StepOutcome.CONTINUE;
                        }
                        if (drained.orElseThrow().status() != CommandStatus.APPLIED) {
                            return StepOutcome.fail(press.describe() + " -> " + drained.orElseThrow().status());
                        }
                    }
                    for (BlockCell cell : List.of(fit.capital(), fit.secondCapital())) {
                        if (TowScenario.emitter(ctx, side, cell).map(TractorViews.Emitter::phase)
                                .filter(TractorEmitterPhase.READY::equals).isEmpty()) {
                            return StepOutcome.CONTINUE;
                        }
                    }
                    r.beat(side + ": gunner sets her tractors to Manual and arms both capital beams; they wait READY");
                    return StepOutcome.DONE;
                },
                r -> presses.value == null ? "no press was made" : presses.value.stream()
                        .map(press -> r.context().crew().drainReport(press)).toList().toString());
    }

    /** The Endeavour's gunner sets both capital emitters' tow length, and the step waits for both to carry it. */
    static ScenarioStep towLength(String label, CrewedShip side, CapturerFit fit) {
        ScenarioBuild.Holder<List<CrewAction>> presses = new ScenarioBuild.Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.SETUP, label,
                side + "'s gunner to set both capital beams' tow length to " + TOW_LENGTH_METRES + " m", 200,
                r -> {
                    ScenarioContext ctx = r.context();
                    presses.value = new ArrayList<>();
                    for (BlockCell cell : List.of(fit.capital(), fit.secondCapital())) {
                        CrewAction press = ctx.crew().tractorLength(side.gunner(), TowScenario.slotOf(ctx, side, cell),
                                TOW_LENGTH_METRES);
                        if (press.refusedLocally().isPresent()) {
                            throw new ScenarioException(press.describe());
                        }
                        presses.value.add(press);
                    }
                },
                r -> {
                    ScenarioContext ctx = r.context();
                    for (CrewAction press : presses.value) {
                        Optional<CommandAcknowledgement> drained = ctx.crew().drainOf(press);
                        if (drained.isEmpty()) {
                            return StepOutcome.CONTINUE;
                        }
                        if (drained.orElseThrow().status() != CommandStatus.APPLIED) {
                            return StepOutcome.fail(press.describe() + " -> " + drained.orElseThrow().status());
                        }
                    }
                    for (BlockCell cell : List.of(fit.capital(), fit.secondCapital())) {
                        if (TowScenario.emitter(ctx, side, cell).map(TractorViews.Emitter::towLengthSetting)
                                .filter(length -> Math.abs(length - TOW_LENGTH_METRES) < 1e-6).isEmpty()) {
                            return StepOutcome.CONTINUE;
                        }
                    }
                    r.beat(String.format(Locale.ROOT, "%s: gunner sets both capital beams' tow length to %.0f m", side,
                            TOW_LENGTH_METRES));
                    return StepOutcome.DONE;
                },
                r -> presses.value == null ? "no press was made" : presses.value.stream()
                        .map(press -> r.context().crew().drainReport(press)).toList().toString());
    }

    /**
     * The Endeavour's pilot presses Go To for the point that puts one of her emitters a height over a cell of
     * another hull, and the step waits until she hangs there, steady and square over it.
     *
     * @param emitter which of her emitters, plate-relative
     * @param top the target's cell to hover over, plate-relative; the height is from its top face
     * @param height how far over it
     * @param tolerance how far off it, horizontally, still counts
     */
    static ScenarioStep approach(String label, CrewedShip side, BlockCell emitter, CrewedShip target, BlockCell top,
            double height, double tolerance) {
        ScenarioBuild.Holder<CrewAction> go = new ScenarioBuild.Holder<>();
        ScenarioBuild.Holder<Integer> steady = new ScenarioBuild.Holder<>();
        ScenarioBuild.Holder<Integer> stalled = new ScenarioBuild.Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label,
                side + "'s pilot to fly her over the " + target + " on the autopilot", ScenarioStep.MAX_TIMEOUT_TICKS,
                r -> {
                    go.value = pressOver(r, side, emitter, target, top, height);
                    steady.value = 0;
                    stalled.value = 0;
                },
                r -> {
                    ScenarioContext ctx = r.context();
                    Optional<CommandAcknowledgement> drained = ctx.crew().drainOf(go.value);
                    if (drained.isEmpty()) {
                        return StepOutcome.CONTINUE;
                    }
                    if (drained.orElseThrow().status() != CommandStatus.APPLIED) {
                        return StepOutcome.fail(go.value.describe() + " -> " + drained.orElseThrow().status());
                    }
                    ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
                    double[] off = offset(ctx, read, side, emitter, target, top);
                    boolean resting = read.speed(side.ship(ctx)) < 0.3;
                    boolean over = Math.hypot(off[0], off[2]) <= tolerance
                            && Math.abs(off[1] - height) <= 1.5 && resting;
                    steady.value = over ? steady.value + 1 : 0;
                    // The waypoint puts her anchor where it puts her emitter over the target as she was heading at
                    // the press; a hull that turns on the way, with its emitter far from its anchor, comes to rest
                    // with the emitter off it, and is sent again from where she rests (ADR-0138).
                    stalled.value = resting && !over ? stalled.value + 1 : 0;
                    if (stalled.value >= REAIM_TICKS) {
                        go.value = pressOver(r, side, emitter, target, top, height);
                        stalled.value = 0;
                        return StepOutcome.CONTINUE;
                    }
                    if (steady.value < 20) {
                        return StepOutcome.CONTINUE;
                    }
                    r.beat(String.format(Locale.ROOT, "%s: hovering over the %s, her emitter %.1f m above it and %.1f m"
                            + " off its centre", side, target, off[1], Math.hypot(off[0], off[2])));
                    return StepOutcome.DONE;
                },
                r -> {
                    ScenarioContext ctx = r.context();
                    ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
                    double[] off = offset(ctx, read, side, emitter, target, top);
                    return String.format(Locale.ROOT, "emitter %.1f m across, %.1f m up, %.1f m along from the %s at"
                                    + " %.2f m/s; %s", off[0], off[1], off[2], target, read.speed(side.ship(ctx)),
                            ctx.crew().drainReport(go.value));
                });
    }

    /** How long a capturer rests off her target before her pilot presses Go To again from where she is. */
    static final int REAIM_TICKS = 40;

    /** The pilot presses Go To for the point that puts her emitter the height over the target's cell. */
    private static CrewAction pressOver(ScenarioRun r, CrewedShip side, BlockCell emitter, CrewedShip target,
            BlockCell top, double height) {
        ScenarioContext ctx = r.context();
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        WorldPoint deck = topOf(ctx, read, target, top);
        ShipFrame frame = read.frame(side.ship(ctx))
                .orElseThrow(() -> new ScenarioException(side + " has no readable frame"));
        WorldPoint beam = read.world(side.ship(ctx), side.ship(ctx).local(emitter)).orElseThrow();
        WorldVector toAnchor = frame.worldAnchor().minus(beam);
        WorldPoint waypoint = new WorldPoint(deck.x() + toAnchor.x(), deck.y() + height + toAnchor.y(),
                deck.z() + toAnchor.z());
        CrewAction press = ctx.crew().goTo(side.pilot(), waypoint);
        if (press.refusedLocally().isPresent()) {
            throw new ScenarioException(press.describe());
        }
        r.beat(String.format(Locale.ROOT, "%s: pilot presses GO TO %.0f %.0f %.0f, over the %s", side,
                waypoint.x(), waypoint.y(), waypoint.z(), target));
        return press;
    }

    /**
     * The corvette's pilot runs at full thrust while the light beam holds it, until the beam is torn off, and
     * keeps running.
     */
    static ScenarioStep run(String label, CrewedShip side, CapturerFit fit, CrewedShip target,
            TowScenario.Tally tally) {
        ScenarioBuild.Holder<CrewAction> forward = new ScenarioBuild.Holder<>();
        ScenarioBuild.Holder<Long> pressedAt = new ScenarioBuild.Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label,
                target + "'s pilot to run at full thrust until the light beam gives", 1_200,
                r -> {
                    ScenarioContext ctx = r.context();
                    pressedAt.value = ctx.systems().now().tick();
                    forward.value = ctx.crew().helm(target.pilot(), HelmManeuvers.FORWARD);
                    if (forward.value.refusedLocally().isPresent()) {
                        throw new ScenarioException(forward.value.describe());
                    }
                    r.beat(target + ": pilot presses FORWARD and runs");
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
                    TractorViews.Emitter light = TowScenario.emitter(ctx, side, fit.light()).orElse(null);
                    if (light == null) {
                        return StepOutcome.fail(side + "'s light emitter is gone");
                    }
                    if (light.link().isPresent()) {
                        return StepOutcome.CONTINUE;
                    }
                    Optional<TractorFaultCode> code = light.lastFault()
                            .filter(fault -> light.lastFaultTick() >= pressedAt.value);
                    if (code.isEmpty()) {
                        return StepOutcome.CONTINUE;
                    }
                    if (code.orElseThrow() != TractorFaultCode.OVERSTRAINED) {
                        return StepOutcome.fail(side + "'s light beam ended " + code.orElseThrow()
                                + " where the running corvette should have overstrained it");
                    }
                    tally.brokeAtMetres = TowScenario.distance(r, side, target);
                    r.beat(String.format(Locale.ROOT, "%s: light beam BROKE OVERSTRAINED - the %s tore free at %.0f m"
                            + " and runs on at %.1f m/s", side, target, tally.brokeAtMetres,
                            new ScenarioReadouts(ctx.systems()).speed(target.ship(ctx))));
                    return StepOutcome.DONE;
                },
                r -> TowScenario.describe(r.context(), side, fit.light()) + "; "
                        + r.context().crew().drainReport(forward.value));
    }

    /**
     * The gunner presses TOW on one emitter, again every tick the boresight finds no hull, until it latches
     * the running corvette: a beam looking straight down catches a hull running under it.
     */
    static ScenarioStep capture(String label, CrewedShip side, BlockCell cell, String which, CrewedShip target,
            Carry carry) {
        ScenarioBuild.Holder<Long> lastPress = new ScenarioBuild.Holder<>();
        ScenarioBuild.Holder<Integer> presses = new ScenarioBuild.Holder<>();
        ScenarioBuild.Holder<CrewAction> press = new ScenarioBuild.Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label,
                side + "'s gunner to catch the running " + target + " on the " + which + " beam in TOW", 400,
                r -> {
                    lastPress.value = Long.MIN_VALUE / 2;
                    presses.value = 0;
                },
                r -> {
                    ScenarioContext ctx = r.context();
                    TractorViews.Emitter emitter = TowScenario.emitter(ctx, side, cell).orElse(null);
                    if (emitter == null) {
                        return StepOutcome.fail(side + "'s " + which + " emitter is gone");
                    }
                    Optional<TractorViews.Link> link = emitter.link();
                    if (link.isPresent()) {
                        if (!link.get().target().equals(target.ship(ctx).key())) {
                            return StepOutcome.fail(side + "'s " + which + " beam latched the wrong hull: "
                                    + link.get().target());
                        }
                        if (link.get().mode() != TractorMode.TOW) {
                            return StepOutcome.fail(side + "'s " + which + " beam latched in " + link.get().mode());
                        }
                        r.beat(String.format(Locale.ROOT, "%s: %s beam TOW LATCHED the running %s at %.1f m (%d"
                                        + " presses, the %s at %.1f m/s)", side, which, target, link.get().beamLength(),
                                presses.value, target, new ScenarioReadouts(ctx.systems()).speed(target.ship(ctx))));
                        return StepOutcome.DONE;
                    }
                    Optional<TractorFaultCode> fault = emitter.lastFault();
                    if (fault.isPresent() && emitter.lastFaultTick() >= lastPress.value
                            && fault.orElseThrow() != TractorFaultCode.NO_HULL_ON_LINE) {
                        return StepOutcome.fail(side + "'s " + which + " beam answered " + fault.orElseThrow());
                    }
                    if (emitter.pendingMode().isEmpty() && r.elapsedTicks() - lastPress.value >= REPRESS_TICKS) {
                        lastPress.value = r.elapsedTicks();
                        presses.value++;
                        press.value = ctx.crew().tractor(side.gunner(), TowScenario.slotOf(ctx, side, cell),
                                TractorMode.TOW);
                        if (press.value.refusedLocally().isPresent()) {
                            return StepOutcome.fail(press.value.describe());
                        }
                    }
                    return StepOutcome.CONTINUE;
                },
                r -> TowScenario.describe(r.context(), side, cell) + " after " + presses.value + " presses; "
                        + whereFrom(r.context(), side, cell, target) + "; "
                        + r.context().crew().drainReport(press.value));
    }

    /** How far the target is from an emitter, and how far off its axis: why a press finds nothing on its line. */
    static String whereFrom(ScenarioContext ctx, CrewedShip side, BlockCell cell, CrewedShip target) {
        ScenarioReadouts readouts = new ScenarioReadouts(ctx.systems());
        Optional<ShipFrame> from = readouts.frame(side.ship(ctx));
        Optional<ShipFrame> to = readouts.frame(target.ship(ctx));
        Optional<TractorViews.Emitter> emitter = TowScenario.emitter(ctx, side, cell);
        if (from.isEmpty() || to.isEmpty() || emitter.isEmpty()) {
            return "no frame";
        }
        // Where the ship's other beam holds it, or else its model origin: shipyard models sit far from it.
        Optional<WorldPoint> held = ctx.systems().tractors().emittersOf(side.ship(ctx).key()).stream()
                .flatMap(other -> other.link().stream())
                .filter(link -> link.target().equals(target.ship(ctx).key()))
                .findFirst()
                .map(link -> to.get().toWorld(link.attachmentCell().centreInModel()));
        WorldPoint at = from.get().toWorld(cell.centreInModel());
        WorldVector axis = from.get().toWorld(emitter.get().forward());
        WorldVector off = held.orElse(to.get().worldAnchor()).minus(at);
        double cos = off.dot(axis) / Math.max(1e-9, off.length() * axis.length());
        return String.format(Locale.ROOT, "the %s is %.1f m from it, %.0f degrees off its axis", target,
                off.length(), Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, cos)))));
    }

    /**
     * Waits until both capital beams are pulling on the corvette at once, and says how their forces add.
     */
    static ScenarioStep adds(String label, CrewedShip side, CapturerFit fit, CrewedShip target) {
        return ScenarioStep.await(ScenarioLifecycle.RUNNING, label,
                "both capital beams to pull on the " + target + " at once", 400,
                r -> {
                    ScenarioContext ctx = r.context();
                    Optional<TractorViews.Link> first = TowScenario.link(ctx, side, fit.capital());
                    Optional<TractorViews.Link> second = TowScenario.link(ctx, side, fit.secondCapital());
                    if (first.isEmpty() || second.isEmpty()) {
                        throw new ScenarioException(side + " lost a capital beam before both pulled: "
                                + TowScenario.describe(ctx, side, fit.capital()) + "; "
                                + TowScenario.describe(ctx, side, fit.secondCapital()));
                    }
                    double a = first.get().force().length();
                    double b = second.get().force().length();
                    if (a < 50_000.0 || b < 50_000.0) {
                        return false;
                    }
                    r.beat(String.format(Locale.ROOT, "%s: two capital beams on the %s, forces ADD: %.2f MN + %.2f MN"
                            + " = %.2f MN against its engine", side, target, a / 1e6, b / 1e6,
                            first.get().force().plus(second.get().force()).length() / 1e6));
                    return true;
                },
                r -> TowScenario.describe(r.context(), side, fit.capital()) + "; "
                        + TowScenario.describe(r.context(), side, fit.secondCapital()));
    }

    /** How far a tether stands from the tow length, per cent. */
    static double stray(double tether) {
        return Math.abs(tether - TOW_LENGTH_METRES) / TOW_LENGTH_METRES * 100.0;
    }

    /**
     * The moment the second beam has let go, the pilot sends her {@value #CARRY_LEG_METRES} m straight away from
     * the corvette on the autopilot, which turns her bow onto the course first, at
     * {@value #TURN_THROTTLE_PERCENT} % throttle, while the capital beam's tether pays out to the tow length. Once
     * it has and she has turned, she opens the throttle a step at a time to {@value #CARRY_THROTTLE_PERCENT} %.
     * From the moment the tether has paid out, the step watches it every tick: it fails the moment the corvette
     * strays more than {@value #TOW_TOLERANCE_PERCENT} % from the tow length, and is done once she has turned
     * {@value #TURN_DEGREES} degrees and then flown {@value #CARRY_METRES} m from where she had turned.
     */
    static ScenarioStep carry(String label, CrewedShip side, CapturerFit fit, CrewedShip target, Carry carry) {
        ScenarioBuild.Holder<CrewAction> go = new ScenarioBuild.Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label,
                side + "'s pilot to turn her round and carry the " + target + " off", ScenarioStep.MAX_TIMEOUT_TICKS,
                r -> {
                    ScenarioContext ctx = r.context();
                    ShipFrame frame = new ScenarioReadouts(ctx.systems()).frame(side.ship(ctx))
                            .orElseThrow(() -> new ScenarioException(side + " has no readable frame"));
                    carry.from = frame.worldAnchor();
                    carry.heading = heading(frame);
                    carry.lastHeading = carry.heading;
                    carry.turnedAt = null;
                    carry.turnedDegrees = 0.0;
                    carry.unwrapped = 0.0;
                    carry.travelledMetres = 0.0;
                    carry.shortestMetres = Double.POSITIVE_INFINITY;
                    carry.longestMetres = 0.0;
                    // Straight away from the corvette, which she hangs over the bow of: she turns her back on it.
                    WorldPoint corvetteAt = new ScenarioReadouts(ctx.systems()).frame(target.ship(ctx))
                            .map(ShipFrame::worldAnchor)
                            .orElseThrow(() -> new ScenarioException(target + " has no readable frame"));
                    double awayX = carry.from.x() - corvetteAt.x();
                    double awayZ = carry.from.z() - corvetteAt.z();
                    double horizontal = Math.hypot(awayX, awayZ);
                    WorldPoint waypoint = new WorldPoint(carry.from.x() + CARRY_LEG_METRES * awayX / horizontal,
                            carry.from.y(), carry.from.z() + CARRY_LEG_METRES * awayZ / horizontal);
                    carry.paidOut = false;
                    carry.throttle = fit.turnThrottle();
                    carry.throttledTick = 0L;
                    ctx.crew().throttle(side.pilot(), carry.throttle);
                    go.value = ctx.crew().goTo(side.pilot(), waypoint);
                    if (go.value.refusedLocally().isPresent()) {
                        throw new ScenarioException(go.value.describe());
                    }
                    r.beat(String.format(Locale.ROOT, "%s: pilot sets the throttle to %d %% and presses GO TO %.0f %.0f"
                                    + " %.0f, %.0f m away from it: she turns round with the %s in tow", side,
                            fit.turnThrottle(), waypoint.x(), waypoint.y(), waypoint.z(), CARRY_LEG_METRES,
                            target));
                    r.note(String.format(Locale.ROOT, "carry from %.1f %.1f %.1f heading %.1f, %s at %.1f %.1f %.1f",
                            carry.from.x(), carry.from.y(), carry.from.z(), carry.heading, target, corvetteAt.x(),
                            corvetteAt.y(), corvetteAt.z()));
                },
                r -> {
                    ScenarioContext ctx = r.context();
                    Optional<TractorViews.Link> link = TowScenario.link(ctx, side, fit.capital());
                    if (link.isEmpty()) {
                        return StepOutcome.fail(side + " lost the " + target + " during the carry: "
                                + TowScenario.describe(ctx, side, fit.capital()));
                    }
                    double tether = link.get().beamLength();
                    if (!carry.paidOut && Math.abs(link.get().holdLength() - TOW_LENGTH_METRES) < 1e-6) {
                        carry.paidOut = true;
                        r.beat(String.format(Locale.ROOT, "%s: the %s is held on a %.1f m tether against its engine,"
                                + " pulling %.2f MN, strain %.1f", side, target, tether,
                                link.get().force().length() / 1e6, link.get().strain()));
                    }
                    if (carry.paidOut) {
                        carry.shortestMetres = Math.min(carry.shortestMetres, tether);
                        carry.longestMetres = Math.max(carry.longestMetres, tether);
                    }
                    double stray = stray(tether);
                    if (carry.paidOut && stray > fit.towTolerance()) {
                        return StepOutcome.fail(String.format(Locale.ROOT, "the %s strayed to %.1f m on a %.0f m"
                                + " tether (%.0f %%) after %.0f degrees and %.0f m", target, tether, TOW_LENGTH_METRES,
                                stray, carry.turnedDegrees, carry.travelledMetres));
                    }
                    ShipFrame frame = new ScenarioReadouts(ctx.systems()).frame(side.ship(ctx)).orElse(null);
                    if (frame == null) {
                        return StepOutcome.CONTINUE;
                    }
                    double now = heading(frame);
                    double step = Math.IEEEremainder(now - carry.lastHeading, 360.0);
                    carry.lastHeading = now;
                    carry.unwrapped += step;
                    carry.turnedDegrees = Math.max(carry.turnedDegrees, Math.abs(carry.unwrapped));
                    if (carry.turnedDegrees >= TURN_DEGREES && carry.turnedAt == null) {
                        carry.turnedAt = frame.worldAnchor();
                        r.beat(String.format(Locale.ROOT, "%s: TURNED %.1f degrees with the %s on a %.1f m tether",
                                side, carry.turnedDegrees, target, tether));
                    }
                    if (carry.turnedAt == null) {
                        return StepOutcome.CONTINUE;
                    }
                    if (carry.paidOut && carry.throttle < fit.carryThrottle()
                            && r.stepElapsedTicks() - carry.throttledTick >= THROTTLE_STEP_TICKS) {
                        carry.throttle = Math.min(fit.carryThrottle(), carry.throttle + fit.throttleStep());
                        carry.throttledTick = r.stepElapsedTicks();
                        ctx.crew().throttle(side.pilot(), carry.throttle);
                        r.beat(String.format(Locale.ROOT, "%s: tether %.1f m, pulling %.2f MN; pilot opens the throttle"
                                + " to %d %%", side, tether, link.get().force().length() / 1e6, carry.throttle));
                    }
                    // Flown off with it: measured from where she had turned round, not from where she began.
                    WorldPoint at = frame.worldAnchor();
                    carry.travelledMetres = Math.hypot(at.x() - carry.turnedAt.x(), at.z() - carry.turnedAt.z());
                    if (!carry.paidOut || carry.travelledMetres < CARRY_METRES) {
                        return StepOutcome.CONTINUE;
                    }
                    r.beat(String.format(Locale.ROOT, "%s: CARRIED the %s %.0f m after turning %.1f degrees, its tether"
                                    + " %.1f to %.1f m of %.0f m, its engine still pulling", side, target,
                            carry.travelledMetres, carry.turnedDegrees, carry.shortestMetres, carry.longestMetres,
                            TOW_LENGTH_METRES));
                    return StepOutcome.DONE;
                },
                r -> String.format(Locale.ROOT, "turned %.0f degrees and travelled %.0f m; tether %.1f to %.1f m; %s;"
                                + " %s", carry.turnedDegrees, carry.travelledMetres, carry.shortestMetres,
                        carry.longestMetres, TowScenario.describe(r.context(), side, fit.capital()),
                        r.context().crew().drainReport(go.value)));
    }

    /**
     * The corvette's pilot presses All Stop, the Endeavour's pilot presses the autopilot's Hold, and her
     * gunner presses RELEASE on the capital beam, which ends {@code RELEASED_BY_CREW} on the tick it is
     * drained.
     */
    static ScenarioStep release(String label, CrewedShip side, CapturerFit fit, CrewedShip target) {
        ScenarioStep letGo = letGo(label, side, fit.capital(), "capital", target, "the " + target + " is free");
        return new ScenarioStep(letGo.label(), letGo.description(), letGo.phase(), letGo.timeoutTicks(),
                r -> {
                    ScenarioContext ctx = r.context();
                    ctx.crew().helm(target.pilot(), HelmManeuvers.ALL_STOP);
                    ctx.crew().helm(side.pilot(), HelmNavKeys.HOLD);
                    ctx.crew().throttle(side.pilot(), 100);
                    letGo.enter().accept(r);
                },
                letGo.poll(), letGo.diagnose(), false);
    }

    /** The Tender's shuttle bay launches her shuttle, as {@code /voidcraftdev hangar launch} does. */
    ScenarioStep launch(String label, CrewedShip tender, Carry carry) {
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label, "the Tender to launch her shuttle", 2_400,
                r -> {
                    try {
                        hangars.act(carry.shuttleBay, "launch", Optional.empty());
                    } catch (DevCommandException refused) {
                        throw new ScenarioException("the shuttle launch was " + refused.getMessage());
                    }
                },
                r -> {
                    HangarBayState state = hangars.state(carry.shuttleBay).orElse(HangarBayState.DOCKED);
                    if (state == HangarBayState.LAUNCHING) {
                        return StepOutcome.CONTINUE;
                    }
                    if (state != HangarBayState.OUT) {
                        return StepOutcome.fail("the shuttle bay is " + state + " after its launch");
                    }
                    ScenarioContext ctx = r.context();
                    ScenarioShip shuttle = hangars.craft(carry.shuttleBay).orElseThrow();
                    // The Tender's gunner owns her own shuttle for the beam (ADR-0072 D9).
                    try {
                        ctx.systems().protection().scoped().grant(ctx.scope(), shuttle.key(),
                                new DamageClaim(tender.gunner().actor(), Set.of()),
                                ctx.systems().protection().fileClaims());
                    } catch (IllegalStateException refused) {
                        throw new ScenarioException(refused.getMessage());
                    }
                    carry.shuttle = shuttle;
                    r.beat(TENDER + ": shuttle LAUNCHED, astern of her bay");
                    return StepOutcome.DONE;
                },
                r -> "the shuttle bay is " + hangars.state(carry.shuttleBay).map(Enum::name).orElse("gone"));
    }

    /**
     * The Tender's gunner presses DOCK on the bay's beam, and the step waits until the beam reports the
     * shuttle DOCKED: at her dock cell, aligned with the bay and at rest relative to the Tender.
     */
    static ScenarioStep dock(String label, CrewedShip tender, Carry carry) {
        ScenarioBuild.Holder<CrewAction> press = new ScenarioBuild.Holder<>();
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label, "the bay's beam to DOCK the shuttle",
                ScenarioStep.MAX_TIMEOUT_TICKS,
                r -> {
                    ScenarioContext ctx = r.context();
                    press.value = ctx.crew().tractor(tender.gunner(),
                            TowScenario.slotOf(ctx, tender, TenderHull.BAY_TRACTOR), TractorMode.DOCK);
                    if (press.value.refusedLocally().isPresent()) {
                        throw new ScenarioException(press.value.describe());
                    }
                    r.beat(TENDER + ": gunner presses DOCK on the bay's beam");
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
                    TractorViews.Emitter emitter =
                            TowScenario.emitter(ctx, tender, TenderHull.BAY_TRACTOR).orElse(null);
                    if (emitter == null) {
                        return StepOutcome.fail("the Tender's bay emitter is gone");
                    }
                    if (emitter.pendingMode().isPresent()) {
                        return StepOutcome.CONTINUE;
                    }
                    Optional<TractorViews.Link> link = emitter.link();
                    if (link.isEmpty()) {
                        return StepOutcome.fail("the bay's beam let the shuttle go: "
                                + emitter.lastFault().map(Enum::name).orElse("no fault recorded"));
                    }
                    if (!link.get().target().equals(carry.shuttle.key())) {
                        return StepOutcome.fail("the bay's beam latched the wrong hull: " + link.get().target());
                    }
                    Optional<TractorViews.Dock> progress = link.get().dock();
                    if (progress.isEmpty() || !progress.get().docked()) {
                        if (!carry.dockLatched) {
                            carry.dockLatched = true;
                            r.beat(String.format(Locale.ROOT, "%s: bay beam DOCK LATCHED the shuttle at %.1f m",
                                    TENDER, link.get().beamLength()));
                        }
                        return StepOutcome.CONTINUE;
                    }
                    carry.dockedMetres = progress.get().distanceMetres();
                    carry.dockedDegrees = progress.get().attitudeErrorDegrees();
                    r.beat(String.format(Locale.ROOT, "%s: shuttle DOCKED in the %s, %.2f m and %.1f degrees off her"
                                    + " dock cell at %.2f m/s", TENDER, progress.get().name(), carry.dockedMetres,
                            carry.dockedDegrees, progress.get().relativeSpeedMetresPerSecond()));
                    return StepOutcome.DONE;
                },
                r -> TowScenario.describe(r.context(), tender, TenderHull.BAY_TRACTOR) + "; "
                        + TowScenario.emitter(r.context(), tender, TenderHull.BAY_TRACTOR)
                                .flatMap(TractorViews.Emitter::link).flatMap(TractorViews.Link::dock)
                                .map(Object::toString).orElse("no dock progress")
                        + "; " + r.context().crew().drainReport(press.value));
    }

    /**
     * The Tender recovers her shuttle while the bay's beam still holds her DOCKED, as {@code /voidcraftdev hangar
     * recover} does, and the step waits until she is stowed. The beam holds her at her dock cell, a cell above
     * the ground she was launched onto: released there, she would settle onto the deck live, and in the fake,
     * which has no contact between hulls, fall back to the ground under it. So the bay stows her in the beam's
     * hold, and the beam lets go {@code TARGET_GONE} when the stow deletes her ship.
     */
    ScenarioStep recover(String label, CrewedShip tender, Carry carry) {
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, label, "the Tender to recover her shuttle", 1_200,
                r -> {
                    try {
                        hangars.act(carry.shuttleBay, "recover", Optional.empty());
                    } catch (DevCommandException refused) {
                        throw new ScenarioException("the recovery was " + refused.getMessage());
                    }
                    r.beat(TENDER + ": RECOVER pressed with the shuttle held DOCKED in the bay's beam");
                },
                r -> {
                    ScenarioContext ctx = r.context();
                    HangarBayState state = hangars.state(carry.shuttleBay).orElse(HangarBayState.OUT);
                    if (state == HangarBayState.RECOVERING) {
                        return StepOutcome.CONTINUE;
                    }
                    if (state != HangarBayState.DOCKED) {
                        return StepOutcome.fail("the shuttle bay is " + state + " after its recovery");
                    }
                    if (TowScenario.link(ctx, tender, TenderHull.BAY_TRACTOR).isPresent()) {
                        return StepOutcome.CONTINUE;
                    }
                    r.beat(TENDER + ": shuttle RECOVERED into her bay; the bay's beam lets go "
                            + TowScenario.emitter(ctx, tender, TenderHull.BAY_TRACTOR)
                                    .flatMap(TractorViews.Emitter::lastFault).map(Enum::name).orElse("with no fault"));
                    return StepOutcome.DONE;
                },
                r -> "the shuttle bay is " + hangars.state(carry.shuttleBay).map(Enum::name).orElse("gone") + "; "
                        + TowScenario.describe(r.context(), tender, TenderHull.BAY_TRACTOR));
    }

    // ------------------------------------------------------------------ reads

    /** The top face of a cell of another hull, at its centre, in the world. */
    private static WorldPoint topOf(ScenarioContext ctx, ScenarioReadouts read, CrewedShip target, BlockCell top) {
        ScenarioShip ship = target.ship(ctx);
        return read.world(ship, ship.local(top))
                .map(centre -> centre.plus(new WorldVector(0.0, 0.5, 0.0)))
                .orElseThrow(() -> new ScenarioException(target + " has no readable frame"));
    }

    /** One of her emitters' offset from the top of another hull's cell, in the Endeavour's axes: across, up, along. */
    private static double[] offset(ScenarioContext ctx, ScenarioReadouts read, CrewedShip side, BlockCell emitter,
            CrewedShip target, BlockCell top) {
        ScenarioShip ship = side.ship(ctx);
        Optional<ShipFrame> frame = read.frame(ship);
        Optional<WorldPoint> beam = read.world(ship, ship.local(emitter));
        if (frame.isEmpty() || beam.isEmpty()) {
            return new double[] {Double.NaN, Double.NaN, Double.NaN};
        }
        ModelVector local = frame.get().toModel(beam.get().minus(topOf(ctx, read, target, top)));
        return new double[] {local.x(), local.y(), local.z()};
    }

    /** A hull's heading in the world's horizontal plane, degrees. */
    private static double heading(ShipFrame frame) {
        WorldVector bow = frame.toWorld(new ModelVector(0, 0, 1));
        return Math.toDegrees(Math.atan2(bow.x(), bow.z()));
    }

    private static boolean dorsalUp(ScenarioContext ctx, CrewedShip bastion) {
        Optional<ShieldRegionState> face = new ScenarioReadouts(ctx.systems())
                .region(bastion.ship(ctx).key(), ShieldRegion.DORSAL);
        return face.filter(state -> !state.emitters().isEmpty() && !state.collapsed() && state.capacity() > 0.0
                && state.charge() >= state.capacity() * 0.99).isPresent();
    }

    private static BlockRegion region(ScenarioRun r, int minDx, int minDz, int maxDx, int maxDz) {
        ArenaSite site = r.context().requireSite();
        return BlockRegion.between(site.cell(minDx, 0, minDz), site.cell(maxDx, 0, maxDz));
    }

    /** What the run measured, for its beats and outcome. */
    static final class Carry {
        int shuttleBay;
        ScenarioShip shuttle;
        WorldPoint from;
        WorldPoint turnedAt;
        double heading;
        double lastHeading;
        double unwrapped;
        double turnedDegrees;
        double travelledMetres;
        double shortestMetres = Double.POSITIVE_INFINITY;
        double longestMetres;
        boolean dockLatched;
        boolean paidOut;
        int throttle;
        long throttledTick;
        double dockedMetres;
        double dockedDegrees;
    }
}
