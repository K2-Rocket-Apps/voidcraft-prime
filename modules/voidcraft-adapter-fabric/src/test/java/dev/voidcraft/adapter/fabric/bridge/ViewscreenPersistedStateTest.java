package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.viewscreen.ViewerSelection;
import dev.voidcraft.model.viewscreen.ViewerView;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.Optional;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A saved screen keeps the view its ship's viewer showed, so a restart restores it (ADR-0078 D4) — and
 * what it saves, which is also what its client copy is sent, names no component.
 */
class ViewscreenPersistedStateTest {

    @Test
    @DisplayName("saved viewscreen state round-trips its view, tracking, zoom, camera and failure")
    void roundTripsTheView() {
        ViewscreenPersistedState written = new ViewscreenPersistedState(
                ViewscreenSignalState.NO_SIGNAL, ViewerView.UP, true, true, 4,
                Optional.of(new BlockCell(-2_000_000_000, 7, 1_750_000_000)), BlockFacing.UP);
        CompoundTag tag = new CompoundTag();
        written.write(tag);

        ViewscreenPersistedState restored = ViewscreenPersistedState.read(tag);

        assertEquals(written, restored);
        assertEquals(new ViewerSelection(Optional.of(ViewerView.UP), true, 4), restored.savedSelection());
    }

    @Test
    @DisplayName("a default view saves as the ship's default, keeping any tracking and zoom set on it")
    void aDefaultViewIsSavedAsTheDefault() {
        ViewscreenPersistedState written = new ViewscreenPersistedState(
                ViewscreenSignalState.LIVE, ViewerView.AFT, false, false, 2,
                Optional.of(new BlockCell(3, 4, 5)), BlockFacing.NORTH);
        assertEquals(new ViewerSelection(Optional.empty(), false, 2), written.savedSelection());
        assertEquals(ViewerSelection.DEFAULT, ViewscreenPersistedState.EMPTY.savedSelection());
    }

    @Test
    @DisplayName("what a screen saves and sends names no component key: a pre-ADR-0078 key is dropped")
    void noComponentKeyIsSavedOrSent() {
        CompoundTag legacy = new CompoundTag();
        legacy.putLong("ViewscreenCameraKey", 0x7EDCBA9876543210L);
        legacy.putInt("ViewscreenSignal", ViewscreenSignalState.LIVE.ordinal());
        legacy.putInt("ViewscreenCameraFacing", Direction.EAST.get3DDataValue());
        legacy.putInt("ViewscreenCameraX", 1);
        legacy.putInt("ViewscreenCameraY", 2);
        legacy.putInt("ViewscreenCameraZ", 3);

        ViewscreenPersistedState restored = ViewscreenPersistedState.read(legacy);
        CompoundTag rewritten = new CompoundTag();
        restored.write(rewritten);

        // Minecraft's Direction and BlockFacing share their declaration order, so an old facing reads back.
        assertEquals(BlockFacing.EAST, restored.cameraFacing());
        assertEquals(ViewerView.FWD, restored.view());
        assertFalse(restored.chosen(), "an old tile shows its ship's default view");
        assertFalse(rewritten.contains("ViewscreenCameraKey"), "the component key is not written back");
        for (String key : rewritten.getAllKeys()) {
            assertFalse(key.toLowerCase(java.util.Locale.ROOT).contains("key"), key);
            assertFalse(key.toLowerCase(java.util.Locale.ROOT).contains("ship"), key);
        }
    }

    @Test
    @DisplayName("an incomplete tag restores a safe forward view with no camera and no signal")
    void defaultsMissingFieldsSafely() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("ViewscreenSignal", Integer.MAX_VALUE);
        tag.putInt("ViewscreenView", 99);
        tag.putInt("ViewscreenZoom", 3);

        ViewscreenPersistedState restored = ViewscreenPersistedState.read(tag);

        assertTrue(restored.cameraCell().isEmpty());
        assertEquals(ViewerView.FWD, restored.view());
        assertEquals(1, restored.zoom(), "a zoom that is not a power of two is not trusted");
        assertEquals(ViewscreenSignalState.NO_SIGNAL, restored.signal());
    }
}
