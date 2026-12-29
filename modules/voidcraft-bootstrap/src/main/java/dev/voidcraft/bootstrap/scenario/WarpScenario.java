package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.application.scenario.ScenarioStageException;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * {@code /voidcraftdev scenario warp}: the player on the Endeavour's bridge in space, her route set and her warp field
 * charging; when she is ready she goes by herself, so they are free to look round or fly out and watch.
 * {@code /voidcraftdev scenario warp watch} puts them outside to begin with, and takes them to the far end to see her
 * arrive.
 * {@code scenario transwarp} is the same by transwarp, and {@code scenario riptide} by Riptide.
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
    }

    static final String SHIP = "Endeavour";
    /**
     * Where she is built: open space off Sol, clear of the well the drive refuses to charge in. Only that it is open
     * space matters, so a ship parked here moves her to the first clear place round it
     * ({@link ScenarioBuild#openSpaceArena}, at most a few hundred metres off) rather than refusing her.
     */
    static final BlockCell CENTRE = new BlockCell(600, 64, 40_000);
    /** The blocks she covers when she is built at {@link #CENTRE}. */
    static final BlockRegion FOOTPRINT = BlockRegion.between(CENTRE.offset(-14, 0, -22), CENTRE.offset(14, 24, 34));
    /** Where she is sent. */
    static final String DESTINATION = "voidcraft:centauri";
    /** How long the running step lasts before it renews itself. */
    private static final int HOLD_TICKS = 5_000;
    /** How long after she has gone the watcher is taken to the far end: the strings have died away by then. */
    private static final int WATCH_FOLLOW_TICKS = 70;
    /** The Warp camera's angle keys by default (the client's Controls can change them). */
    static final String WARP_CAMERA_KEYS = "0 and -";
    /** What the player is told when she is theirs. */
    static final String AGAIN = "To go again, plan a route on the Helm's NAV page and arm her drive at Engineering,"
            + " or start the scenario again.";

    private final boolean watch;
    private final Warp.Kind kind;
    private final Orders orders;

    /**
     * @param watch whether the player watches from outside and she goes by herself
     * @param kind how she travels
     * @param orders how she is ordered
     */
    public WarpScenario(boolean watch, Warp.Kind kind, Orders orders) {
        this.watch = watch;
        this.kind = Objects.requireNonNull(kind, "kind");
        this.orders = Objects.requireNonNull(orders, "orders");
    }

    @Override
    public String id() {
        return name() + (watch ? "-watch" : "");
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
        return kind == Warp.Kind.NORMAL ? "warp" : kind.name().toLowerCase(java.util.Locale.ROOT);
    }

    @Override
    public String title() {
        return name().toUpperCase(java.util.Locale.ROOT) + (watch ? ", FROM OUTSIDE" : "");
    }

    @Override
    public String summary() {
        String by = kind == Warp.Kind.NORMAL ? "" : " by " + name();
        return watch ? "watch the Endeavour come about, go" + by + " and arrive"
                : "the Endeavour's bridge, her route set and her warp field charging: she goes" + by + " by herself";
    }

    @Override
    public ArenaPlan arena() {
        return new ArenaPlan(-16, 16, -24, 36, 26);
    }

    @Override
    public boolean guardsArena() {
        return false;
    }

    /** She can only go to warp in space, so she is built there wherever the player stands. */
    @Override
    public ScenarioStartRequest settle(ScenarioStartRequest request) {
        return new ScenarioStartRequest(SpaceDimension.KEY, new WorldPoint(CENTRE.x() + 0.5, CENTRE.y(),
                CENTRE.z() + 0.5), 0, request.player(), request.size(), request.ship(), request.cast());
    }

    @Override
    public List<ScenarioStep> script(ScenarioRun run) {
        CrewedShip endeavour = new CrewedShip(SHIP);
        List<ScenarioStep> steps = new ArrayList<>();
        // Her plate, and so everything read from her frame afterwards, is at the place the arena took.
        steps.add(ScenarioBuild.openSpaceArena(SpaceDimension.KEY, CENTRE, arena(), List.of(FOOTPRINT)));
        // No pad: nothing falls in space, and a slab hanging under her would be in every view of her.
        steps.addAll(SandboxScenario.endeavour(endeavour, "", 0, 0, BlockFacing.SOUTH, false));
        steps.add(ScenarioBuild.releaseSpawns());
        Trip trip = new Trip(endeavour);
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "aboard", "bring the player to her", trip::bring));
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "warp", "you to take her to warp", HOLD_TICKS + 1,
                r -> { }, r -> {
                    trip.tick(r);
                    return r.stepElapsedTicks() >= HOLD_TICKS ? StepOutcome.goTo("warp") : StepOutcome.CONTINUE;
                }, r -> "the Endeavour goes to warp once, then she is yours; /voidcraftdev scenario stop takes her"
                        + " away"));
        return steps;
    }

    /** One run's trip: her one leg, and the watcher's places. */
    private final class Trip {
        private final CrewedShip endeavour;
        private final Leg leg = new Leg(orders, watch, kind);
        private boolean followed;
        private boolean placed;
        private long since;
        private Warp.State was = Warp.State.IDLE;

        Trip(CrewedShip endeavour) {
            this.endeavour = endeavour;
        }

        void bring(ScenarioRun run) {
            ScenarioContext ctx = run.context();
            if (ctx.request().player().isEmpty()) {
                return;
            }
            UUID player = ctx.request().player().orElseThrow();
            ScenarioShip ship = endeavour.ship(ctx);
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
                run.beat("Watch her: she charges, comes about onto her lane and goes by herself.");
            } else {
                run.beat("You have her bridge. Her warp field is charging for " + Leg.FAR + " and she is coming about."
                        + " When she is READY she goes by herself, once: stay aboard, or fly out and watch. The = key"
                        + " watches her from outside, " + WARP_CAMERA_KEYS + " change the angle.");
            }
        }

        private WorldPoint at(ScenarioReadouts readouts, ScenarioShip ship, BlockCell cell) {
            return readouts.world(ship, ship.local(cell)).orElseThrow(
                    () -> new ScenarioException(SHIP + " has no readable frame"));
        }

        void tick(ScenarioRun run) {
            long now = run.elapsedTicks();
            ShipKey ship = endeavour.ship(run.context()).key();
            Warp.Progress progress = orders.progress(ship);
            Warp.State state = progress.state();
            if (state != was) {
                since = now;
                was = state;
            }
            leg.tick(ship, progress, now, run::beat, run::note);
            if (!watch) {
                return;
            }
            if (state == Warp.State.CHARGING && !placed && (progress.headingX() != 0 || progress.headingZ() != 0)) {
                placed = true;
                herPlace(run).ifPresent(her -> look(run, leaving(her, progress.headingX(), progress.headingZ()),
                        ahead(her, progress, ahead())));
            } else if (state == Warp.State.TRANSIT && !followed && now - since >= WATCH_FOLLOW_TICKS) {
                followed = true;
                orders.arrival(ship).ifPresent(there -> look(run, spot(there, progress.headingX(),
                        progress.headingZ(), 40), ahead(there, progress, -ahead())));
            }
        }

        private Optional<WorldPoint> herPlace(ScenarioRun run) {
            ScenarioShip ship = endeavour.ship(run.context());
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
        private final WarpAutopilot pilot = new WarpAutopilot();
        private String answer = "";
        private boolean holdNoted;

        /**
         * @param orders how she is ordered
         * @param watch whether the player watches from outside
         * @param kind how she is to travel
         */
        Leg(Orders orders, boolean watch, Warp.Kind kind) {
            this.orders = Objects.requireNonNull(orders, "orders");
            this.watch = watch;
            this.kind = Objects.requireNonNull(kind, "kind");
        }

        /**
         * @param ship her key
         * @param progress what her crew is told of her drive
         * @param now the run's clock, ticks
         * @param beat what the player is told in chat
         * @param note what only the log is told
         */
        void tick(ShipKey ship, Warp.Progress progress, long now, Consumer<String> beat, Consumer<String> note) {
            Warp.Refusal hold = progress.state() == Warp.State.IDLE && !pilot.over()
                    ? passing(orders.readiness(ship)) : Warp.Refusal.NONE;
            Warp.Refusal was = pilot.held();
            switch (pilot.tick(progress.state(), progress.confirmed(), progress.kind() == kind, hold, now)) {
                case WAY -> order(note, "warp", orders.drive(ship.value() + " " + kind.name().toLowerCase(
                        java.util.Locale.ROOT)));
                case ARM -> {
                    order(note, "nav", orders.navigation("plan " + ship.value() + " confirm " + DESTINATION
                            + " fastest"));
                    order(note, "warp", orders.drive(ship.value() + " arm"));
                }
                case CONFIRM -> order(note, "warp", orders.drive(ship.value() + " confirm"));
                case ENGAGE -> order(note, "warp", orders.drive(ship.value() + " engage"));
                case NONE -> { }
            }
            if (pilot.holding() && (!holdNoted || pilot.held() != was)) {
                holdNoted = true;
                note.accept("waiting, not armed: her checklist shows " + pilot.held());
            } else if (!pilot.holding()) {
                holdNoted = false;
            }
            switch (pilot.news()) {
                case READY -> {
                    if (!watch) {
                        beat.accept("READY for " + FAR + ": she goes in a few seconds.");
                    }
                }
                case ARRIVED -> beat.accept((progress.dropCause() == Warp.DropCause.NONE
                        ? "She is out of warp at " + FAR + "."
                        : "She dropped out of warp short of " + FAR + " (" + progress.dropCause() + ").")
                        + " She is yours now, and she will not go again by herself. " + AGAIN);
                case CALLED_OFF -> beat.accept("The warp was called off, and it stays off: she is yours. " + AGAIN);
                case GAVE_UP -> beat.accept((pilot.holding()
                        ? "Her drive was not ready to arm for half a minute (" + pilot.held() + ")"
                        : (progress.state() == Warp.State.IDLE && progress.kind() != kind
                                ? "Her drive stayed set to " + way(progress.kind()) + ", not " + way(kind) + ", after "
                                : "Her drive would not take her to warp after ") + WarpAutopilot.MAX_TRIES + " tries"
                                + (answer.isEmpty() ? "" : " (" + answer + ")")) + ", so she is left to you. " + AGAIN);
                case NONE -> { }
            }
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
            return kind == Warp.Kind.NORMAL ? "an ordinary warp" : kind.name().toLowerCase(java.util.Locale.ROOT);
        }

        private void order(Consumer<String> note, String what, List<String> answer) {
            this.answer = String.join(" / ", answer);
            note.accept(what + ": " + this.answer);
        }

        /** @return whether she has had her one trip, or it was called off or given up, and is the player's */
        boolean over() {
            return pilot.over();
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
