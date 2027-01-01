package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import net.minecraft.client.gui.GuiGraphics;
import org.junit.jupiter.api.Test;

/** A panel, a frame or a bar goes to the graphics card in one go, not box by box. */
class HoloChromeBatchTest {

    /** Counts the boxes and how often they are sent: the game sends each at once, unless they are drawn managed. */
    private static final class Counted extends GuiGraphics {
        private int boxes;
        private int waiting;
        private int sent;
        private boolean managed;

        private Counted() {
            super(null, null);
        }

        private void box() {
            boxes++;
            waiting++;
            if (!managed) {
                flush();
            }
        }

        @Override
        public void fill(int x0, int y0, int x1, int y1, int z, int argb) {
            box();
        }

        @Override
        public void fillGradient(int x0, int y0, int x1, int y1, int from, int to, int z) {
            box();
        }

        @Override
        public void drawManaged(Runnable draw) {
            // As the game's own does it: after a draw that fails it stays managed.
            flush();
            managed = true;
            draw.run();
            managed = false;
            flush();
        }

        @Override
        public void flush() {
            sent += waiting > 0 ? 1 : 0;
            waiting = 0;
        }
    }

    private final Counted graphics = new Counted();

    @Test
    void aWholePanelIsSentOnce() {
        HoloChrome.panel(graphics, 20, 20, 300, 200, 0xFF38E1FF, true);
        assertEquals(1, graphics.sent, "for its " + graphics.boxes + " boxes");
    }

    @Test
    void aFrameABarAndABandAreSentOnceEach() {
        HoloChrome.outline(graphics, 0, 0, 60, 40, 7, 0xFFFFFFFF);
        assertEquals(1, graphics.sent);
        HoloChrome.bar(graphics, 0, 0, 120, 6, 80, 0xFF38E1FF);
        assertEquals(2, graphics.sent);
        HoloChrome.band(graphics, 0, 0, 120, 20, 0x38E1FF);
        assertEquals(3, graphics.sent);
    }

    @Test
    void whatIsDrawnInsideABatchIsPartOfIt() {
        HoloChrome.batch(graphics, () -> {
            HoloChrome.outline(graphics, 0, 0, 60, 40, 7, 0xFFFFFFFF);
            HoloChrome.band(graphics, 0, 0, 120, 20, 0x38E1FF);
            graphics.fill(1, 1, 2, 2, 0xFFFFFFFF);
        });
        assertEquals(1, graphics.sent);
    }

    @Test
    void aBatchThatFailsLeavesTheNextOneWhole() {
        assertThrows(IllegalStateException.class, () -> HoloChrome.batch(graphics, () -> {
            throw new IllegalStateException("drawn wrong");
        }));
        int before = graphics.sent;
        HoloChrome.panel(graphics, 20, 20, 300, 200, 0xFF38E1FF, true);
        assertEquals(before + 1, graphics.sent);
    }
}
