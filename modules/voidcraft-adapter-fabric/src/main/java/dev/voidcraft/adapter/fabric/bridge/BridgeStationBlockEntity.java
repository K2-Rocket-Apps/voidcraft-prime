package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.application.station.PhysicalStationHost;
import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationBinding;
import dev.voidcraft.model.station.StationBindingDiagnosis;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.station.StationSeat;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The server-side authority of one physical bridge console.
 *
 * <p>Binding, session/lease acquisition, command submission, and alert-light presentation all
 * happen through {@link PhysicalStationHost} and {@link BridgeStatusSource} — this class carries
 * no game rule of its own. See {@link BridgeIds} for how the equivalent client-side screen finds
 * this same data.
 *
 * <p><b>The block's own position is ship-local, not world-space, whenever it is aboard a ship.</b>
 * A level stores a ship's blocks in the ship's own authoring region, so this block entity's
 * {@code worldPosition} is a {@link BlockCell} on the ship — which is exactly what the station
 * registry indexes by. That is why nothing here builds a
 * {@link dev.voidcraft.model.space.WorldPoint} from it; an earlier revision did, and every
 * console placed on a real Valkyrien Skies ship queried a point tens of millions of blocks away,
 * matched no ship, bound no station, and opened nothing when right-clicked, without logging a
 * word. Which coordinate space a level stores a ship's blocks in is an engine fact and is stated
 * on the far side of {@code ShipLocatorPort.shipOwningPlacedBlock}, never assumed here.
 *
 * <p><b>Honest simplification:</b> each connected player is treated as one station-protocol
 * session at a fixed incarnation, closed on menu-close and swept by
 * {@link dev.voidcraft.model.station.StationPolicy#sessionTimeoutTicks()} on an ungraceful
 * disconnect, rather than a full per-connection incarnation counter. See the Issue #19
 * verification README for why.
 */
public final class BridgeStationBlockEntity extends BlockEntity implements MenuProvider {

    /** Engineering's status array size. */
    public static final int ENGINEERING_STATUS_SIZE = 10;
    /** Helm's status array size. */
    public static final int HELM_STATUS_SIZE = 11;
    /** Tactical's status array size: this console's readout is per observer, not per hull. */
    public static final int TACTICAL_STATUS_SIZE = 2;
    /**
     * The width of the one status array every console's menu syncs, sized to the widest role.
     *
     * <p>One array serves all three roles because one block entity class does, and a menu must add
     * as many data slots as the array it is handed really has: a client menu with fewer would be
     * asked to set a slot it does not own the first time a trailing field changed.
     */
    public static final int STATUS_SIZE = HELM_STATUS_SIZE;

    public static final int IDX_PRESENT = 0;
    public static final int ENG_IDX_MODE = 1;
    public static final int ENG_IDX_CEILING = 2;
    public static final int ENG_IDX_TARGET = 3;
    public static final int ENG_IDX_HEAT_PERMILLE = 4;
    public static final int ENG_IDX_COOLANT_PERMILLE = 5;
    public static final int ENG_IDX_ALARM = 6;
    public static final int ENG_IDX_SHIP_ALERT = 7;
    public static final int ENG_IDX_NETWORK_OVERLOADED = 8;
    public static final int ENG_IDX_QUEUED_TRIPS = 9;

    public static final int HELM_IDX_TOKEN_HELD = 1;
    public static final int HELM_IDX_STATUS = 2;
    public static final int HELM_IDX_SATURATED = 3;
    public static final int HELM_IDX_FEASIBLE = 4;
    public static final int HELM_IDX_EXCLUDED = 5;
    public static final int HELM_IDX_VEL_X = 6;
    public static final int HELM_IDX_VEL_Y = 7;
    public static final int HELM_IDX_VEL_Z = 8;
    public static final int HELM_IDX_DEGRADED_COUNT = 9;
    public static final int HELM_IDX_SHIP_ALERT = 10;

    /**
     * The ship's own alert level, for the Tactical console's border and its block light.
     *
     * <p>Tactical syncs nothing else through the menu on purpose. Its locks are per observer and
     * arrive on {@code voidcraft:science_report} — a channel the server already filters to what
     * the receiving seat knows — and copying them through a per-hull {@code ContainerData} would
     * be a second, wider path to the same facts.
     */
    public static final int TAC_IDX_SHIP_ALERT = 1;

    /** {@code voidcraft:reactor.scram} through button id 1. */
    public static final int BUTTON_REACTOR_SCRAM = 1;
    /** {@code voidcraft:reactor.shutdown} through button id 2. */
    public static final int BUTTON_REACTOR_SHUTDOWN = 2;
    /** {@code voidcraft:reactor.restart} through button id 3. */
    public static final int BUTTON_REACTOR_RESTART = 3;
    /** {@code voidcraft:reactor.flush_coolant} through button id 4. */
    public static final int BUTTON_REACTOR_FLUSH = 4;
    /** {@code voidcraft:reactor.set_target} ramp-up preset through button id 5. */
    public static final int BUTTON_REACTOR_TARGET_UP = 5;
    /** {@code voidcraft:reactor.set_target} ramp-down preset through button id 6. */
    public static final int BUTTON_REACTOR_TARGET_DOWN = 6;
    /** {@code voidcraft:reactor.set_target} auto preset through button id 7. */
    public static final int BUTTON_REACTOR_TARGET_AUTO = 7;
    /** Discrete Helm maneuver presets, button ids 10..18 (see {@link #handleButton}). */
    public static final int BUTTON_HELM_MANEUVER_BASE = 10;
    /** Helm emergency stop, button id 19. */
    public static final int BUTTON_HELM_EMERGENCY_STOP = 19;

    private static final int TARGET_STEP_WATTS = 8;

    /**
     * The next command sequence any console will submit.
     *
     * <p>Was {@code now.tick()}, and that lost presses. {@code StationCommandBus} keeps one replay
     * watermark per session and refuses {@code sequence <= watermark}, and a physical console's
     * session key is fixed per actor — so <b>any two presses an operator makes inside the same
     * fifty-millisecond tick collided</b>, not just a double-click of one key: Forward then Yaw,
     * or a Helm key and an Engineering key at two consoles, and the second was answered
     * {@code REPLAY_OR_SEQUENCE} and dropped.
     *
     * <p>One counter for every console rather than one each, because the watermark those presses
     * share is per session and an operator's session follows them from console to console. A
     * counter that only ever increases satisfies "strictly increasing" for every session at once,
     * which per-console counters would not. It is static for the same reason and needs no reset: a
     * new runtime builds a new bus with a zero watermark, and a monotonic counter is still
     * monotonic across that.
     */
    private static final AtomicLong NEXT_SEQUENCE = new AtomicLong();

    private final StationRole role;
    private final PhysicalStationHost host;
    private final SimpleContainerData data = statusData();

    private Optional<Long> reactorTargetWatts = Optional.empty();
    private long lastAlertLevel = -1L;

    /**
     * @param type this console's own block entity type (Helm and Engineering are registered
     *     separately so a reload never reconstructs one console as the other's role)
     * @param pos the block position
     * @param state the block state
     * @param role what this console is for
     * @param sharing whether the station admits concurrent leases
     */
    public BridgeStationBlockEntity(
            BlockEntityType<BridgeStationBlockEntity> type, BlockPos pos, BlockState state,
            StationRole role, ControlSharing sharing) {
        super(type, pos, state);
        this.role = Objects.requireNonNull(role, "role");
        this.host = new PhysicalStationHost(role, Objects.requireNonNull(sharing, "sharing"));
    }

    /**
     * A console's synced status array, at the one width every console menu uses.
     *
     * <p>This exists because getting it wrong is silent and expensive. A menu adds one vanilla
     * data slot per element of the array it is handed, and {@code ServerPlayer} broadcasts
     * <em>every</em> slot when the menu opens, not only the changed ones — so a client-side menu
     * built one element short is asked to set a slot it does not own the first time the screen is
     * opened, and the exception is swallowed by the client's task loop into a log line. One
     * factory rather than three literals is what makes the two sides agree by construction.
     *
     * @return a zeroed array of {@link #STATUS_SIZE} elements
     */
    public static SimpleContainerData statusData() {
        return new SimpleContainerData(STATUS_SIZE);
    }

    /**
     * Re-derives this console's station binding and refreshes the synced status data every tick.
     *
     * <p>The binding is re-derived rather than latched on first success: a ship that unloads and
     * returns, a ship the registry retires, and a restart that empties the registry all invalidate
     * a station id, and a console that latched one would be dead until its block was replaced.
     * {@link StationGateway#bindPlacedStation} states what one re-derivation costs.
     *
     * @param level the server level
     * @param pos this block's position
     */
    public void serverTick(Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        BridgeStationBridge.gateway().ifPresent(gateway -> {
            TickStamp now = tick(serverLevel);
            StationBinding binding = host.bind(gateway, dimensionOf(serverLevel), cellOf(pos), now);
            BridgeStationDiagnostics.reportBinding(role, serverLevel, pos, binding);
            // An operator sitting at this console is the activity the lease timeout measures, so
            // this is what reports it. Without it the lease lapses five seconds after the last
            // applied command and the flight token goes with it. See PhysicalStationHost.holdSeats.
            host.holdSeats(gateway, now);
            refreshData(gateway);
        });
    }

    private void refreshData(StationGateway gateway) {
        host.ship().ifPresentOrElse(
                shipKey -> BridgeStationBridge.statusSource().ifPresent(source -> {
                    if (role.equals(StationRoles.ENGINEERING)) {
                        writeEngineering(source, shipKey);
                    } else if (role.equals(StationRoles.HELM)) {
                        writeHelm(source, shipKey);
                    } else if (role.equals(StationRoles.TACTICAL)) {
                        writeTactical(source, shipKey);
                    }
                }),
                this::clearData);
    }

    private void writeEngineering(BridgeStatusSource source, ShipKey shipKey) {
        Optional<int[]> status = source.engineeringStatus(shipKey);
        if (status.isEmpty()) {
            clearData();
            return;
        }
        int[] values = status.get();
        for (int index = 0; index < ENGINEERING_STATUS_SIZE && index < values.length; index++) {
            data.set(index, values[index]);
        }
        for (int index = ENGINEERING_STATUS_SIZE; index < HELM_STATUS_SIZE; index++) {
            data.set(index, 0);
        }
        updateAlertLight(values.length > ENG_IDX_SHIP_ALERT ? values[ENG_IDX_SHIP_ALERT] : 0);
    }

    private void writeHelm(BridgeStatusSource source, ShipKey shipKey) {
        Optional<int[]> status = source.helmStatus(shipKey);
        if (status.isEmpty()) {
            clearData();
            return;
        }
        int[] values = status.get();
        for (int index = 0; index < HELM_STATUS_SIZE && index < values.length; index++) {
            data.set(index, values[index]);
        }
        updateAlertLight(values.length > HELM_IDX_SHIP_ALERT ? values[HELM_IDX_SHIP_ALERT] : 0);
    }

    private void writeTactical(BridgeStatusSource source, ShipKey shipKey) {
        Optional<int[]> status = source.tacticalStatus(shipKey);
        if (status.isEmpty()) {
            clearData();
            return;
        }
        int[] values = status.get();
        for (int index = 0; index < TACTICAL_STATUS_SIZE && index < values.length; index++) {
            data.set(index, values[index]);
        }
        for (int index = TACTICAL_STATUS_SIZE; index < STATUS_SIZE; index++) {
            data.set(index, 0);
        }
        updateAlertLight(values.length > TAC_IDX_SHIP_ALERT ? values[TAC_IDX_SHIP_ALERT] : 0);
    }

    private void clearData() {
        for (int index = 0; index < STATUS_SIZE; index++) {
            data.set(index, 0);
        }
        updateAlertLight(0);
    }

    private void updateAlertLight(int alertLevel) {
        if (alertLevel == lastAlertLevel || level == null || level.isClientSide) {
            return;
        }
        lastAlertLevel = alertLevel;
        BlockState state = getBlockState();
        if (state.hasProperty(BridgeStationBlock.ALERT_LEVEL)) {
            int clamped = Math.max(0, Math.min(3, alertLevel));
            level.setBlock(worldPosition, state.setValue(BridgeStationBlock.ALERT_LEVEL, clamped), 3);
        }
    }

    /**
     * A player interacted with this console: seat, open a session, attempt the lease.
     *
     * @param player the interacting player
     * @return true when the interaction was handled (menu opening is a side effect)
     */
    public boolean onUse(Player player) {
        if (!(player instanceof ServerPlayer serverPlayer) || !(level instanceof ServerLevel serverLevel)) {
            return false;
        }
        StationGateway gateway = BridgeStationBridge.gateway().orElse(null);
        if (gateway == null) {
            BridgeStationDiagnostics.reportNoGateway(role, worldPosition);
            serverPlayer.displayClientMessage(
                    Component.translatable("message.voidcraft.console.no_runtime"), true);
            return false;
        }
        DimensionKey dimension = dimensionOf(serverLevel);
        BlockCell placement = cellOf(worldPosition);
        TickStamp now = tick(serverLevel);
        // Bind before seating rather than trusting the last tick's outcome. A console that has been
        // working for an hour reports NO_OWNING_SHIP for the one tick its ship spends unloaded or
        // between lifecycle states, and judging an interaction by that stale answer would make a
        // working console a silent no-op — the exact symptom this whole path exists to remove. The
        // seat path already re-resolves the ship for its own reasons, so this adds one binding
        // attempt to an interaction that happens when a player presses a button.
        StationBinding binding = host.bind(gateway, dimension, placement, now);
        BridgeStationDiagnostics.reportBinding(role, serverLevel, worldPosition, binding);

        ActorKey actor = ActorKeys.fromUuid(player.getUUID());
        StationSeat seat = host.seat(gateway, actor, dimension, placement, now);
        BridgeStationDiagnostics.reportSeat(role, serverLevel, worldPosition, seat);
        if (!seat.isSeated()) {
            // A developer gets BridgeStationDiagnostics; a player gets an above-hotbar line. Both
            // are required: a console that refuses in silence is indistinguishable from a console
            // that is broken, and that ambiguity is what made the original defect survive.
            serverPlayer.displayClientMessage(refusalMessage(seat, binding), true);
            return false;
        }
        serverPlayer.openMenu(this);
        return true;
    }

    /**
     * The one line a refused operator sees, naming the cause rather than nothing at all.
     *
     * @param seat what the seating attempt produced
     * @param binding what this tick's binding attempt produced, for the not-bound case
     * @return the message
     */
    private static Component refusalMessage(StationSeat seat, StationBinding binding) {
        return switch (seat.disposition()) {
            case NOT_BOUND -> Component.translatable(
                    binding.diagnosis() == StationBindingDiagnosis.STATION_CELL_CONFLICT
                            ? "message.voidcraft.console.cell_conflict"
                            : "message.voidcraft.console.no_ship");
            case NO_OWNING_SHIP -> Component.translatable("message.voidcraft.console.no_ship");
            case SESSION_REFUSED, LEASE_REFUSED -> Component.translatable(
                    "message.voidcraft.console.refused",
                    seat.refusal().map(Enum::name).orElse(""));
            default -> Component.translatable("message.voidcraft.console.no_ship");
        };
    }

    /**
     * The session a submitted command should carry for a player currently seated here.
     *
     * @param player the player
     * @return the session, empty when not seated
     */
    Optional<SessionKey> sessionOf(Player player) {
        return host.sessionOf(ActorKeys.fromUuid(player.getUUID()));
    }

    /**
     * Releases a player's lease and session when they close the console screen.
     *
     * @param player the departing player
     */
    public void onMenuClosed(Player player) {
        ActorKey actor = ActorKeys.fromUuid(player.getUUID());
        StationGateway gateway = BridgeStationBridge.gateway().orElse(null);
        if (gateway == null || !(level instanceof ServerLevel serverLevel)) {
            // No gateway means the runtime is already down, but the seat must still be forgotten:
            // an entry left behind would keep answering sessionOf for a session nothing holds.
            host.forget(actor);
            return;
        }
        host.leave(gateway, actor, tick(serverLevel));
    }

    /**
     * Applies one discrete station command from a console button.
     *
     * @param player the requesting player
     * @param buttonId the button id
     */
    public void handleButton(Player player, int buttonId) {
        if (!(level instanceof ServerLevel serverLevel) || host.station().isEmpty()) {
            return;
        }
        StationGateway gateway = BridgeStationBridge.gateway().orElse(null);
        Optional<SessionKey> session = sessionOf(player);
        if (gateway == null || session.isEmpty()) {
            return;
        }
        Optional<ShipHandle> handle = host.shipHandle(
                gateway, dimensionOf(serverLevel), cellOf(worldPosition));
        if (handle.isEmpty()) {
            return;
        }
        TickStamp now = tick(serverLevel);
        Optional<CommandAcknowledgement> acknowledgement = role.equals(StationRoles.ENGINEERING)
                ? handleReactorButton(gateway, session.get(), handle.get(), buttonId, now)
                : role.equals(StationRoles.HELM)
                        ? handleHelmButton(gateway, session.get(), handle.get(), buttonId, now)
                        : Optional.empty();
        // The pipeline's own answer, said out loud. Discarding it is what made a Forward press
        // that the pipeline refused indistinguishable from one it applied to no effect.
        acknowledgement.ifPresent(ack -> {
            BridgeStationDiagnostics.reportCommand(role, serverLevel, worldPosition, ack);
            if (ack.status() == CommandStatus.REJECTED && player instanceof ServerPlayer seated) {
                seated.displayClientMessage(
                        Component.translatable(
                                "message.voidcraft.console.command_refused",
                                ack.reason().map(Enum::name).orElse("")),
                        true);
            }
        });
    }

    private Optional<CommandAcknowledgement> handleReactorButton(
            StationGateway gateway, SessionKey session, ShipHandle handle, int buttonId, TickStamp now) {
        Optional<Long> reactor = BridgeStationBridge.statusSource()
                .flatMap(source -> host.ship().flatMap(source::primaryReactorComponentKey));
        if (reactor.isEmpty()) {
            return Optional.empty();
        }
        ComponentKey component = new ComponentKey(reactor.get());
        CommandTarget target = new CommandTarget.OnComponent(component);
        StationCommandKind kind;
        CommandPayload payload;
        switch (buttonId) {
            case BUTTON_REACTOR_SCRAM -> {
                kind = StationCommandKinds.REACTOR_SCRAM;
                payload = new CommandPayload.ReactorScramPayload();
            }
            case BUTTON_REACTOR_SHUTDOWN -> {
                kind = StationCommandKinds.REACTOR_SHUTDOWN;
                payload = new CommandPayload.ReactorShutdownPayload();
            }
            case BUTTON_REACTOR_RESTART -> {
                kind = StationCommandKinds.REACTOR_RESTART;
                payload = new CommandPayload.ReactorRestartPayload();
            }
            case BUTTON_REACTOR_FLUSH -> {
                kind = StationCommandKinds.REACTOR_FLUSH_COOLANT;
                payload = new CommandPayload.ReactorFlushCoolantPayload();
            }
            case BUTTON_REACTOR_TARGET_AUTO -> {
                kind = StationCommandKinds.REACTOR_SET_TARGET;
                payload = new CommandPayload.ReactorSetTargetPayload(
                        dev.voidcraft.model.power.ReactorState.TARGET_AUTO);
                reactorTargetWatts = Optional.empty();
            }
            case BUTTON_REACTOR_TARGET_UP, BUTTON_REACTOR_TARGET_DOWN -> {
                kind = StationCommandKinds.REACTOR_SET_TARGET;
                long base = reactorTargetWatts.orElseGet(() -> (long) Math.max(0, data.get(ENG_IDX_CEILING)));
                long stepped = buttonId == BUTTON_REACTOR_TARGET_UP
                        ? base + TARGET_STEP_WATTS
                        : Math.max(0, base - TARGET_STEP_WATTS);
                reactorTargetWatts = Optional.of(stepped);
                payload = new CommandPayload.ReactorSetTargetPayload((int) stepped);
            }
            default -> {
                return Optional.empty();
            }
        }
        return Optional.of(gateway.submit(
                new CommandEnvelope(
                        session, NEXT_SEQUENCE.incrementAndGet(), kind, handle,
                        host.station().orElseThrow(), target, payload),
                now));
    }

    private Optional<CommandAcknowledgement> handleHelmButton(
            StationGateway gateway, SessionKey session, ShipHandle handle, int buttonId, TickStamp now) {
        Optional<dev.voidcraft.model.helm.HelmIntent> intent = HelmManeuvers.forButton(buttonId);
        if (intent.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(gateway.submit(
                new CommandEnvelope(
                        session, NEXT_SEQUENCE.incrementAndGet(), StationCommandKinds.HELM_SET_INTENT,
                        handle, host.station().orElseThrow(), CommandTarget.NONE,
                        new CommandPayload.HelmIntentPayload(intent.get())),
                now));
    }

    @Override
    public Component getDisplayName() {
        if (role.equals(StationRoles.ENGINEERING)) {
            return Component.translatable("block.voidcraft.engineering_console");
        }
        if (role.equals(StationRoles.TACTICAL)) {
            return Component.translatable("block.voidcraft.tactical_console");
        }
        return Component.translatable("block.voidcraft.helm_console");
    }

    @Override
    public AbstractContainerMenu createMenu(int syncId, Inventory inventory, Player player) {
        if (role.equals(StationRoles.ENGINEERING)) {
            return new EngineeringConsoleMenu(syncId, inventory, data, this);
        }
        if (role.equals(StationRoles.TACTICAL)) {
            return new TacticalConsoleMenu(syncId, inventory, data, this);
        }
        return new HelmConsoleMenu(syncId, inventory, data, this);
    }

    /**
     * Unbinds this console's station when the block is broken.
     */
    public void onBlockBroken() {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        BridgeStationBridge.gateway().ifPresent(gateway -> host.unbind(
                gateway, dimensionOf(serverLevel), cellOf(worldPosition), tick(serverLevel)));
    }

    private TickStamp tick(ServerLevel level) {
        return new TickStamp(Math.max(1L, level.getServer().getTickCount()));
    }

    /**
     * This block's position as the ship-local cell the station registry indexes by.
     *
     * <p>No conversion, and that is the point rather than an omission: a level stores a ship's
     * blocks in the ship's own authoring space, so a block entity aboard a ship already holds a
     * ship-local coordinate. Whether that identity holds is the adapter's statement to make, and
     * it makes it by answering {@code shipOwningPlacedBlock} with the cell as well as the ship.
     */
    private static BlockCell cellOf(BlockPos pos) {
        return new BlockCell(pos.getX(), pos.getY(), pos.getZ());
    }

    private static DimensionKey dimensionOf(Level level) {
        var key = level.dimension().location();
        return new DimensionKey(key.getNamespace(), key.getPath());
    }
}
