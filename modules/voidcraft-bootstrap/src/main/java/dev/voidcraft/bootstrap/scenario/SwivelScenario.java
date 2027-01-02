package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;

/**
 * ADR-0197's prototype: an Endeavour on swivel engines beside an ordinary one, in open space, with the player in the
 * prototype's pilot's chair. Only the prototype is flown by the swivel flight law, and only while this runs.
 * {@code scenario swivel swap} puts the player in the other one.
 */
public final class SwivelScenario implements ScenarioDefinition {

    /** Its name in the scenario command. */
    public static final String ID = "swivel";
    /** The ordinary Endeavour's name here. */
    static final String ORDINARY_NAME = "Ordinary Endeavour";

    /** Open space beside the Cradle Field, inside its screen: elsewhere this near the Sun the heat eats her hull. */
    static final BlockCell CENTRE = new BlockCell(150_000, 128, 4_800);
    private static final int APART = 40;
    private static final int HOLD_TICKS = 5_000;
    /** How long the player's client is given to draw a hull before they are put in her seat. */
    private static final int SETTLE_TICKS = 30;
    private static final int SEAT_TICKS = 400;

    private final BiConsumer<ShipKey, Boolean> swivels;
    private final BiPredicate<UUID, BlockCell> seat;

    /** One run's pilot: who, whose chair they are on their way to, and since when. */
    private static final class Pilot {
        private UUID player;
        private CrewedShip aboard;
        private boolean waiting;
        private long since;
    }

    private final java.util.Map<ScenarioRun, Pilot> pilots = new java.util.WeakHashMap<>();

    /**
     * @param swivels starts or stops flying a ship on her swivel engines
     * @param seat puts a player in the chair at a cell of the space dimension; false when it could not
     */
    public SwivelScenario(BiConsumer<ShipKey, Boolean> swivels, BiPredicate<UUID, BlockCell> seat) {
        this.swivels = Objects.requireNonNull(swivels, "swivels");
        this.seat = Objects.requireNonNull(seat, "seat");
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String title() {
        return "SWIVEL ENGINES";
    }

    @Override
    public String summary() {
        return "a prototype Endeavour whose engines turn to where the push is needed, beside an ordinary one;"
                + " fly both (scenario swivel swap)";
    }

    @Override
    public ArenaPlan arena() {
        return new ArenaPlan(-APART - 24, APART + 24, -40, 48, 32);
    }

    /** Flown in {@code voidcraft:space}, wherever it is started. */
    @Override
    public ScenarioStartRequest settle(ScenarioStartRequest request) {
        return new ScenarioStartRequest(SpaceDimension.KEY, new WorldPoint(CENTRE.x(), CENTRE.y(), CENTRE.z()),
                request.yawDegrees(), request.player(), request.size(), request.ship(), request.cast());
    }

    @Override
    public boolean guardsArena() {
        return false;
    }

    @Override
    public boolean oneStagingStepPerTick() {
        return true;
    }

    @Override
    public List<ScenarioStep> script(ScenarioRun run) {
        CrewedShip prototype = new CrewedShip(EndeavourSwivelHull.SHIP_NAME);
        CrewedShip ordinary = new CrewedShip(ORDINARY_NAME);
        Pilot pilot = new Pilot();
        pilots.put(run, pilot);
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.openSpaceArena(SpaceDimension.KEY, CENTRE, arena(),
                List.of(footprint(-APART), footprint(APART))));
        build(run, steps, prototype, "swivel", APART, EndeavourSwivelHull.blueprint(), EndeavourSwivelHull.fitted());
        build(run, steps, ordinary, "ordinary", -APART, EndeavourSwivelHull.ordinary(),
                EndeavourSwivelHull.ordinaryFitted());
        steps.add(ScenarioBuild.releaseSpawns());
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "swivels", "hand the prototype to the swivel flight law",
                r -> {
                    ShipKey ship = prototype.ship(r.context()).key();
                    swivels.accept(ship, true);
                    r.context().resources().hold("the swivel flight law", () -> swivels.accept(ship, false));
                }));
        steps.add(ScenarioStep.of(ScenarioLifecycle.SETUP, "seat", "put the player in the prototype's chair",
                SEAT_TICKS, r -> {
                    if (r.context().request().player().isEmpty()) {
                        r.beat("Nobody started this, so nobody flies them: run it as a player.");
                    } else {
                        ride(r, pilot, r.context().request().player().orElseThrow(), prototype);
                    }
                }, r -> seated(r, pilot) ? StepOutcome.DONE : StepOutcome.CONTINUE,
                r -> "the player could not be seated"));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "briefing", "say how to fly them", r -> {
            r.beat("You have the Swivel Endeavour. Point her with the mouse and hold W: she goes where she points."
                    + " S and A/D push her back and sideways, Space and C up and down,"
                    + " Q and E roll her, and Ctrl held stops her.");
            r.beat("Look back at her with V and watch the nozzles. The ordinary Endeavour is off her side:"
                    + " /voidcraftdev scenario swivel swap puts you in the other one, and back again."
                    + " /voidcraftdev scenario swivel stop ends it.");
        }));
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "fly", "fly both", HOLD_TICKS + 1, r -> { }, r -> {
            seated(r, pilot);
            return r.stepElapsedTicks() >= HOLD_TICKS ? StepOutcome.goTo("fly") : StepOutcome.CONTINUE;
        }, r -> line(r, prototype)));
        return steps;
    }

    private static void build(ScenarioRun run, List<ScenarioStep> steps, CrewedShip ship, String prefix, int dx,
            Blueprint blueprint, ScenarioBuild.Fitted fitted) {
        steps.addAll(SandboxScenario.endeavour(ship, prefix, dx, 0, 0, dev.voidcraft.model.space.BlockFacing.SOUTH,
                false, blueprint, fitted, PresetDroneBays.ENDEAVOUR));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, prefix + "-claims", "grant scoped damage claims",
                SandboxScenario.claimsShipOnly(ship.name()).enter()));
        SandboxScenario.Keeper keeper = SandboxScenario.refitKeeper(ship.name());
        run.monitor(keeper::observe);
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, prefix + "-airlock", "find the airlock controller",
                r -> keeper.locate(r, ship)));
    }

    private static BlockRegion footprint(int dx) {
        return BlockRegion.between(CENTRE.offset(dx - 14, 0, -24), CENTRE.offset(dx + 14, 16, 36));
    }

    private static String line(ScenarioRun run, CrewedShip prototype) {
        ScenarioSystems systems = run.context().systems();
        long working = systems.registry().recordsOf(prototype.ship(run.context()).key()).stream()
                .filter(record -> ThrusterTypes.SWIVEL_ENGINE.equals(record.typeId())).count();
        return working + " of " + EndeavourSwivelHull.MOUNTS.size() + " swivel engines aboard";
    }

    /**
     * Puts a player in the other Endeavour.
     *
     * @param run the running scenario
     * @param player who
     * @return what to tell them
     */
    List<String> swap(ScenarioRun run, UUID player) {
        Pilot pilot = pilots.get(run);
        if (pilot == null || run.lifecycle() != ScenarioLifecycle.RUNNING) {
            throw new ScenarioException("both ships have to stand first");
        }
        if (pilot.waiting) {
            throw new ScenarioException("already on the way to the " + pilot.aboard.name());
        }
        boolean toOrdinary = pilot.aboard != null && pilot.aboard.name().equals(EndeavourSwivelHull.SHIP_NAME);
        CrewedShip next = new CrewedShip(toOrdinary ? ORDINARY_NAME : EndeavourSwivelHull.SHIP_NAME);
        ride(run, pilot, player, next);
        return List.of("You have the " + next.name() + ".");
    }

    private void ride(ScenarioRun run, Pilot pilot, UUID player, CrewedShip to) {
        ScenarioContext ctx = run.context();
        ScenarioShip ship = to.ship(ctx);
        ShipKinematics hull = ship.handle(ctx.systems().directory())
                .flatMap(handle -> ctx.systems().state().kinematicsOf(handle).value())
                .orElseThrow(() -> new ScenarioException("the " + to.name() + " cannot be read"));
        BlockCell chair = ship.local(EndeavourSwivelHull.CONN);
        WorldPoint feet = hull.frame().toWorld(new ModelPoint(chair.x() + 0.5, chair.y() + 0.1, chair.z() - 0.6));
        WorldPoint ahead = hull.frame().toWorld(new ModelPoint(chair.x() + 0.5, chair.y() + 1.6, chair.z() + 20));
        boolean first = pilot.player == null;
        var before = ctx.stage().boardPlayerAcross(player, SpaceDimension.KEY, feet, ahead);
        if (first) {
            before.ifPresent(place -> ctx.resources().hold("the player's place",
                    () -> ctx.stage().returnPlayerAcross(place)));
        }
        pilot.player = player;
        pilot.aboard = to;
        pilot.waiting = true;
        pilot.since = run.elapsedTicks();
    }

    /** Seats the pilot once their client has had time to draw the hull. True once there is nobody left to seat. */
    private boolean seated(ScenarioRun run, Pilot pilot) {
        if (pilot.waiting && run.elapsedTicks() - pilot.since >= SETTLE_TICKS) {
            BlockCell chair = pilot.aboard.ship(run.context()).local(EndeavourSwivelHull.CONN);
            if (seat.test(pilot.player, chair) || run.elapsedTicks() - pilot.since > SEAT_TICKS) {
                pilot.waiting = false;
            }
        }
        return !pilot.waiting;
    }
}
