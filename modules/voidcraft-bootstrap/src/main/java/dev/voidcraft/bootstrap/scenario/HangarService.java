package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.application.hangar.HangarControl;
import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.bootstrap.devcommand.DevCommandException;
import dev.voidcraft.bootstrap.devcommand.DevHangarControl;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.DoorExtension;
import dev.voidcraft.domain.gravity.GravityGeneratorTypes;
import dev.voidcraft.domain.hangar.HangarConsoleTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.ship.ProximityQuery;
import dev.voidcraft.domain.ship.ProximityVerdict;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShipProximityPort;
import dev.voidcraft.domain.tractor.TractorDocks;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.atmosphere.AirlockPhase;
import dev.voidcraft.model.atmosphere.AirlockSide;
import dev.voidcraft.model.atmosphere.AirlockStatus;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.hangar.HangarAction;
import dev.voidcraft.model.hangar.HangarBayState;
import dev.voidcraft.model.hangar.HangarCraftKind;
import dev.voidcraft.model.hangar.HangarFault;
import dev.voidcraft.model.hangar.HangarPanel;
import dev.voidcraft.model.hangar.HangarResponse;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerNetworkFlow;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeContribution;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.tractor.TractorFaultCode;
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
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Hangar bays, their shuttles and their escape pods (ADR-0076): what a hangar console asks for, and
 * the work that answers it over the following ticks.
 *
 * <p><b>Why a shell and a ship.</b> Valkyrien Skies 2.4.11 cannot carry one ship inside another, so a
 * docked craft is not a ship at all: it is an inert shell of blocks in its carrier's bay, its hull's
 * silhouette with every system replaced by plating ({@link HangarCraft#shell}). A launch stows the
 * shell and builds the craft as a real ship about {@value #LAUNCH_STANDOFF} m outside the bay mouth,
 * through the same scenario build steps every scenario ship takes ({@link ScenarioBuild#ship}); the
 * ship is created with the assembler-item substitute ({@link ScenarioStage#spawnPlate}) because
 * 2.4.11 publishes no creation API. A recovery deletes the ship through the same engine deletion a
 * scenario stop uses and commits the shell back. The craft is fitted fresh at every launch, so damage
 * it took while out is not carried to the next.
 *
 * <p><b>Authority.</b> Nothing a client sends names a bay, a craft or a place. Every request re-checks,
 * from authoritative state, the developer flag and the player's permission, the console and the
 * player's reach to it, the carrier's lifecycle, the bay's state and every precondition of the
 * action; a launch or recovery re-checks its preconditions again in its first tick of work, because
 * a request arrives with a client's packet and the work runs in the server tick. One craft belongs to
 * a bay, and at most {@value #MAX_CRAFT_OUT} craft are out, launching or recovering on a server.
 *
 * <p><b>Work.</b> A launch or recovery is a short run of {@link ScenarioStep}s, each with its own
 * watchdog, advanced once per tick by {@link #tick}: nothing is done in one tick that a ship build
 * does not already do in one tick, and a stalled step fails with its own diagnosis. A failed launch
 * deletes whatever it created and puts the shell back.
 *
 * <p><b>Cleanup.</b> Bays are registered by the scenario that built their carrier and unregistered
 * when it stops ({@link #unregisterScope}), which deletes every craft they have out; a server stop
 * does the same for every bay ({@link #shutdown}).
 *
 * <p><b>Dock points.</b> A bay's dock cell is the dock point a DOCK tractor beam from its carrier leads
 * the bay's own craft to (ADR-0081 D3, {@link #resolve}); the recovery itself is still this service's,
 * asked for at a console once she is in.
 *
 * <p>Composed only when {@code -Dvoidcraft.devCommands=true}. Server thread only.
 */
@CalledOn(ThreadRole.GAME)
public final class HangarService implements HangarControl, DevHangarControl, TractorDocks {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft-hangar");

    /** The most bays one server holds. */
    public static final int MAX_BAYS = 32;
    /** The most craft out, launching or recovering on one server at once. */
    public static final int MAX_CRAFT_OUT = 8;
    /** A carrier moving faster than this cannot launch. */
    public static final double MAX_CARRIER_SPEED = 1.0;
    /** A craft moving faster than this relative to its carrier cannot be recovered. */
    public static final double MAX_RELATIVE_SPEED = 0.5;
    /** Metres between the bay mouth and the near end of a launched craft. */
    public static final double LAUNCH_STANDOFF = 10.0;
    /** How close to a console a player must stand to use it. */
    public static final double CONSOLE_REACH = 4.5;
    /** How far from its console the player who asked may have wandered and still be moved aboard. */
    static final double BOARDING_REACH = 16.0;
    /** How far from a bay's volume a console may stand and still serve it, in cells. */
    static final int CONSOLE_RANGE = 12;
    /** How far outside its bay's volume a recovered craft may reach, in metres. */
    static final double BAY_TOLERANCE = 1.0;
    /** How often out craft and their carriers are checked for having been lost. */
    static final int SUPERVISE_PERIOD = 20;
    /** How often a craft's hatch keeper looks at where its crew stand. */
    static final int KEEPER_PERIOD = 5;
    /** How long a hatch keeper waits before asking a lock standing idle again. */
    static final int KEEPER_RETRY_TICKS = 120;
    /** The most players a bay remembers as its craft's crew. */
    static final int MAX_CREW = 4;
    /** Hangar runs are numbered from here, clear of scenario runs, so their plans and seats never meet. */
    static final int RUN_BASE = 1_000_000;
    static final int STOW_TIMEOUT = 200;
    static final int POWER_TIMEOUT = 600;
    static final int RETIRE_TIMEOUT = 200;
    static final int SHELL_TIMEOUT = 200;

    private final ScenarioSystems systems;
    private final ScenarioStage stage;
    private final ShipLocatorPort locator;
    private final ShipProximityPort proximity;
    private final BooleanSupplier devTools;
    private final Predicate<UUID> permitted;
    private final int craftLimit;
    private final Map<Integer, Bay> bays = new LinkedHashMap<>();
    private int nextBay = 1;
    private int nextRun = 1;
    private long ticks;
    private long shellPlans;

    /**
     * @param systems the production systems
     * @param stage the world, whose ship creation and deletion a craft uses
     * @param locator which ship owns a placed block, and which ships stand in a volume
     * @param proximity whether a player is at a console
     * @param devTools whether developer tooling is switched on, asked on every request
     * @param permitted whether a player may use developer tooling, asked on every request
     */
    public HangarService(ScenarioSystems systems, ScenarioStage stage, ShipLocatorPort locator,
            ShipProximityPort proximity, BooleanSupplier devTools, Predicate<UUID> permitted) {
        this(systems, stage, locator, proximity, devTools, permitted, MAX_CRAFT_OUT);
    }

    /**
     * A service holding fewer craft out than a server does, so a test can reach the limit with the two
     * bays one carrier has.
     *
     * @param craftLimit the most craft out, launching or recovering at once, 1 to {@value #MAX_CRAFT_OUT}
     */
    HangarService(ScenarioSystems systems, ScenarioStage stage, ShipLocatorPort locator,
            ShipProximityPort proximity, BooleanSupplier devTools, Predicate<UUID> permitted, int craftLimit) {
        this.systems = Objects.requireNonNull(systems, "systems");
        this.stage = Objects.requireNonNull(stage, "stage");
        this.locator = Objects.requireNonNull(locator, "locator");
        this.proximity = Objects.requireNonNull(proximity, "proximity");
        this.devTools = Objects.requireNonNull(devTools, "devTools");
        this.permitted = Objects.requireNonNull(permitted, "permitted");
        if (craftLimit < 1 || craftLimit > MAX_CRAFT_OUT) {
            throw new IllegalArgumentException("a craft limit is 1 to " + MAX_CRAFT_OUT + ", not " + craftLimit);
        }
        this.craftLimit = craftLimit;
    }

    // ------------------------------------------------------------------ bays

    /**
     * Registers a bay of a carrier, docked.
     *
     * @param scope the scenario scope it belongs to, which {@link #unregisterScope} removes together
     * @param carrier the carrier
     * @param site the bay, in the carrier's ship-local cells ({@link HangarSite#at})
     * @return the bay's number
     * @throws IllegalStateException when the server holds {@value #MAX_BAYS} bays, or the bay overlaps
     *     another of the same carrier
     */
    public int register(String scope, ShipKey carrier, HangarSite site) {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(carrier, "carrier");
        Objects.requireNonNull(site, "site");
        if (bays.size() >= MAX_BAYS) {
            throw new IllegalStateException("a server holds at most " + MAX_BAYS + " hangar bays");
        }
        for (Bay other : bays.values()) {
            if (other.carrier.equals(carrier) && overlaps(other.site.bay(), site.bay())) {
                throw new IllegalStateException(site.name() + " overlaps bay " + other.id + " (" + other.site.name()
                        + ") of the same carrier");
            }
        }
        Bay bay = new Bay(nextBay++, scope, carrier, site);
        bays.put(bay.id, bay);
        LOGGER.info("HANGAR bay {} registered: '{}' on ship#{} holds a {}, mouth {} facing {}, {} door leaves",
                bay.id, site.name(), carrier.value(), site.craft().name(), site.mouth(), site.outward(),
                site.door().size());
        return bay.id;
    }

    /**
     * Removes every bay of a scope, deleting every craft they have out and abandoning any launch or
     * recovery in progress. The shells are left as they are: a scope is unregistered when its
     * carrier is about to be deleted too.
     *
     * @param scope the scope
     * @return one line per release that failed, empty when all succeeded
     */
    public List<String> unregisterScope(String scope) {
        List<String> failures = new ArrayList<>();
        for (Bay bay : List.copyOf(bays.values())) {
            if (bay.scope.equals(scope)) {
                failures.addAll(release(bay, "its scenario stopped"));
            }
        }
        return failures;
    }

    /** Removes every bay because the server is stopping. Best effort: the world is saving. */
    public void shutdown() {
        for (Bay bay : List.copyOf(bays.values())) {
            release(bay, "the server stopped").forEach(line -> LOGGER.warn("HANGAR shutdown: {}", line));
        }
    }

    private List<String> release(Bay bay, String why) {
        List<String> failures = new ArrayList<>();
        if (bay.operation != null) {
            bay.operation.run.cancel(why);
            failures.addAll(bay.operation.run.context().resources().releaseAll());
            bay.operation = null;
        }
        if (bay.craft != null) {
            failures.addAll(bay.craft.context.resources().releaseAll());
            bay.craft = null;
        }
        bays.remove(bay.id);
        LOGGER.info("HANGAR bay {} unregistered because {}{}", bay.id, why,
                failures.isEmpty() ? "" : "; " + failures.size() + " release(s) failed: " + failures);
        return failures;
    }

    /** @return how many craft are out, launching or recovering */
    int craftOut() {
        int out = 0;
        for (Bay bay : bays.values()) {
            if (bay.state != HangarBayState.DOCKED) {
                out++;
            }
        }
        return out;
    }

    /**
     * A bay's state, for tests and status.
     *
     * @param bay the bay's number
     * @return its state, empty when no such bay is registered
     */
    public Optional<HangarBayState> state(int bay) {
        return Optional.ofNullable(bays.get(bay)).map(registered -> registered.state);
    }

    /**
     * The craft a bay has out, for tests and status.
     *
     * @param bay the bay's number
     * @return the craft's ship, empty when it has none out
     */
    public Optional<ScenarioShip> craft(int bay) {
        return Optional.ofNullable(bays.get(bay)).flatMap(registered -> Optional.ofNullable(registered.craft))
                .map(craft -> craft.ship);
    }

    /** @return every registered bay's number */
    public List<Integer> bays() {
        return List.copyOf(bays.keySet());
    }

    // ------------------------------------------------------------------ dock points

    /**
     * Where a DOCK beam from a carrier leads a hull (ADR-0081 D3): to the dock cell of the bay whose own
     * craft she is, her hull origin brought to it, bow out of the mouth and deck level with the bay's,
     * which is exactly where her shell stands when she is docked. A carrier with no registered bay has
     * no dock point. A bay is shaped for the one craft it holds, so any other hull — another ship, or
     * this bay's craft while she is still being launched or already being recovered — does not fit it.
     * When a carrier has several bays out, the one nearest the emitter is the one asked.
     *
     * @param source the carrier
     * @param emitter the emitter's cell centre, the carrier's model space
     * @param target the hull the beam holds
     * @return the dock point, or {@code NO_DOCK_POINT} or {@code DOCK_UNFIT}
     */
    @Override
    public TractorDocks.Resolution resolve(ShipHandle source, ModelPoint emitter, ShipHandle target) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(emitter, "emitter");
        Objects.requireNonNull(target, "target");
        Bay fit = null;
        Bay busy = null;
        int carried = 0;
        double nearest = Double.POSITIVE_INFINITY;
        for (Bay bay : bays.values()) {
            if (!bay.carrier.equals(source.ship())) {
                continue;
            }
            carried++;
            if (bay.craft == null || !bay.craft.ship.key().equals(target.ship())) {
                continue;
            }
            if (bay.state != HangarBayState.OUT) {
                busy = bay;
                continue;
            }
            double distance = bay.site.dock().centreInModel().minus(emitter).length();
            if (distance < nearest) {
                nearest = distance;
                fit = bay;
            }
        }
        if (carried == 0) {
            return TractorDocks.Resolution.refused(TractorFaultCode.NO_DOCK_POINT,
                    "ship#" + source.ship().value() + " has no hangar bay");
        }
        if (fit == null) {
            return TractorDocks.Resolution.refused(TractorFaultCode.DOCK_UNFIT, busy != null
                    ? "the " + busy.site.craft().name() + " is " + busy.state.name().toLowerCase(Locale.ROOT)
                    : "ship#" + target.ship().value() + " is not the craft of any of ship#" + source.ship().value()
                            + "'s " + carried + " bay(s)");
        }
        HangarSite site = fit.site;
        return TractorDocks.Resolution.of(new TractorDocks.DockPoint(site.name(), site.dock().centreInModel(),
                unit(site.outward()), UP, fit.craft.ship.hullOrigin().centreInModel(), unit(fit.craft.bow), UP));
    }

    private static final ModelVector UP = new ModelVector(0, 1, 0);

    // ------------------------------------------------------------------ the tick

    /** Advances every launch and recovery by one tick, and every few ticks looks after what is out. */
    public void tick() {
        ticks++;
        for (Bay bay : List.copyOf(bays.values())) {
            if (bay.operation != null) {
                advance(bay);
            }
        }
        if (ticks % SUPERVISE_PERIOD == 0) {
            supervise();
        }
        if (ticks % KEEPER_PERIOD == 0) {
            for (Bay bay : bays.values()) {
                if (bay.state == HangarBayState.OUT && bay.craft != null) {
                    keepHatch(bay);
                }
            }
        }
    }

    private void advance(Bay bay) {
        Operation op = bay.operation;
        if (!op.action.launches() && bay.craft != null) {
            // Issue #664 (B6): while the bay recovers her, the craft flying in against her carrier is a controlled
            // approach, refreshed each tick; above its tolerance it is still a ram.
            dev.voidcraft.bootstrap.collision.SoftContactGrants.controlled(bay.craft.ship.key(), bay.carrier,
                    dev.voidcraft.model.collision.ContactAuthorization.Cause.BAY_RECOVERY);
        }
        try {
            op.run.tick(systems.now().tick());
        } catch (RuntimeException broken) {
            LOGGER.error("HANGAR bay {} {} threw outside a step", bay.id, op.action, broken);
            op.run.broke(broken.getClass().getSimpleName() + ": " + broken.getMessage());
        }
        if (op.run.lifecycle().advancing()) {
            return;
        }
        bay.operation = null;
        boolean done = op.run.lifecycle() == ScenarioLifecycle.COMPLETED;
        if (op.action.launches()) {
            finishLaunch(bay, op, done);
        } else {
            finishRecovery(bay, op, done);
        }
    }

    private void finishLaunch(Bay bay, Operation op, boolean done) {
        HangarCraft craft = bay.site.craft();
        if (done) {
            ScenarioShip ship = op.run.context().ship(craft.name());
            bay.craft = new Craft(craft, op.run.context(), ship, op.plan.bow(),
                    hatchController(ship, craft, op.plan.bow()));
            bay.state = HangarBayState.OUT;
            // Issue #664 (B6): she was built inside her carrier's bay: settling out of it is recovery, not a ram.
            dev.voidcraft.bootstrap.collision.SoftContactGrants.launched(ship.key(), bay.carrier);
            LOGGER.info("HANGAR bay {} {} ok: {} is ship#{} at plate {} bow {}; {} components", bay.id, op.action,
                    craft.name(), ship.key().value(), op.plan.plate(), op.plan.bow(),
                    systems.registry().recordsOf(ship.key()).size());
            return;
        }
        List<String> failures = op.run.context().resources().releaseAll();
        String shell = op.shellStowed ? restoreShellNow(bay) : "the shell was never stowed";
        bay.state = HangarBayState.DOCKED;
        String line = bay.site.name() + ": the launch failed (" + op.run.failure() + "); " + shell
                + (failures.isEmpty() ? "" : "; cleanup left: " + String.join("; ", failures));
        LOGGER.warn("HANGAR bay {} {} FAILED: {}", bay.id, op.action, line);
        stage.announce(op.requester, "[HANGAR] " + line);
    }

    private void finishRecovery(Bay bay, Operation op, boolean done) {
        HangarCraft craft = bay.site.craft();
        if (done) {
            bay.craft = null;
            bay.state = HangarBayState.DOCKED;
            LOGGER.info("HANGAR bay {} RECOVER ok: {} deleted and its shell back in {}", bay.id, craft.name(),
                    bay.site.name());
            return;
        }
        String line;
        if (!op.craftDeleted && bay.craft != null) {
            bay.state = HangarBayState.OUT;
            line = bay.site.name() + ": the recovery failed (" + op.run.failure() + "); the " + craft.name()
                    + " is still out";
        } else {
            bay.craft = null;
            bay.state = HangarBayState.DOCKED;
            line = bay.site.name() + ": the recovery failed after the " + craft.name() + " was deleted ("
                    + op.run.failure() + "); " + restoreShellNow(bay);
        }
        LOGGER.warn("HANGAR bay {} RECOVER FAILED: {}", bay.id, line);
        stage.announce(op.requester, "[HANGAR] " + line);
    }

    /**
     * A carrier that is gone takes its bays with it; a craft that is gone — deleted by an operator,
     * or retired by the engine — leaves its bay to stow a fresh shell, so the bay can launch again.
     */
    private void supervise() {
        for (Bay bay : List.copyOf(bays.values())) {
            if (gone(bay.carrier)) {
                release(bay, "its carrier ship#" + bay.carrier.value() + " is gone");
                continue;
            }
            if (bay.state != HangarBayState.OUT || bay.craft == null) {
                continue;
            }
            if (gone(bay.craft.ship.key())) {
                List<String> failures = bay.craft.context.resources().releaseAll();
                bay.craft = null;
                bay.state = HangarBayState.DOCKED;
                String line = bay.site.name() + ": the " + bay.site.craft().name() + " was lost; "
                        + restoreShellNow(bay)
                        + (failures.isEmpty() ? "" : "; cleanup left: " + String.join("; ", failures));
                LOGGER.warn("HANGAR bay {} craft lost: {}", bay.id, line);
                for (UUID crew : bay.crew) {
                    stage.announce(Optional.of(crew), "[HANGAR] " + line);
                }
            }
        }
    }

    // ------------------------------------------------------------------ console requests

    /** A console, the ship it is on, and the bay it serves. */
    private record Console(ShipHandle ship, BlockCell cell, Bay bay) {
    }

    @Override
    public Result<HangarPanel> panel(UUID player, DimensionKey dimension, BlockCell placement) {
        Result<Console> console = console(player, dimension, placement);
        if (console.fault().isPresent()) {
            return Result.refused(console.fault().orElseThrow(), console.detail());
        }
        return Result.of(panelOf(console.value().orElseThrow().bay()));
    }

    @Override
    public HangarResponse request(UUID player, DimensionKey dimension, BlockCell placement, HangarAction action) {
        Objects.requireNonNull(action, "action");
        Result<Console> console = console(player, dimension, placement);
        if (console.fault().isPresent()) {
            return log(null, action, new HangarResponse.Refused(console.fault().orElseThrow(), console.detail()));
        }
        Console at = console.value().orElseThrow();
        return log(at.bay(), action, act(at.bay(), action, Optional.of(player), Optional.of(at.cell())));
    }

    @Override
    public Optional<HangarBayState> stateAt(DimensionKey dimension, BlockCell placement) {
        return locate(dimension, placement).value().map(console -> console.bay().state);
    }

    @Override
    public boolean atConsole(UUID player, DimensionKey dimension, BlockCell placement) {
        return locate(dimension, placement).value()
                .map(console -> within(player, console.ship(), console.cell(), CONSOLE_REACH))
                .orElse(false);
    }

    private Result<Console> console(UUID player, DimensionKey dimension, BlockCell placement) {
        Objects.requireNonNull(player, "player");
        if (!devTools.getAsBoolean()) {
            return Result.refused(HangarFault.DEV_TOOLS_DISABLED, "");
        }
        if (!permitted.test(player)) {
            return Result.refused(HangarFault.NOT_PERMITTED, "");
        }
        Result<Console> located = locate(dimension, placement);
        if (located.fault().isPresent()) {
            return located;
        }
        Console console = located.value().orElseThrow();
        if (!within(player, console.ship(), console.cell(), CONSOLE_REACH)) {
            return Result.refused(HangarFault.OUT_OF_REACH, "");
        }
        return located;
    }

    private Result<Console> locate(DimensionKey dimension, BlockCell placement) {
        Optional<ShipBlockSite> site = locator.shipOwningPlacedBlock(
                Objects.requireNonNull(dimension, "dimension"), Objects.requireNonNull(placement, "placement"));
        if (site.isEmpty()) {
            return Result.refused(HangarFault.NOT_A_CONSOLE, "it is not aboard an active ship");
        }
        ShipHandle ship = site.orElseThrow().ship();
        BlockCell cell = site.orElseThrow().cell();
        if (!consoleInService(ship.ship(), cell)) {
            return Result.refused(HangarFault.NOT_A_CONSOLE, "it is damaged, or not discovered yet");
        }
        Optional<Bay> bay = nearestBay(ship.ship(), cell);
        if (bay.isEmpty()) {
            return Result.refused(HangarFault.NO_BAY, "no bay is registered within " + CONSOLE_RANGE + " blocks");
        }
        return Result.of(new Console(ship, cell, bay.orElseThrow()));
    }

    private boolean consoleInService(ShipKey ship, BlockCell cell) {
        var found = systems.registry().inRegion(ship, BlockRegion.of(cell));
        if (!found.isAvailable()) {
            return false;
        }
        for (ComponentRecord record : found.orElseThrow()) {
            if (HangarConsoleTypes.CONSOLE.equals(record.typeId()) && record.health().isIntact()
                    && record.operatingState() != ComponentOperatingState.DESTROYED
                    && record.operatingState() != ComponentOperatingState.INOPERATIVE) {
                return true;
            }
        }
        return false;
    }

    private Optional<Bay> nearestBay(ShipKey carrier, BlockCell cell) {
        Bay best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (Bay bay : bays.values()) {
            if (!bay.carrier.equals(carrier)) {
                continue;
            }
            int distance = distance(bay.site.bay(), cell);
            if (distance <= CONSOLE_RANGE && distance < bestDistance) {
                best = bay;
                bestDistance = distance;
            }
        }
        return Optional.ofNullable(best);
    }

    private boolean within(UUID player, ShipHandle ship, BlockCell cell, double reach) {
        ShipResult<ProximityVerdict> verdict = proximity.evaluate(
                new ProximityQuery(ActorKeys.fromUuid(player), ship, cell, reach));
        return verdict.isAvailable() && verdict.orElseThrow() == ProximityVerdict.WITHIN;
    }

    private HangarResponse log(Bay bay, HangarAction action, HangarResponse response) {
        if (response instanceof HangarResponse.Refused refused) {
            LOGGER.info("HANGAR {} {} refused {}{}", bay == null ? "console" : "bay " + bay.id, action,
                    refused.fault(), refused.detail().isEmpty() ? "" : ": " + refused.detail());
        } else {
            LOGGER.info("HANGAR bay {} {} accepted", bay.id, action);
        }
        return response;
    }

    // ------------------------------------------------------------------ actions

    /**
     * One action at a bay, from a console or a developer command: every check is made here, against
     * authoritative state, and the work is started if they all pass.
     */
    private HangarResponse act(Bay bay, HangarAction action, Optional<UUID> requester, Optional<BlockCell> console) {
        HangarCraft craft = bay.site.craft();
        if (!craft.kind().actions().contains(action)) {
            return refused(HangarFault.NOT_OFFERED, bay.site.name() + " offers " + craft.kind().actions());
        }
        if (lifecycle(bay.carrier).orElse(null) != ShipLifecycleState.ACTIVE) {
            return refused(HangarFault.CARRIER_UNAVAILABLE, "ship#" + bay.carrier.value() + " is "
                    + lifecycle(bay.carrier).map(Enum::name).orElse("unknown"));
        }
        requester.ifPresent(bay::enlist);
        if (bay.state == HangarBayState.LAUNCHING || bay.state == HangarBayState.RECOVERING) {
            return refused(HangarFault.BAY_BUSY, bay.state + ": " + busyWith(bay));
        }
        if (action.launches()) {
            if (bay.state != HangarBayState.DOCKED) {
                return refused(HangarFault.NOT_DOCKED, "the " + craft.name() + " is out");
            }
            if (craftOut() >= craftLimit) {
                return refused(HangarFault.SERVER_LIMIT, craftOut() + " of " + craftLimit + " are out");
            }
            Optional<HangarResponse.Refused> refusal = launchRefusal(bay);
            if (refusal.isPresent()) {
                return refusal.orElseThrow();
            }
            return startLaunch(bay, action, requester, console);
        }
        if (bay.state != HangarBayState.OUT) {
            return refused(HangarFault.NOT_OUT, "the " + craft.name() + " is " + bay.state);
        }
        Optional<HangarResponse.Refused> refusal = recoverRefusal(bay);
        if (refusal.isPresent()) {
            return refusal.orElseThrow();
        }
        return startRecovery(bay, requester, console);
    }

    private HangarResponse startLaunch(Bay bay, HangarAction action, Optional<UUID> requester,
            Optional<BlockCell> console) {
        Operation op = new Operation(action, requester, console);
        op.plan = launchPlan(bay).orElseThrow();
        ScenarioContext ctx = context(bay, op.plan.mouth(), requester);
        op.run = new ScenarioRun(new Work("hangar-launch", launchSteps(bay, op)), ctx, systems.now().tick());
        op.run.begin();
        bay.operation = op;
        bay.state = HangarBayState.LAUNCHING;
        HangarCraft craft = bay.site.craft();
        return new HangarResponse.Accepted(String.format(Locale.ROOT,
                "%s: launching the %s %.0f m off the mouth%s", bay.site.name(), craft.name(), LAUNCH_STANDOFF,
                action == HangarAction.LAUNCH_AND_BOARD ? "; you go aboard when she is ready" : ""));
    }

    private HangarResponse startRecovery(Bay bay, Optional<UUID> requester, Optional<BlockCell> console) {
        Operation op = new Operation(HangarAction.RECOVER, requester, console);
        WorldPoint where = worldOf(bay.craft.ship).orElseThrow(
                () -> new IllegalStateException("a craft that passed its recovery checks has a frame"));
        ScenarioContext ctx = context(bay, where, requester);
        op.run = new ScenarioRun(new Work("hangar-recover", recoverySteps(bay, op)), ctx, systems.now().tick());
        op.run.begin();
        bay.operation = op;
        bay.state = HangarBayState.RECOVERING;
        return new HangarResponse.Accepted(bay.site.name() + ": recovering the " + bay.site.craft().name());
    }

    private ScenarioContext context(Bay bay, WorldPoint origin, Optional<UUID> requester) {
        int run = RUN_BASE + nextRun++;
        DimensionKey dimension = frameOf(bay.carrier).map(ShipFrame::dimension).orElseThrow(
                () -> new IllegalStateException("the carrier's frame cannot be read"));
        return new ScenarioContext(run, "hangar-" + (run - RUN_BASE), systems, stage,
                new ScenarioStartRequest(dimension, origin, 0f, requester));
    }

    private String busyWith(Bay bay) {
        return bay.operation == null ? "finishing" : bay.operation.run.currentStep()
                .map(ScenarioStep::description).orElse("finishing");
    }

    private static HangarResponse refused(HangarFault fault, String detail) {
        return new HangarResponse.Refused(fault, detail);
    }

    // ------------------------------------------------------------------ launching

    /**
     * Where a launch builds its craft: the plate cell, which way the craft's bow points in the world
     * (a new ship is square to the world), and every world cell the plate and the craft will fill.
     *
     * @param plate the plate's centre cell, in the world
     * @param bow where the craft's bow points
     * @param region the plate and the craft, in world cells
     * @param mouth the middle of the bay mouth's outer face, in the world
     */
    record LaunchPlan(BlockCell plate, BlockFacing bow, BlockRegion region, WorldPoint mouth) {
    }

    /**
     * Where the craft would be built if it were launched now.
     *
     * @param bay the bay
     * @return the plan, empty when the carrier's frame cannot be read
     */
    Optional<LaunchPlan> launchPlan(Bay bay) {
        Optional<ShipFrame> framed = frameOf(bay.carrier);
        if (framed.isEmpty()) {
            return Optional.empty();
        }
        ShipFrame frame = framed.orElseThrow();
        HangarSite site = bay.site;
        ModelVector out = unit(site.outward());
        BlockCell mouth = site.mouth();
        WorldPoint mouthFace = frame.toWorld(new ModelPoint(mouth.x() + 0.5 + 0.5 * out.x(),
                mouth.y() + 0.5 + 0.5 * out.y(), mouth.z() + 0.5 + 0.5 * out.z()));
        BlockFacing bow = horizontal(frame.toWorld(out));
        BlockRegion bounds = site.craft().boundsToward(bow);
        ModelVector d = unit(bow);
        // How far the craft reaches back toward the carrier from its plate cell's centre.
        double near = Double.NEGATIVE_INFINITY;
        for (int corner = 0; corner < 4; corner++) {
            double cx = (corner & 1) == 0 ? bounds.min().x() : bounds.max().x() + 1.0;
            double cz = (corner & 2) == 0 ? bounds.min().z() : bounds.max().z() + 1.0;
            near = Math.max(near, -((cx - 0.5) * d.x() + (cz - 0.5) * d.z()));
        }
        double reach = LAUNCH_STANDOFF + near;
        WorldPoint centre = new WorldPoint(mouthFace.x() + d.x() * reach, mouthFace.y(),
                mouthFace.z() + d.z() * reach);
        BlockCell dockFloor = site.dock().offset(0, -1, 0);
        int y = (int) Math.floor(frame.toWorld(dockFloor.centreInModel()).y());
        BlockCell plate = new BlockCell((int) Math.floor(centre.x()), y, (int) Math.floor(centre.z()));
        int half = HangarCraft.PLATE_HALF;
        BlockRegion region = BlockRegion.between(
                new BlockCell(Math.min(plate.x() - half, plate.x() + bounds.min().x()),
                        plate.y() + Math.min(0, bounds.min().y()),
                        Math.min(plate.z() - half, plate.z() + bounds.min().z())),
                new BlockCell(Math.max(plate.x() + half, plate.x() + bounds.max().x()),
                        plate.y() + Math.max(2, bounds.max().y()),
                        Math.max(plate.z() + half, plate.z() + bounds.max().z())));
        return Optional.of(new LaunchPlan(plate, bow, region, mouthFace));
    }

    /**
     * Why a bay cannot launch now, if it cannot: the carrier's motion, the bay door, and the launch
     * site — its chunks, the ground under it, anybody standing in it and any other ship in it.
     */
    Optional<HangarResponse.Refused> launchRefusal(Bay bay) {
        Optional<ShipHandle> carrier = handleOf(bay.carrier);
        if (carrier.isEmpty()) {
            return Optional.of(new HangarResponse.Refused(HangarFault.CARRIER_UNAVAILABLE, "it is not active"));
        }
        ShipResult<ShipKinematics> kinematics = systems.state().kinematicsOf(carrier.orElseThrow());
        if (!kinematics.isAvailable()) {
            return Optional.of(new HangarResponse.Refused(HangarFault.CARRIER_UNAVAILABLE,
                    "its motion cannot be read"));
        }
        double speed = kinematics.orElseThrow().linearVelocityMetresPerSecond().length();
        if (speed >= MAX_CARRIER_SPEED) {
            return Optional.of(new HangarResponse.Refused(HangarFault.CARRIER_MOVING, String.format(Locale.ROOT,
                    "%.1f m/s; a launch needs under %.1f", speed, MAX_CARRIER_SPEED)));
        }
        int closed = closedDoorLeaves(bay, carrier.orElseThrow());
        if (closed > 0) {
            return Optional.of(new HangarResponse.Refused(HangarFault.DOOR_CLOSED,
                    closed + " of " + bay.site.door().size() + " leaves closed"));
        }
        LaunchPlan plan = launchPlan(bay).orElse(null);
        if (plan == null) {
            return Optional.of(new HangarResponse.Refused(HangarFault.CARRIER_UNAVAILABLE,
                    "its frame cannot be read"));
        }
        DimensionKey dimension = kinematics.orElseThrow().frame().dimension();
        BlockRegion r = plan.region();
        if (!stage.areaLoaded(dimension, r.min().x(), r.min().z(), r.max().x(), r.max().z())) {
            return Optional.of(new HangarResponse.Refused(HangarFault.SITE_NOT_LOADED, "at " + plan.plate()));
        }
        OptionalInt surface = stage.highestSurface(dimension, r.min().x(), r.min().z(), r.max().x(), r.max().z());
        if (surface.isEmpty()) {
            return Optional.of(new HangarResponse.Refused(HangarFault.SITE_NOT_LOADED, "at " + plan.plate()));
        }
        if (surface.getAsInt() >= plan.plate().y()) {
            return Optional.of(new HangarResponse.Refused(HangarFault.SITE_OBSTRUCTED, "the world reaches y="
                    + surface.getAsInt() + " where the " + bay.site.craft().name() + " would stand at y="
                    + plan.plate().y()));
        }
        Optional<String> occupant = stage.occupant(dimension, r, Optional.empty());
        if (occupant.isPresent()) {
            return Optional.of(new HangarResponse.Refused(HangarFault.SITE_OBSTRUCTED, occupant.orElseThrow()));
        }
        ShipResult<List<ShipHandle>> ships = locator.shipsIntersecting(new WorldAabb(dimension,
                new WorldPoint(r.min().x(), r.min().y(), r.min().z()),
                new WorldPoint(r.max().x() + 1.0, r.max().y() + 1.0, r.max().z() + 1.0)));
        if (!ships.isAvailable()) {
            return Optional.of(new HangarResponse.Refused(HangarFault.SITE_NOT_LOADED,
                    "ships near " + plan.plate() + " cannot be read"));
        }
        for (ShipHandle other : ships.orElseThrow()) {
            if (!other.ship().equals(bay.carrier)) {
                return Optional.of(new HangarResponse.Refused(HangarFault.SITE_OBSTRUCTED,
                        "ship#" + other.ship().value() + " is in the way at " + plan.plate()));
            }
        }
        return Optional.empty();
    }

    /**
     * How many of a bay's door leaves are closed. A leaf is its door component's open flag; a leaf
     * whose component is gone is open if its cell is empty — a door blown out is a hole — and closed
     * if anything else fills it.
     */
    int closedDoorLeaves(Bay bay, ShipHandle carrier) {
        int closed = 0;
        for (BlockCell leaf : bay.site.door()) {
            if (!leafOpen(carrier, leaf)) {
                closed++;
            }
        }
        return closed;
    }

    private boolean leafOpen(ShipHandle carrier, BlockCell leaf) {
        var found = systems.registry().inRegion(carrier.ship(), BlockRegion.of(leaf));
        if (found.isAvailable()) {
            for (ComponentRecord record : found.orElseThrow()) {
                if (AtmosphereTypes.DOOR.equals(record.typeId())
                        && record.operatingState() != ComponentOperatingState.DESTROYED) {
                    return record.extension().filter(DoorExtension.class::isInstance).map(DoorExtension.class::cast)
                            .map(DoorExtension::open).orElse(false);
                }
            }
        }
        ShipResult<BlockSample> sample = systems.blocks().sample(carrier, leaf);
        return sample.isAvailable() && BlockTypeId.AIR.equals(sample.orElseThrow().type());
    }

    private List<ScenarioStep> launchSteps(Bay bay, Operation op) {
        HangarCraft craft = bay.site.craft();
        String name = craft.name();
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(new ScenarioStep("stow-shell", "the carrier to stow " + bay.site.name() + "'s docked shell",
                ScenarioLifecycle.SETUP, STOW_TIMEOUT, r -> { }, r -> stow(r, bay, op),
                r -> "the bay's cells were never resident", true));
        List<ScenarioStep> build = ScenarioBuild.ship(ScenarioLifecycle.SETUP, name, r -> op.plan.plate(),
                (r, ship) -> ship.plateCentre(), (r, ship) -> craft.hullToward(op.plan.bow()), craft.fitted());
        steps.add(build.get(0));
        steps.add(build.get(1));
        if (craft.trimsPlate()) {
            steps.add(new ScenarioStep("trim-plate", "the " + name + "'s unused plate cells to be taken off",
                    ScenarioLifecycle.SETUP, STOW_TIMEOUT, r -> { }, r -> trim(r, craft, op),
                    r -> "her plate's cells were never resident", true));
        }
        steps.add(build.get(2));
        steps.add(ScenarioStep.await(ScenarioLifecycle.SETUP, "power", "the " + name + "'s reactor to feed her",
                POWER_TIMEOUT, r -> powered(r.context().ship(name)).isEmpty(),
                r -> powered(r.context().ship(name)).orElse("")));
        if (op.action == HangarAction.LAUNCH_AND_BOARD) {
            steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "board", "move whoever asked aboard",
                    r -> board(r, bay, op)));
        }
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "launched", "report the launch", r -> {
            ScenarioShip ship = r.context().ship(name);
            r.outcome(name + " out: ship#" + ship.key().value() + ", "
                    + systems.registry().recordsOf(ship.key()).size() + " components, her reactor feeding her");
            r.beat(String.format(Locale.ROOT, "%s launched from %s: ship#%d, bow %s, %d components discovered and"
                            + " powered.%s", name, bay.site.name(), ship.key().value(),
                    op.plan.bow().name().toLowerCase(Locale.ROOT), systems.registry().recordsOf(ship.key()).size(),
                    craft.kind() == HangarCraftKind.SHUTTLE
                            ? " Fly her back into the bay, stop, leave her Helm and press RECOVER to stow her."
                            : " She has no engines; she drifts."));
        }));
        return steps;
    }

    private StepOutcome stow(ScenarioRun run, Bay bay, Operation op) {
        // The request passed these checks when it arrived with a packet; this is the tick the work
        // runs in, and what decides.
        Optional<HangarResponse.Refused> refusal = launchRefusal(bay);
        if (refusal.isPresent()) {
            return StepOutcome.fail(refusal.orElseThrow().fault() + ": " + refusal.orElseThrow().detail());
        }
        op.plan = launchPlan(bay).orElseThrow();
        Optional<ShipHandle> carrier = handleOf(bay.carrier);
        if (carrier.isEmpty()) {
            return StepOutcome.fail("the carrier is not active");
        }
        ShipResult<List<BlockSample>> samples = systems.blocks().sampleRegion(carrier.orElseThrow(),
                bay.site.shellBounds());
        if (!samples.isAvailable()) {
            return notResident(samples.fault().orElseThrow().code()) ? StepOutcome.CONTINUE
                    : StepOutcome.fail("the bay cannot be read: " + samples.fault().orElseThrow().code());
        }
        Map<BlockCell, Blueprint.Placement> shell = bay.site.shellBlocks();
        List<BlockMutation> removals = new ArrayList<>();
        for (BlockSample sample : samples.orElseThrow()) {
            Blueprint.Placement placement = shell.get(sample.cell());
            if (placement != null && placement.type().equals(sample.type())) {
                removals.add(new BlockMutation.RemoveBlock(sample.cell()));
            }
        }
        if (!removals.isEmpty()) {
            var committed = systems.blocks().commit(new BlockMutationPlan(carrier.orElseThrow(), nextShellPlan(),
                    removals));
            if (!committed.isAvailable()) {
                FaultCode code = committed.fault().orElseThrow().code();
                return notResident(code) ? StepOutcome.CONTINUE : StepOutcome.fail("the shell was refused: " + code);
            }
        }
        op.shellStowed = true;
        run.beat(bay.site.name() + ": " + removals.size() + " blocks of the docked shell stowed; assembling the "
                + bay.site.craft().name() + " at " + op.plan.plate());
        return StepOutcome.DONE;
    }

    private StepOutcome trim(ScenarioRun run, HangarCraft craft, Operation op) {
        ScenarioShip ship = run.context().ship(craft.name());
        Optional<ShipHandle> handle = ship.handle(systems.directory());
        if (handle.isEmpty()) {
            return StepOutcome.CONTINUE;
        }
        Set<BlockCell> used = craft.hullToward(op.plan.bow()).blocks().keySet();
        BlockCell centre = ship.plateCentre();
        int half = HangarCraft.PLATE_HALF;
        ShipResult<List<BlockSample>> samples = systems.blocks().sampleRegion(handle.orElseThrow(),
                BlockRegion.between(centre.offset(-half, 0, -half), centre.offset(half, 0, half)));
        if (!samples.isAvailable()) {
            return notResident(samples.fault().orElseThrow().code()) ? StepOutcome.CONTINUE
                    : StepOutcome.fail("her plate cannot be read: " + samples.fault().orElseThrow().code());
        }
        List<BlockMutation> removals = new ArrayList<>();
        for (BlockSample sample : samples.orElseThrow()) {
            BlockCell relative = new BlockCell(sample.cell().x() - centre.x(), 0, sample.cell().z() - centre.z());
            if (!used.contains(relative) && !BlockTypeId.AIR.equals(sample.type())) {
                removals.add(new BlockMutation.RemoveBlock(sample.cell()));
            }
        }
        if (removals.isEmpty()) {
            return StepOutcome.DONE;
        }
        var committed = systems.blocks().commit(new BlockMutationPlan(handle.orElseThrow(), nextShellPlan(),
                removals));
        if (!committed.isAvailable()) {
            FaultCode code = committed.fault().orElseThrow().code();
            return notResident(code) ? StepOutcome.CONTINUE : StepOutcome.fail("her plate was refused: " + code);
        }
        run.note(craft.name() + ": " + removals.size() + " unused plate cells taken off");
        return StepOutcome.DONE;
    }

    /**
     * What still keeps a launched craft's reactor from feeding her, or empty once it does: every
     * life-support unit, gravity generator and engine aboard sits on a published power network that
     * generated this tick. Those are attached loads, which join a network through a node in their
     * own cell or a face neighbour, so they are placed the way the allocator places them.
     */
    Optional<String> powered(ScenarioShip ship) {
        ScenarioReadouts read = new ScenarioReadouts(systems);
        List<ComponentRecord> loads = new ArrayList<>(read.components(ship.key(), AtmosphereTypes.LIFE_SUPPORT));
        if (loads.isEmpty()) {
            return Optional.of("no life support has been discovered aboard");
        }
        for (ComponentTypeId type : List.of(GravityGeneratorTypes.GENERATOR, ThrusterTypes.LIFT_ENGINE,
                ThrusterTypes.MAIN_ENGINE, ThrusterTypes.MANEUVERING_THRUSTER)) {
            loads.addAll(read.components(ship.key(), type));
        }
        Optional<PowerPublishedView> published = systems.power().published(ship.key());
        Optional<PowerAllocationView> allocation = systems.allocation().last(ship.key());
        if (published.isEmpty() || allocation.isEmpty()) {
            return Optional.of("her power topology has not been published and allocated yet");
        }
        Map<BlockCell, PowerNetworkId> cells = new HashMap<>();
        published.orElseThrow().networkOf().forEach((node, network) -> {
            PowerNodeContribution contribution = published.orElseThrow().contributions().get(node);
            if (contribution != null) {
                cells.merge(contribution.cell(), network, (a, b) -> a.value() <= b.value() ? a : b);
            }
        });
        for (ComponentRecord load : loads) {
            PowerNetworkId network = networkAt(cells, load.placement().cell());
            if (network == null) {
                return Optional.of(load.typeId() + " at " + load.placement().cell() + " is on no power network");
            }
            PowerNetworkFlow flow = allocation.orElseThrow().flows().get(network);
            if (flow == null || flow.generation() <= 0) {
                return Optional.of(load.typeId() + " at " + load.placement().cell() + " is on a network with no"
                        + " generation");
            }
        }
        return Optional.empty();
    }

    private static PowerNetworkId networkAt(Map<BlockCell, PowerNetworkId> cells, BlockCell cell) {
        PowerNetworkId found = cells.get(cell);
        int[][] faces = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (int[] face : faces) {
            PowerNetworkId network = cells.get(cell.offset(face[0], face[1], face[2]));
            if (network != null && (found == null || network.value() < found.value())) {
                found = network;
            }
        }
        return found;
    }

    private void board(ScenarioRun run, Bay bay, Operation op) {
        HangarCraft craft = bay.site.craft();
        if (op.requester.isEmpty() || craft.cockpit().isEmpty()) {
            return;
        }
        UUID player = op.requester.orElseThrow();
        if (op.console.isPresent()) {
            Optional<ShipHandle> carrier = handleOf(bay.carrier);
            if (carrier.isEmpty() || !within(player, carrier.orElseThrow(), op.console.orElseThrow(), BOARDING_REACH)) {
                run.beat("You left the hangar console, so you were not moved aboard; board the " + craft.name()
                        + " through her rear hatch");
                return;
            }
        }
        ScenarioShip ship = run.context().ship(craft.name());
        Optional<ShipFrame> frame = new ScenarioReadouts(systems).frame(ship);
        if (frame.isEmpty()) {
            run.beat("The " + craft.name() + "'s frame cannot be read, so you were not moved aboard");
            return;
        }
        Standing standing = cockpitStanding(craft);
        BlockCell seat = ship.local(HangarCraft.cellToward(standing.feet(), op.plan.bow()));
        BlockCell ahead = ship.local(HangarCraft.cellToward(standing.look(), op.plan.bow()));
        WorldPoint feet = frame.orElseThrow().toWorld(
                new ModelPoint(seat.x() + 0.5, seat.y() + Standing.FEET_LIFT, seat.z() + 0.5));
        WorldPoint lookAt = frame.orElseThrow().toWorld(ahead.centreInModel());
        Optional<ScenarioStage.ObserverSnapshot> moved = stage.boardPlayer(player, frame.orElseThrow().dimension(),
                feet, lookAt);
        if (moved.isEmpty()) {
            run.beat("You are offline or in another dimension, so you were not moved aboard the " + craft.name());
            return;
        }
        LOGGER.info("HANGAR bay {} boarded {} at the {}'s cockpit {}", bay.id, player, craft.name(), feet);
        run.beat(String.format(Locale.ROOT, "You are aboard the %s at her Helm (%.1f %.1f %.1f). Any Helm key arms"
                + " hover; her rear hatch cycles as you walk up to it.", craft.name(), feet.x(), feet.y(), feet.z()));
    }

    /**
     * Where a boarding pilot is put in a craft and what they face, in the craft's own blueprint cells: before her
     * Helm and looking at it, since they are told they are at it (it once faced them over it, at her bow window).
     *
     * @param craft a craft with a cockpit
     * @return their standing
     */
    static Standing cockpitStanding(HangarCraft craft) {
        return Standing.atHelm(craft.hull(), craft.cockpit().orElseThrow());
    }

    // ------------------------------------------------------------------ recovering

    /**
     * Why a bay's craft cannot be recovered now, if it cannot: both ships must be active, the craft
     * inside the bay's volume through both frames and nearly at rest relative to the carrier, nobody
     * at her Helm, nobody aboard or standing where the shell goes, and the shell's cells clear.
     */
    Optional<HangarResponse.Refused> recoverRefusal(Bay bay) {
        HangarCraft craft = bay.site.craft();
        Optional<ShipHandle> carrier = handleOf(bay.carrier);
        if (carrier.isEmpty()) {
            return Optional.of(new HangarResponse.Refused(HangarFault.CARRIER_UNAVAILABLE, "it is not active"));
        }
        Optional<ShipHandle> out = bay.craft == null ? Optional.empty() : handleOf(bay.craft.ship.key());
        if (out.isEmpty()) {
            return Optional.of(new HangarResponse.Refused(HangarFault.CRAFT_UNAVAILABLE, "she is not active"));
        }
        ShipResult<ShipKinematics> carrierMotion = systems.state().kinematicsOf(carrier.orElseThrow());
        ShipResult<ShipKinematics> craftMotion = systems.state().kinematicsOf(out.orElseThrow());
        if (!carrierMotion.isAvailable() || !craftMotion.isAvailable()) {
            return Optional.of(new HangarResponse.Refused(HangarFault.CRAFT_UNAVAILABLE,
                    "her motion or the carrier's cannot be read"));
        }
        ShipFrame carrierFrame = carrierMotion.orElseThrow().frame();
        ShipFrame craftFrame = craftMotion.orElseThrow().frame();
        List<WorldPoint> hull = craftCorners(bay.craft, craftFrame);
        double outside = 0.0;
        BlockRegion volume = bay.site.bay();
        for (WorldPoint corner : hull) {
            ModelPoint local = carrierFrame.toModel(corner);
            outside = Math.max(outside, excess(local.x(), volume.min().x(), volume.max().x() + 1.0));
            outside = Math.max(outside, excess(local.y(), volume.min().y(), volume.max().y() + 1.0));
            outside = Math.max(outside, excess(local.z(), volume.min().z(), volume.max().z() + 1.0));
        }
        if (outside > BAY_TOLERANCE) {
            return Optional.of(new HangarResponse.Refused(HangarFault.NOT_IN_BAY, String.format(Locale.ROOT,
                    "she reaches %.1f m outside %s", outside, bay.site.name())));
        }
        double relative = relativeSpeed(carrierMotion.orElseThrow(), craftMotion.orElseThrow());
        if (relative >= MAX_RELATIVE_SPEED) {
            return Optional.of(new HangarResponse.Refused(HangarFault.CRAFT_MOVING, String.format(Locale.ROOT,
                    "%.2f m/s relative to the carrier; recovery needs under %.1f", relative, MAX_RELATIVE_SPEED)));
        }
        long now = systems.now().tick();
        for (StationDescriptor helm : systems.stations().stationsOf(out.orElseThrow().ship(), StationRoles.HELM)) {
            for (ControlLease lease : systems.gateway().leasesAt(helm.id())) {
                if (!lease.expiredAt(now)) {
                    return Optional.of(new HangarResponse.Refused(HangarFault.HELM_HELD,
                            "someone holds the " + craft.name() + "'s Helm"));
                }
            }
        }
        DimensionKey dimension = carrierFrame.dimension();
        Optional<String> aboard = stage.occupant(dimension, enclosing(hull), Optional.empty());
        if (aboard.isPresent()) {
            return Optional.of(new HangarResponse.Refused(HangarFault.OCCUPIED,
                    "aboard the " + craft.name() + ": " + aboard.orElseThrow()));
        }
        Optional<String> inTheWay = stage.occupant(dimension, enclosing(shellCorners(bay, carrierFrame)),
                Optional.empty());
        if (inTheWay.isPresent()) {
            return Optional.of(new HangarResponse.Refused(HangarFault.OCCUPIED,
                    "where her shell goes: " + inTheWay.orElseThrow()));
        }
        ShellCheck check = checkShell(bay, carrier.orElseThrow());
        if (check.obstruction().isPresent()) {
            return Optional.of(new HangarResponse.Refused(HangarFault.BAY_OBSTRUCTED,
                    check.obstruction().orElseThrow()));
        }
        return Optional.empty();
    }

    private List<ScenarioStep> recoverySteps(Bay bay, Operation op) {
        HangarCraft craft = bay.site.craft();
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(new ScenarioStep("recover-check", "the " + craft.name() + " to be ready to stow",
                ScenarioLifecycle.SETUP, 1, r -> { }, r -> {
                    Optional<HangarResponse.Refused> refusal = recoverRefusal(bay);
                    return refusal.isPresent()
                            ? StepOutcome.fail(refusal.orElseThrow().fault() + ": " + refusal.orElseThrow().detail())
                            : StepOutcome.DONE;
                }, r -> "", false));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "recover-delete", "delete the " + craft.name(), r -> {
            ScenarioStage.PlateTicket ticket = bay.craft.ship.ticket().orElseThrow(
                    () -> new ScenarioException("the " + craft.name() + " has no engine ticket to delete her by"));
            // The same engine deletion a scenario stop releases a ship through; the craft's own
            // resources — the ticket's hold and her shipyard's force-load — are released after it.
            if (!stage.deleteShip(ticket)) {
                throw new ScenarioException("the engine still has the " + craft.name() + " after /vs delete @v[id="
                        + ticket.engineShipId() + "]");
            }
            op.craftDeleted = true;
            List<String> failures = bay.craft.context.resources().releaseAll();
            if (!failures.isEmpty()) {
                throw new ScenarioException("releasing the " + craft.name() + " left: " + String.join("; ", failures));
            }
            r.note(craft.name() + " ship#" + bay.craft.ship.key().value() + " deleted");
        }));
        steps.add(ScenarioStep.await(ScenarioLifecycle.SETUP, "recover-retired",
                "Voidcraft to retire the deleted " + craft.name(), RETIRE_TIMEOUT,
                r -> lifecycle(bay.craft.ship.key()).orElse(ShipLifecycleState.RETIRED) != ShipLifecycleState.ACTIVE,
                r -> "ship#" + bay.craft.ship.key().value() + " is still "
                        + lifecycle(bay.craft.ship.key()).map(Enum::name).orElse("unknown")));
        steps.add(new ScenarioStep("recover-shell", "the carrier to take " + craft.name() + "'s shell back",
                ScenarioLifecycle.SETUP, SHELL_TIMEOUT, r -> { }, r -> {
                    ShellResult result = commitShell(bay);
                    return switch (result.outcome()) {
                        case COMMITTED -> StepOutcome.DONE;
                        case NOT_RESIDENT -> StepOutcome.CONTINUE;
                        case REFUSED -> StepOutcome.fail(result.detail());
                    };
                }, r -> "the bay's cells were never resident", true));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "recovered", "report the recovery", r -> {
            r.outcome(craft.name() + " stowed in " + bay.site.name());
            r.beat(craft.name() + " recovered: ship#" + bay.craft.ship.key().value() + " deleted and her shell"
                    + " stowed in " + bay.site.name() + ". LAUNCH builds her fresh.");
        }));
        return steps;
    }

    // ------------------------------------------------------------------ the shell

    /** What a check of a bay's shell cells found. */
    private record ShellCheck(List<BlockMutation> mutations, Optional<String> obstruction, Optional<FaultCode> fault) {
    }

    private enum ShellOutcome { COMMITTED, NOT_RESIDENT, REFUSED }

    private record ShellResult(ShellOutcome outcome, String detail) {
    }

    /** Which shell blocks a bay is missing, and whether anything else stands where one goes. */
    private ShellCheck checkShell(Bay bay, ShipHandle carrier) {
        ShipResult<List<BlockSample>> samples = systems.blocks().sampleRegion(carrier, bay.site.shellBounds());
        if (!samples.isAvailable()) {
            return new ShellCheck(List.of(), Optional.empty(), Optional.of(samples.fault().orElseThrow().code()));
        }
        Map<BlockCell, Blueprint.Placement> shell = bay.site.shellBlocks();
        List<BlockMutation> mutations = new ArrayList<>();
        for (BlockSample sample : samples.orElseThrow()) {
            Blueprint.Placement placement = shell.get(sample.cell());
            if (placement == null || placement.type().equals(sample.type())) {
                continue;
            }
            if (!BlockTypeId.AIR.equals(sample.type())) {
                return new ShellCheck(List.of(), Optional.of(sample.type() + " stands where the shell goes, at "
                        + sample.cell()), Optional.empty());
            }
            mutations.add(new BlockMutation.SetBlock(sample.cell(), placement.type(), placement.facing()));
        }
        return new ShellCheck(mutations, Optional.empty(), Optional.empty());
    }

    private ShellResult commitShell(Bay bay) {
        Optional<ShipHandle> carrier = handleOf(bay.carrier);
        if (carrier.isEmpty()) {
            return new ShellResult(ShellOutcome.REFUSED, "the carrier is not active");
        }
        ShellCheck check = checkShell(bay, carrier.orElseThrow());
        if (check.fault().isPresent()) {
            return notResident(check.fault().orElseThrow()) ? new ShellResult(ShellOutcome.NOT_RESIDENT, "")
                    : new ShellResult(ShellOutcome.REFUSED, "the bay cannot be read: " + check.fault().orElseThrow());
        }
        if (check.obstruction().isPresent()) {
            return new ShellResult(ShellOutcome.REFUSED, check.obstruction().orElseThrow());
        }
        if (check.mutations().isEmpty()) {
            return new ShellResult(ShellOutcome.COMMITTED, "");
        }
        var committed = systems.blocks().commit(new BlockMutationPlan(carrier.orElseThrow(), nextShellPlan(),
                check.mutations()));
        if (committed.isAvailable()) {
            return new ShellResult(ShellOutcome.COMMITTED, "");
        }
        FaultCode code = committed.fault().orElseThrow().code();
        return notResident(code) ? new ShellResult(ShellOutcome.NOT_RESIDENT, "")
                : new ShellResult(ShellOutcome.REFUSED, "the shell was refused: " + code);
    }

    /** Puts a bay's shell back once, now, and says how that went. */
    private String restoreShellNow(Bay bay) {
        ShellResult result = commitShell(bay);
        return switch (result.outcome()) {
            case COMMITTED -> "the docked shell is back in " + bay.site.name();
            case NOT_RESIDENT -> "the shell could not be put back (the bay is not loaded); LAUNCH still builds a craft";
            case REFUSED -> "the shell could not be put back (" + result.detail() + "); LAUNCH still builds a craft";
        };
    }

    private PlanId nextShellPlan() {
        return new PlanId(ScenarioBuild.PLAN_ID - 2L * RUN_BASE - (++shellPlans));
    }

    // ------------------------------------------------------------------ the hatch keeper

    /**
     * Cycles an out craft's rear hatch for the crew who launched, boarded or recovered it, as they
     * walk up to it: the scripted equivalent of a door sensor, pressing the one key a crew member at
     * the lock would press ({@code airlock.request_cycle}, the request {@code /voidcraftdev airlock
     * cycle} makes). It reads where they stand and never moves them; the pump, the pressure interlock
     * and the doors are the production airlock's. The Endeavour's sandbox keeper does the same for her
     * starboard lock.
     */
    private void keepHatch(Bay bay) {
        Craft craft = bay.craft;
        Optional<HangarCraft.Hatch> hatch = bay.site.craft().hatch();
        if (hatch.isEmpty() || craft.hatchController.isEmpty() || bay.crew.isEmpty()) {
            return;
        }
        Optional<ShipHandle> handle = craft.ship.handle(systems.directory());
        Optional<ShipFrame> frame = new ScenarioReadouts(systems).frame(craft.ship);
        if (handle.isEmpty() || frame.isEmpty()) {
            return;
        }
        ComponentKey controller = craft.hatchController.orElseThrow();
        Optional<AirlockStatus> lock = systems.airlocks().last(craft.ship.key()).flatMap(view -> view.airlocks()
                .stream().filter(status -> status.controller().equals(controller)).findFirst());
        for (UUID member : bay.crew) {
            Optional<WorldPoint> standing = stage.observerPosition(member, frame.orElseThrow().dimension());
            if (standing.isEmpty()) {
                continue;
            }
            ModelPoint local = frame.orElseThrow().toModel(standing.orElseThrow());
            BlockCell origin = craft.ship.hullOrigin();
            BlockCell turned = new BlockCell((int) Math.floor(local.x()) - origin.x(),
                    (int) Math.floor(local.y()) - origin.y(), (int) Math.floor(local.z()) - origin.z());
            BlockCell cell = HangarCraft.cellFrom(turned, craft.bow);
            HatchZone now = hatch.orElseThrow().lock().contains(cell) ? HatchZone.LOCK
                    : hatch.orElseThrow().outside().contains(cell) ? HatchZone.OUTSIDE
                    : hatch.orElseThrow().inside().contains(cell) ? HatchZone.INSIDE : HatchZone.ELSEWHERE;
            KeeperState state = craft.keepers.computeIfAbsent(member, key -> new KeeperState());
            HatchZone before = state.last;
            state.last = now;
            if (now == HatchZone.LOCK && before != HatchZone.LOCK) {
                // Where someone stepping into the lock is going is decided the moment they step in:
                // the side they did not come from.
                state.destination = before == HatchZone.OUTSIDE ? AirlockSide.INTERIOR
                        : before == HatchZone.INSIDE ? AirlockSide.EXTERIOR : null;
            }
            AirlockSide wanted = switch (now) {
                case OUTSIDE -> AirlockSide.EXTERIOR;
                case INSIDE -> AirlockSide.INTERIOR;
                case LOCK -> state.destination;
                case ELSEWHERE -> null;
            };
            if (wanted == null) {
                continue;
            }
            boolean entered = now != before;
            boolean idle = lock.map(status -> status.phase() == AirlockPhase.IDLE).orElse(false);
            boolean holding = !entered && lock.map(status -> status.phase() == AirlockPhase.UNLOCKED
                    && status.target() == wanted).orElse(false);
            boolean retry = !entered && idle && ticks - state.lastRequest >= KEEPER_RETRY_TICKS;
            if (!entered && !holding && !retry) {
                continue;
            }
            var result = systems.airlocks().requestCycle(handle.orElseThrow(), controller, wanted, systems.now());
            if (holding) {
                continue;
            }
            state.lastRequest = ticks;
            stage.announce(Optional.of(member), "[HANGAR] " + bay.site.craft().name() + " hatch: cycling to the "
                    + wanted.name().toLowerCase(Locale.ROOT) + " for you"
                    + result.fault().map(fault -> " - refused: " + fault).orElse(""));
        }
    }

    private Optional<ComponentKey> hatchController(ScenarioShip ship, HangarCraft craft, BlockFacing bow) {
        return craft.hatch().flatMap(hatch -> new ScenarioReadouts(systems).componentAt(ship.key(),
                AtmosphereTypes.AIRLOCK_CONTROLLER, ship.local(HangarCraft.cellToward(hatch.controller(), bow))))
                .map(ComponentRecord::key);
    }

    private enum HatchZone { ELSEWHERE, OUTSIDE, LOCK, INSIDE }

    /** Where one crew member was last seen relative to a hatch, and what the keeper last asked. */
    private static final class KeeperState {
        HatchZone last = HatchZone.ELSEWHERE;
        AirlockSide destination;
        long lastRequest = Long.MIN_VALUE / 2;
    }

    // ------------------------------------------------------------------ the panel

    private HangarPanel panelOf(Bay bay) {
        HangarCraft craft = bay.site.craft();
        List<String> lines = new ArrayList<>();
        Optional<ShipHandle> carrier = handleOf(bay.carrier);
        String motion = carrier.flatMap(handle -> {
            var kinematics = systems.state().kinematicsOf(handle);
            return kinematics.isAvailable() ? Optional.of(String.format(Locale.ROOT, "%.1f m/s",
                    kinematics.orElseThrow().linearVelocityMetresPerSecond().length())) : Optional.empty();
        }).orElse("not active");
        lines.add("Carrier ship#" + bay.carrier.value() + ": " + motion);
        if (bay.site.door().isEmpty()) {
            lines.add("Exterior door: none, the bay is open");
        } else {
            int closed = carrier.map(handle -> closedDoorLeaves(bay, handle)).orElse(bay.site.door().size());
            lines.add(closed == 0 ? "Exterior door: open"
                    : "Exterior door: CLOSED (" + closed + " of " + bay.site.door().size() + " leaves)");
        }
        lines.add(switch (bay.state) {
            case DOCKED -> craft.name() + " docked";
            case LAUNCHING, RECOVERING -> bay.state + ": " + busyWith(bay);
            case OUT -> craft.name() + " out as ship#" + bay.craft.ship.key().value() + distanceLine(bay);
        });
        lines.add("Craft out on this server: " + craftOut() + " of " + craftLimit);
        lines.add(switch (bay.state) {
            case DOCKED -> craft.kind() == HangarCraftKind.SHUTTLE ? "LAUNCH builds her outside the mouth"
                    : "LAUNCH POD sends her out; she has no engines";
            case OUT -> craft.kind() == HangarCraftKind.SHUTTLE ? "Fly her in, stop, leave her Helm, RECOVER"
                    : "A pod does not come back";
            default -> "Working; this panel follows it";
        });
        return new HangarPanel(bay.site.name(), craft.kind(), bay.state, craft.kind().actions(), lines);
    }

    private String distanceLine(Bay bay) {
        Optional<WorldPoint> at = worldOf(bay.craft.ship);
        Optional<ShipFrame> carrier = frameOf(bay.carrier);
        if (at.isEmpty() || carrier.isEmpty()) {
            return "";
        }
        BlockCell mouth = bay.site.mouth();
        WorldPoint mouthWorld = carrier.orElseThrow().toWorld(mouth.centreInModel());
        double metres = at.orElseThrow().minus(mouthWorld).length();
        return String.format(Locale.ROOT, ", %.0f m from the mouth", metres);
    }

    // ------------------------------------------------------------------ developer commands

    @Override
    public List<String> status() {
        if (bays.isEmpty()) {
            return List.of("no hangar bays are registered; /voidcraftdev scenario hangar builds a carrier with two");
        }
        List<String> lines = new ArrayList<>();
        lines.add("hangar bays (" + craftOut() + " of " + craftLimit + " craft out on this server):");
        for (Bay bay : bays.values()) {
            HangarPanel panel = panelOf(bay);
            lines.add("  bay " + bay.id + " '" + bay.site.name() + "' on ship#" + bay.carrier.value() + ": " + bay.state
                    + " - " + String.join("; ", panel.lines().subList(1, 3)) + " - actions "
                    + bay.site.craft().kind().actions().stream().map(HangarService::verb).toList());
        }
        return lines;
    }

    @Override
    public List<String> act(int bayNumber, String verb, Optional<UUID> player) {
        if (!devTools.getAsBoolean()) {
            throw new DevCommandException("refused, " + HangarFault.DEV_TOOLS_DISABLED);
        }
        if (player.isPresent() && !permitted.test(player.orElseThrow())) {
            throw new DevCommandException("refused, " + HangarFault.NOT_PERMITTED);
        }
        Bay bay = bays.get(bayNumber);
        if (bay == null) {
            throw new DevCommandException("no bay " + bayNumber + "; /voidcraftdev hangar status lists them");
        }
        HangarAction action = switch (verb.toLowerCase(Locale.ROOT)) {
            case "launch" -> HangarAction.LAUNCH;
            case "board" -> HangarAction.LAUNCH_AND_BOARD;
            case "recover" -> HangarAction.RECOVER;
            case "pod" -> HangarAction.LAUNCH_POD;
            default -> throw new DevCommandException("no hangar action " + verb + "; launch, board, recover or pod");
        };
        if (action == HangarAction.LAUNCH_AND_BOARD && player.isEmpty()) {
            throw new DevCommandException("board moves the player who typed it: run it in game, or use launch");
        }
        HangarResponse response = log(bay, action, act(bay, action, player, Optional.empty()));
        if (response instanceof HangarResponse.Refused refused) {
            throw new DevCommandException("refused, " + refused.fault()
                    + (refused.detail().isEmpty() ? "" : ": " + refused.detail()));
        }
        return List.of(((HangarResponse.Accepted) response).message());
    }

    private static String verb(HangarAction action) {
        return switch (action) {
            case LAUNCH -> "launch";
            case LAUNCH_AND_BOARD -> "board";
            case RECOVER -> "recover";
            case LAUNCH_POD -> "pod";
        };
    }

    // ------------------------------------------------------------------ geometry and reads

    private Optional<ShipHandle> handleOf(ShipKey ship) {
        ShipResult<ShipHandle> resolved = systems.directory().resolve(ship);
        return resolved.isAvailable() ? Optional.of(resolved.orElseThrow()) : Optional.empty();
    }

    private Optional<ShipLifecycleState> lifecycle(ShipKey ship) {
        ShipResult<ShipLifecycleState> state = systems.directory().stateOf(ship);
        return state.isAvailable() ? Optional.of(state.orElseThrow()) : Optional.empty();
    }

    /**
     * Whether a ship is gone for good: retired, or pruned from the directory after retiring, which
     * is how the directory answers for a ship that was deleted. A ship merely unloaded is not gone.
     */
    private boolean gone(ShipKey ship) {
        ShipResult<ShipLifecycleState> state = systems.directory().stateOf(ship);
        if (state.isAvailable()) {
            return state.orElseThrow() == ShipLifecycleState.RETIRED;
        }
        return state.fault().map(fault -> fault.code() == FaultCode.SHIP_UNKNOWN).orElse(false);
    }

    private Optional<ShipFrame> frameOf(ShipKey ship) {
        return handleOf(ship).flatMap(handle -> {
            ShipResult<ShipFrame> frame = systems.state().frameOf(handle);
            return frame.isAvailable() ? Optional.of(frame.orElseThrow()) : Optional.empty();
        });
    }

    private Optional<WorldPoint> worldOf(ScenarioShip ship) {
        return new ScenarioReadouts(systems).frame(ship).map(frame -> frame.toWorld(ship.hullOrigin().centreInModel()));
    }

    /** The eight corners of a craft's hull, in the world. */
    private List<WorldPoint> craftCorners(Craft craft, ShipFrame frame) {
        BlockRegion bounds = craft.design.boundsToward(craft.bow);
        BlockCell origin = craft.ship.hullOrigin();
        List<WorldPoint> corners = new ArrayList<>(8);
        for (int corner = 0; corner < 8; corner++) {
            corners.add(frame.toWorld(new ModelPoint(
                    origin.x() + ((corner & 1) == 0 ? bounds.min().x() : bounds.max().x() + 1.0),
                    origin.y() + ((corner & 2) == 0 ? bounds.min().y() : bounds.max().y() + 1.0),
                    origin.z() + ((corner & 4) == 0 ? bounds.min().z() : bounds.max().z() + 1.0))));
        }
        return corners;
    }

    /** The eight corners of a bay's docked shell, in the world. */
    private static List<WorldPoint> shellCorners(Bay bay, ShipFrame carrier) {
        BlockRegion bounds = bay.site.shellBounds();
        List<WorldPoint> corners = new ArrayList<>(8);
        for (int corner = 0; corner < 8; corner++) {
            corners.add(carrier.toWorld(new ModelPoint(
                    (corner & 1) == 0 ? bounds.min().x() : bounds.max().x() + 1.0,
                    (corner & 2) == 0 ? bounds.min().y() : bounds.max().y() + 1.0,
                    (corner & 4) == 0 ? bounds.min().z() : bounds.max().z() + 1.0)));
        }
        return corners;
    }

    /** The world cells enclosing a set of points. */
    private static BlockRegion enclosing(List<WorldPoint> points) {
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        for (WorldPoint point : points) {
            minX = Math.min(minX, point.x());
            minY = Math.min(minY, point.y());
            minZ = Math.min(minZ, point.z());
            maxX = Math.max(maxX, point.x());
            maxY = Math.max(maxY, point.y());
            maxZ = Math.max(maxZ, point.z());
        }
        // The far faces are exclusive: a hull ending exactly on a cell boundary does not own the next cell.
        return BlockRegion.between(
                new BlockCell((int) Math.floor(minX), (int) Math.floor(minY), (int) Math.floor(minZ)),
                new BlockCell((int) Math.ceil(maxX) - 1, (int) Math.ceil(maxY) - 1, (int) Math.ceil(maxZ) - 1));
    }

    /** How far a coordinate lies outside {@code [low, high]}, or zero inside it. */
    private static double excess(double value, double low, double high) {
        return value < low ? low - value : value > high ? value - high : 0.0;
    }

    /** The craft's speed relative to the carrier's hull where the craft is. */
    static double relativeSpeed(ShipKinematics carrier, ShipKinematics craft) {
        WorldPoint carrierCentre = carrier.frame().toWorld(carrier.mass().centreOfMassInModel());
        WorldPoint craftCentre = craft.frame().toWorld(craft.mass().centreOfMassInModel());
        WorldVector arm = new WorldVector(craftCentre.x() - carrierCentre.x(), craftCentre.y() - carrierCentre.y(),
                craftCentre.z() - carrierCentre.z());
        WorldVector carrierThere = carrier.linearVelocityMetresPerSecond()
                .plus(carrier.angularVelocityRadiansPerSecond().cross(arm));
        return craft.linearVelocityMetresPerSecond().minus(carrierThere).length();
    }

    private static ModelVector unit(BlockFacing facing) {
        return switch (facing) {
            case NORTH -> new ModelVector(0, 0, -1);
            case SOUTH -> new ModelVector(0, 0, 1);
            case EAST -> new ModelVector(1, 0, 0);
            case WEST -> new ModelVector(-1, 0, 0);
            case UP -> new ModelVector(0, 1, 0);
            case DOWN -> new ModelVector(0, -1, 0);
        };
    }

    /** The horizontal direction nearest a world vector. */
    private static BlockFacing horizontal(WorldVector vector) {
        if (Math.abs(vector.x()) >= Math.abs(vector.z())) {
            return vector.x() >= 0 ? BlockFacing.EAST : BlockFacing.WEST;
        }
        return vector.z() >= 0 ? BlockFacing.SOUTH : BlockFacing.NORTH;
    }

    /** Chebyshev distance from a cell to a region, zero inside it. */
    private static int distance(BlockRegion region, BlockCell cell) {
        int dx = Math.max(0, Math.max(region.min().x() - cell.x(), cell.x() - region.max().x()));
        int dy = Math.max(0, Math.max(region.min().y() - cell.y(), cell.y() - region.max().y()));
        int dz = Math.max(0, Math.max(region.min().z() - cell.z(), cell.z() - region.max().z()));
        return Math.max(dx, Math.max(dy, dz));
    }

    private static boolean overlaps(BlockRegion a, BlockRegion b) {
        return a.min().x() <= b.max().x() && b.min().x() <= a.max().x()
                && a.min().y() <= b.max().y() && b.min().y() <= a.max().y()
                && a.min().z() <= b.max().z() && b.min().z() <= a.max().z();
    }

    private static boolean notResident(FaultCode code) {
        return code == FaultCode.REGION_NOT_RESIDENT;
    }

    // ------------------------------------------------------------------ state

    /** One registered bay. */
    final class Bay {
        final int id;
        final String scope;
        final ShipKey carrier;
        final HangarSite site;
        HangarBayState state = HangarBayState.DOCKED;
        Operation operation;
        Craft craft;
        /** Players who asked for something at this bay, newest last: the crew the hatch keeper serves. */
        final LinkedHashSet<UUID> crew = new LinkedHashSet<>();

        Bay(int id, String scope, ShipKey carrier, HangarSite site) {
            this.id = id;
            this.scope = scope;
            this.carrier = carrier;
            this.site = site;
        }

        void enlist(UUID player) {
            crew.remove(player);
            crew.add(player);
            while (crew.size() > MAX_CREW) {
                crew.remove(crew.iterator().next());
            }
        }
    }

    /**
     * A craft out of its bay: its design, the run context that built it — which holds its ship's
     * engine ticket and its shipyard's force-load — and which way its bow was turned.
     */
    private static final class Craft {
        final HangarCraft design;
        final ScenarioContext context;
        final ScenarioShip ship;
        final BlockFacing bow;
        final Optional<ComponentKey> hatchController;
        final Map<UUID, KeeperState> keepers = new HashMap<>();

        Craft(HangarCraft design, ScenarioContext context, ScenarioShip ship, BlockFacing bow,
                Optional<ComponentKey> hatchController) {
            this.design = design;
            this.context = context;
            this.ship = ship;
            this.bow = bow;
            this.hatchController = hatchController;
        }
    }

    /** A launch or recovery in progress. */
    private static final class Operation {
        final HangarAction action;
        final Optional<UUID> requester;
        final Optional<BlockCell> console;
        ScenarioRun run;
        LaunchPlan plan;
        boolean shellStowed;
        boolean craftDeleted;

        Operation(HangarAction action, Optional<UUID> requester, Optional<BlockCell> console) {
            this.action = action;
            this.requester = requester;
            this.console = console;
        }
    }

    /** A launch's or recovery's steps, run as a scenario run is, reporting as HANGAR. */
    private record Work(String id, List<ScenarioStep> steps) implements ScenarioDefinition {

        @Override
        public String title() {
            return "HANGAR";
        }

        @Override
        public String summary() {
            return "a hangar bay's launch or recovery";
        }

        @Override
        public ArenaPlan arena() {
            return new ArenaPlan(0, 0, 0, 0, 8);
        }

        @Override
        public boolean guardsArena() {
            return false;
        }

        @Override
        public boolean keepsBattlefield() {
            return false;
        }

        @Override
        public List<ScenarioStep> script(ScenarioRun run) {
            return steps;
        }
    }
}
