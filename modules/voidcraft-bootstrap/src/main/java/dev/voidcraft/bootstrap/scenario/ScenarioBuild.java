package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.application.scenario.ScenarioStageException;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRole;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * The setup steps every scenario shares: survey an arena, lay a pad, assemble a ship on it, fit it
 * with a blueprint, wait for discovery to author it, and point the camera.
 *
 * <p>Each step records what it took in the run's {@link ScenarioResources} at the moment it takes
 * it, so a stop at any point gives back exactly what had been built.
 */
public final class ScenarioBuild {

    /** The block pads are laid in: low friction, so a hull under Helm slides rather than tipping. */
    public static final BlockTypeId PAD_BLOCK = new BlockTypeId("minecraft", "packed_ice");

    /** How far around a ship's own blocks its shipyard is force-loaded while it is fitted. */
    static final int SHIPYARD_MARGIN = 48;

    /** The plan id every scenario hull commit carries, above the ranges damage and repair mint. */
    static final long PLAN_ID = Long.MAX_VALUE - 171_000L;

    private ScenarioBuild() {
    }

    /**
     * Finds an empty arena beside whoever asked, and force-loads it.
     *
     * @return the step
     */
    public static ScenarioStep survey() {
        return ScenarioStep.act(ScenarioLifecycle.SETUP, "survey", "find an empty arena and keep it loaded", run -> {
            ScenarioContext ctx = run.context();
            ArenaPlan plan = run.definition().arena();
            List<String> refusals = new ArrayList<>();
            ArenaSite site = ArenaSurveyor.survey(ctx.stage(), ctx.request(), plan, refusals)
                    .orElseThrow(() -> new ScenarioException("no safe arena near you: " + String.join("; ", refusals)
                            + ". Move somewhere with open sky and try again."));
            ctx.site(site);
            BlockRegion volume = site.volume();
            ScenarioStage.ForcedChunks forced = ctx.stage().forceLoad(ctx.dimension(),
                    volume.min().x(), volume.min().z(), volume.max().x(), volume.max().z());
            ctx.resources().hold("arena force-load (" + forced.chunks().size() + " chunks)",
                    () -> ctx.stage().release(forced));
            run.beat("Arena: " + site + " (" + plan.spanX() + " x " + plan.spanZ() + " blocks, pads at y="
                    + site.padY() + ")");
        }).asStaging();
    }

    /**
     * Moves the observer, remembering where they were the first time.
     *
     * @param label the step label
     * @param eye where to put the camera
     * @param lookAt what it faces
     * @return the step
     */
    public static ScenarioStep watch(
            String label, Function<ScenarioRun, WorldPoint> eye, Function<ScenarioRun, WorldPoint> lookAt) {
        return ScenarioStep.act(ScenarioLifecycle.SETUP, label, "move the observer's camera", run -> place(run, eye, lookAt));
    }

    /**
     * {@link #watch} during the engagement.
     *
     * @param label the step label
     * @param eye where to put the camera
     * @param lookAt what it faces
     * @return the step
     */
    public static ScenarioStep watchRunning(
            String label, Function<ScenarioRun, WorldPoint> eye, Function<ScenarioRun, WorldPoint> lookAt) {
        return ScenarioStep.act(ScenarioLifecycle.RUNNING, label, "move the observer's camera",
                run -> place(run, eye, lookAt));
    }

    static void place(
            ScenarioRun run, Function<ScenarioRun, WorldPoint> eye, Function<ScenarioRun, WorldPoint> lookAt) {
        ScenarioContext ctx = run.context();
        if (ctx.request().player().isEmpty()) {
            return;
        }
        var player = ctx.request().player().orElseThrow();
        if (!ctx.observed()) {
            Optional<ScenarioStage.ObserverSnapshot> snapshot = ctx.stage().captureObserver(player);
            if (snapshot.isEmpty()) {
                return;
            }
            ctx.observed(true);
            ScenarioStage.ObserverSnapshot before = snapshot.orElseThrow();
            ctx.resources().hold("observer camera (" + before.gameMode() + ")",
                    () -> ctx.stage().restoreObserver(before));
        }
        ctx.stage().placeObserver(player, ctx.dimension(), eye.apply(run), lookAt.apply(run));
    }

    /**
     * Lays a pad for a ship to stand on.
     *
     * @param phase setup or running
     * @param label the step label
     * @param region where, in the world
     * @return the step
     */
    public static ScenarioStep pad(ScenarioLifecycle phase, String label, Function<ScenarioRun, BlockRegion> region) {
        return ScenarioStep.act(phase, label, "lay a packed-ice pad", run -> {
            ScenarioContext ctx = run.context();
            BlockRegion volume = region.apply(run);
            ScenarioStage.LaidPad laid;
            try {
                laid = ctx.stage().layPad(ctx.dimension(), volume, PAD_BLOCK);
            } catch (ScenarioStageException refused) {
                throw new ScenarioException(refused.getMessage());
            }
            ctx.resources().hold("pad " + volume.min() + ".." + volume.max(), () -> ctx.stage().removePad(laid));
        }).asStaging();
    }

    /**
     * What discovery must have authored on a fitted ship before it counts as built.
     *
     * @param components the least number of each live component type
     * @param stations the console roles that must be bound
     */
    public record Fitted(Map<ComponentTypeId, Integer> components, List<StationRole> stations) {
        public Fitted {
            components = Map.copyOf(components);
            stations = List.copyOf(stations);
        }
    }

    /**
     * Assembles a ship on a plate, fits it with a blueprint, and waits until discovery has authored
     * what the blueprint promises.
     *
     * @param phase setup or running
     * @param name the ship's scenario name
     * @param plate the world cell of the plate's centre
     * @param origin where the blueprint's origin goes, from the assembled ship's plate centre
     * @param blueprint the blocks, which may depend on where the ship ended up
     * @param fitted what discovery must author
     * @return the steps
     */
    public static List<ScenarioStep> ship(
            ScenarioLifecycle phase,
            String name,
            Function<ScenarioRun, BlockCell> plate,
            BiFunction<ScenarioRun, ScenarioShip, BlockCell> origin,
            BiFunction<ScenarioRun, ScenarioShip, Blueprint> blueprint,
            Fitted fitted) {
        String key = name.toLowerCase(Locale.ROOT);
        Holder<ScenarioStage.PlateTicket> ticket = new Holder<>();
        Holder<Integer> commits = new Holder<>();
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioStep.of(phase, key + "-assemble", "Valkyrien Skies to assemble " + name
                + "'s plate and Voidcraft to discover it", 600,
                run -> {
                    ScenarioContext ctx = run.context();
                    BlockCell at = plate.apply(run);
                    try {
                        ticket.value = ctx.stage().spawnPlate(ctx.dimension(), at.x(), at.y(), at.z());
                    } catch (ScenarioStageException refused) {
                        throw new ScenarioException(name + ": " + refused.getMessage());
                    }
                    ScenarioStage.PlateTicket held = ticket.value;
                    // Held from the moment the engine created it, so a stop before discovery still
                    // deletes it.
                    ctx.resources().hold(name + " (engine ship " + held.engineShipId() + ")", () -> {
                        ctx.stage().shipOf(held).ifPresentOrElse(ctx.stage()::deleteShip,
                                () -> run.note(name + " was never discovered; delete engine ship "
                                        + held.engineShipId() + " with /vs delete if it remains"));
                    });
                },
                run -> {
                    ScenarioContext ctx = run.context();
                    Optional<ShipKey> discovered = ctx.stage().shipOf(ticket.value);
                    if (discovered.isEmpty()) {
                        return StepOutcome.CONTINUE;
                    }
                    ShipKey ship = discovered.orElseThrow();
                    Optional<ShipHandle> handle = handle(ctx, ship);
                    if (handle.isEmpty()) {
                        return StepOutcome.CONTINUE;
                    }
                    var extent = ctx.systems().blocks().extentOf(handle.orElseThrow());
                    if (!extent.isAvailable()) {
                        return StepOutcome.CONTINUE;
                    }
                    BlockRegion plateExtent = extent.orElseThrow();
                    BlockCell centre = new BlockCell(plateExtent.min().x() + (plateExtent.max().x() - plateExtent.min().x()) / 2,
                            plateExtent.min().y(), plateExtent.min().z() + (plateExtent.max().z() - plateExtent.min().z()) / 2);
                    ScenarioShip built = new ScenarioShip(name, ship, centre);
                    ctx.addShip(built);
                    ctx.stage().nameShip(ship, "voidcraft-" + ctx.scope() + "-" + key);
                    ScenarioStage.ForcedChunks forced = ctx.stage().forceLoad(ctx.dimension(),
                            centre.x() - SHIPYARD_MARGIN, centre.z() - SHIPYARD_MARGIN,
                            centre.x() + SHIPYARD_MARGIN, centre.z() + SHIPYARD_MARGIN);
                    ctx.resources().hold(name + " shipyard force-load (" + forced.chunks().size() + " chunks)",
                            () -> ctx.stage().release(forced));
                    run.note(name + " assembled as " + built + ", plate centre " + centre);
                    return StepOutcome.DONE;
                },
                run -> "engine ship " + (ticket.value == null ? "?" : ticket.value.engineShipId())
                        + " has not become an active Voidcraft ship").asStaging());
        steps.add(ScenarioStep.of(phase, key + "-fit", "fit " + name + " with its blocks", 200,
                run -> commits.value = 0,
                run -> {
                    ScenarioContext ctx = run.context();
                    ScenarioShip ship = ctx.ship(name);
                    Optional<ShipHandle> handle = handle(ctx, ship.key());
                    if (handle.isEmpty()) {
                        return StepOutcome.CONTINUE;
                    }
                    BlockCell at = origin.apply(run, ship);
                    ship.hullOrigin(at);
                    Blueprint blocks = blueprint.apply(run, ship);
                    commits.value++;
                    var committed = ctx.systems().blocks().commit(new BlockMutationPlan(
                            handle.orElseThrow(), new PlanId(PLAN_ID - ctx.runNumber()), blocks.mutationsAt(at)));
                    if (committed.isAvailable()) {
                        run.note(name + ": committed " + blocks.size() + " blocks at hull origin " + at);
                        return StepOutcome.DONE;
                    }
                    FaultCode code = committed.fault().orElseThrow().code();
                    return code == FaultCode.REGION_NOT_RESIDENT ? StepOutcome.CONTINUE
                            : StepOutcome.fail(name + "'s blocks were refused: " + code);
                },
                run -> "its shipyard region never became resident after " + commits.value + " attempts").asStaging());
        steps.add(ScenarioStep.await(phase, key + "-discovered", "discovery to author " + name + "'s components and consoles",
                400, run -> {
                    if (!missing(run.context(), name, fitted).isEmpty()) {
                        return false;
                    }
                    ScenarioShip ship = run.context().ship(name);
                    new ScenarioReadouts(run.context().systems()).frame(ship).ifPresent(ship::fitted);
                    return true;
                },
                run -> "still missing " + missing(run.context(), name, fitted)).asStaging());
        return steps;
    }

    /**
     * What a ship still lacks against what its blueprint promised.
     *
     * @param ctx the context
     * @param name the ship
     * @param fitted the promise
     * @return one entry per shortfall
     */
    static List<String> missing(ScenarioContext ctx, String name, Fitted fitted) {
        ScenarioShip ship = ctx.ship(name);
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        List<String> missing = new ArrayList<>();
        for (Map.Entry<ComponentTypeId, Integer> wanted : fitted.components().entrySet()) {
            int have = read.components(ship.key(), wanted.getKey()).size();
            if (have < wanted.getValue()) {
                missing.add(wanted.getKey() + " " + have + "/" + wanted.getValue());
            }
        }
        for (StationRole role : fitted.stations()) {
            if (ctx.systems().stations().stationsOf(ship.key(), role).isEmpty()) {
                missing.add(role.path() + " console unbound");
            }
        }
        return missing;
    }

    /**
     * Builds a {@link Fitted} from pairs.
     *
     * @param stations the console roles
     * @param counts type, count, type, count, ...
     * @return the promise
     */
    public static Fitted fitted(List<StationRole> stations, Object... counts) {
        Map<ComponentTypeId, Integer> components = new LinkedHashMap<>();
        for (int i = 0; i < counts.length; i += 2) {
            components.put((ComponentTypeId) counts[i], (Integer) counts[i + 1]);
        }
        return new Fitted(components, stations);
    }

    private static Optional<ShipHandle> handle(ScenarioContext ctx, ShipKey ship) {
        var resolved = ctx.systems().directory().resolve(ship);
        return resolved.isAvailable() ? Optional.of(resolved.orElseThrow()) : Optional.empty();
    }

    /** A mutable cell a step's enter and poll share. */
    static final class Holder<T> {
        T value;
    }

    /**
     * Requires a value.
     *
     * @param value the value
     * @param what what it is
     * @param <T> its type
     * @return the value
     */
    static <T> T require(T value, String what) {
        return Objects.requireNonNull(value, what);
    }
}
