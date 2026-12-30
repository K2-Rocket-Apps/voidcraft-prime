package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.application.scenario.ScenarioStageException;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.sensor.WarpScannerTypes;
import dev.voidcraft.domain.warp.SlipstreamSolve;
import dev.voidcraft.domain.warp.WarpDriveModel;
import dev.voidcraft.domain.warp.WarpTuning;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.warp.ChaseBerths;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * ADR-0187's scenarios, as the owner ordered them after the Movie (2026-12-29): a chase, not a group warp. In open
 * space off Sol the Kestrel goes to warp for Alpha Centauri at warp factor 1, and is in warp 8 s, seen going, before
 * the chasers go after her together at their own higher factor. Their warp scanners read her forming field, so each
 * chaser's Helm has ordered SLIPSTREAM on her, on her own side (behind, above, below, behind, behind: five take the
 * Movie's five berths). They come up on her from far astern, are told CLOSING from 17 s out, tear into her bubble one
 * after another and fly beside her in it; 45 s after the last is in, the Kestrel drops out of warp, they all come out
 * beside her, and the scenario is over. It does not start over.
 *
 * <p>All of that is set up before the player is brought aboard ({@link ChaseStaging}, the owner's order of 2026-12-30):
 * he is told it is being set up while the ships are built and charged and the Kestrel goes, and is brought aboard when
 * she is in warp and every chaser waits only to be sent; his ship goes 5 s later, and her 8 s lead is never cut. One
 * chaser unless {@code chase 2} to {@code chase 5} asks for more, and the Kestrel is a Resolution unless another is
 * cast. Every line he is told is also a caption on his client.
 *
 * <p>{@code scenario chase} has the player on the lead chaser's bridge, {@code chase-quarry} on the Kestrel's, and
 * {@code chase-fly} gives him the Helm of the one chaser: the Kestrel is in warp already, he gives every order (factor,
 * SLIPSTREAM and side, on the Helm's chase page), and half way she goes one factor faster, once, as the Movie's
 * {@code flyStep} has it; he can lose her. Nothing is done for him but his crew's readiness (Engineering's sign-off,
 * and his drive set to the scenario's way). {@code transwarp-} and {@code riptide-} go by those drives.
 *
 * <p>The cast picker (ADR-0138) chooses which ship is chased and which chase: the Endeavour or a Resolution. Each
 * chaser carries a capital warp scanner in place of her standard one, which reads the lane SLIPSTREAM needs (ADR-0186
 * B6); the player's own in {@code chase-fly} a supercapital one, which reads her wake once she is in warp.
 *
 * <p>The scenario gives the orders a crew would, through the same station commands ({@link WarpScenario.Orders}); the
 * production drive and the chase decide what happens.
 */
public final class ChaseScenario implements ScenarioDefinition {

    /** Whose bridge the player is on, and who gives the orders. */
    public enum Mode {
        /** The lead chaser's bridge; the chase runs by itself. */
        CHASER,
        /** The Kestrel's bridge; the chase runs by itself. */
        QUARRY,
        /** The one chaser's Helm, and the player gives her orders. */
        FLY
    }

    /** The ship chased. */
    static final String QUARRY = "Kestrel";
    /** How many chasers: the number after the scenario's name; one unless more are asked for. */
    static final ScenarioSize SIZE = new ScenarioSize("chasers", 1, 5, 1);
    /** The factor the Kestrel is set to: slow enough that any of the chasers' factors catches her. */
    static final int QUARRY_FACTOR = 1;
    /** How far ahead of the chasers' front rank she is built, metres. */
    static final int LEAD_METRES = 150;
    /** Each chaser's side, in turn: five take {@code ChaseBerths} 0 to 4. */
    static final List<String> SIDES = List.of("behind", "above", "below", "behind", "behind");
    /** How long she is in warp, seen going, before the chasers go: 8 s. */
    static final int HEAD_START_TICKS = 160;
    /** How long after the last is in she flies on with them before she drops out: 45 s. */
    static final int RIDE_TICKS = 900;
    /** The last words of every chase. */
    static final String OVER = "The chase is over.";
    /** How long the tear's words stand before "all in" takes their place: the Movie's 3.4 s, near enough. */
    static final int TEAR_READ_TICKS = 60;
    /** The cast picker's role for the ship chased. */
    static final String QUARRY_ROLE = "quarry";
    /** The cast picker's role for {@code chase-fly}'s one chaser. */
    static final String CHASER_ROLE = "chaser";
    /** How long the running step lasts before it renews itself. */
    private static final int HOLD_TICKS = 5_000;
    /** The hulls a role offers, the Endeavour first. */
    private static final List<CastHull> HULLS = List.of(CastHull.ENDEAVOUR, CastHull.RESOLUTION,
            CastHull.RESOLUTION_2, CastHull.RESOLUTION_3, CastHull.RESOLUTION_4, CastHull.RESOLUTION_5);
    /**
     * The Kestrel unless another is cast: a Resolution, another class from her chasers (the owner, 2026-12-30), and
     * the Endeavour's own two-deck sister, so she carries a warp drive, a bridge, air and gravity for a rider, and is
     * small enough (under 4,096 blocks) to share a bubble with five chasers.
     */
    static final CastHull QUARRY_HULL = CastHull.RESOLUTION;

    private final Mode mode;
    private final Warp.Kind kind;
    private final WarpScenario.Orders orders;

    /**
     * @param mode whose bridge the player is on
     * @param kind how every ship goes to warp
     * @param orders how the ships are ordered
     */
    public ChaseScenario(Mode mode, Warp.Kind kind, WarpScenario.Orders orders) {
        this.mode = Objects.requireNonNull(mode, "mode");
        this.kind = Objects.requireNonNull(kind, "kind");
        this.orders = Objects.requireNonNull(orders, "orders");
    }

    @Override
    public String id() {
        return (kind == Warp.Kind.NORMAL ? "" : kind.name().toLowerCase(Locale.ROOT) + "-") + "chase" + switch (mode) {
            case CHASER -> "";
            case QUARRY -> "-quarry";
            case FLY -> "-fly";
        };
    }

    @Override
    public String title() {
        String by = kind == Warp.Kind.NORMAL ? "" : " BY " + kind.name();
        return switch (mode) {
            case CHASER -> "CHASE" + by;
            case QUARRY -> "CHASE" + by + ", ABOARD THE " + QUARRY.toUpperCase(Locale.ROOT);
            case FLY -> "FLY THE CHASE" + by;
        };
    }

    @Override
    public String summary() {
        return switch (mode) {
            case CHASER -> "a chase from the lead chaser's bridge: the " + QUARRY + " is in warp, and you and the"
                    + " others come up on her and break into her bubble by yourselves";
            case QUARRY -> "a chase from the " + QUARRY + "'s bridge: she is in warp, and the chasers come up on her"
                    + " and break into her bubble";
            case FLY -> "a chase you fly: the " + QUARRY + " is in warp, and from the Endeavour's Helm you give every"
                    + " order to catch her";
        };
    }

    @Override
    public Optional<ScenarioSize> size() {
        return mode == Mode.FLY ? Optional.empty() : Optional.of(SIZE);
    }

    @Override
    public List<ScenarioRole> roles() {
        List<ShipOption> options = HULLS.stream().map(CastHull::option).toList();
        List<ShipOption> hers = new ArrayList<>();
        hers.add(QUARRY_HULL.option());
        options.stream().filter(option -> !option.equals(QUARRY_HULL.option())).forEach(hers::add);
        List<ScenarioRole> roles = new ArrayList<>();
        roles.add(new ScenarioRole(QUARRY_ROLE, "Chased: the " + QUARRY, List.copyOf(hers)));
        if (mode == Mode.FLY) {
            roles.add(new ScenarioRole(CHASER_ROLE, "Chaser: yours", options));
        } else {
            for (int i = 1; i <= SIZE.max(); i++) {
                roles.add(new ScenarioRole(chaserRole(i - 1), "Chaser " + i, options));
            }
        }
        return List.copyOf(roles);
    }

    /** The cast picker's role for chaser {@code index}, the lead's 0. */
    private String chaserRole(int index) {
        return mode == Mode.FLY ? CHASER_ROLE : "chaser_" + (index + 1);
    }

    @Override
    public ArenaPlan arena() {
        return new ArenaPlan(-16, 16, -24, 36, 26);
    }

    @Override
    public ArenaPlan arena(ScenarioRun run) {
        int minX = 0;
        int maxX = 0;
        int minZ = 0;
        int maxZ = 0;
        for (BlockCell place : places(count(run))) {
            minX = Math.min(minX, place.x());
            maxX = Math.max(maxX, place.x());
            minZ = Math.min(minZ, place.z());
            maxZ = Math.max(maxZ, place.z());
        }
        return new ArenaPlan(minX - 16, maxX + 16, minZ - 24, maxZ + 36, 26 + 2 * (int) WarpFormation.RISE);
    }

    @Override
    public boolean guardsArena() {
        return false;
    }

    /** They can only go to warp in space, so they are built there wherever the player stands. */
    @Override
    public ScenarioStartRequest settle(ScenarioStartRequest request) {
        BlockCell centre = WarpScenario.CENTRE;
        return new ScenarioStartRequest(SpaceDimension.KEY, new WorldPoint(centre.x() + 0.5, centre.y(),
                centre.z() + 0.5), 0, request.player(), mode == Mode.FLY ? request.size() : chasersOf(request),
                request.ship(), request.cast());
    }

    private int count(ScenarioRun run) {
        return mode == Mode.FLY ? 1 : run.context().size();
    }

    /**
     * How many chasers a start flies, read from the start as it was typed, before its cast is filled in with every
     * role's default: the size asked for, or, with none, the last chaser its cast names (a live test's {@code cast
     * chaser_1=endeavour chaser_2=resolution} from the console, which can name no size): a chaser named is a chaser
     * flown.
     *
     * @param request the start as typed
     * @return the size to resolve; empty for the default
     */
    static java.util.OptionalInt chasersOf(ScenarioStartRequest request) {
        if (request.size().isPresent()) {
            return request.size();
        }
        int named = 0;
        for (int i = 1; i <= SIZE.max(); i++) {
            if (request.castIn(CHASER_ROLE + "_" + i).isPresent()) {
                named = i;
            }
        }
        return named == 0 ? java.util.OptionalInt.empty() : java.util.OptionalInt.of(named);
    }

    /**
     * Where each ship is built, as an offset from the lead chaser's: the chasers in the warp formation, laid out from
     * the lane's heading, and the Kestrel ahead of their front rank on it. The Kestrel is last.
     *
     * @param chasers how many chasers
     * @return the chasers' places in order, then hers
     */
    List<BlockCell> places(int chasers) {
        int count = Math.max(SIZE.min(), Math.min(SIZE.max(), chasers));
        WorldVector lane = orders.lane(WarpScenario.ORIGIN, WarpScenario.DESTINATION).orElse(new WorldVector(0, 0, 1));
        List<BlockCell> places = new ArrayList<>();
        places.add(new BlockCell(0, 0, 0));
        for (int i = 1; i < count; i++) {
            places.add(WarpFormation.cell(i, lane.x(), lane.z()));
        }
        double ahead = WarpFormation.AHEAD * (count / 2) + LEAD_METRES;
        places.add(new BlockCell((int) Math.round(lane.x() * ahead), 0, (int) Math.round(lane.z() * ahead)));
        return List.copyOf(places);
    }

    /**
     * A chaser: her hull, block for block, with a better warp scanner in place of her standard one: a capital one
     * reads the lane SLIPSTREAM needs, a supercapital one also the wake of a ship already in warp.
     *
     * @param hull the Endeavour or a Resolution
     * @param grade the scanner's class
     * @return her blocks
     */
    static Blueprint chaserBlueprint(CastHull hull, ComponentGrade grade) {
        return hull.blueprint().set(scannerCell(hull), GradedBlocks.variant(WarpScannerTypes.WARP_SCANNER_BLOCK,
                grade), BlockFacing.SOUTH);
    }

    private static BlockCell scannerCell(CastHull hull) {
        return hull == CastHull.ENDEAVOUR ? EndeavourHull.WARP_SCANNER_CELL : ResolutionHull.WARP_SCANNER_CELL;
    }

    private static BlockCell bridgeOf(CastHull hull) {
        return hull == CastHull.ENDEAVOUR ? EndeavourHull.BRIDGE_STANDING : ResolutionHull.BRIDGE_STANDING;
    }

    /**
     * Where the player is put aboard and what they face, in her blueprint's cells: in {@code chase-fly}, which tells
     * them they are at her Helm, before the Helm and looking at it, one press of use from opening it; in the chases
     * they watch, on the bridge's centreline facing the bow.
     *
     * @param hull the ship they are put aboard
     * @param mode the chase they are in
     * @return their standing
     */
    static Standing standFor(CastHull hull, Mode mode) {
        BlockCell bridge = bridgeOf(hull);
        if (mode == Mode.FLY) {
            return Standing.atHelm(hull.blueprint(), bridge);
        }
        return new Standing(bridge, bridge.offset(0, 1, 60));
    }

    private static CastHull hullOf(ScenarioRun run, String role) {
        CastHull hull = CastHull.cast(run, role, QUARRY_ROLE.equals(role) ? QUARRY_HULL : CastHull.ENDEAVOUR);
        if (!HULLS.contains(hull)) {
            throw new ScenarioException("a chase casts the Endeavour or a Resolution, not " + hull.shipName());
        }
        return hull;
    }

    @Override
    public List<ScenarioStep> script(ScenarioRun run) {
        List<BlockCell> places = places(count(run));
        int chasers = places.size() - 1;
        List<CrewedShip> ships = new ArrayList<>();
        List<CastHull> hulls = new ArrayList<>();
        List<BlockRegion> footprints = new ArrayList<>();
        for (int i = 0; i < places.size(); i++) {
            CastHull hull = hullOf(run, i == chasers ? QUARRY_ROLE : chaserRole(i));
            hulls.add(hull);
            ships.add(new CrewedShip(i == chasers ? QUARRY : WarpScenario.shipName(i)));
            BlockCell at = places.get(i);
            BlockRegion bounds = hull == CastHull.ENDEAVOUR
                    ? BlockRegion.between(WarpScenario.FOOTPRINT.min().offset(-WarpScenario.CENTRE.x(),
                            -WarpScenario.CENTRE.y(), -WarpScenario.CENTRE.z()), WarpScenario.FOOTPRINT.max().offset(
                                    -WarpScenario.CENTRE.x(), -WarpScenario.CENTRE.y(), -WarpScenario.CENTRE.z()))
                    : BlockRegion.between(hull.bounds().min().offset(0, 1, 0), hull.bounds().max().offset(0, 1, 0));
            footprints.add(BlockRegion.between(WarpScenario.CENTRE.offset(bounds.min().x() + at.x(), bounds.min().y()
                    + at.y(), bounds.min().z() + at.z()), WarpScenario.CENTRE.offset(bounds.max().x() + at.x(),
                            bounds.max().y() + at.y(), bounds.max().z() + at.z())));
        }
        List<ScenarioStep> steps = new ArrayList<>();
        int aboard = mode == Mode.QUARRY ? chasers : 0;
        // Two lines told in one tick are read one after the other, most important first, never one over the other.
        CaptionQueue captions = new CaptionQueue(ChaseStaging::importance);
        steps.add(pace());
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "setting-up", "tell the player it is being set up",
                r -> told(r, ChaseStaging.SETUP_HOLD_TICKS).accept(ChaseStaging.building(mode,
                        ships.get(aboard).name(), chasers))));
        steps.add(ScenarioBuild.openSpaceArena(SpaceDimension.KEY, WarpScenario.CENTRE, arena(run), footprints));
        // The Kestrel first, so she is ready to go while the chasers are built; then the chasers, one after another.
        steps.addAll(build(hulls.get(chasers), ships.get(chasers), ScenarioShip.keyOf(QUARRY), places.get(chasers),
                hulls.get(chasers).blueprint()));
        ComponentGrade scanner = mode == Mode.FLY ? ComponentGrade.SUPERCAPITAL : ComponentGrade.CAPITAL;
        for (int i = 0; i < chasers; i++) {
            steps.addAll(build(hulls.get(i), ships.get(i), i == 0 ? "" : ScenarioShip.keyOf(ships.get(i).name()),
                    places.get(i), chaserBlueprint(hulls.get(i), scanner)));
        }
        steps.add(ScenarioBuild.releaseSpawns());
        List<String> names = new ArrayList<>();
        for (int i = 0; i < chasers; i++) {
            names.add(ships.get(i).name());
        }
        CrewedShip player = ships.get(aboard);
        Standing bridge = standFor(hulls.get(aboard), mode);
        if (mode == Mode.FLY) {
            Fly fly = new Fly(orders, kind, ships.get(0).name());
            java.util.function.Predicate<ScenarioRun> tick = r -> {
                fly.tick(ships.get(chasers).ship(r.context()).key(), ships.get(0).ship(r.context()).key(),
                        r.elapsedTicks(), queued(r, ChaseStaging.BEAT_HOLD_TICKS, captions), r::note);
                captions.due(r.elapsedTicks(), fly.over()).ifPresent(r::caption);
                return fly.over();
            };
            steps.add(staging(fly::readyToBoard, fly::over, fly::staging, tick, captions));
            steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "aboard", "bring the player to the Helm",
                    r -> board(r, player, bridge, fly.over(), fly.boarded(r.elapsedTicks()), captions)));
            steps.add(running("fly the chase yourself", tick, fly::failure));
        } else {
            Hunt hunt = new Hunt(orders, kind, mode == Mode.QUARRY, names);
            java.util.function.Predicate<ScenarioRun> tick = r -> {
                List<ShipKey> keys = new ArrayList<>();
                for (int i = 0; i < chasers; i++) {
                    keys.add(ships.get(i).ship(r.context()).key());
                }
                hunt.tick(ships.get(chasers).ship(r.context()).key(), keys, r.elapsedTicks(),
                        queued(r, ChaseStaging.BEAT_HOLD_TICKS, captions), r::note);
                captions.due(r.elapsedTicks(), hunt.over()).ifPresent(r::caption);
                return hunt.over();
            };
            steps.add(staging(hunt::readyToBoard, hunt::over, hunt::staging, tick, captions));
            steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "aboard", "bring the player aboard",
                    r -> board(r, player, bridge, hunt.over(), hunt.boarded(r.elapsedTicks(), r::note), captions)));
            steps.add(running("the chase, by itself", tick, hunt::failure));
        }
        return steps;
    }

    /**
     * Each line the player is told goes to chat and the log, and to his client as a caption shown for {@code hold}
     * ticks; the last words, and a ship left behind, are shown longer.
     */
    private static Consumer<String> told(ScenarioRun run, int hold) {
        return line -> {
            run.beat(line);
            run.caption(ChaseStaging.caption(line, line.endsWith(OVER) ? ChaseStaging.END_HOLD_TICKS : hold));
        };
    }

    /**
     * Each line the player is told goes to chat and the log at once, and to his client as a caption through the
     * run's queue, so that two told in one tick are both read ({@link CaptionQueue}).
     */
    private static Consumer<String> queued(ScenarioRun run, int hold, CaptionQueue captions) {
        return line -> {
            run.beat(line);
            captions.tell(line, line.endsWith(OVER) ? ChaseStaging.END_HOLD_TICKS : hold, run.elapsedTicks());
        };
    }

    /**
     * The setup the player waits through before he is brought aboard: the chase is ticked as it will be, until every
     * ship waits only to be sent (and in a chaser's chase the Kestrel is in warp), or the chase is already over.
     */
    private ScenarioStep staging(java.util.function.LongPredicate ready, java.util.function.BooleanSupplier over,
            java.util.function.Supplier<String> state, java.util.function.Predicate<ScenarioRun> tick,
            CaptionQueue captions) {
        return ScenarioStep.of(ScenarioLifecycle.SETUP, "stage", "charge every drive before the player is aboard",
                ChaseStaging.SETUP_TIMEOUT_TICKS + 20, r -> queued(r, ChaseStaging.SETUP_HOLD_TICKS, captions).accept(
                        ChaseStaging.charging(mode)), r -> {
                            tick.test(r);
                            if (over.getAsBoolean()) {
                                return StepOutcome.DONE;
                            }
                            if (ready.test(r.elapsedTicks())) {
                                queued(r, ChaseStaging.SETUP_HOLD_TICKS, captions).accept(mode == Mode.QUARRY
                                        ? ChaseStaging.readyToGo() : ChaseStaging.sheIsInWarp());
                                return StepOutcome.DONE;
                            }
                            if (r.stepElapsedTicks() >= ChaseStaging.SETUP_TIMEOUT_TICKS) {
                                r.note("CHASE-STAGE the setup took two minutes, so the player is brought aboard as it"
                                        + " stands: " + state.get());
                                return StepOutcome.DONE;
                            }
                            return StepOutcome.CONTINUE;
                        }, r -> "the setup: " + state.get());
    }

    /** Brings him aboard with the words for it, unless the chase was over before he could be. */
    private static void board(ScenarioRun run, CrewedShip aboard, Standing bridge, boolean over, String line,
            CaptionQueue captions) {
        if (over) {
            return;
        }
        bring(run, aboard, bridge, line, captions);
    }

    /**
     * How the running step ends once the chase is over: done when somebody broke in, failed with why when nobody did.
     *
     * @param failure why nobody broke in, empty when somebody did
     * @return the step's outcome
     */
    static StepOutcome ended(Optional<String> failure) {
        return failure.<StepOutcome>map(StepOutcome::fail).orElse(StepOutcome.DONE);
    }

    /**
     * The shortest warp the Kestrel can fly and still be broken into, ticks: her 8 s lead, the chasers' spin-up, the
     * Movie's 17 s of CLOSING from their first solve, the last of five tears' beats, and the 10 s they must be in
     * before she is out, with a solve's second either side. The warp's own rules decide it; this only adds them up.
     *
     * @param kind how they go
     * @return those ticks
     */
    static long chaseTripTicks(Warp.Kind kind) {
        return HEAD_START_TICKS + WarpTuning.standard().spinUpTicks(kind) + ChaseBerths.APPROACH_TICKS
                + ChaseBerths.beat(kind, ChaseBerths.MOST - 1) + SlipstreamSolve.JOIN_MIN_TICKS
                + 2L * SlipstreamSolve.RESOLVE_TICKS;
    }

    /**
     * @param kind how she goes
     * @param laneMetres her lane's length
     * @param secondsPerLightYear this server's pace
     * @return her transit at {@link #QUARRY_FACTOR}, ticks, as her drive works it out
     */
    static double tripTicks(Warp.Kind kind, double laneMetres, double secondsPerLightYear) {
        double ticks = 1000.0 / SlipstreamSolve.permillePerTick(laneMetres, QUARRY_FACTOR, kind, secondsPerLightYear);
        return kind == Warp.Kind.NORMAL ? ticks : Math.max(WarpDriveModel.MIN_SHAPED_TRANSIT_TICKS, ticks);
    }

    /**
     * A live test of 2026-12-30: at 1.5 s a light-year the Kestrel was at Alpha Centauri 22 s after she went,
     * too soon for anyone to break in, and the chasers flew past her for nothing. When this server's pace leaves her
     * too short a warp, the chase is not started, and says so with the setting that would make room.
     *
     * @param kind how they go
     * @param laneMetres her lane's length
     * @param secondsPerLightYear this server's pace
     * @return why the chase cannot be flown here; empty when it can
     */
    static Optional<String> tooFast(Warp.Kind kind, double laneMetres, double secondsPerLightYear) {
        double trip = tripTicks(kind, laneMetres, secondsPerLightYear);
        long needed = chaseTripTicks(kind);
        if (trip >= needed) {
            return Optional.empty();
        }
        double least = Math.ceil(secondsPerLightYear * needed / trip * 10 - 1e-9) / 10;
        return Optional.of(String.format(Locale.ROOT, "This server's warp is too fast for a chase: the %s would be at"
                + " %s %d s after she goes to warp, and a break-in needs %d s of her warp (her %d s lead, the"
                + " chasers' spin-up, %d s closing in, and %d s inside before she is out). seconds_per_light_year"
                + " is %s; set it to at least %s in config/voidcraft-warp.properties (the default is 30), and start"
                + " the chase again.", QUARRY, WarpScenario.Leg.FAR, Math.round(trip / 20), (needed + 19) / 20,
                HEAD_START_TICKS / 20, ChaseBerths.APPROACH_TICKS / 20, SlipstreamSolve.JOIN_MIN_TICKS / 20,
                plain(secondsPerLightYear), plain(least)));
    }

    private static String plain(double value) {
        return value == Math.rint(value) ? Long.toString((long) value) : Double.toString(value);
    }

    /** The first step: this server's pace must leave the Kestrel a warp long enough to be broken into. */
    private ScenarioStep pace() {
        return ScenarioStep.of(ScenarioLifecycle.SETUP, "pace", "check this server's warp leaves time for a chase",
                20, r -> { }, r -> {
                    java.util.OptionalDouble lane = orders.laneMetres(WarpScenario.ORIGIN, WarpScenario.DESTINATION);
                    java.util.OptionalDouble seconds = orders.secondsPerLightYear();
                    if (lane.isEmpty() || seconds.isEmpty()) {
                        r.note("CHASE-STAGE pace unknown: no lane length or no pace to judge by");
                        return StepOutcome.DONE;
                    }
                    r.note("CHASE-STAGE pace secondsPerLightYear=" + plain(seconds.getAsDouble()) + " herTripTicks="
                            + Math.round(tripTicks(kind, lane.getAsDouble(), seconds.getAsDouble()))
                            + " neededTicks=" + chaseTripTicks(kind));
                    Optional<String> refused = tooFast(kind, lane.getAsDouble(), seconds.getAsDouble());
                    if (refused.isPresent()) {
                        told(r, ChaseStaging.END_HOLD_TICKS).accept(refused.get());
                        return StepOutcome.fail(refused.get());
                    }
                    return StepOutcome.DONE;
                }, r -> "");
    }

    /** The running step: done when the chase is over, so the run ends with the ships the player's. */
    private static ScenarioStep running(String description, java.util.function.Predicate<ScenarioRun> tickOver,
            java.util.function.Supplier<Optional<String>> failure) {
        return ScenarioStep.of(ScenarioLifecycle.RUNNING, "chase", description, HOLD_TICKS + 1, r -> { }, r -> {
            if (tickOver.test(r)) {
                return ended(failure.get());
            }
            return r.stepElapsedTicks() >= HOLD_TICKS ? StepOutcome.goTo("chase") : StepOutcome.CONTINUE;
        }, r -> "the chase; /voidcraftdev scenario stop takes the ships away");
    }

    private static List<ScenarioStep> build(CastHull hull, CrewedShip ship, String prefix, BlockCell at,
            Blueprint blueprint) {
        if (hull == CastHull.ENDEAVOUR) {
            return SandboxScenario.endeavour(ship, prefix, at.x(), at.y(), at.z(), BlockFacing.SOUTH, false,
                    blueprint, SandboxScenario.fitted(), PresetDroneBays.ENDEAVOUR);
        }
        // A Resolution's steps are labelled by her version, so two of one version are told apart by her name.
        String label = ScenarioShip.keyOf(ship.name());
        List<ScenarioStep> steps = new ArrayList<>();
        for (ScenarioStep step : hull.build(ship, label, at.x(), at.z(), blueprint, hull.fitted(), false)) {
            steps.add(step.label().startsWith(label) ? step : new ScenarioStep(label + "-" + step.label(),
                    step.description(), step.phase(), step.timeoutTicks(), step.enter(), step.poll(),
                    step.diagnose(), step.staging(), step.gate()));
        }
        return steps;
    }

    /** Puts the player on the bridge of the ship they ride, facing her bow, and tells them what comes. */
    private static void bring(ScenarioRun run, CrewedShip aboard, Standing bridge, String line,
            CaptionQueue captions) {
        ScenarioContext ctx = run.context();
        if (ctx.request().player().isEmpty()) {
            run.note("no player to bring aboard: the chase runs by itself");
            return;
        }
        UUID player = ctx.request().player().orElseThrow();
        ScenarioShip ship = aboard.ship(ctx);
        ScenarioReadouts readouts = new ScenarioReadouts(ctx.systems());
        ShipFrame frame = readouts.frame(ship).orElseThrow(
                () -> new ScenarioException(ship.name() + " has no readable frame"));
        BlockCell at = ship.local(bridge.feet());
        WorldPoint feet = frame.toWorld(new ModelPoint(at.x() + 0.5, at.y() + Standing.FEET_LIFT, at.z() + 0.5));
        WorldPoint toward = frame.toWorld(ship.local(bridge.look()).centreInModel());
        ScenarioStage.ObserverSnapshot before = ctx.stage().boardPlayerAcross(player, SpaceDimension.KEY, feet,
                toward)
                .orElseThrow(() -> new ScenarioException("the player has left"));
        ctx.resources().hold("the player, brought aboard", () -> {
            if (!ctx.stage().returnPlayerAcross(before)) {
                throw new ScenarioStageException("the player is offline; they will be put back where they started"
                        + " when they rejoin");
            }
        });
        queued(run, ChaseStaging.ABOARD_HOLD_TICKS, captions).accept(line);
    }

    /** The Movie's beats ({@code wordsInv}), in the order they come. */
    enum Beat { HER_GOING, GO, AHEAD, CLOSING, BREAKING, FIRST_IN, ALL_IN }

    /**
     * What the player is told at a beat, in the Movie's words: short, by the drive they go by and from whose bridge.
     *
     * @param kind the drive
     * @param quarryView whether the player is aboard the Kestrel
     * @param beat the beat
     * @param count how many chasers went, or (ALL_IN) are in
     * @param seconds (CLOSING, BREAKING) seconds to the first tear
     * @return the line; empty when the beat is not told from that bridge
     */
    static String words(Warp.Kind kind, boolean quarryView, Beat beat, int count, int seconds) {
        boolean many = count > 1;
        String contact = " Contact in " + seconds + " s.";
        if (quarryView) {
            return switch (beat) {
                case HER_GOING -> switch (kind) {
                    case NORMAL -> "A quiet trip through warp, on the " + QUARRY + ".";
                    case TRANSWARP -> "Flying in your own tunnel, on the " + QUARRY + ".";
                    case RIPTIDE -> "Riding your own stream, on the " + QUARRY + ".";
                };
                case GO -> switch (kind) {
                    case NORMAL -> many ? count + " ships are coming up behind." : "A ship is coming up behind.";
                    case TRANSWARP -> many ? count + " tunnels chase her down." : "A second tunnel chases her down.";
                    case RIPTIDE -> many ? count + " ships come up like comets." : "A ship comes up like a comet.";
                };
                case AHEAD -> "";
                case CLOSING -> switch (kind) {
                    case NORMAL -> (many ? count + " VESSELS" : "VESSEL") + " CLOSING IN." + contact;
                    case TRANSWARP -> "SOMETHING IS CHASING US. Behind, and closing.";
                    case RIPTIDE -> (many ? count + " VESSELS" : "VESSEL") + " COMING ALONGSIDE.";
                };
                // Up to the tear the wall holds: the Movie says only that they close in, and how soon.
                case BREAKING -> switch (kind) {
                    case NORMAL -> (many ? count + " VESSELS" : "VESSEL") + " CLOSING IN." + contact;
                    case TRANSWARP -> "TUNNEL WALL CRACKING. Another tunnel is boring in.";
                    case RIPTIDE -> "Your stream is pulling " + (many ? "them" : "it") + " in.";
                };
                // The tear: the first of them is through the wall.
                case FIRST_IN -> switch (kind) {
                    case NORMAL -> "WARP BUBBLE BREACHED." + (many ? " In " + count + " places."
                            : " Vessel in your bubble.");
                    case TRANSWARP -> (many ? count + " VESSELS" : "VESSEL") + " IN OUR TUNNEL.";
                    case RIPTIDE -> many ? count + " SHIPS IN OUR STREAM." : "IT'S IN OUR STREAM.";
                };
                case ALL_IN -> (many ? "They're all round you." : "They're right beside you.") + switch (kind) {
                    case NORMAL -> "";
                    case TRANSWARP -> " Nobody slowed down.";
                    case RIPTIDE -> " All in one stream.";
                };
            };
        }
        return switch (beat) {
            case HER_GOING -> "The " + QUARRY + " is in warp. You go after her in " + HEAD_START_TICKS / 20 + " s.";
            case GO -> many ? "All " + count + " of you go after her." : "You go after her.";
            case AHEAD -> switch (kind) {
                case NORMAL -> "Their bubble is dead ahead. " + (many ? "Every ship is in her own bubble."
                        : "You ride the same lane.");
                case TRANSWARP -> "Chasing the main ship. " + (many ? count + " ships, each in her own tunnel."
                        : "In your own tunnel.");
                case RIPTIDE -> "The main ship's stream is ahead. " + (many ? "Every ship trails her own light."
                        : "You trail your own light.");
            };
            case CLOSING -> switch (kind) {
                case NORMAL -> "You're faster, so it gets closer." + contact;
                case TRANSWARP -> "Her tunnel is right ahead. Boring in." + contact;
                case RIPTIDE -> "Coming up beside the stream." + contact;
            };
            case BREAKING -> switch (kind) {
                case NORMAL -> "Nearly there. " + (many ? "Each ship picks her own spot." : "Straight at their wall.");
                case TRANSWARP -> "Punching through her wall.";
                case RIPTIDE -> "The stream grabs you.";
            };
            case FIRST_IN -> switch (kind) {
                case NORMAL -> "You slip inside.";
                case TRANSWARP -> "You're in her tunnel. Still flying, full speed.";
                case RIPTIDE -> "Your light melts into it.";
            };
            case ALL_IN -> switch (kind) {
                case NORMAL -> many ? "Your ships are round them. The " + QUARRY + " is right there."
                        : "You're in their bubble. The " + QUARRY + " is right there.";
                case TRANSWARP -> many ? "Your ships spread out round her." : "You're right beside her.";
                case RIPTIDE -> "You're in her stream. " + (many ? "Your ships are round her." : "Right beside her.");
            };
        };
    }

    /** Her bubble, tunnel or stream, by the drive they go by. */
    static String inside(Warp.Kind kind) {
        return switch (kind) {
            case NORMAL -> "bubble";
            case TRANSWARP -> "tunnel";
            case RIPTIDE -> "stream";
        };
    }

    /** Whether a chase failed because she outran it: she got away. */
    static boolean outran(Warp.Refusal why) {
        return why == Warp.Refusal.NOT_FASTER || why == Warp.Refusal.SHE_IS_FASTER
                || why == Warp.Refusal.CATCH_TOO_LATE;
    }

    private static String lower(String line) {
        return line.isEmpty() ? line : Character.toLowerCase(line.charAt(0)) + line.substring(1);
    }

    /**
     * One run's chase that runs by itself, without the world: the Kestrel's one warp, the chasers' SLIPSTREAM orders
     * and their one warp together 8 s after she is in warp, her drop out 45 s after the last is in, and what the player
     * is told. Each ship's orders go through her own {@link WarpScenario.Leg}, so its limits hold. Pure, but for the
     * orders given.
     */
    static final class Hunt {
        /** The longest the first chaser ready waits for the others, ticks: half a minute. */
        static final int WAIT_TICKS = WarpAutopilot.HOLD_TICKS;

        private final WarpScenario.Orders orders;
        private final Warp.Kind kind;
        private final boolean aboardQuarry;
        private final List<String> names;
        private final WarpScenario.Leg quarry;
        private final List<WarpScenario.Leg> legs = new ArrayList<>();
        /** Each chaser's handle for the Kestrel, once her scanner has read her. */
        private final Map<Integer, Integer> handles = new HashMap<>();
        /** The chasers left behind before the others went, and why. */
        private final Map<Integer, String> stayed = new LinkedHashMap<>();
        private final Set<Integer> went = new LinkedHashSet<>();
        private final Set<Integer> done = new LinkedHashSet<>();
        private final Map<Integer, Warp.ChaseJoin> was = new HashMap<>();
        private final Set<Integer> in = new LinkedHashSet<>();
        private final Map<Integer, String> failed = new LinkedHashMap<>();
        /** Each chaser's latest solve that said she could not catch her, in her crew's words. */
        private final Map<Integer, String> outrun = new HashMap<>();
        /** Why nobody broke in, once that is the end; null while somebody may. */
        private String failure;
        private final Set<Beat> told = new LinkedHashSet<>();
        private boolean factored;
        private boolean sent;
        private long herTransitAt = -1;
        private long firstPoised = -1;
        private long lastIn = -1;
        /** When the tear's own words were told: his ship's, or on her bridge the first through her wall. */
        private long tornAt = -1;
        private boolean dropped;
        private boolean over;
        /** When the player was brought aboard (or would have been, with nobody to bring), -1 before. */
        private long boardedAt = -1;
        /** On the Kestrel's bridge: whether she has been sent, {@value ChaseStaging#GO_AFTER_BOARD_TICKS} after. */
        private boolean herSent;
        private boolean closingNoted;

        /**
         * @param orders how each ship is ordered
         * @param kind how every ship goes
         * @param aboardQuarry whether the player rides the Kestrel
         * @param names each chaser's name, the lead's first
         */
        Hunt(WarpScenario.Orders orders, Warp.Kind kind, boolean aboardQuarry, List<String> names) {
            this.orders = Objects.requireNonNull(orders, "orders");
            this.kind = Objects.requireNonNull(kind, "kind");
            this.aboardQuarry = aboardQuarry;
            this.names = List.copyOf(names);
            this.quarry = new WarpScenario.Leg(orders, true, kind);
            // On her bridge she waits, charged, for him to be brought aboard, and goes 5 s after.
            quarry.holdForTheOthers(aboardQuarry);
            for (int i = 0; i < names.size(); i++) {
                int index = i;
                WarpScenario.Leg leg = new WarpScenario.Leg(orders, true, kind, ship -> orders.drive(ship.value()
                        + " slipstream " + handles.get(index) + " " + SIDES.get(index % SIDES.size())));
                leg.holdForTheOthers(true);
                legs.add(leg);
            }
        }

        /**
         * Whether the player may be brought aboard now: on a chaser's bridge, the Kestrel has been in warp long enough
         * that his ship goes {@value ChaseStaging#GO_AFTER_BOARD_TICKS} ticks after he is aboard without cutting her
         * 8 s lead, and every chaser still in it waits only to be sent (or the first has waited half a minute for the
         * rest); on hers, she and they wait only to be sent. True once it is over, so that the setup ends.
         *
         * @param now the run's clock, ticks
         * @return whether he is brought aboard
         */
        boolean readyToBoard(long now) {
            if (over) {
                return true;
            }
            if (boardedAt >= 0) {
                return true;
            }
            boolean chasersReady = true;
            boolean anyPoised = false;
            for (int i = 0; i < legs.size(); i++) {
                if (!stayed.containsKey(i) && !went.contains(i)) {
                    boolean poised = legs.get(i).poised();
                    anyPoised |= poised;
                    chasersReady &= poised;
                }
            }
            boolean waited = anyPoised && firstPoised >= 0 && now - firstPoised >= WAIT_TICKS;
            if (aboardQuarry) {
                return quarry.poised() && (chasersReady || waited);
            }
            return herTransitAt >= 0 && now - herTransitAt >= HEAD_START_TICKS - ChaseStaging.GO_AFTER_BOARD_TICKS
                    && (chasersReady || waited);
        }

        /**
         * The player is brought aboard now (or nobody is, with the same timing): the chasers go no sooner than
         * {@value ChaseStaging#GO_AFTER_BOARD_TICKS} ticks after, and on her bridge she goes then.
         *
         * @param now the run's clock, ticks
         * @param note what only the log is told
         * @return what he is told when he is brought aboard
         */
        String boarded(long now, Consumer<String> note) {
            if (boardedAt < 0) {
                boardedAt = now;
            }
            long goAt = aboardQuarry ? boardedAt + ChaseStaging.GO_AFTER_BOARD_TICKS
                    : Math.max(herTransitAt < 0 ? boardedAt : herTransitAt + HEAD_START_TICKS,
                            boardedAt + ChaseStaging.GO_AFTER_BOARD_TICKS);
            int seconds = (int) ((goAt - boardedAt + 19) / 20);
            note.accept("CHASE-STAGE boarded tick=" + boardedAt + " herTransit=" + herTransitAt + " goAt=" + goAt
                    + " waitSeconds=" + seconds);
            if (aboardQuarry) {
                return ChaseStaging.aboardQuarry(kind, names, seconds);
            }
            // He is told she is in warp as he comes aboard, not before: he did not see her go.
            told.add(Beat.HER_GOING);
            return ChaseStaging.aboardChaser(kind, names.get(0), names.subList(1, names.size()), seconds);
        }

        /** @return how far the setup has got, for the step's diagnosis */
        String staging() {
            List<String> waiting = new ArrayList<>();
            for (int i = 0; i < legs.size(); i++) {
                if (!stayed.containsKey(i) && !went.contains(i) && !legs.get(i).poised()) {
                    waiting.add(names.get(i));
                }
            }
            return (herTransitAt < 0 ? "the " + QUARRY + " is not in warp yet" : "the " + QUARRY + " is in warp")
                    + (waiting.isEmpty() ? "" : "; still charging: " + String.join(", ", waiting));
        }

        private void tell(Beat beat, int count, int seconds, Consumer<String> out) {
            if (told.add(beat)) {
                String line = words(kind, aboardQuarry, beat, count, seconds);
                if (!line.isEmpty()) {
                    out.accept(line);
                }
            }
        }

        /**
         * One look at every ship, once a tick.
         *
         * @param kestrel the Kestrel's key
         * @param chasers each chaser's key, in the order of the names
         * @param now the run's clock, ticks
         * @param beat what the player is told in chat
         * @param note what only the log is told
         */
        void tick(ShipKey kestrel, List<ShipKey> chasers, long now, Consumer<String> beat, Consumer<String> note) {
            if (over) {
                return;
            }
            if (!factored) {
                // By itself on its tick: a second order to her Helm in the same tick would take its place.
                factored = true;
                note.accept(QUARRY + ": factor: " + String.join(" / ", orders.drive(kestrel.value() + " factor "
                        + QUARRY_FACTOR)));
                return;
            }
            Warp.Progress hers = orders.progress(kestrel);
            WarpAutopilot.News herNews = quarry.tick(kestrel, hers, now, line -> { },
                    line -> note.accept(QUARRY + ": " + line));
            if (!sent && (herNews == WarpAutopilot.News.CALLED_OFF || herNews == WarpAutopilot.News.GAVE_UP)) {
                over = true;
                String why = herNews == WarpAutopilot.News.GAVE_UP ? lower(quarry.gaveUp(hers))
                        : "her warp was called off";
                failure = "the " + QUARRY + " never went to warp (" + why + ")";
                beat.accept("The " + QUARRY + " never went to warp (" + why + "), so there is nobody to chase. "
                        + OVER);
                return;
            }
            if (aboardQuarry && !herSent && boardedAt >= 0 && now - boardedAt >= ChaseStaging.GO_AFTER_BOARD_TICKS
                    && quarry.poised()) {
                herSent = true;
                quarry.holdForTheOthers(false);
                quarry.engage(kestrel, now, line -> note.accept(QUARRY + ": " + line));
            }
            if (herTransitAt < 0 && hers.state() == Warp.State.TRANSIT) {
                herTransitAt = now;
                note.accept("CHASE-STAGE herTransit tick=" + now);
                if (boardedAt >= 0) {
                    tell(Beat.HER_GOING, names.size(), 0, beat);
                }
            }
            for (int i = 0; i < legs.size(); i++) {
                if (stayed.containsKey(i) || done.contains(i)) {
                    continue;
                }
                if (!handles.containsKey(i) && !read(i, kestrel, chasers.get(i), hers, beat, note)) {
                    continue;
                }
                int index = i;
                Warp.Progress progress = orders.progress(chasers.get(i));
                WarpAutopilot.News news = legs.get(i).tick(chasers.get(i), progress, now, line -> { },
                        line -> note.accept(names.get(index) + ": " + line));
                if (!went.contains(i)) {
                    if (news == WarpAutopilot.News.GAVE_UP || news == WarpAutopilot.News.CALLED_OFF) {
                        stay(i, news == WarpAutopilot.News.GAVE_UP ? lower(legs.get(i).gaveUp(progress))
                                : "her warp was called off", beat);
                    } else if (progress.state().inWarp()) {
                        // Somebody sent her by hand: she is not waited for.
                        went.add(i);
                    }
                } else if (legs.get(i).over()) {
                    done.add(i);
                }
            }
            if (!sent) {
                send(chasers, now, beat, note);
            }
            if (!sent) {
                return;
            }
            news(chasers, now, beat, note);
            if (lastIn >= 0 && !dropped && now - lastIn >= RIDE_TICKS && hers.state() == Warp.State.TRANSIT) {
                dropped = true;
                note.accept(QUARRY + ": drops out, 45 s after the last chaser is in: " + String.join(" / ",
                        orders.drive(kestrel.value() + " abort")));
            }
            ending(hers, chasers, beat);
        }

        /** Whether chaser {@code i}'s scanner has read the Kestrel; while it cannot any more, she stays behind. */
        private boolean read(int i, ShipKey kestrel, ShipKey chaser, Warp.Progress hers, Consumer<String> beat,
                Consumer<String> note) {
            OptionalInt handle = orders.scanHandle(chaser, kestrel);
            if (handle.isPresent()) {
                handles.put(i, handle.getAsInt());
                note.accept(names.get(i) + ": her warp scanner reads the " + QUARRY + "'s field as handle "
                        + handle.getAsInt() + "; SLIPSTREAM " + SIDES.get(i % SIDES.size()));
                return true;
            }
            if (hers.state().inWarp() || quarry.over()) {
                // Her field formed and went, and this scanner never read it: there is nothing to pursue.
                stay(i, "her warp scanner never read the " + QUARRY + "'s field", beat);
            }
            return false;
        }

        private void stay(int i, String why, Consumer<String> beat) {
            stayed.put(i, why);
            beat.accept(names.get(i) + " stays behind: " + why + ".");
        }

        /** Sends them together once she has been in warp 8 s and every one still in it is poised. */
        private void send(List<ShipKey> chasers, long now, Consumer<String> beat, Consumer<String> note) {
            List<Integer> running = new ArrayList<>();
            List<Integer> poised = new ArrayList<>();
            for (int i = 0; i < legs.size(); i++) {
                if (!stayed.containsKey(i) && !went.contains(i)) {
                    running.add(i);
                    if (legs.get(i).poised()) {
                        poised.add(i);
                    }
                }
            }
            if (running.isEmpty()) {
                sent = true;
                return;
            }
            if (!poised.isEmpty() && firstPoised < 0) {
                firstPoised = now;
            }
            // Seen going: she is in warp 8 s before they go, and a chaser who went before her could never catch her.
            boolean headStart = herTransitAt >= 0 && now - herTransitAt >= HEAD_START_TICKS;
            // And he is aboard 5 s before his ship goes: he sees her go from outside no more, but is told it.
            boolean aboard = boardedAt >= 0 && now - boardedAt >= ChaseStaging.GO_AFTER_BOARD_TICKS;
            boolean all = poised.size() == running.size();
            if (!headStart || !aboard || poised.isEmpty() || !all && now - firstPoised < WAIT_TICKS) {
                return;
            }
            for (int i : running) {
                if (!poised.contains(i)) {
                    legs.get(i).standDown(chasers.get(i), line -> note.accept(names.get(i) + ": " + line));
                    stay(i, "her drive was still not ready when the others went", beat);
                }
            }
            went.addAll(poised);
            sent = true;
            note.accept("CHASE-STAGE go tick=" + now + " afterBoard=" + (now - boardedAt) + " afterHerTransit="
                    + (now - herTransitAt) + " ships=" + poised.size());
            tell(Beat.GO, poised.size(), 0, beat);
            for (int i : poised) {
                legs.get(i).holdForTheOthers(false);
                legs.get(i).engage(chasers.get(i), now, line -> note.accept(names.get(i) + ": " + line));
            }
        }

        /** What the chasers' pursuits do, told once a beat for the group. */
        private void news(List<ShipKey> chasers, long now, Consumer<String> beat, Consumer<String> note) {
            int soonest = Integer.MAX_VALUE;
            for (int i : went) {
                if (orders.progress(chasers.get(i)).state() == Warp.State.TRANSIT) {
                    tell(Beat.AHEAD, went.size(), 0, beat);
                }
                OptionalInt tear = orders.tearIn(chasers.get(i));
                if (tear.isPresent()) {
                    soonest = Math.min(soonest, tear.getAsInt());
                }
            }
            if (soonest != Integer.MAX_VALUE) {
                if (!closingNoted) {
                    closingNoted = true;
                    note.accept("CHASE-STAGE closing tick=" + now + " tearInTicks=" + soonest);
                }
                tell(Beat.CLOSING, went.size(), (Math.max(0, soonest) + 19) / 20, beat);
            }
            int toTear = soonest == Integer.MAX_VALUE ? 0 : (Math.max(0, soonest) + 19) / 20;
            for (int i : went) {
                Warp.ChaseJoin join = orders.chase(chasers.get(i));
                Warp.Refusal outran = orders.chaseOutrun(chasers.get(i));
                if (outran != Warp.Refusal.NONE) {
                    outrun.put(i, outran.text());
                } else if (join == Warp.ChaseJoin.PURSUING) {
                    outrun.remove(i);
                }
                Warp.ChaseJoin before = was.getOrDefault(i, Warp.ChaseJoin.NONE);
                if (join == before) {
                    continue;
                }
                was.put(i, join);
                if (join == Warp.ChaseJoin.BREAKING_IN) {
                    tell(Beat.BREAKING, went.size(), toTear, beat);
                } else if (join == Warp.ChaseJoin.IN_BUBBLE) {
                    in.add(i);
                    if (i == 0 && !aboardQuarry || aboardQuarry && in.size() == 1) {
                        // His own ship's tear, or on her bridge the first through her wall.
                        tell(Beat.FIRST_IN, aboardQuarry ? went.size() : 1, 0, beat);
                        tornAt = now;
                    } else if (went.size() > 1) {
                        // The others are told by name as they come in.
                        beat.accept(names.get(i) + " is in " + (aboardQuarry ? "your" : "her") + " "
                                + inside(kind) + ".");
                    }
                } else if (join == Warp.ChaseJoin.FAILED && !failed.containsKey(i)) {
                    String why = orders.chaseWhy(chasers.get(i)).text();
                    failed.put(i, why);
                    beat.accept(names.get(i) + "'s chase came to nothing: " + why + ".");
                }
            }
            if (lastIn < 0 && !in.isEmpty() && in.size() + failed.size() == went.size()) {
                lastIn = now;
            }
            // Not in the tick of the tear itself: its words are read first, as the Movie holds them to all in.
            if (lastIn >= 0 && (tornAt < 0 || now - tornAt >= TEAR_READ_TICKS)) {
                tell(Beat.ALL_IN, in.size(), 0, beat);
            }
        }

        /** Over once she is out of warp and every chaser in her bubble with her; or when nobody is left chasing. */
        private void ending(Warp.Progress hers, List<ShipKey> chasers, Consumer<String> beat) {
            if (went.isEmpty()) {
                over = true;
                failure = "nobody went after the " + QUARRY + reasons(stayed);
                beat.accept("Nobody went after the " + QUARRY + ". " + OVER);
                return;
            }
            if (in.isEmpty() && failed.size() == went.size()) {
                over = true;
                failure = nobodyIn();
                beat.accept("Nobody broke into the " + QUARRY + "'s " + inside(kind) + ": she " + (hers.state()
                        .inWarp() ? "flies on to " : "is out of warp at ") + WarpScenario.Leg.FAR + ". " + OVER);
                return;
            }
            if (hers.state().inWarp() || herTransitAt < 0) {
                return;
            }
            for (int i : in) {
                if (orders.progress(chasers.get(i)).state().inWarp()) {
                    return;
                }
            }
            over = true;
            int count = in.size();
            if (count == 0) {
                // Nobody broke in: each chaser not told why yet is told now, the player's own first.
                for (int i : went) {
                    if (!failed.containsKey(i)) {
                        String why = outrun.getOrDefault(i, "she was out of warp before you could break into her "
                                + inside(kind));
                        failed.put(i, why);
                        beat.accept(names.get(i) + "'s chase came to nothing: " + why + ".");
                    }
                }
                failure = nobodyIn();
                beat.accept("Nobody broke into the " + QUARRY + "'s " + inside(kind) + ": she " + (dropped
                        ? "dropped out of warp" : hers.dropCause() == Warp.DropCause.NONE ? "is out of warp at "
                                + WarpScenario.Leg.FAR : "dropped out of warp (" + hers.dropCause() + ")")
                        + ", and nobody comes out beside her. " + OVER);
                return;
            }
            String who = count == 0 ? "nobody comes" : count == went.size()
                    ? (count == 1 ? (aboardQuarry ? "the chaser comes" : "you come") : "all " + count + " come")
                    : count + " of " + went.size() + " come";
            String out = dropped
                    ? (aboardQuarry ? "You drop out of warp, and " + who + " out beside you."
                            : "The " + QUARRY + " drops out of warp, and " + who + " out beside her.")
                    : (hers.dropCause() == Warp.DropCause.NONE
                            ? "The " + QUARRY + " is out of warp at " + WarpScenario.Leg.FAR + ", and " + who
                                    + " out beside her."
                            : "The " + QUARRY + " dropped out of warp (" + hers.dropCause() + "), and " + who
                                    + " out beside her.");
            beat.accept(out + " " + OVER);
        }

        /** Why nobody broke in, with each chaser's reason. */
        private String nobodyIn() {
            Map<Integer, String> each = new LinkedHashMap<>();
            for (int i : went) {
                each.put(i, failed.getOrDefault(i, outrun.getOrDefault(i, "no reason was given")));
            }
            return "nobody broke into the " + QUARRY + "'s " + inside(kind) + reasons(each);
        }

        private String reasons(Map<Integer, String> each) {
            List<String> parts = new ArrayList<>();
            each.forEach((i, why) -> parts.add(names.get(i) + ": " + why));
            return parts.isEmpty() ? "" : " (" + String.join("; ", parts) + ")";
        }

        /** @return why nobody broke in, once that is how it ended; empty while somebody may, or somebody did */
        Optional<String> failure() {
            return Optional.ofNullable(failure);
        }

        /** @return whether the chase is over, and the ships are the player's */
        boolean over() {
            return over;
        }
    }

    /**
     * {@code chase-fly}, without the world: the Kestrel's one warp, and what the player who flies the chaser is told.
     * He gives her every order; the scenario only signs his drive off as his Engineering would, sets it to the
     * scenario's way, and when he is half way to her makes her go one factor faster, once (the Movie's
     * {@code flyStep}). 45 s after he is in she drops out with him. Pure, but for the orders given.
     */
    static final class Fly {
        /** How long after she is in warp he is brought to the Helm, ticks: 1 s. */
        static final int BOARD_AFTER_TRANSIT_TICKS = 20;
        /** What he is told once he is in her bubble: the Helm stays his (the master plan's section 9, step 5). */
        static final String INSIDE = "The Helm is yours in her bubble once you are through: fly and fight beside"
                + " her, but keep within 1,500 m of her or you drop out of warp alone.";
        /** How far he is from her, of how far he was when he went, when she speeds up. */
        static final double HALF_WAY = 0.45;
        /** How often his crew signs his drive off again while it waits, ticks. */
        private static final int SIGN_TICKS = 20;

        private final WarpScenario.Orders orders;
        private final Warp.Kind kind;
        private final WarpScenario.Leg quarry;
        private boolean factored;
        /** Why he did not get in, once that is the end. */
        private String failure;
        private boolean wayGiven;
        private long signedAt = -SIGN_TICKS;
        private long herTransitAt = -1;
        private double gap0 = Double.NaN;
        private boolean spedUp;
        private Warp.ChaseJoin was = Warp.ChaseJoin.NONE;
        private boolean catchTold;
        private boolean contactTold;
        private String fasterTold = "";
        private long inAt = -1;
        private int caughtPermille;
        private boolean dropped;
        private boolean over;
        private final String name;
        private long boardedAt = -1;

        /**
         * @param orders how the ships are ordered
         * @param kind how every ship goes
         * @param name his ship's name
         */
        Fly(WarpScenario.Orders orders, Warp.Kind kind, String name) {
            this.orders = Objects.requireNonNull(orders, "orders");
            this.kind = Objects.requireNonNull(kind, "kind");
            this.name = Objects.requireNonNull(name, "name");
            this.quarry = new WarpScenario.Leg(orders, true, kind);
        }

        /**
         * @param now the run's clock, ticks
         * @return whether he is brought to the Helm now: she has been in warp a second, or it is over
         */
        boolean readyToBoard(long now) {
            return over || boardedAt >= 0 || herTransitAt >= 0 && now - herTransitAt >= BOARD_AFTER_TRANSIT_TICKS;
        }

        /**
         * @param now the run's clock, ticks
         * @return what he is told when he is brought to the Helm
         */
        String boarded(long now) {
            if (boardedAt < 0) {
                boardedAt = now;
            }
            return ChaseStaging.aboardHelm(name, QUARRY_FACTOR);
        }

        /** @return how far the setup has got, for the step's diagnosis */
        String staging() {
            return herTransitAt < 0 ? "the " + QUARRY + " is not in warp yet" : "the " + QUARRY + " is in warp";
        }

        /**
         * One look at both ships, once a tick.
         *
         * @param kestrel the Kestrel's key
         * @param his the player's ship's key
         * @param now the run's clock, ticks
         * @param beat what the player is told in chat
         * @param note what only the log is told
         */
        void tick(ShipKey kestrel, ShipKey his, long now, Consumer<String> beat, Consumer<String> note) {
            if (over) {
                return;
            }
            if (!factored) {
                factored = true;
                note.accept(QUARRY + ": factor: " + String.join(" / ", orders.drive(kestrel.value() + " factor "
                        + QUARRY_FACTOR)));
                return;
            }
            Warp.Progress hers = orders.progress(kestrel);
            WarpAutopilot.News herNews = quarry.tick(kestrel, hers, now, line -> { },
                    line -> note.accept(QUARRY + ": " + line));
            if (herTransitAt < 0 && (herNews == WarpAutopilot.News.CALLED_OFF
                    || herNews == WarpAutopilot.News.GAVE_UP)) {
                over = true;
                failure = "the " + QUARRY + " never went to warp";
                beat.accept("The " + QUARRY + " never went to warp, so there is nobody to chase. " + OVER);
                return;
            }
            Warp.Progress mine = orders.progress(his);
            if (mine.dropCause() == Warp.DropCause.LEFT_BUBBLE) {
                over = true;
                beat.accept("You flew out of her bubble and dropped out of warp alone.");
                beat.accept(OVER);
                return;
            }
            readiness(his, mine, now, note);
            if (herTransitAt < 0 && hers.state() == Warp.State.TRANSIT) {
                herTransitAt = now;
                note.accept("CHASE-STAGE herTransit tick=" + now);
                if (boardedAt >= 0) {
                    beat.accept("The " + QUARRY + " is in warp, at factor " + hers.factor() + ". You can catch her:"
                            + " your warp has to be faster than hers.");
                }
            }
            Warp.ChaseJoin join = orders.chase(his);
            boolean chasing = join == Warp.ChaseJoin.PURSUING || join == Warp.ChaseJoin.BREAKING_IN;
            if (chasing && mine.state() == Warp.State.TRANSIT) {
                closing(kestrel, his, hers, mine, beat, note);
            }
            if (join != was) {
                was = join;
                switch (join) {
                    case BREAKING_IN -> beat.accept("You caught her. Breaking into her bubble.");
                    case IN_BUBBLE -> {
                        inAt = now;
                        caughtPermille = hers.progressPermille();
                        beat.accept("You're in her bubble. The " + QUARRY + " is right there.");
                        beat.accept(INSIDE);
                    }
                    case FAILED -> {
                        Warp.Refusal why = orders.chaseWhy(his);
                        if (outran(why) && hers.state().inWarp()) {
                            over = true;
                            failure = "she got away: " + why.text() + "; she reaches " + WarpScenario.Leg.FAR
                                    + " first";
                            beat.accept("She pulls away. Her warp " + hers.factor() + ". Yours " + mine.factor()
                                    + ".");
                            beat.accept("She got away: she reaches " + WarpScenario.Leg.FAR + " first. " + OVER);
                            return;
                        }
                        beat.accept("Your chase came to nothing: " + why.text() + ". Order SLIPSTREAM on her again.");
                    }
                    default -> { }
                }
            }
            if (inAt >= 0 && !dropped && now - inAt >= RIDE_TICKS && hers.state() == Warp.State.TRANSIT) {
                dropped = true;
                note.accept(QUARRY + ": drops out, 45 s after he is in: " + String.join(" / ",
                        orders.drive(kestrel.value() + " abort")));
                beat.accept("The " + QUARRY + " drops out of warp, and you come out beside her.");
            }
            if (herTransitAt >= 0 && !hers.state().inWarp()) {
                if (inAt < 0) {
                    over = true;
                    failure = "she got away: she reached " + WarpScenario.Leg.FAR + " first";
                    beat.accept("She got away: she reached " + WarpScenario.Leg.FAR + " first. " + OVER);
                } else if (!mine.state().inWarp()) {
                    over = true;
                    beat.accept("You got in: you caught the " + QUARRY + " " + caughtPermille / 10 + "% of the way. "
                            + OVER);
                }
            }
        }

        /** His crew's readiness, and nothing more: his drive set to the scenario's way, and Engineering's sign-off. */
        private void readiness(ShipKey his, Warp.Progress mine, long now, Consumer<String> note) {
            if (!wayGiven && mine.state() == Warp.State.IDLE && mine.kind() != kind) {
                wayGiven = true;
                note.accept("his drive: " + String.join(" / ", orders.drive(his.value() + " "
                        + kind.name().toLowerCase(Locale.ROOT))));
            }
            if (mine.state() == Warp.State.READY && !mine.confirmed() && now - signedAt >= SIGN_TICKS) {
                signedAt = now;
                note.accept("his Engineering signs off: " + String.join(" / ", orders.drive(his.value()
                        + " confirm")));
            }
        }

        /** While he is in warp after her: how close, and the one time she goes faster. */
        private void closing(ShipKey kestrel, ShipKey his, Warp.Progress hers, Warp.Progress mine,
                Consumer<String> beat, Consumer<String> note) {
            double gap = hers.progressPermille() - mine.progressPermille();
            if (Double.isNaN(gap0)) {
                gap0 = gap;
            }
            if (!catchTold) {
                catchTold = true;
                beat.accept("Catching her.");
            }
            OptionalInt tear = orders.tearIn(his);
            if (!contactTold && tear.isPresent()) {
                contactTold = true;
                beat.accept("Contact in " + (Math.max(0, tear.getAsInt()) + 19) / 20 + " s.");
            }
            if (!spedUp && gap0 > 0 && gap < HALF_WAY * gap0 && hers.factor() < hers.topFactor()) {
                spedUp = true;
                int faster = hers.factor() + 1;
                note.accept(QUARRY + ": half way, she speeds up: " + String.join(" / ", orders.drive(kestrel.value()
                        + " factor " + faster)));
                beat.accept("She speeds up. Her warp " + faster + ". Yours " + mine.factor() + ".");
                return;
            }
            String pair = hers.factor() + "/" + mine.factor();
            if (mine.factor() <= hers.factor() && !pair.equals(fasterTold)) {
                fasterTold = pair;
                beat.accept("Go faster! Her warp " + hers.factor() + ". Yours " + mine.factor() + ".");
            }
        }

        /** @return why he did not get in, once that is how it ended; empty while he may, or once he did */
        Optional<String> failure() {
            return Optional.ofNullable(failure);
        }

        /** @return whether the chase is over, and the ships are the player's */
        boolean over() {
            return over;
        }
    }
}
