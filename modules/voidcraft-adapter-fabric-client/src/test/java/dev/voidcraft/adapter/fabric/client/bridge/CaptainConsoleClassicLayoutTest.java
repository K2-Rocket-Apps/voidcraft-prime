package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.client.schematic.CaptainLayoutMode;
import dev.voidcraft.client.schematic.SystemsDisplayLayout;
import java.lang.reflect.Field;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

/**
 * The classic Captain's console is the second console's base class, and keeps its own geometry: whatever the second
 * drawing overrides, the classic screen still lays itself out exactly as the Master Systems Display always has.
 */
class CaptainConsoleClassicLayoutTest {

    @Test
    @DisplayName("the classic console lays out as the systems display does, at every GUI size")
    void classicGeometryIsUnchanged() throws ReflectiveOperationException {
        CaptainConsoleScreen screen = (CaptainConsoleScreen) unsafe().allocateInstance(CaptainConsoleScreen.class);
        assertEquals(CaptainLayoutMode.CLASSIC, screen.layoutMode());
        int[][] sizes = {{320, 240}, {427, 240}, {640, 360}, {854, 480}, {960, 540}, {1280, 720}, {480, 960}};
        for (int[] size : sizes) {
            assertEquals(SystemsDisplayLayout.of(size[0], size[1]), screen.arrange(size[0], size[1]),
                    size[0] + "x" + size[1]);
        }
    }

    private static Unsafe unsafe() throws ReflectiveOperationException {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (Unsafe) field.get(null);
    }
}
