package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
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
 * happen here, but every one of them is a call onto {@link StationGateway} or
 * {@link BridgeStatusSource} — the block entity itself carries no game rule. See
 * {@link BridgeIds} for how the equivalent client-side screen finds this same data.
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

    private final StationRole role;
    private final ControlSharing sharing;
    private final SimpleContainerData data = new SimpleContainerData(HELM_STATUS_SIZE);
    private final Map<UUID, SessionKey> sessions = new HashMap<>();

    private Optional<StationId> station = Optional.empty();
    private Optional<ShipKey> ship = Optional.empty();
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
        this.sharing = Objects.requireNonNull(sharing, "sharing");
    }

    /**
     * Binds the station on first tick and refreshes the synced status data every tick.
     *
     * @param level the server level
     * @param pos this block's position
     */
    public void serverTick(Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        BridgeStationBridge.gateway().ifPresent(gateway -> {
            if (station.isEmpty()) {
                bind(gateway, serverLevel, pos);
            }
            refreshData(gateway);
        });
    }

    private void bind(StationGateway gateway, ServerLevel level, BlockPos pos) {
        WorldPoint point = worldPointOf(level, pos);
        Optional<ShipHandle> handle = gateway.shipAt(dimensionOf(level), point);
        if (handle.isEmpty()) {
            return;
        }
        Optional<BlockCell> cell = gateway.cellOf(handle.get(), point);
        if (cell.isEmpty()) {
            return;
        }
        Optional<StationDescriptor> existing = gateway.stationAt(handle.get().ship(), cell.get());
        Optional<StationDescriptor> bound = existing.isPresent()
                ? existing
                : gateway.bindStation(
                        handle.get().ship(), role, cell.get(), sharing, tick(level));
        bound.ifPresent(descriptor -> {
            station = Optional.of(descriptor.id());
            ship = Optional.of(handle.get().ship());
        });
    }

    private void refreshData(StationGateway gateway) {
        ship.ifPresentOrElse(shipKey -> BridgeStationBridge.statusSource().ifPresent(source -> {
            if (role.equals(StationRoles.ENGINEERING)) {
                writeEngineering(source, shipKey);
            } else if (role.equals(StationRoles.HELM)) {
                writeHelm(source, shipKey);
            }
        }), this::clearData);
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

    private void clearData() {
        for (int index = 0; index < HELM_STATUS_SIZE; index++) {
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
        if (!(player instanceof ServerPlayer serverPlayer) || station.isEmpty() || ship.isEmpty()
                || !(level instanceof ServerLevel serverLevel)) {
            return false;
        }
        StationGateway gateway = BridgeStationBridge.gateway().orElse(null);
        if (gateway == null) {
            return false;
        }
        WorldPoint point = worldPointOf(serverLevel, worldPosition);
        Optional<ShipHandle> handle = gateway.shipAt(dimensionOf(serverLevel), point);
        if (handle.isEmpty()) {
            return false;
        }
        ActorKey actor = ActorKeys.fromUuid(player.getUUID());
        SessionKey session = new SessionKey(actor.value(), 1);
        // The fixed incarnation (ADR-0019 D9) means a still-live session from a previously used
        // console refuses this one with REPLAY_OR_SEQUENCE until it is closed; the client's own
        // menu-close for that console runs after this method returns, so close proactively here
        // rather than relying on that ordering. A no-op when no such session exists.
        gateway.closeSession(session, tick(serverLevel));
        var opened = gateway.openSession(
                session, actor, handle.get(), station.get(), StationAccessMode.PHYSICAL, tick(serverLevel));
        if (!opened.isAvailable()) {
            return false;
        }
        var acquired = gateway.acquire(session, tick(serverLevel));
        if (!acquired.isAvailable()) {
            gateway.closeSession(session, tick(serverLevel));
            return false;
        }
        sessions.put(player.getUUID(), session);
        serverPlayer.openMenu(this);
        return true;
    }

    /**
     * The session a submitted command should carry for a player currently seated here.
     *
     * @param player the player
     * @return the session, empty when not seated
     */
    Optional<SessionKey> sessionOf(Player player) {
        return Optional.ofNullable(sessions.get(player.getUUID()));
    }

    /**
     * Releases a player's lease and session when they close the console screen.
     *
     * @param player the departing player
     */
    public void onMenuClosed(Player player) {
        SessionKey session = sessions.remove(player.getUUID());
        if (session == null || !(level instanceof ServerLevel serverLevel)) {
            return;
        }
        BridgeStationBridge.gateway().ifPresent(gateway -> {
            gateway.release(session, tick(serverLevel));
            gateway.closeSession(session, tick(serverLevel));
        });
    }

    /**
     * Applies one discrete station command from a console button.
     *
     * @param player the requesting player
     * @param buttonId the button id
     */
    public void handleButton(Player player, int buttonId) {
        if (!(level instanceof ServerLevel serverLevel) || station.isEmpty() || ship.isEmpty()) {
            return;
        }
        StationGateway gateway = BridgeStationBridge.gateway().orElse(null);
        Optional<SessionKey> session = sessionOf(player);
        if (gateway == null || session.isEmpty()) {
            return;
        }
        Optional<ShipHandle> handle = gateway.shipAt(
                dimensionOf(serverLevel), worldPointOf(serverLevel, worldPosition));
        if (handle.isEmpty()) {
            return;
        }
        TickStamp now = tick(serverLevel);
        if (role.equals(StationRoles.ENGINEERING)) {
            handleReactorButton(gateway, session.get(), handle.get(), buttonId, now);
        } else if (role.equals(StationRoles.HELM)) {
            handleHelmButton(gateway, session.get(), handle.get(), buttonId, now);
        }
    }

    private void handleReactorButton(
            StationGateway gateway, SessionKey session, ShipHandle handle, int buttonId, TickStamp now) {
        Optional<Long> reactor = BridgeStationBridge.statusSource()
                .flatMap(source -> ship.flatMap(source::primaryReactorComponentKey));
        if (reactor.isEmpty()) {
            return;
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
                return;
            }
        }
        long sequence = now.tick();
        gateway.submit(
                new CommandEnvelope(session, sequence, kind, handle, station.get(), target, payload), now);
    }

    private void handleHelmButton(
            StationGateway gateway, SessionKey session, ShipHandle handle, int buttonId, TickStamp now) {
        Optional<dev.voidcraft.model.helm.HelmIntent> intent = HelmManeuvers.forButton(buttonId);
        if (intent.isEmpty()) {
            return;
        }
        long sequence = now.tick();
        gateway.submit(
                new CommandEnvelope(
                        session, sequence, StationCommandKinds.HELM_SET_INTENT, handle, station.get(),
                        CommandTarget.NONE, new CommandPayload.HelmIntentPayload(intent.get())),
                now);
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable(role.equals(StationRoles.ENGINEERING)
                ? "block.voidcraft.engineering_console"
                : "block.voidcraft.helm_console");
    }

    @Override
    public AbstractContainerMenu createMenu(int syncId, Inventory inventory, Player player) {
        if (role.equals(StationRoles.ENGINEERING)) {
            return new EngineeringConsoleMenu(syncId, inventory, data, this);
        }
        return new HelmConsoleMenu(syncId, inventory, data, this);
    }

    /**
     * Unbinds this console's station when the block is broken.
     */
    public void onBlockBroken() {
        if (station.isEmpty() || !(level instanceof ServerLevel serverLevel)) {
            return;
        }
        BridgeStationBridge.gateway().ifPresent(gateway -> gateway.unbindStation(station.get(), tick(serverLevel)));
    }

    private TickStamp tick(ServerLevel level) {
        return new TickStamp(Math.max(1L, level.getServer().getTickCount()));
    }

    private static WorldPoint worldPointOf(Level level, BlockPos pos) {
        return new WorldPoint(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
    }

    private static DimensionKey dimensionOf(Level level) {
        var key = level.dimension().location();
        return new DimensionKey(key.getNamespace(), key.getPath());
    }
}
