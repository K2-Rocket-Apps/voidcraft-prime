package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.viewscreen.ViewscreenCameraStatus;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Server authority and synchronized camera link for one viewscreen tile.
 *
 * <p>The entity persists only a server-validated component key. It obtains its own ship and
 * ship-local cell from {@code StationGateway.siteOfPlacedBlock}, then asks the bootstrap status
 * seam to resolve that key on that same ship. Clients receive the resulting coordinate, facing,
 * and state; they neither choose a camera nor query a world-space owner.
 */
public final class ViewscreenBlockEntity extends BlockEntity implements MenuProvider {

    /** Number of status words synchronized through the full-screen menu. */
    public static final int STATUS_SIZE = 12;

    /** {@link ViewscreenSignalState#ordinal()} from the server. */
    public static final int IDX_SIGNAL = 0;

    /** Selected camera's server-read horizontal facing data value. */
    public static final int IDX_CAMERA_FACING = 1;

    /** Low and high sixteen-bit words of the selected camera's ship-local x coordinate. */
    public static final int IDX_CAMERA_X_LOW = 2;
    public static final int IDX_CAMERA_X_HIGH = 3;

    /** Low and high sixteen-bit words of the selected camera's ship-local y coordinate. */
    public static final int IDX_CAMERA_Y_LOW = 4;
    public static final int IDX_CAMERA_Y_HIGH = 5;

    /** Low and high sixteen-bit words of the selected camera's ship-local z coordinate. */
    public static final int IDX_CAMERA_Z_LOW = 6;
    public static final int IDX_CAMERA_Z_HIGH = 7;

    /** Four sixteen-bit words of the selected component key for the full-screen client. */
    public static final int IDX_CAMERA_KEY_WORD_0 = 8;
    public static final int IDX_CAMERA_KEY_WORD_1 = 9;
    public static final int IDX_CAMERA_KEY_WORD_2 = 10;
    public static final int IDX_CAMERA_KEY_WORD_3 = 11;

    private final SimpleContainerData data = new SimpleContainerData(STATUS_SIZE);
    private long linkedCamera;
    private Optional<BlockCell> cameraCell = Optional.empty();
    private Direction cameraFacing = Direction.NORTH;
    private ViewscreenSignalState signal = ViewscreenSignalState.NO_SIGNAL;
    private Optional<ShipKey> ship = Optional.empty();

    /**
     * @param pos block entity's stored (ship-local when aboard) cell
     * @param state placed block state
     */
    public ViewscreenBlockEntity(BlockPos pos, BlockState state) {
        super(BridgeRegistrations.viewscreenBlockEntityType(), pos, state);
        writeData();
    }

    /**
     * Resolves the viewscreen's same-ship camera link and synchronizes changed state.
     *
     * @param level server level
     * @param pos block position retained by the level
     */
    public void serverTick(Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        Optional<ShipBlockSite> site = BridgeStationBridge.gateway().flatMap(gateway -> {
            var dimension = serverLevel.dimension().location();
            return gateway.siteOfPlacedBlock(
                    new DimensionKey(dimension.getNamespace(), dimension.getPath()),
                    new BlockCell(pos.getX(), pos.getY(), pos.getZ()));
        });
        ship = site.map(found -> found.ship().ship());
        if (site.isEmpty()) {
            apply(level, ViewscreenCameraStatus.noSignal());
            return;
        }
        ViewscreenCameraStatus status = BridgeStationBridge.statusSource()
                .map(source -> source.viewscreenStatus(
                        site.orElseThrow().ship().ship(), site.orElseThrow().cell(), linkedCamera))
                .orElseGet(ViewscreenCameraStatus::noSignal);
        apply(level, status);
    }

    /** The selected camera component key, or zero before first successful server bind. */
    public long linkedCamera() {
        return linkedCamera;
    }

    /** The latest server-synchronized camera cell, if a selected component still exists. */
    public Optional<BlockCell> cameraCell() {
        return cameraCell;
    }

    /** The latest server-read camera optical facing. */
    public Direction cameraFacing() {
        return cameraFacing;
    }

    /** The latest server-authoritative presentation state. */
    public ViewscreenSignalState signal() {
        return signal;
    }

    /** The owner resolved from this tile's placed-block site during its last server tick. */
    public Optional<ShipKey> ship() {
        return ship;
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("block.voidcraft.viewscreen");
    }

    @Override
    public AbstractContainerMenu createMenu(int syncId, Inventory inventory, Player player) {
        return new ViewscreenMenu(syncId, inventory, data);
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        new ViewscreenPersistedState(linkedCamera, cameraCell, cameraFacing, signal).write(tag);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        ViewscreenPersistedState state = ViewscreenPersistedState.read(tag);
        linkedCamera = state.linkedCamera();
        signal = state.signal();
        cameraFacing = state.cameraFacing();
        cameraCell = state.cameraCell();
        writeData();
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public CompoundTag getUpdateTag() {
        return saveWithoutMetadata();
    }

    private void apply(Level level, ViewscreenCameraStatus status) {
        Optional<BlockCell> nextCell = status.camera().map(ViewscreenCameraStatus.Camera::cell);
        long nextCamera = status.camera()
                .map(ViewscreenCameraStatus.Camera::componentKey)
                .orElse(linkedCamera);
        Direction nextFacing = nextCell.map(cell -> cameraFacingAt(level, cell)).orElse(cameraFacing);
        if (signal == status.signal()
                && linkedCamera == nextCamera
                && cameraCell.equals(nextCell)
                && cameraFacing == nextFacing) {
            return;
        }
        signal = status.signal();
        linkedCamera = nextCamera;
        cameraCell = nextCell;
        cameraFacing = nextFacing;
        writeData();
        setChanged();
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
    }

    private Direction cameraFacingAt(Level level, BlockCell cell) {
        BlockState state = level.getBlockState(new BlockPos(cell.x(), cell.y(), cell.z()));
        return state.getBlock() instanceof HullCameraBlock && state.hasProperty(HullCameraBlock.FACING)
                ? state.getValue(HullCameraBlock.FACING)
                : Direction.NORTH;
    }

    private void writeData() {
        data.set(IDX_SIGNAL, signal.ordinal());
        data.set(IDX_CAMERA_FACING, cameraFacing.get3DDataValue());
        ViewscreenStatusWords.writeInt(data, IDX_CAMERA_X_LOW, cameraCell.map(BlockCell::x).orElse(0));
        ViewscreenStatusWords.writeInt(data, IDX_CAMERA_Y_LOW, cameraCell.map(BlockCell::y).orElse(0));
        ViewscreenStatusWords.writeInt(data, IDX_CAMERA_Z_LOW, cameraCell.map(BlockCell::z).orElse(0));
        ViewscreenStatusWords.writeLong(data, IDX_CAMERA_KEY_WORD_0, linkedCamera);
    }

    /**
     * Vanilla's {@code ClientboundContainerSetDataPacket} carries each {@code ContainerData} entry
     * as a signed short. Split wide values here rather than silently truncating shipyard-scale
     * coordinates or a component key during full-screen synchronization.
     */
}
