package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.transporter.TransporterKeys;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;

/** Plan section 6.8: a double click finds the hull under the cursor, and the keyboard drives the view. */
class TransporterHologramFocusTest {

    private static final BlockRegion HULL = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(9, 4, 19));

    @Test
    @DisplayName("a ray meets the hull's box at its first face; a ray beside it or away from it misses")
    void entry() {
        double t = TransporterHologramView.entry(new double[] {5, 2, -10, 0, 0, 1}, HULL).orElseThrow();
        assertEquals(10.0, t, 1e-9, "it enters at z = 0");
        assertTrue(TransporterHologramView.entry(new double[] {50, 2, -10, 0, 0, 1}, HULL).isEmpty(), "beside");
        assertTrue(TransporterHologramView.entry(new double[] {5, 2, -10, 0, 0, -1}, HULL).isEmpty(), "behind");
        assertEquals(0.0, TransporterHologramView.entry(new double[] {5, 2, 5, 1, 0, 0}, HULL).orElseThrow(), 1e-9,
                "from inside, at once");
    }

    @Test
    @DisplayName("R and Home reset, brackets step decks, arrows orbit, + and - zoom, V lists, Enter activates")
    void keys() {
        assertEquals(TransporterKeys.Action.RESET, TransporterKeys.actionOf(GLFW.GLFW_KEY_R, 0));
        assertEquals(TransporterKeys.Action.RESET, TransporterKeys.actionOf(GLFW.GLFW_KEY_HOME, 0));
        assertEquals(TransporterKeys.Action.DECK_DOWN, TransporterKeys.actionOf(GLFW.GLFW_KEY_LEFT_BRACKET, 0));
        assertEquals(TransporterKeys.Action.DECK_UP, TransporterKeys.actionOf(GLFW.GLFW_KEY_RIGHT_BRACKET, 0));
        assertEquals(TransporterKeys.Action.ORBIT_LEFT, TransporterKeys.actionOf(GLFW.GLFW_KEY_LEFT, 0));
        assertEquals(TransporterKeys.Action.ORBIT_UP, TransporterKeys.actionOf(GLFW.GLFW_KEY_UP, 0));
        assertEquals(TransporterKeys.Action.ZOOM_IN, TransporterKeys.actionOf(GLFW.GLFW_KEY_EQUAL, 0));
        assertEquals(TransporterKeys.Action.ZOOM_OUT, TransporterKeys.actionOf(GLFW.GLFW_KEY_MINUS, 0));
        assertEquals(TransporterKeys.Action.LIST, TransporterKeys.actionOf(GLFW.GLFW_KEY_V, 0));
        assertEquals(TransporterKeys.Action.ACTIVATE, TransporterKeys.actionOf(GLFW.GLFW_KEY_ENTER, 0));
    }
}
