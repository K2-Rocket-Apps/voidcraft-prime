package dev.voidcraft.adapter.fabric.client.seat.holo;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.voidcraft.client.seat.holo.RigPanel;
import java.util.EnumMap;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.FogRenderer;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

/**
 * The textures a seat rig's sheets are painted into (ADR-0131 D6): one per sheet, allocated the first time the rig
 * is lit and kept until the client leaves its level, painted at a bounded rate.
 *
 * <p>A sheet is repainted only when what it shows changed or while it is animating, at most {@link #MAX_HZ} times a
 * second, and at most {@link #PER_FRAME} sheets are repainted in one frame, the stalest first, so a busy rig spreads
 * its painting over frames instead of stalling one. The five sheets cost about 7.6 MB of colour and depth together.
 */
final class SeatPanelTextures implements AutoCloseable {

    /** The most times a second one sheet is repainted. */
    static final int MAX_HZ = 20;

    /** The most sheets repainted in one frame. */
    static final int PER_FRAME = 2;

    private static final Matrix4f ORTHO = new Matrix4f();
    private static final Matrix4f SAVED = new Matrix4f();

    private final Map<RigPanel, RenderTarget> targets = new EnumMap<>(RigPanel.class);
    private final Map<RigPanel, Long> painted = new EnumMap<>(RigPanel.class);
    private final Map<RigPanel, Integer> hashes = new EnumMap<>(RigPanel.class);
    private int paintedThisFrame;

    /** Starts a frame's painting budget. */
    void beginFrame() {
        paintedThisFrame = 0;
    }

    /**
     * Repaints a sheet if it is due.
     *
     * @param panel the sheet
     * @param contentHash a hash of everything it shows, so an unchanged sheet is not repainted
     * @param animating whether it must be repainted for its own motion regardless
     * @param nowMs the client clock
     * @param painter paints it, in texture pixels
     */
    void paintIfDue(RigPanel panel, int contentHash, boolean animating, long nowMs, Consumer<GuiGraphics> painter) {
        RenderTarget target = targetOf(panel);
        Long last = painted.get(panel);
        Integer hash = hashes.get(panel);
        boolean changed = hash == null || hash != contentHash || animating;
        boolean due = last == null || nowMs - last >= 1000L / MAX_HZ;
        if (!changed || !due || (last != null && paintedThisFrame >= PER_FRAME)) {
            return;
        }
        paintedThisFrame++;
        painted.put(panel, nowMs);
        hashes.put(panel, contentHash);
        Minecraft minecraft = Minecraft.getInstance();
        RenderTarget main = minecraft.getMainRenderTarget();
        target.setClearColor(0.0f, 0.0f, 0.0f, 0.0f);
        target.clear(Minecraft.ON_OSX);
        target.bindWrite(true);
        SAVED.set(RenderSystem.getProjectionMatrix());
        VertexSorting sorting = RenderSystem.getVertexSorting();
        RenderSystem.setProjectionMatrix(ORTHO.setOrtho(0.0f, panel.pixelsWide(), panel.pixelsHigh(), 0.0f, 1000.0f,
                21000.0f), VertexSorting.ORTHOGRAPHIC_Z);
        // The world pass is fogged; a sheet is painted as a GUI is, unfogged, and the world's fog put back after. With
        // the fog left on, the text shader fogged every glyph at GUI depth to the fog colour, and only fills showed.
        float fogStart = RenderSystem.getShaderFogStart();
        float fogEnd = RenderSystem.getShaderFogEnd();
        com.mojang.blaze3d.shaders.FogShape fogShape = RenderSystem.getShaderFogShape();
        float[] fogColour = RenderSystem.getShaderFogColor().clone();
        FogRenderer.setupNoFog();
        PoseStack modelView = RenderSystem.getModelViewStack();
        modelView.pushPose();
        try {
            modelView.setIdentity();
            modelView.translate(0.0f, 0.0f, -11000.0f);
            RenderSystem.applyModelViewMatrix();
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
            GuiGraphics graphics = new GuiGraphics(minecraft, minecraft.renderBuffers().bufferSource());
            painter.accept(graphics);
            graphics.flush();
        } finally {
            modelView.popPose();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(SAVED, sorting);
            RenderSystem.setShaderFogStart(fogStart);
            RenderSystem.setShaderFogEnd(fogEnd);
            RenderSystem.setShaderFogShape(fogShape);
            RenderSystem.setShaderFogColor(fogColour[0], fogColour[1], fogColour[2], fogColour[3]);
            main.bindWrite(true);
        }
    }

    /**
     * Orders sheets stalest first, in place: never painted, then the longest since painted. The renderer offers sheets
     * to {@link #paintIfDue} in this order, so the per-frame budget goes to the sheets that have waited longest and no
     * sheet is starved by those ahead of it in a fixed order, however slow the frames.
     *
     * @param sheets the sheets, reordered
     * @param count how many of them to order
     */
    void stalestFirst(RigPanel[] sheets, int count) {
        for (int index = 1; index < count; index++) {
            RigPanel sheet = sheets[index];
            long age = lastPainted(sheet);
            int at = index - 1;
            while (at >= 0 && lastPainted(sheets[at]) > age) {
                sheets[at + 1] = sheets[at];
                at--;
            }
            sheets[at + 1] = sheet;
        }
    }

    private long lastPainted(RigPanel panel) {
        Long last = painted.get(panel);
        return last == null ? Long.MIN_VALUE : last;
    }

    /**
     * @param panel a sheet
     * @return its colour texture's id, 0 before it was first painted
     */
    int texture(RigPanel panel) {
        RenderTarget target = targets.get(panel);
        return target == null || !painted.containsKey(panel) ? 0 : target.getColorTextureId();
    }

    private RenderTarget targetOf(RigPanel panel) {
        return targets.computeIfAbsent(panel,
                key -> new TextureTarget(key.pixelsWide(), key.pixelsHigh(), true, Minecraft.ON_OSX));
    }

    /** Forgets what was painted, so every sheet is painted afresh: on a new seat. */
    void invalidate() {
        painted.clear();
        hashes.clear();
    }

    @Override
    public void close() {
        for (RenderTarget target : targets.values()) {
            target.destroyBuffers();
        }
        targets.clear();
        invalidate();
    }
}
