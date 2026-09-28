package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.viewscreen.ViewerSelection;
import dev.voidcraft.model.viewscreen.ViewerView;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.nbt.CompoundTag;

/**
 * The durable, server-owned state of one physical viewscreen block entity, which is also exactly what
 * its client copy is sent (ADR-0078 D4).
 *
 * <p>It names a view and the camera cell the view is taken from, never a component key: a screen shows
 * a view of its ship, and the key is the server's own business. A tile written before ADR-0078 carried
 * {@code ViewscreenCameraKey}; it is ignored, and such a tile shows its ship's default view — the
 * sector of the ship's lowest-keyed working camera, which is the camera ADR-0046's first bind chose.
 *
 * @param signal what the view resolved to on the tile's last tick
 * @param view the view the ship's viewer showed
 * @param chosen whether an officer chose that view, rather than it being the ship's default
 * @param track whether it tracked the designated contact
 * @param zoom its magnification: 1, 2, 4 or 8
 * @param cameraCell the camera a sector view is taken from, empty for the chase view or no camera
 * @param cameraFacing that camera's optical axis
 */
record ViewscreenPersistedState(
        ViewscreenSignalState signal,
        ViewerView view,
        boolean chosen,
        boolean track,
        int zoom,
        Optional<BlockCell> cameraCell,
        BlockFacing cameraFacing) {

    private static final String SIGNAL = "ViewscreenSignal";
    private static final String VIEW = "ViewscreenView";
    private static final String CHOSEN = "ViewscreenViewChosen";
    private static final String TRACK = "ViewscreenTrack";
    private static final String ZOOM = "ViewscreenZoom";
    private static final String CAMERA_X = "ViewscreenCameraX";
    private static final String CAMERA_Y = "ViewscreenCameraY";
    private static final String CAMERA_Z = "ViewscreenCameraZ";
    private static final String CAMERA_FACING = "ViewscreenCameraFacing";

    /** A tile that has never resolved anything. */
    static final ViewscreenPersistedState EMPTY = new ViewscreenPersistedState(ViewscreenSignalState.NO_SIGNAL,
            ViewerView.FWD, false, false, ViewerSelection.MIN_ZOOM, Optional.empty(), BlockFacing.SOUTH);

    ViewscreenPersistedState {
        Objects.requireNonNull(signal, "signal");
        Objects.requireNonNull(view, "view");
        Objects.requireNonNull(cameraCell, "cameraCell");
        Objects.requireNonNull(cameraFacing, "cameraFacing");
        zoom = validZoom(zoom);
    }

    /**
     * The selection this tile saved, as a restart restores it: the chosen view, or the ship's default
     * view with whatever tracking and zoom were set on it.
     *
     * @return the saved selection
     */
    ViewerSelection savedSelection() {
        return new ViewerSelection(chosen ? Optional.of(view) : Optional.empty(), track, zoom);
    }

    static ViewscreenPersistedState read(CompoundTag tag) {
        Objects.requireNonNull(tag, "tag");
        ViewscreenSignalState[] states = ViewscreenSignalState.values();
        int encodedSignal = tag.getInt(SIGNAL);
        ViewscreenSignalState signal = encodedSignal >= 0 && encodedSignal < states.length
                ? states[encodedSignal]
                : ViewscreenSignalState.NO_SIGNAL;
        Optional<BlockCell> cell = tag.contains(CAMERA_X)
                ? Optional.of(new BlockCell(tag.getInt(CAMERA_X), tag.getInt(CAMERA_Y), tag.getInt(CAMERA_Z)))
                : Optional.empty();
        BlockFacing facing = tag.contains(CAMERA_FACING) ? facingOf(tag.getInt(CAMERA_FACING)) : BlockFacing.SOUTH;
        ViewerView view = tag.contains(VIEW) ? ViewerView.ofOrdinal(tag.getInt(VIEW)) : ViewerView.FWD;
        int zoom = tag.contains(ZOOM) ? tag.getInt(ZOOM) : ViewerSelection.MIN_ZOOM;
        return new ViewscreenPersistedState(signal, view, tag.getBoolean(CHOSEN), tag.getBoolean(TRACK), zoom, cell,
                facing);
    }

    void write(CompoundTag tag) {
        Objects.requireNonNull(tag, "tag");
        tag.putInt(SIGNAL, signal.ordinal());
        tag.putInt(VIEW, view.ordinal());
        tag.putBoolean(CHOSEN, chosen);
        tag.putBoolean(TRACK, track);
        tag.putInt(ZOOM, zoom);
        tag.putInt(CAMERA_FACING, cameraFacing.ordinal());
        cameraCell.ifPresent(cell -> {
            tag.putInt(CAMERA_X, cell.x());
            tag.putInt(CAMERA_Y, cell.y());
            tag.putInt(CAMERA_Z, cell.z());
        });
    }

    /**
     * A facing from its saved ordinal. {@link BlockFacing} is declared in Minecraft's own order, so a
     * pre-ADR-0078 tile's {@code Direction.get3DDataValue()} reads back as the same facing.
     */
    static BlockFacing facingOf(int ordinal) {
        BlockFacing[] facings = BlockFacing.values();
        return ordinal >= 0 && ordinal < facings.length ? facings[ordinal] : BlockFacing.SOUTH;
    }

    private static int validZoom(int zoom) {
        return zoom >= ViewerSelection.MIN_ZOOM && zoom <= ViewerSelection.MAX_ZOOM && Integer.bitCount(zoom) == 1
                ? zoom
                : ViewerSelection.MIN_ZOOM;
    }
}
