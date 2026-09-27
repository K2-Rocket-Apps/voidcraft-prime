package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * {@code /voidcraftdev scenario shield-stress}: a shielded target under controlled, sustained fire
 * on two faces at once, for watching the shield work.
 *
 * <p>The <i>Bastion</i> stands on a pad with an uneven field: one emitter on its starboard face, two on
 * its port face, one each forward, aft and dorsal, fed from four generators. Two gunboats stand
 * off either broadside, each with a beam turret laid on the middle of the wall it faces — the
 * <i>Hammer</i> to the west on the one-emitter starboard face, the <i>Anvil</i> to the east on the
 * two-emitter port face. Their gunners fire in volleys, one key at a time, whenever the
 * turret is ready; the turret's own heat decides how often that is.
 *
 * <p>Everything a watcher sees is the production shield system deciding: the starboard face absorbs hit
 * after hit and drains, because one emitter recharges less than the Hammer puts in, and collapses;
 * only then do the Hammer's beams reach the plating behind it; it comes back up after its recovery
 * and is driven down again. The port face takes the same beam from the Anvil and holds,
 * because two emitters out-recharge it. Every shot's line says what the face absorbed and where its
 * charge stands against its capacity; {@code scenario status} lists every face.
 *
 * <p>The fight runs for {@link #FIRING_TICKS} — long enough to fly round the Bastion and watch both
 * faces — and ends with the tally. The run fails, rather than reporting a result, if a block ever
 * comes off the Bastion while every face is up, or if the starboard face never falls.
 */
public final class ShieldStressScenario implements ScenarioDefinition {

    /** The target every gunboat warp core is capped at, below what one can shed (#241). */
    static final int CORE_CAP_WATTS = 450;

    /** Metres from each broadside to the gunboat laid on it: well inside a beam's 128 cells. */
    static final double STANDOFF = 60.0;

    /** How long the gunboats keep firing: two minutes of the simulation's own time. */
    static final int FIRING_TICKS = 2_400;

    /** Beam presses per gunboat per volley; the turret's heat trips on about the third. */
    static final int SHOTS_PER_VOLLEY = 3;

    /** How long the fight may run past {@link #FIRING_TICKS} waiting for the starboard face's first collapse. */
    static final int COLLAPSE_GRACE_TICKS = 2_400;

    static final String BASTION = "Bastion";
    static final String HAMMER = "Hammer";
    static final String ANVIL = "Anvil";

    @Override
    public String id() {
        return "shield-stress";
    }

    @Override
    public String title() {
        return "SHIELD STRESS";
    }

    @Override
    public String summary() {
        return "two gunboats fire beam volleys into the Bastion's starboard (1 emitter) and port (2 emitters)"
                + " faces: watch one drain, collapse and let hits through while the other holds";
    }

    @Override
    public ArenaPlan arena() {
        return new ArenaPlan(-84, 84, -24, 24, 32);
    }

    @Override
    public List<ScenarioStep> script(ScenarioRun run) {
        CrewedShip bastion = new CrewedShip(BASTION);
        CrewedShip hammer = new CrewedShip(HAMMER);
        CrewedShip anvil = new CrewedShip(ANVIL);
        Watch watch = new Watch();
        run.monitor(CombatSteps.narrator(bastion));
        run.monitor(watch::observe);
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.survey());

        // The target.
        steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "bastion-pad", r -> {
            BlockCell at = r.context().requireSite().cell(0, 1, 0);
            return BlockRegion.between(new BlockCell(at.x() - 10, at.y() - 1, at.z() - 11),
                    new BlockCell(at.x() + 10, at.y() - 1, at.z() + 11));
        }));
        steps.addAll(ScenarioBuild.ship(ScenarioLifecycle.SETUP, BASTION, r -> r.context().requireSite().cell(0, 1, 0),
                (r, ship) -> ship.plateCentre(), (r, ship) -> ScenarioHulls.bastion(),
                ScenarioBuild.fitted(List.of(), PowerTypes.GENERATOR, ScenarioHulls.BASTION_GENERATORS.size(),
                        ShieldEmitterTypes.EMITTER, 6)));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "bastion-watch", "watch what reaches the Bastion", r -> {
            ScenarioContext ctx = r.context();
            ShipKey key = bastion.ship(ctx).key();
            ctx.systems().damage().watch(key);
            ctx.resources().hold(BASTION + " damage watch", () -> ctx.systems().damage().forget(key));
            r.beat(BASTION + " built: " + ScenarioHulls.bastion().size() + " blocks, "
                    + ctx.systems().registry().recordsOf(key).size() + " components discovered; no crew aboard");
        }));
        steps.add(ScenarioStep.await(ScenarioLifecycle.SETUP, "bastion-shields", "the Bastion's shield to charge",
                1_200, r -> charged(r.context(), bastion),
                r -> new ScenarioReadouts(r.context().systems()).shieldSummary(bastion.ship(r.context()).key())));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "bastion-up", "announce the field", r -> r.beat(
                BASTION + " shields up: " + new ScenarioReadouts(r.context().systems())
                        .shieldSummary(bastion.ship(r.context()).key()))));

        // The gunboats, one off each broadside, laid on the middle of the wall they face.
        steps.addAll(gunboat(HAMMER, BASTION, ScenarioHulls.BASTION_STARBOARD_AIM, 0.0, false));
        steps.addAll(gunboat(ANVIL, BASTION, ScenarioHulls.BASTION_PORT_AIM, 180.0, true));
        steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, "hammer-board", hammer,
                EnumSet.of(CombatSteps.Station.TACTICAL, CombatSteps.Station.ENGINEERING)));
        steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, "anvil-board", anvil,
                EnumSet.of(CombatSteps.Station.TACTICAL, CombatSteps.Station.ENGINEERING)));
        steps.add(CombatSteps.capReactors(ScenarioLifecycle.SETUP, "hammer-cores", hammer, CORE_CAP_WATTS));
        steps.add(CombatSteps.capReactors(ScenarioLifecycle.SETUP, "anvil-cores", anvil, CORE_CAP_WATTS));
        steps.add(CombatSteps.claims(ScenarioLifecycle.SETUP, "claims", List.of(bastion), List.of(hammer, anvil)));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "where", "say where to watch from", r -> {
            WorldPoint centre = centre(r, bastion);
            WorldPoint eye = vantage(r, bastion);
            r.beat(String.format(Locale.ROOT, "%s is at %.0f %.0f %.0f; %s is west of it and %s east. Fly to about"
                    + " %.0f %.0f %.0f to see both faces and both beams.", BASTION, centre.x(), centre.y(), centre.z(),
                    HAMMER, ANVIL, eye.x(), eye.y(), eye.z()));
        }));

        // The fight: volleys until the clock runs out.
        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "open-fire", "open fire", r -> {
            watch.startedAt = r.elapsedTicks();
            r.beat("OPEN FIRE: " + HAMMER + " on the starboard face (1 emitter), " + ANVIL
                    + " on the port face (2 emitters), " + SHOTS_PER_VOLLEY + " beams a volley each, for "
                    + FIRING_TICKS / 20 + " s");
        }));
        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "volley", "start a volley", r -> {
            watch.volleys++;
            r.beat("Volley " + watch.volleys);
        }));
        for (int shot = 1; shot <= SHOTS_PER_VOLLEY; shot++) {
            steps.add(CombatSteps.fire("hammer-" + shot, hammer, bastion));
            steps.add(CombatSteps.fire("anvil-" + shot, anvil, bastion));
        }
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "volley-report", "report the field", 1,
                r -> { },
                r -> {
                    ScenarioContext ctx = r.context();
                    r.beat(BASTION + " after volley " + watch.volleys + ": "
                            + new ScenarioReadouts(ctx.systems()).shieldSummary(bastion.ship(ctx).key()));
                    if (watch.violation != null) {
                        return StepOutcome.fail(watch.violation);
                    }
                    long firing = r.elapsedTicks() - watch.startedAt;
                    if (firing < FIRING_TICKS) {
                        return StepOutcome.goTo("volley");
                    }
                    if (watch.starboardHitsAtFirstCollapse < 0) {
                        return firing < FIRING_TICKS + COLLAPSE_GRACE_TICKS ? StepOutcome.goTo("volley")
                                : StepOutcome.fail("the starboard face never collapsed in " + firing / 20
                                        + " s of fire: "
                                        + new ScenarioReadouts(ctx.systems()).shieldSummary(bastion.ship(ctx).key()));
                    }
                    r.outcome(outcome(ctx, bastion, watch));
                    return StepOutcome.DONE;
                },
                r -> ""));
        return steps;
    }

    // ------------------------------------------------------------------ pieces

    /**
     * A gunboat laid on one of the Bastion's walls: measured from the Bastion's frame, padded, built
     * with its turret on the line to the aim cell, and fitted.
     */
    private static List<ScenarioStep> gunboat(String name, String target, BlockCell aimCell, double bearing,
            boolean mirrored) {
        String key = ScenarioShip.keyOf(name);
        BlockCell[] plate = new BlockCell[1];
        WorldPoint[] aim = new WorldPoint[1];
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, key + "-place", "measure where " + name + " stands", r -> {
            ScenarioContext ctx = r.context();
            ScenarioShip bastion = ctx.ship(target);
            aim[0] = new ScenarioReadouts(ctx.systems()).world(bastion, bastion.local(aimCell))
                    .orElseThrow(() -> new ScenarioException(target + " has no readable frame"));
            plate[0] = FleetGeometry.plateOnBearing(ctx.requireSite(), aim[0], bearing, STANDOFF, 0);
        }));
        steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, key + "-pad",
                r -> FleetGeometry.gunboatPad(plate[0], mirrored)));
        steps.addAll(ScenarioBuild.ship(ScenarioLifecycle.SETUP, name, r -> plate[0],
                (r, ship) -> ship.plateCentre(),
                (r, ship) -> {
                    var frame = new ScenarioReadouts(r.context().systems()).frame(ship)
                            .orElseThrow(() -> new ScenarioException(name + " has no frame"));
                    // Mirrored, the hull's x runs the other way, so the layout is measured in the
                    // mirror and the whole blueprint reflected back.
                    ScenarioHulls.RaiderLayout layout = FleetGeometry.raiderLayout(frame, ship.plateCentre(), aim[0]);
                    Blueprint blueprint = ScenarioHulls.gunboat(layout);
                    return mirrored ? blueprint.mirroredX() : blueprint;
                },
                ScenarioBuild.fitted(List.of(StationRoles.TACTICAL, StationRoles.ENGINEERING),
                        WeaponTypes.BEAM_MOUNT, 1, PowerTypes.GENERATOR, 2)));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, key + "-built", "announce " + name, r -> r.beat(name
                + " on station " + Math.round(STANDOFF) + " m off the " + target + "'s "
                + (mirrored ? "port" : "starboard") + " beam, beam turret laid on the middle of that wall")));
        return steps;
    }

    /** Whether every face the Bastion has emitters on is charged to capacity. */
    private static boolean charged(ScenarioContext ctx, CrewedShip bastion) {
        Optional<Map<ShieldRegion, ShieldRegionState>> regions = new ScenarioReadouts(ctx.systems())
                .shields(bastion.ship(ctx).key()).map(bank -> bank.regions());
        if (regions.isEmpty()) {
            return false;
        }
        int faces = 0;
        for (ShieldRegionState state : regions.orElseThrow().values()) {
            if (state.emitters().isEmpty()) {
                continue;
            }
            faces++;
            if (state.collapsed() || state.capacity() <= 0.0 || state.charge() < state.capacity() * 0.99) {
                return false;
            }
        }
        return faces >= 5;
    }

    private static WorldPoint centre(ScenarioRun run, CrewedShip bastion) {
        ScenarioShip ship = bastion.ship(run.context());
        return new ScenarioReadouts(run.context().systems()).world(ship, ship.local(new BlockCell(0, 5, 0)))
                .orElseThrow(() -> new ScenarioException(BASTION + " has no readable frame"));
    }

    /** Above and off the Bastion's starboard quarter, where both beams and both faces are in frame. */
    private static WorldPoint vantage(ScenarioRun run, CrewedShip bastion) {
        WorldPoint centre = centre(run, bastion);
        return new WorldPoint(centre.x() - 18.0, centre.y() + 9.0, centre.z() - 22.0);
    }

    private static String outcome(ScenarioContext ctx, CrewedShip bastion, Watch watch) {
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        ShipKey key = bastion.ship(ctx).key();
        ScenarioDamageLedger.ShieldTally shields = read.shieldTally(key);
        ScenarioDamageLedger.Tally hull = read.damage(key);
        String port = read.region(key, ShieldRegion.PORT)
                .map(state -> state.collapsed() ? "is DOWN" : String.format(Locale.ROOT, "held at %.0f%%",
                        100.0 * state.charge() / Math.max(1.0, state.capacity())))
                .orElse("is gone");
        return String.format(Locale.ROOT,
                "STARBOARD (1 emitter) absorbed %d hits before it COLLAPSED, and went down %d time(s) in %d volleys;"
                        + " through the downed face the hull lost %d blocks, took %d component strike(s) and had"
                        + " %d cell(s) damaged;"
                        + " PORT (2 emitters) took %d hits and %s; the hull took nothing while every face was up",
                watch.starboardHitsAtFirstCollapse, watch.starboardCollapses, watch.volleys, hull.blocksRemoved(),
                hull.componentStrikes(), hull.cellsDamaged(),
                shields.hitsByRegion().getOrDefault(ShieldRegion.PORT, 0), port);
    }

    /**
     * Watches the Bastion every tick for the two things the scenario proves: when the starboard face
     * first falls and how many hits it had absorbed by then, and that no block ever comes off the
     * hull while every face is up. Reads committed state only.
     */
    static final class Watch {
        long startedAt;
        int volleys;
        int starboardHitsAtFirstCollapse = -1;
        int starboardCollapses;
        String violation;
        private int blocks;
        private int strikes;
        private int cells;
        private int collapses;
        private boolean starboardDown;

        void observe(ScenarioRun run) {
            if (!run.lifecycle().advancing()) {
                return;
            }
            ScenarioContext ctx = run.context();
            ScenarioShip ship;
            try {
                ship = ctx.ship(BASTION);
            } catch (ScenarioException notYet) {
                return;
            }
            ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
            ScenarioDamageLedger.ShieldTally shields = read.shieldTally(ship.key());
            ScenarioDamageLedger.Tally hull = read.damage(ship.key());
            boolean starboard = read.region(ship.key(), ShieldRegion.STARBOARD)
                    .map(ShieldRegionState::collapsed).orElse(false);
            if (starboard && !starboardDown) {
                starboardCollapses++;
                if (starboardHitsAtFirstCollapse < 0) {
                    starboardHitsAtFirstCollapse = shields.hitsByRegion().getOrDefault(ShieldRegion.STARBOARD, 0);
                }
            }
            starboardDown = starboard;
            boolean anyDown = read.shields(ship.key()).map(bank -> bank.regions().values().stream()
                    .anyMatch(ShieldRegionState::collapsed)).orElse(false);
            boolean struck = hull.blocksRemoved() > blocks || hull.componentStrikes() > strikes
                    || hull.cellsDamaged() > cells;
            if (struck && !anyDown && shields.collapses() == collapses && violation == null) {
                violation = "the Bastion's hull was damaged (" + hull.lastCause() + ") while every shield face was up";
            }
            blocks = hull.blocksRemoved();
            strikes = hull.componentStrikes();
            cells = hull.cellsDamaged();
            collapses = shields.collapses();
        }
    }
}
