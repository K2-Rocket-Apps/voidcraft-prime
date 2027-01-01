package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** A panel, a frame or a bar goes to the graphics card in one go, not box by box. */
class HoloChromeBatchTest {

    @BeforeAll
    static void theGamesRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    /** Takes every box and sends nothing. */
    private static final class Kept extends MultiBufferSource.BufferSource {
        private final BufferBuilder builder;
        private int boxes;

        private Kept(BufferBuilder builder) {
            super(builder, Map.of());
            this.builder = builder;
        }

        @Override
        public VertexConsumer getBuffer(RenderType type) {
            if (!builder.building()) {
                builder.begin(type.mode(), type.format());
            }
            boxes++;
            return builder;
        }
    }

    /** Counts what is sent. */
    private static final class Counted extends GuiGraphics {
        private final Kept kept;
        private int sent;
        private int drawn;

        private Counted(Kept kept) {
            super(null, kept);
            this.kept = kept;
        }

        @Override
        public void flush() {
            if (kept.boxes > drawn) {
                sent++;
                drawn = kept.boxes;
            }
        }
    }

    private final Counted graphics = new Counted(new Kept(new BufferBuilder(1 << 16)));

    @Test
    void aWholePanelIsSentOnce() {
        HoloChrome.panel(graphics, 20, 20, 300, 200, 0xFF38E1FF, true);
        assertEquals(1, graphics.sent, "for its " + graphics.kept.boxes + " boxes");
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
