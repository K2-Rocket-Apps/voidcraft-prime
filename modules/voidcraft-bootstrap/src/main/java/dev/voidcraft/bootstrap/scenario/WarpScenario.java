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

/**
 * {@code /voidcraftdev scenario warp}: the player on the Endeavour's bridge in space, her route set and her warp field
 * charging, so that the only thing left to do is press ENGAGE. {@code /voidcraftdev scenario warp watch} puts them
 * outside instead: she comes about, goes by herself, and they are taken to the far end to see her arrive.
 *
 * <p>The scenario gives the orders a crew would, through the same station commands; the production drive decides what
 * happens. When she has arrived she is given the way back, until the scenario is stopped.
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
         * @param ship a ship with a leg in hand
         * @return where that leg brings her out
         */
        Optional<WorldPoint> arrival(ShipKey ship);
    }

    static final String SHIP = "Endeavour";
    /** Where she is built: open space off Sol, clear of the well the drive refuses to charge in. */
    static final BlockCell CENTRE = new BlockCell(600, 64, 40_000);
    static final List<String> ENDS = List.of("voidcraft:centauri", "voidcraft:sol");
    /** How long the running step lasts before it renews itself. */
    private static final int HOLD_TICKS = 5_000;
    /** How long an order is given to show before it is given again. */
    private static final int ORDER_TICKS = 60;
    /** How long a watched ship stands ready before she goes. */
    private static final int WATCH_READY_TICKS = 80;
    /** How long after she has gone the watcher is taken to the far end: the strings have died away by then. */
    private static final int WATCH_FOLLOW_TICKS = 70;
    /** How long after an arrival she is given the way back. */
    private static final int TURN_ROUND_TICKS = 200;

    private final boolean watch;
    private final Orders orders;

    /**
     * @param watch whether the player watches from outside and she goes by herself
     * @param orders how she is ordered
     */
    public WarpScenario(boolean watch, Orders orders) {
        this.watch = watch;
        this.orders = Objects.requireNonNull(orders, "orders");
    }

    @Override
    public String id() {
        return watch ? "warp-watch" : "warp";
    }

    @Override
    public String title() {
        return watch ? "WARP, FROM OUTSIDE" : "WARP";
    }

    @Override
    public String summary() {
        return watch ? "watch the Endeavour come about, jump and arrive"
                : "the Endeavour's bridge, her route set and her warp field charging: press ENGAGE";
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
        steps.add(ScenarioBuild.fixedArena(SpaceDimension.KEY, CENTRE, arena(), List.of(BlockRegion.between(
                CENTRE.offset(-14, 0, -22), CENTRE.offset(14, 24, 34)))));
        // No pad: nothing falls in space, and a slab hanging under her would be in every view of her.
        steps.addAll(SandboxScenario.endeavour(endeavour, "", 0, 0, BlockFacing.SOUTH, false));
        steps.add(ScenarioBuild.releaseSpawns());
        Trip trip = new Trip(endeavour);
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "aboard", "bring the player to her", trip::bring));
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "warp", "you to take her to warp", HOLD_TICKS + 1,
                r -> { }, r -> {
                    trip.tick(r);
                    return r.stepElapsedTicks() >= HOLD_TICKS ? StepOutcome.goTo("warp") : StepOutcome.CONTINUE;
                }, r -> "the Endeavour is yours; /voidcraftdev scenario stop takes her away"));
        return steps;
    }

    /** One run's trips, there and back. */
    private final class Trip {
        private final CrewedShip endeavour;
        private int end;
        private boolean charge = true;
        private long notBefore;
        private long since;
        private boolean followed;
        private boolean placed;
        private Warp.State was = Warp.State.IDLE;

        Trip(CrewedShip endeavour) {
            this.endeavour = endeavour;
        }

        private String far() {
            return ENDS.get(end).endsWith("centauri") ? "Alpha Centauri" : "Sol";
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
            WorldPoint first = watch ? spot(feet, 0, 1, -55) : feet;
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
                run.beat("You have her bridge. Her warp field is charging for " + far() + " and she is coming about."
                        + " When it is READY, open the Helm (the console ahead, on the right hand) and press ENGAGE"
                        + " on its warp panel. The = key watches her from outside, left and right change the angle.");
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
                changed(run, progress, now);
                was = state;
            }
            switch (state) {
                case IDLE -> {
                    if (charge && now >= notBefore) {
                        notBefore = now + ORDER_TICKS;
                        order(run, "nav", orders.navigation("plan " + ship.value() + " confirm " + ENDS.get(end)
                                + " fastest"));
                        order(run, "warp", orders.drive(ship.value() + " arm"));
                    }
                }
                case CHARGING -> {
                    if (watch && !placed && (progress.headingX() != 0 || progress.headingZ() != 0)) {
                        placed = true;
                        herPlace(run).ifPresent(her -> look(run, spot(her, progress.headingX(), progress.headingZ(),
                                -55), her));
                    }
                }
                case READY -> {
                    if (!progress.confirmed() && now >= notBefore) {
                        notBefore = now + ORDER_TICKS;
                        order(run, "warp", orders.drive(ship.value() + " confirm"));
                    } else if (watch && progress.confirmed() && now - since >= WATCH_READY_TICKS && now >= notBefore) {
                        notBefore = now + ORDER_TICKS;
                        order(run, "warp", orders.drive(ship.value() + " engage"));
                    }
                }
                case TRANSIT -> {
                    if (watch && !followed && now - since >= WATCH_FOLLOW_TICKS) {
                        followed = true;
                        orders.arrival(ship).ifPresent(there -> look(run, spot(there, progress.headingX(),
                                progress.headingZ(), 40), there));
                    }
                }
                default -> { }
            }
        }

        private void changed(ScenarioRun run, Warp.Progress progress, long now) {
            since = now;
            // The way back is held off for its whole wait, whatever she passes through meanwhile.
            notBefore = charge ? Math.max(notBefore, now) : now;
            switch (progress.state()) {
                case CHARGING, READY -> {
                    charge = false;
                    if (progress.state() == Warp.State.READY && !watch) {
                        run.beat("READY for " + far() + ": press ENGAGE on the Helm's warp panel.");
                    }
                }
                case TRANSIT -> followed = false;
                case COOLDOWN, IDLE -> {
                    if (!charge) {
                        // Called off before she went: charge her again.
                        placed = false;
                        charge = true;
                        notBefore = now + TURN_ROUND_TICKS;
                        run.beat("The warp was called off. In a moment she charges again for " + far() + ".");
                    }
                }
                default -> { }
            }
            if (was == Warp.State.TRANSIT) {
                if (progress.dropCause() == Warp.DropCause.NONE) {
                    end = 1 - end;
                }
                placed = false;
                charge = true;
                notBefore = now + TURN_ROUND_TICKS;
                run.beat("She is out of warp. In a moment she charges for " + far() + ".");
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

        private void order(ScenarioRun run, String what, List<String> answer) {
            run.note(what + ": " + String.join(" / ", answer));
        }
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
