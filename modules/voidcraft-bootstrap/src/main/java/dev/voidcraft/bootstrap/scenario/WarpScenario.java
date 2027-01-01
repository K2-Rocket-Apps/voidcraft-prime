package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.application.scenario.ScenarioStageException;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * {@code /voidcraftdev scenario warp}: the player on the Endeavour's bridge in space, her route set and her warp field
 * charging; when she is ready she goes by herself, so they are free to look round or fly out and watch.
 * {@code /voidcraftdev scenario warp watch} puts them outside to begin with, and takes them to the far end to see her
 * arrive.
 * {@code scenario transwarp} is the same by transwarp, and {@code scenario riptide} by Riptide.
 *
 * <p>A number after the name ({@code scenario warp 5}, {@code scenario warp watch 5}) is how many ships go together,
 * the player's own included, one to seven (the owner, 2026-12-28): the others are more Endeavours, laid out ahead of
 * hers in {@link WarpFormation}'s arrowhead, built one after another. They charge together, and none engages until
 * every one that can still go is READY; then all engage on the same tick ({@link Convoy}). No number is one ship, as
 * the scenario always was.
 *
 * <p>The scenario gives the orders a crew would, through the same station commands; the production drive decides what
 * happens. One start is one jump ({@link WarpAutopilot}): when she has arrived, or the warp is called off, or the drive
 * keeps refusing her, she is the player's, and they are told so in chat and how to go again.
 */
public final class WarpScenario implements ScenarioDefinition {

    /** The orders the scenario gives, and what it reads back. */
    public interface Orders {

        /**
         * @param request what follows {@code /voidcraftdev nav}
         * @return the answer
         */
        List<String> navigation(String request);

        /**
         * @param request what follows {@code /voidcraftdev warp}
         * @return the answer
         */
        List<String> drive(String request);

        /**
         * @param ship the ship
         * @return what her crew is told of her drive
         */
        Warp.Progress progress(ShipKey ship);

        /**
         * Her drive judged afresh, for a ship nobody has armed yet: the checklist her crew would see (a reactor still
         * cooling, a coil still hot), so that she is not armed only to be refused.
         *
         * @param ship the ship
         * @return what her crew would be told of her drive now
         */
        default Warp.Progress readiness(ShipKey ship) {
            return progress(ship);
        }

        /**
         * @param ship a ship with a leg in hand
         * @return where that leg brings her out
         */
        Optional<WorldPoint> arrival(ShipKey ship);

        /**
         * The heading a lane between two systems is flown on, which every ship turns onto before she goes: several
         * ships are laid out from it, so that they stand in their formation once each has turned in place.
         *
         * @param from the system she leaves
         * @param to the system she goes to
         * @return a level unit vector; empty when it cannot be worked out
         */
        default Optional<WorldVector> lane(String from, String to) {
            return Optional.empty();
        }

        /**
         * ADR-0187: the handle a ship's own warp scanner showed another under in its latest pass, the row a crew
         * would read off the screen.
         *
         * @param observer the reading ship
         * @param target the ship read
         * @return the handle; empty when her scanner did not read that ship in its latest pass
         */
        default java.util.OptionalInt scanHandle(ShipKey observer, ShipKey target) {
            return java.util.OptionalInt.empty();
        }

        /**
         * @param chaser a ship
         * @return where her slipstream chase stands
         */
        default Warp.ChaseJoin chase(ShipKey chaser) {
            return Warp.ChaseJoin.NONE;
        }

        /**
         * @param chaser a ship
         * @return why her chase failed, {@link Warp.Refusal#NONE} unless it did
         */
        default Warp.Refusal chaseWhy(ShipKey chaser) {
            return Warp.Refusal.NONE;
        }

        /**
         * ADR-0187: how long until a chaser tears into her quarry's bubble, as her crew is told it (CLOSING and
         * BREAKING_IN carry it).
         *
         * @param chaser a ship
         * @return ticks to her own tear; empty while her tear is not staged
         */
        default java.util.OptionalInt tearIn(ShipKey chaser) {
            return java.util.OptionalInt.empty();
        }

        /**
         * ADR-0187: what her pursuit's latest solve says while she still pursues and cannot catch her (she arrives
         * too soon, or is as fast), the reason her crew is told when her warp ends without a break-in.
         *
         * @param chaser a ship
         * @return that refusal; {@link Warp.Refusal#NONE} while she can catch her, or has no pursuit
         */
        default Warp.Refusal chaseOutrun(ShipKey chaser) {
            return Warp.Refusal.NONE;
        }

        /**
         * @param from a system
         * @param to another
         * @return the celestial metres a lane between them is flown; empty when it cannot be worked out
         */
        default java.util.OptionalDouble laneMetres(String from, String to) {
            return java.util.OptionalDouble.empty();
        }

        /** @return this server's {@code seconds_per_light_year}; empty when it cannot be read */
        default java.util.OptionalDouble secondsPerLightYear() {
            return java.util.OptionalDouble.empty();
        }

        /**
         * @param ship a ship
         * @return where she is now, in the world; empty when her place cannot be read
         */
        default Optional<WorldPoint> where(ShipKey ship) {
            return Optional.empty();
        }

        /**
         * A scenario's own pace for one of its ships: her warps are reckoned at it until it is put back, and no other
         * ship's are. Not saved: a restart flies her at the server's.
         *
         * @param ship a ship of the scenario's
         * @param secondsPerLightYear her pace, seconds a light-year; empty for the server's again
         */
        default void flyAt(ShipKey ship, java.util.OptionalDouble secondsPerLightYear) {
        }

        /**
         * @param ship a ship
         * @return whether a player is at her Helm now (a console session of theirs open there, not a server seat):
         *     what {@code chase-fly}'s coach reads to know whether "Right-click the Helm" is still the next step
         */
        default boolean helmAttended(ShipKey ship) {
            return true;
        }

        /**
         * @param ship a ship
         * @return whether a player (not a spectator) stands aboard her now: {@code chase-fly}'s crew engages the drive
         *     a player readied only while one is still aboard to be carried
         */
        default boolean playerAboard(ShipKey ship) {
            return true;
        }

        /**
         * @param ship a ship
         * @return the warp factor her crew set, 0 when they set none (she flies at her top): an order of theirs,
         *     where {@link Warp.Progress#factor} is the factor she flies at, which moves by itself as her drive's
         *     facts come, go and change (none before her drive has them, then her top)
         */
        default int setFactor(ShipKey ship) {
            return 0;
        }
    }

    /**
     * Where a warp scenario goes from and to. {@link #CENTAURI} is every scenario's but these two (ADR-0194):
     * {@link #ANDROMEDA}, {@code galaxy-crossing}, from Vael across the void to Ilith by Transwarp with her trip
     * shortened for looking only, and {@link #ANDROMEDA_FULL}, {@code galaxy-crossing-full}, the same at its real
     * length.
     *
     * @param name the scenario's own name; empty for the warp scenarios, which are named by their drive
     * @param origin the system she is built in
     * @param destination the system she is sent to
     * @param far the far end's name, for the player
     * @param centre where she is built, in {@code voidcraft:space}
     * @param charts what her navigator is given before her route is planned, each to CHARTED
     * @param tripPercent how much of her real charge and transit she is flown, 100 for all of it
     */
    public record Course(String name, String origin, String destination, String far, BlockCell centre,
            List<String> charts, int tripPercent) {

        /** Sol to Alpha Centauri, every warp scenario's. */
        public static final Course CENTAURI = new Course("", "voidcraft:sol", "voidcraft:centauri",
                "Alpha Centauri", new BlockCell(600, 64, 40_000), List.of(), 100);
        /** How much of the crossing's real length {@code galaxy-crossing} flies: about a minute of 40 ly. */
        static final int LOOKING_PERCENT = 10;
        /**
         * Vael to Ilith, in Andromeda, shortened. She is built as far from Vael (whose anchor sector is (-5, 0, -5)
         * of the standard layout's 1,000 km sectors) as the warp scenario builds her from Sol.
         */
        public static final Course ANDROMEDA = new Course("galaxy-crossing", "voidcraft:vael",
                "voidcraft:ilith", "Ilith, in Andromeda", new BlockCell(-5_000_000 + 600, 64, -5_000_000 + 40_000),
                List.of("voidcraft:lane/vael-ilith", "voidcraft:ilith"), LOOKING_PERCENT);
        /** The same crossing at its real length. */
        public static final Course ANDROMEDA_FULL = new Course("galaxy-crossing-full", ANDROMEDA.origin,
                ANDROMEDA.destination, ANDROMEDA.far, ANDROMEDA.centre, ANDROMEDA.charts, 100);

        public Course {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(origin, "origin");
            Objects.requireNonNull(destination, "destination");
            Objects.requireNonNull(far, "far");
            Objects.requireNonNull(centre, "centre");
            charts = List.copyOf(charts);
            if (tripPercent < 1 || tripPercent > 100) {
                throw new IllegalArgumentException("tripPercent " + tripPercent);
            }
        }

        /** @return the blocks she covers when she is built at {@link #centre} */
        BlockRegion footprint() {
            return BlockRegion.between(centre.offset(-14, 0, -22), centre.offset(14, 24, 34));
        }
    }

    static final String SHIP = "Endeavour";
    /**
     * Where she is built: open space off Sol, clear of the well the drive refuses to charge in. Only that it is open
     * space matters, so a ship parked here moves her to the first clear place round it
     * ({@link ScenarioBuild#openSpaceArena}, at most a few hundred metres off) rather than refusing her.
     */
    static final BlockCell CENTRE = Course.CENTAURI.centre();
    /** The blocks she covers when she is built at {@link #CENTRE}. */
    static final BlockRegion FOOTPRINT = Course.CENTAURI.footprint();
    /** The system she is built in. */
    static final String ORIGIN = Course.CENTAURI.origin();
    /** Where she is sent. */
    static final String DESTINATION = Course.CENTAURI.destination();
    /** How many ships go together: the number after the scenario's name. */
    static final ScenarioSize SIZE = new ScenarioSize("ships", 1, WarpFormation.MAX_SHIPS, 1);
    /** How long the running step lasts before it renews itself. */
    private static final int HOLD_TICKS = 5_000;
    /** How long after she has gone the watcher is taken to the far end: the strings have died away by then. */
    private static final int WATCH_FOLLOW_TICKS = 70;
    /** The Warp camera's angle keys by default (the client's Controls can change them). */
    static final String WARP_CAMERA_KEYS = "0 and -";
    /** What the player is told when she is theirs. */
    static final String AGAIN = "To go again, plan a route on the Helm's NAV page and arm her drive at Engineering,"
            + " or start the scenario again.";
    /** What the player is told when several ships are theirs. */
    static final String AGAIN_ALL = "To go again, start the scenario again, or plan each ship's route on her Helm's NAV"
            + " page and arm her drive at Engineering.";

    private final boolean watch;
    private final Warp.Kind kind;
    private final Orders orders;
    private final Course course;

    /**
     * @param watch whether the player watches from outside and she goes by herself
     * @param kind how she travels
     * @param orders how she is ordered
     */
    public WarpScenario(boolean watch, Warp.Kind kind, Orders orders) {
        this(watch, kind, orders, Course.CENTAURI);
    }

    /**
     * @param watch whether the player watches from outside and she goes by herself
     * @param kind how she travels
     * @param orders how she is ordered
     * @param course where she goes from and to
     */
    public WarpScenario(boolean watch, Warp.Kind kind, Orders orders, Course course) {
        this.course = Objects.requireNonNull(course, "course");
        this.watch = watch;
        this.kind = Objects.requireNonNull(kind, "kind");
        this.orders = Objects.requireNonNull(orders, "orders");
    }

    @Override
    public String id() {
        return (course.name().isEmpty() ? name() : course.name()) + (watch ? "-watch" : "");
    }

    /** How far past her what she goes through is, metres: she is watched with it in the picture. */
    private double ahead() {
        return switch (kind) {
            case NORMAL -> 0;
            case TRANSWARP -> 70;
            case RIPTIDE -> 45;
        };
    }

    private String name() {
        return kind == Warp.Kind.NORMAL ? "warp" : kind.name().toLowerCase(Locale.ROOT);
    }

    @Override
    public String title() {
        if (course != Course.CENTAURI) {
            return "GALAXY CROSSING TO ANDROMEDA BY " + kind.name() + (course.tripPercent() < 100 ? ", SHORTENED" : "")
                    + (watch ? ", FROM OUTSIDE" : "");
        }
        // Not a chase (the owner, 2026-12-29): every ship goes together from here, and none chases another.
        return "GROUP WARP" + (kind == Warp.Kind.NORMAL ? "" : " BY " + kind.name())
                + (watch ? ", FROM OUTSIDE" : "");
    }

    @Override
    public String summary() {
        String by = kind == Warp.Kind.NORMAL ? "" : " by " + name();
        if (course != Course.CENTAURI) {
            return "the Endeavour at Vael, her route set across the void to " + course.far() + " and her"
                    + " Transwarp field charging: she goes" + by + " by herself, " + (course.tripPercent() < 100
                            ? "her charge and transit shortened to " + course.tripPercent() + "% for looking only"
                            : "at the crossing's real length (about ten minutes in transit, after a charge of"
                                    + " minutes)");
        }
        return watch ? "a group warp from outside: watch the Endeavour (and any with her) come about, go" + by
                + " together and arrive"
                : "a group warp from the Endeavour's bridge, her route set and her warp field charging: she (and any"
                        + " with her) goes" + by + " together, by herself";
    }

    @Override
    public Optional<ScenarioSize> size() {
        return Optional.of(SIZE);
    }

    @Override
    public ArenaPlan arena() {
        return new ArenaPlan(-16, 16, -24, 36, 26);
    }

    @Override
    public ArenaPlan arena(ScenarioRun run) {
        List<BlockCell> places = places(run);
        if (places.size() == 1) {
            return arena();
        }
        int minX = 0;
        int maxX = 0;
        int minZ = 0;
        int maxZ = 0;
        for (BlockCell place : places) {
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

    /** She can only go to warp in space, so she is built there wherever the player stands. */
    @Override
    public ScenarioStartRequest settle(ScenarioStartRequest request) {
        BlockCell centre = course.centre();
        return new ScenarioStartRequest(SpaceDimension.KEY, new WorldPoint(centre.x() + 0.5, centre.y(),
                centre.z() + 0.5), 0, request.player(), request.size(), request.ship(), request.cast());
    }

    /** How many ships this run sends. */
    private static int count(ScenarioRun run) {
        return Math.max(SIZE.min(), run.context().size());
    }

    /**
     * Where each ship is built, as an offset from the player's own: the formation laid out from the lane's heading, so
     * that it is the formation once each has turned onto it.
     */
    private List<BlockCell> places(ScenarioRun run) {
        int count = count(run);
        List<BlockCell> places = new ArrayList<>();
        places.add(new BlockCell(0, 0, 0));
        if (count > 1) {
            WorldVector lane = orders.lane(course.origin(), course.destination()).orElse(new WorldVector(0, 0, 1));
            for (int i = 1; i < count; i++) {
                places.add(WarpFormation.cell(i, lane.x(), lane.z()));
            }
        }
        return List.copyOf(places);
    }

    /**
     * @param index which ship, 0 for the player's own
     * @return her name: the player's own is the Endeavour, the others Endeavour B to Endeavour G (not "Endeavour 2",
     *     which is the name of a refit of her)
     */
    static String shipName(int index) {
        return index == 0 ? SHIP : SHIP + " " + (char) ('A' + index);
    }

    @Override
    public List<ScenarioStep> script(ScenarioRun run) {
        List<BlockCell> places = places(run);
        List<CrewedShip> ships = new ArrayList<>();
        List<BlockRegion> footprints = new ArrayList<>();
        for (int i = 0; i < places.size(); i++) {
            ships.add(new CrewedShip(shipName(i)));
            BlockCell at = places.get(i);
            BlockRegion footprint = course.footprint();
            footprints.add(BlockRegion.between(footprint.min().offset(at.x(), at.y(), at.z()),
                    footprint.max().offset(at.x(), at.y(), at.z())));
        }
        List<ScenarioStep> steps = new ArrayList<>();
        // Her plate, and so everything read from her frame afterwards, is at the place the arena took.
        steps.add(ScenarioBuild.openSpaceArena(SpaceDimension.KEY, course.centre(), arena(run), footprints));
        // No pad: nothing falls in space, and a slab hanging under her would be in every view of her.
        steps.addAll(SandboxScenario.endeavour(ships.get(0), "", 0, 0, BlockFacing.SOUTH, false));
        for (int i = 1; i < ships.size(); i++) {
            // The others one after another, each as the fleet scenario builds its ships: over many ticks.
            BlockCell at = places.get(i);
            steps.addAll(SandboxScenario.endeavour(ships.get(i), ScenarioShip.keyOf(shipName(i)), at.x(), at.y(),
                    at.z(), BlockFacing.SOUTH, false));
        }
        steps.add(ScenarioBuild.releaseSpawns());
        Trip trip = new Trip(ships);
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "aboard", "bring the player to her", trip::bring));
        String goes = ships.size() == 1 ? "the Endeavour goes to warp once, then she is yours"
                : "the " + ships.size() + " ships go to warp together once, then they are yours";
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "warp", "you to take her to warp", HOLD_TICKS + 1,
                r -> { }, r -> {
                    trip.tick(r);
                    return r.stepElapsedTicks() >= HOLD_TICKS ? StepOutcome.goTo("warp") : StepOutcome.CONTINUE;
                }, r -> goes + "; /voidcraftdev scenario stop takes " + (ships.size() == 1 ? "her" : "them")
                        + " away"));
        return steps;
    }

    /** One run's trip: her one leg (or the group's), and the watcher's places. */
    private final class Trip {
        private final List<CrewedShip> ships;
        private final Leg leg = new Leg(orders, watch, kind, course);
        private final Convoy convoy;
        private boolean followed;
        private boolean placed;
        private long since;
        private Warp.State was = Warp.State.IDLE;

        Trip(List<CrewedShip> ships) {
            this.ships = List.copyOf(ships);
            List<String> names = new ArrayList<>();
            for (CrewedShip ship : ships) {
                names.add(ship.name());
            }
            this.convoy = ships.size() == 1 ? null : new Convoy(orders, watch, kind, names, course);
        }

        void bring(ScenarioRun run) {
            ScenarioContext ctx = run.context();
            if (ctx.request().player().isEmpty()) {
                return;
            }
            UUID player = ctx.request().player().orElseThrow();
            ScenarioShip ship = ships.get(0).ship(ctx);
            ScenarioReadouts readouts = new ScenarioReadouts(ctx.systems());
            WorldPoint stand = at(readouts, ship, EndeavourHull.BRIDGE_STANDING);
            WorldPoint bow = at(readouts, ship, EndeavourHull.BRIDGE_STANDING.offset(0, 1, 60));
            WorldPoint feet = new WorldPoint(stand.x(), stand.y() - 0.5, stand.z());
            Optional<ScenarioStage.ObserverSnapshot> watching = watch ? ctx.stage().captureObserver(player)
                    : Optional.empty();
            WorldPoint first = watch ? leaving(feet, 0, 1) : feet;
            ScenarioStage.ObserverSnapshot before = ctx.stage().boardPlayerAcross(player, SpaceDimension.KEY, first,
                    watch ? feet : bow).orElseThrow(() -> new ScenarioException("the player has left"));
            ctx.resources().hold("the player, brought to her", () -> {
                watching.ifPresent(ctx.stage()::restoreObserver);
                if (!ctx.stage().returnPlayerAcross(before)) {
                    throw new ScenarioStageException("the player is offline; they will be put back where they started"
                            + " when they rejoin");
                }
            });
            if (watch) {
                ctx.stage().placeObserver(player, SpaceDimension.KEY, first, feet);
                run.beat(convoy == null
                        ? "GROUP WARP. Watch her: she charges, comes about onto her lane and goes by herself."
                        : "GROUP WARP. Watch them: " + ships.size() + " ships charge, come about onto their lane and go"
                                + " together by themselves.");
            } else if (convoy == null) {
                run.beat("GROUP WARP. You have her bridge. Her warp field is charging for " + course.far()
                        + " and she is coming about. When she is READY she goes by herself, once: stay aboard, or"
                        + " fly out and watch. The = key watches her from outside, " + WARP_CAMERA_KEYS
                        + " change the angle.");
            } else {
                run.beat("GROUP WARP. You have the Endeavour's bridge, at the back of " + ships.size() + " ships. Their"
                        + " warp fields are charging for " + course.far() + " and they are coming about. When every"
                        + " one is READY they go together, once: stay aboard, or fly out and watch. The = key watches"
                        + " from outside, " + WARP_CAMERA_KEYS + " change the angle.");
            }
        }

        private WorldPoint at(ScenarioReadouts readouts, ScenarioShip ship, BlockCell cell) {
            return readouts.world(ship, ship.local(cell)).orElseThrow(
                    () -> new ScenarioException(ship.name() + " has no readable frame"));
        }

        void tick(ScenarioRun run) {
            long now = run.elapsedTicks();
            ShipKey ship = ships.get(0).ship(run.context()).key();
            Warp.Progress progress = orders.progress(ship);
            Warp.State state = progress.state();
            if (state != was) {
                since = now;
                was = state;
            }
            if (convoy == null) {
                leg.tick(ship, progress, now, run::beat, run::note);
            } else {
                List<ShipKey> keys = new ArrayList<>();
                for (CrewedShip each : ships) {
                    keys.add(each.ship(run.context()).key());
                }
                convoy.tick(keys, now, run::beat, run::note);
            }
            if (!watch) {
                return;
            }
            if (state == Warp.State.CHARGING && !placed && (progress.headingX() != 0 || progress.headingZ() != 0)) {
                placed = true;
                if (convoy == null) {
                    herPlace(run).ifPresent(her -> look(run, leaving(her, progress.headingX(), progress.headingZ()),
                            ahead(her, progress, ahead())));
                } else {
                    List<WorldPoint> bridges = new ArrayList<>();
                    ScenarioReadouts readouts = new ScenarioReadouts(run.context().systems());
                    for (CrewedShip each : ships) {
                        ScenarioShip one = each.ship(run.context());
                        readouts.world(one, one.local(EndeavourHull.BRIDGE_STANDING)).ifPresent(bridges::add);
                    }
                    if (!bridges.isEmpty()) {
                        List<WorldPoint> eye = WarpFormation.eye(bridges, progress.headingX(), progress.headingZ(),
                                true);
                        look(run, eye.get(0), eye.get(1));
                    }
                }
            } else if (state == Warp.State.TRANSIT && !followed && now - since >= WATCH_FOLLOW_TICKS) {
                followed = true;
                if (convoy == null) {
                    orders.arrival(ship).ifPresent(there -> look(run, spot(there, progress.headingX(),
                            progress.headingZ(), 40), ahead(there, progress, -ahead())));
                } else {
                    List<WorldPoint> there = new ArrayList<>();
                    for (CrewedShip each : ships) {
                        orders.arrival(each.ship(run.context()).key()).ifPresent(there::add);
                    }
                    if (!there.isEmpty()) {
                        List<WorldPoint> eye = WarpFormation.eye(there, progress.headingX(), progress.headingZ(),
                                false);
                        look(run, eye.get(0), eye.get(1));
                    }
                }
            }
        }

        private Optional<WorldPoint> herPlace(ScenarioRun run) {
            ScenarioShip ship = ships.get(0).ship(run.context());
            return new ScenarioReadouts(run.context().systems()).world(ship,
                    ship.local(EndeavourHull.BRIDGE_STANDING));
        }

        private void look(ScenarioRun run, WorldPoint eye, WorldPoint at) {
            run.context().request().player().ifPresent(player ->
                    run.context().stage().placeObserver(player, SpaceDimension.KEY, eye, at));
        }
    }

    /**
     * Her one leg, without the world: what she is ordered, through {@link WarpAutopilot}, and what the player is told.
     */
    static final class Leg {
        /** The far end's name, for the player. */
        static final String FAR = "Alpha Centauri";

        private final Orders orders;
        private final boolean watch;
        private final Warp.Kind kind;
        private final Course course;
        private final WarpAutopilot pilot = new WarpAutopilot();
        /** How she is armed, when it is not by her own route (ADR-0187: a chase arms her); null for her route. */
        private final java.util.function.Function<ShipKey, List<String>> arm;
        private String answer = "";
        private boolean holdNoted;

        /**
         * @param orders how she is ordered
         * @param watch whether the player watches from outside
         * @param kind how she is to travel
         */
        Leg(Orders orders, boolean watch, Warp.Kind kind) {
            this(orders, watch, kind, Course.CENTAURI);
        }

        /**
         * @param orders how she is ordered
         * @param watch whether the player watches from outside
         * @param kind how she is to travel
         * @param course where she goes from and to
         */
        Leg(Orders orders, boolean watch, Warp.Kind kind, Course course) {
            this(orders, watch, kind, null, course);
        }

        /**
         * A leg armed some other way than by her own route: a chase's SLIPSTREAM, which plans the route to the end of
         * the lane she pursues and arms her for it.
         *
         * @param orders how she is ordered
         * @param watch whether the player watches from outside
         * @param kind how she is to travel
         * @param arm gives the order that arms her, and answers what she was told; null for her own route
         */
        Leg(Orders orders, boolean watch, Warp.Kind kind, java.util.function.Function<ShipKey, List<String>> arm) {
            this(orders, watch, kind, arm, Course.CENTAURI);
        }

        private Leg(Orders orders, boolean watch, Warp.Kind kind,
                java.util.function.Function<ShipKey, List<String>> arm, Course course) {
            this.course = Objects.requireNonNull(course, "course");
            this.orders = Objects.requireNonNull(orders, "orders");
            this.watch = watch;
            this.kind = Objects.requireNonNull(kind, "kind");
            this.arm = arm;
        }

        /**
         * @param ship her key
         * @param progress what her crew is told of her drive
         * @param now the run's clock, ticks
         * @param beat what the player is told in chat
         * @param note what only the log is told
         * @return what has just happened to her
         */
        WarpAutopilot.News tick(ShipKey ship, Warp.Progress progress, long now, Consumer<String> beat,
                Consumer<String> note) {
            Warp.Refusal hold = progress.state() == Warp.State.IDLE && !pilot.over()
                    ? passing(orders.readiness(ship)) : Warp.Refusal.NONE;
            Warp.Refusal was = pilot.held();
            give(ship, note, pilot.tick(progress.state(), progress.confirmed(), progress.kind() == kind, hold, now));
            if (pilot.holding() && (!holdNoted || pilot.held() != was)) {
                holdNoted = true;
                note.accept("waiting, not armed: her checklist shows " + pilot.held());
            } else if (!pilot.holding()) {
                holdNoted = false;
            }
            switch (pilot.news()) {
                case READY -> {
                    if (!watch) {
                        beat.accept("READY for " + course.far() + ": she goes in a few seconds.");
                    }
                }
                case ARRIVED -> beat.accept((progress.dropCause() == Warp.DropCause.NONE
                        ? "She is out of warp at " + course.far() + "."
                        : "She dropped out of warp short of " + course.far() + " (" + progress.dropCause() + ").")
                        + " She is yours now, and she will not go again by herself. " + AGAIN);
                case CALLED_OFF -> beat.accept("The warp was called off, and it stays off: she is yours. " + AGAIN);
                case GAVE_UP -> beat.accept(gaveUp(progress) + ", so she is left to you. " + AGAIN);
                case NONE -> { }
            }
            return pilot.news();
        }

        private void give(ShipKey ship, Consumer<String> note, WarpAutopilot.Order order) {
            switch (order) {
                case WAY -> order(note, "warp", orders.drive(ship.value() + " " + kind.name().toLowerCase(
                        Locale.ROOT)));
                case ARM -> {
                    if (arm != null) {
                        order(note, "slipstream", arm.apply(ship));
                    } else {
                        // ADR-0194: what her navigator is given first, and her trip shortened for looking only.
                        for (String chart : course.charts()) {
                            order(note, "nav", orders.navigation("chart " + ship.value() + " " + chart + " charted"));
                        }
                        if (course.tripPercent() < 100) {
                            order(note, "warp", orders.drive(ship.value() + " trip " + course.tripPercent()));
                        }
                        order(note, "nav", orders.navigation("plan " + ship.value() + " confirm "
                                + course.destination() + " fastest"));
                        order(note, "warp", orders.drive(ship.value() + " arm"));
                    }
                }
                case CONFIRM -> order(note, "warp", orders.drive(ship.value() + " confirm"));
                case ENGAGE -> order(note, "warp", orders.drive(ship.value() + " engage"));
                case NONE -> { }
            }
        }

        /** Why her drive was given up, as the player is told it. */
        String gaveUp(Warp.Progress progress) {
            return pilot.holding()
                    ? "Her drive was not ready to arm for half a minute (" + pilot.held() + ")"
                    : (progress.state() == Warp.State.IDLE && progress.kind() != kind
                            ? "Her drive stayed set to " + way(progress.kind()) + ", not " + way(kind) + ", after "
                            : "Her drive would not take her to warp after ") + WarpAutopilot.MAX_TRIES + " tries"
                            + (answer.isEmpty() ? "" : " (" + answer + ")");
        }

        /** In a group: she waits, READY, to be sent with the others ({@link #engage}). */
        void holdForTheOthers(boolean held) {
            pilot.hold(held);
        }

        /** @return whether she is READY, confirmed and settled, and waits only to be sent */
        boolean poised() {
            return pilot.poised();
        }

        /**
         * Sends her now, with the others.
         *
         * @param ship her key
         * @param now the run's clock, ticks
         * @param note what only the log is told
         */
        void engage(ShipKey ship, long now, Consumer<String> note) {
            give(ship, note, pilot.engage(now));
        }

        /**
         * The others went without her: her warp is called off, once, and she is ordered nothing more.
         *
         * @param ship her key
         * @param note what only the log is told
         */
        void standDown(ShipKey ship, Consumer<String> note) {
            pilot.standDown();
            order(note, "warp", orders.drive(ship.value() + " abort"));
        }

        /**
         * What in her checklist holds her that passes by itself, so that she is waited for rather than armed into a
         * refusal: a core over its line (CORE_OFFLINE, which an overheated core reports) or a hot coil.
         */
        static Warp.Refusal passing(Warp.Progress readiness) {
            for (Warp.Check check : readiness.checks()) {
                if (!check.passes() && (check.check() == Warp.Refusal.CORE_OFFLINE
                        || check.check() == Warp.Refusal.COIL_OVERHEATED)) {
                    return check.check();
                }
            }
            return Warp.Refusal.NONE;
        }

        private static String way(Warp.Kind kind) {
            return kind == Warp.Kind.NORMAL ? "an ordinary warp" : kind.name().toLowerCase(Locale.ROOT);
        }

        private void order(Consumer<String> note, String what, List<String> answer) {
            this.answer = String.join(" / ", answer);
            note.accept(what + ": " + this.answer);
        }

        /** @return whether she has had her one trip, or it was called off or given up, and is the player's */
        boolean over() {
            return pilot.over();
        }

        /** @return whether her checklist holds her now */
        boolean holding() {
            return pilot.holding();
        }

        /** @return what her checklist last held her for */
        Warp.Refusal held() {
            return pilot.held();
        }
    }

    /**
     * Several ships' legs, sent together (the owner, 2026-12-28): each is armed and charges by itself; none engages
     * until every one that can still go is READY and settled, and then all are sent on the same tick. One whose drive
     * gives up or is called off before then no longer holds the others; one that is still not ready
     * {@link #WAIT_TICKS} after the first was, is stood down, and the others go without her. The player is told one
     * set of lines for the group: who stayed behind and why, that they go, and how they came out.
     *
     * <p>Pure, but for the orders given.
     */
    static final class Convoy {
        /** The longest the first ready ship waits for the others, ticks: half a minute. */
        static final int WAIT_TICKS = WarpAutopilot.HOLD_TICKS;

        private final Orders orders;
        private final boolean watch;
        private final List<String> names;
        /** The far end's name, for the player. */
        private final String far;
        private final List<Leg> legs = new ArrayList<>();
        /** The ships left behind before the others went, and why. */
        private final Map<Integer, String> stayed = new LinkedHashMap<>();
        /** The ships sent, and any the player sent ahead by hand before the others went. */
        private final Set<Integer> went = new LinkedHashSet<>();
        /** Whether the others have been sent, or there was nobody left to send. */
        private boolean sent;
        /** What went wrong for a ship sent, for the line when they are all out. */
        private final Map<Integer, String> trouble = new LinkedHashMap<>();
        private final Set<Integer> done = new LinkedHashSet<>();
        private long firstPoised = -1;
        private boolean over;

        /**
         * @param orders how each ship is ordered
         * @param watch whether the player watches from outside
         * @param kind how they travel
         * @param names each ship's name, the player's own first
         */
        Convoy(Orders orders, boolean watch, Warp.Kind kind, List<String> names) {
            this(orders, watch, kind, names, Course.CENTAURI);
        }

        /**
         * @param orders how each ship is ordered
         * @param watch whether the player watches from outside
         * @param kind how they travel
         * @param names each ship's name, the player's own first
         * @param course where they go from and to
         */
        Convoy(Orders orders, boolean watch, Warp.Kind kind, List<String> names, Course course) {
            this.far = course.far();
            this.orders = Objects.requireNonNull(orders, "orders");
            this.watch = watch;
            this.names = List.copyOf(names);
            for (int i = 0; i < names.size(); i++) {
                Leg leg = new Leg(orders, watch, kind, course);
                leg.holdForTheOthers(true);
                legs.add(leg);
            }
        }

        /**
         * One look at every ship, once a tick.
         *
         * @param ships each ship's key, in the order of the names
         * @param now the run's clock, ticks
         * @param beat what the player is told in chat
         * @param note what only the log is told
         */
        void tick(List<ShipKey> ships, long now, Consumer<String> beat, Consumer<String> note) {
            if (over) {
                return;
            }
            List<String> behind = new ArrayList<>();
            for (int i = 0; i < legs.size(); i++) {
                if (stayed.containsKey(i) || done.contains(i)) {
                    continue;
                }
                int index = i;
                Warp.Progress progress = orders.progress(ships.get(i));
                WarpAutopilot.News news = legs.get(i).tick(ships.get(i), progress, now, line -> { },
                        line -> note.accept(names.get(index) + ": " + line));
                if (!sent && !went.contains(i) && progress.state().inWarp()) {
                    // Somebody sent her by hand (her Engineering console, /warp): she is not waited for, and not
                    // stood down, but her trip is still hers to finish before they are all out.
                    went.add(i);
                    behind.add(names.get(i) + " went to warp ahead of the others.");
                }
                if (!went.contains(i)) {
                    String why = switch (news) {
                        case GAVE_UP -> lower(legs.get(i).gaveUp(progress));
                        case CALLED_OFF -> "her warp was called off, and it stays off";
                        default -> null;
                    };
                    if (why != null) {
                        stayed.put(i, why);
                        behind.add(names.get(i) + " stays behind: " + why + ".");
                    }
                } else if (legs.get(i).over()) {
                    done.add(i);
                    switch (news) {
                        case ARRIVED -> {
                            if (progress.dropCause() != Warp.DropCause.NONE) {
                                trouble.put(i, names.get(i) + " dropped out of warp short of " + far + " ("
                                        + progress.dropCause() + ")");
                            }
                        }
                        case CALLED_OFF -> trouble.put(i, names.get(i) + "'s warp was called off");
                        default -> trouble.put(i, names.get(i) + "'s drive would not take her to warp");
                    }
                }
            }
            if (!sent) {
                send(ships, now, beat, note, behind);
            }
            if (!over && sent && done.containsAll(went)) {
                over = true;
                beat.accept(arrived() + " They are yours now, and they will not go again by themselves. " + AGAIN_ALL);
            }
        }

        /** Before they have gone: sends them when every one still in it is poised, or when the wait is over. */
        private void send(List<ShipKey> ships, long now, Consumer<String> beat, Consumer<String> note,
                List<String> behind) {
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
                if (went.isEmpty()) {
                    over = true;
                    beat.accept("None of the " + legs.size() + " ships went: " + String.join("; ",
                            new LinkedHashSet<>(stayed.values())) + ". They are yours. " + AGAIN_ALL);
                } else {
                    behind.forEach(beat);
                }
                return;
            }
            if (!poised.isEmpty() && firstPoised < 0) {
                firstPoised = now;
            }
            boolean all = poised.size() == running.size();
            if (!all && (poised.isEmpty() || now - firstPoised < WAIT_TICKS)) {
                behind.forEach(beat);
                return;
            }
            for (int i : running) {
                if (!poised.contains(i)) {
                    String why = waited(i, orders.progress(ships.get(i)));
                    legs.get(i).standDown(ships.get(i), line -> note.accept(names.get(i) + ": " + line));
                    stayed.put(i, why);
                    behind.add(names.get(i) + " stays behind: " + why + ".");
                }
            }
            behind.forEach(beat);
            went.addAll(poised);
            sent = true;
            int together = poised.size();
            if (!watch) {
                beat.accept((together == legs.size() ? "All " + legs.size() + " ships are"
                        : together + " of " + legs.size() + (together == 1 ? " ships is" : " ships are"))
                        + " READY for " + far + ": " + (together == 1 ? "she goes" : "a GROUP WARP, together,")
                        + " in a few seconds.");
            }
            for (int i : poised) {
                legs.get(i).holdForTheOthers(false);
                legs.get(i).engage(ships.get(i), now, line -> note.accept(names.get(i) + ": " + line));
            }
        }

        /** Why a ship was still not poised when the others went. */
        private String waited(int index, Warp.Progress progress) {
            Leg leg = legs.get(index);
            if (leg.holding()) {
                return "her drive was still not ready to arm (" + leg.held() + ") after half a minute";
            }
            if (progress.state() == Warp.State.IDLE) {
                return "her drive had still not armed after half a minute";
            }
            return "her field was still " + progress.state() + " after half a minute";
        }

        /** The line when every ship sent is out. */
        private String arrived() {
            int out = 0;
            for (int i : went) {
                if (!trouble.containsKey(i)) {
                    out++;
                }
            }
            if (stayed.isEmpty() && trouble.isEmpty()) {
                return "All " + legs.size() + " ships are out of warp at " + far + ".";
            }
            StringBuilder line = new StringBuilder(out + " of " + legs.size() + (out == 1 ? " ships is" : " ships are")
                    + " out of warp at " + far);
            if (!stayed.isEmpty()) {
                List<String> who = new ArrayList<>();
                stayed.keySet().forEach(i -> who.add(names.get(i)));
                line.append("; ").append(list(who)).append(" stayed behind");
            }
            trouble.values().forEach(each -> line.append("; ").append(each));
            return line.append('.').toString();
        }

        /** @return whether every ship has had her trip, or stayed behind, and is the player's */
        boolean over() {
            return over;
        }

        private static String lower(String line) {
            return line.isEmpty() ? line : Character.toLowerCase(line.charAt(0)) + line.substring(1);
        }

        private static String list(List<String> names) {
            if (names.size() == 1) {
                return names.get(0);
            }
            return String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.get(names.size() - 1);
        }
    }

    private WorldPoint leaving(WorldPoint her, double headingX, double headingZ) {
        return spot(her, headingX, headingZ, -55);
    }

    /** A point on her lane: transwarp is watched between her and the hole she goes down or comes out of. */
    private static WorldPoint ahead(WorldPoint her, Warp.Progress progress, double metres) {
        return new WorldPoint(her.x() + progress.headingX() * metres, her.y(), her.z() + progress.headingZ() * metres);
    }

    /**
     * A place to watch from: off her side and a little above, near enough (104 m) that Valkyrien Skies still sends her
     * to the watcher, and far enough that a normal field of view holds her as the Movie's does.
     */
    private static WorldPoint spot(WorldPoint her, double headingX, double headingZ, double along) {
        return new WorldPoint(her.x() + headingZ * 85 + headingX * along, her.y() + 25,
                her.z() - headingX * 85 + headingZ * along);
    }
}
