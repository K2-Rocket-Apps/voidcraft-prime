package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.viewscreen.ViewerSelection;
import dev.voidcraft.model.viewscreen.ViewerStatus;
import dev.voidcraft.model.viewscreen.ViewerView;
import dev.voidcraft.model.viewscreen.ViewscreenFeed;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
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
 * Server authority and synchronized view for one viewscreen tile.
 *
 * <p>The entity obtains its own ship and ship-local cell from {@code StationGateway.siteOfPlacedBlock},
 * then asks the bootstrap status seam what that ship's main viewer shows (ADR-0078 D4). Every screen on
 * a ship shows the ship's one viewer selection, so the tiles of a panel and the panels of a bridge
 * agree without talking to each other. Clients receive the view, its camera's ship-local cell and
 * facing, tracking, zoom and the signal; they neither choose a camera nor query a world-space owner,
 * and they are never sent a component key.
 */
public final class ViewscreenBlockEntity extends BlockEntity implements MenuProvider {

    /** Number of status words synchronized through the full-screen menu. */
    public static final int STATUS_SIZE = 8 + ViewerStatus.WORDS;

    /** {@link ViewscreenSignalState#ordinal()} from the server. */
    public static final int IDX_SIGNAL = 0;

    /** The selected camera's {@link BlockFacing} ordinal, plus {@link #HAS_CAMERA} when there is one. */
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

    /** The first of the {@link ViewerStatus#WORDS} viewer words: view, tracking, zoom and sectors. */
    public static final int IDX_VIEWER = 8;

    /** Set in {@link #IDX_CAMERA_FACING} when the view is taken from a camera. */
    public static final int HAS_CAMERA = 1 << 8;

    /**
     * How many times a client-side screen tile has been loaded, updated, rotated or removed (ADR-0083). A
     * panel's shape and its tiles' view change only then, so the client's panel detection keeps its answers
     * until this moves instead of flood-filling every panel every frame.
     */
    private static final AtomicLong SHAPE_GENERATION = new AtomicLong();

    private final SimpleContainerData data = new SimpleContainerData(STATUS_SIZE);
    private ViewscreenPersistedState state = ViewscreenPersistedState.EMPTY;
    private ViewerStatus viewer = ViewscreenFeed.noSignal().viewer();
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
     * Resolves what this tile's ship's viewer shows and synchronizes changed state.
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
            apply(level, ViewscreenFeed.noSignal());
            return;
        }
        ViewerSelection saved = state.savedSelection();
        ViewscreenFeed feed = BridgeStationBridge.statusSource()
                .map(source -> source.viewscreenFeed(site.orElseThrow().ship().ship(), site.orElseThrow().cell(),
                        saved.equals(ViewerSelection.DEFAULT) ? Optional.empty() : Optional.of(saved),
                        level.getGameTime()))
                .orElseGet(ViewscreenFeed::noSignal);
        apply(level, feed);
    }

    /** The latest server-synchronized camera cell, empty for the chase view or when there is no camera. */
    public Optional<BlockCell> cameraCell() {
        return state.cameraCell();
    }

    /** The latest server-read camera optical facing. */
    public BlockFacing cameraFacing() {
        return state.cameraFacing();
    }

    /** The latest server-authoritative presentation state. */
    public ViewscreenSignalState signal() {
        return state.signal();
    }

    /** What the ship's viewer shows. */
    public ViewerView view() {
        return state.view();
    }

    /** Whether an officer chose the view, rather than it being the ship's default. */
    public boolean chosen() {
        return state.chosen();
    }

    /** Whether the view keeps the designated contact centred. */
    public boolean track() {
        return state.track();
    }

    /** The viewer's magnification: 1, 2, 4 or 8. */
    public int zoom() {
        return state.zoom();
    }

    /**
     * A client-local identity for the picture this tile shows: the view and the camera cell and facing
     * it is taken from. Tiles showing the same picture share it, which is how a panel's tiles are
     * grouped; it is derived from synchronized fields and is not a component key.
     *
     * @return a positive identity, stable while the view does not change
     */
    public long viewKey() {
        return viewKey(state.view(), state.cameraCell(), state.cameraFacing());
    }

    /**
     * The picture identity of one view.
     *
     * @param view the view
     * @param cameraCell its camera's cell, empty for the chase view
     * @param facing its camera's facing
     * @return a positive identity
     */
    public static long viewKey(ViewerView view, Optional<BlockCell> cameraCell, BlockFacing facing) {
        long hash = 0x9E3779B97F4A7C15L ^ (view.ordinal() + 1L);
        if (cameraCell.isPresent()) {
            BlockCell cell = cameraCell.orElseThrow();
            hash = hash * 31L + cell.x();
            hash = hash * 31L + cell.y();
            hash = hash * 31L + cell.z();
            hash = hash * 31L + facing.ordinal();
        }
        hash ^= hash >>> 29;
        hash *= 0xBF58476D1CE4E5B9L;
        hash ^= hash >>> 32;
        long positive = hash & Long.MAX_VALUE;
        return positive == 0L ? 1L : positive;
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
        state.write(tag);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        ViewscreenPersistedState loaded = ViewscreenPersistedState.read(tag);
        if (!loaded.equals(state)) {
            shapeChanged();
        }
        state = loaded;
        writeData();
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        shapeChanged();
    }

    @Override
    public void clearRemoved() {
        super.clearRemoved();
        shapeChanged();
    }

    @SuppressWarnings("deprecation")
    @Override
    public void setBlockState(BlockState blockState) {
        super.setBlockState(blockState);
        shapeChanged();
    }

    /**
     * The client's shape-change count: it moves whenever a screen tile on the client is loaded, changes
     * what it shows, is rotated or is removed. Panel detection is valid while it stands still.
     *
     * @return the count
     */
    public static long shapeGeneration() {
        return SHAPE_GENERATION.get();
    }

    private void shapeChanged() {
        // A server tile's changes reach the client as its own load or removal; counting them here as well
        // would only make a singleplayer client re-detect for nothing.
        if (level == null || level.isClientSide()) {
            SHAPE_GENERATION.incrementAndGet();
        }
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public CompoundTag getUpdateTag() {
        return saveWithoutMetadata();
    }

    private void apply(Level level, ViewscreenFeed feed) {
        ViewerStatus status = feed.viewer();
        Optional<BlockCell> nextCell = feed.camera().map(ViewscreenFeed.Camera::cell);
        BlockFacing nextFacing = feed.camera().map(ViewscreenFeed.Camera::facing).orElse(state.cameraFacing());
        ViewscreenPersistedState next = new ViewscreenPersistedState(status.signal(), status.view(), status.chosen(),
                status.track(), status.zoom(), nextCell, nextFacing);
        boolean synced = next.equals(state);
        boolean statusChanged = !status.equals(viewer);
        viewer = status;
        if (synced) {
            if (statusChanged) {
                // Sector availability is menu-only: the tile's own picture does not depend on it.
                writeData();
            }
            return;
        }
        state = next;
        writeData();
        setChanged();
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
    }

    private void writeData() {
        data.set(IDX_SIGNAL, state.signal().ordinal());
        data.set(IDX_CAMERA_FACING, state.cameraFacing().ordinal() | (state.cameraCell().isPresent() ? HAS_CAMERA : 0));
        ViewscreenStatusWords.writeInt(data, IDX_CAMERA_X_LOW, state.cameraCell().map(BlockCell::x).orElse(0));
        ViewscreenStatusWords.writeInt(data, IDX_CAMERA_Y_LOW, state.cameraCell().map(BlockCell::y).orElse(0));
        ViewscreenStatusWords.writeInt(data, IDX_CAMERA_Z_LOW, state.cameraCell().map(BlockCell::z).orElse(0));
        int[] words = new int[ViewerStatus.WORDS];
        viewerOrTileState().write(words, 0);
        for (int index = 0; index < words.length; index++) {
            data.set(IDX_VIEWER + index, words[index]);
        }
    }

    /**
     * The viewer words to sync: the last resolved status, or — on a client or before the first tick —
     * the tile's own view with no sector detail.
     */
    private ViewerStatus viewerOrTileState() {
        if (viewer.view() == state.view() && viewer.signal() == state.signal() && viewer.track() == state.track()
                && viewer.zoom() == state.zoom()) {
            return viewer;
        }
        return new ViewerStatus(state.view(), state.chosen(), state.track(), state.zoom(), state.signal(),
                ViewscreenFeed.noSignal().viewer().sectors());
    }
}
