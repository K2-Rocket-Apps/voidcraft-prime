package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;

/** The durable, server-owned link state of one physical viewscreen block entity. */
record ViewscreenPersistedState(
        long linkedCamera,
        Optional<BlockCell> cameraCell,
        Direction cameraFacing,
        ViewscreenSignalState signal) {

    private static final String CAMERA_KEY = "ViewscreenCameraKey";
    private static final String CAMERA_X = "ViewscreenCameraX";
    private static final String CAMERA_Y = "ViewscreenCameraY";
    private static final String CAMERA_Z = "ViewscreenCameraZ";
    private static final String CAMERA_FACING = "ViewscreenCameraFacing";
    private static final String SIGNAL = "ViewscreenSignal";

    ViewscreenPersistedState {
        linkedCamera = Math.max(0L, linkedCamera);
        cameraCell = Objects.requireNonNull(cameraCell, "cameraCell");
        cameraFacing = horizontal(Objects.requireNonNull(cameraFacing, "cameraFacing"));
        signal = Objects.requireNonNull(signal, "signal");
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
        Direction facing = tag.contains(CAMERA_FACING)
                ? Direction.from3DDataValue(tag.getInt(CAMERA_FACING))
                : Direction.NORTH;
        return new ViewscreenPersistedState(tag.getLong(CAMERA_KEY), cell, facing, signal);
    }

    void write(CompoundTag tag) {
        Objects.requireNonNull(tag, "tag");
        tag.putLong(CAMERA_KEY, linkedCamera);
        tag.putInt(SIGNAL, signal.ordinal());
        tag.putInt(CAMERA_FACING, cameraFacing.get3DDataValue());
        cameraCell.ifPresent(cell -> {
            tag.putInt(CAMERA_X, cell.x());
            tag.putInt(CAMERA_Y, cell.y());
            tag.putInt(CAMERA_Z, cell.z());
        });
    }

    private static Direction horizontal(Direction direction) {
        return direction.getAxis().isHorizontal() ? direction : Direction.NORTH;
    }
}
