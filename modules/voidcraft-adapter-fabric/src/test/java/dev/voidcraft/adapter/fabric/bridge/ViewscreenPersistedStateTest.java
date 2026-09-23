package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.Optional;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** A saved screen must retain its server-selected link rather than rebinding after reload. */
class ViewscreenPersistedStateTest {

    @Test
    @DisplayName("saved viewscreen state preserves a failed selected camera across reload")
    void preservesSelectedCameraAndFailureState() {
        long selectedCamera = 0x7EDCBA9876543210L;
        ViewscreenPersistedState written = new ViewscreenPersistedState(
                selectedCamera,
                Optional.of(new BlockCell(-2_000_000_000, 7, 1_750_000_000)),
                Direction.EAST,
                ViewscreenSignalState.NO_SIGNAL);
        CompoundTag tag = new CompoundTag();
        written.write(tag);

        ViewscreenPersistedState restored = ViewscreenPersistedState.read(tag);

        assertEquals(written, restored);
        assertEquals(selectedCamera, restored.linkedCamera());
    }

    @Test
    @DisplayName("an incomplete legacy tag restores a safe unlinked north-facing screen")
    void defaultsMissingOrVerticalFieldsSafely() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("ViewscreenCameraFacing", Direction.UP.get3DDataValue());
        tag.putInt("ViewscreenSignal", Integer.MAX_VALUE);

        ViewscreenPersistedState restored = ViewscreenPersistedState.read(tag);

        assertEquals(0L, restored.linkedCamera());
        assertTrue(restored.cameraCell().isEmpty());
        assertEquals(Direction.NORTH, restored.cameraFacing());
        assertEquals(ViewscreenSignalState.NO_SIGNAL, restored.signal());
    }
}
