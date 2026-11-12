package dev.voidcraft.adapter.fabric.client.seat.holo;

import com.mojang.blaze3d.pipeline.RenderTarget;
import dev.voidcraft.adapter.fabric.client.graphics.RecoverableRenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder;
import dev.voidcraft.client.graphics.HologramTextureSize;
import dev.voidcraft.client.seat.holo.RigPanel;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.FogRenderer;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

/**
 * The textures a seat rig's sheets are painted into (ADR-0131 D6): one per sheet, allocated the first time the rig
 * is lit and replaced when the selected density changes, painted at a bounded rate.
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

    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("voidcraft/seat-textures");
    private static final Matrix4f ORTHO = new Matrix4f();
    private static final Matrix4f SAVED = new Matrix4f();

    private final Map<RigPanel, RenderTarget> targets = new EnumMap<>(RigPanel.class);
    private final Map<RigPanel, Long> painted = new EnumMap<>(RigPanel.class);
    private final Map<RigPanel, Integer> hashes = new EnumMap<>(RigPanel.class);
    private final Map<RigPanel, Integer> failedDensity = new EnumMap<>(RigPanel.class);
    private final EnumSet<RigPanel> failedPaint = EnumSet.noneOf(RigPanel.class);
    private int paintedThisFrame;
    private int cachedDensity = -1;
    private final Map<RigPanel, HologramTextureSize> sizes = new EnumMap<>(RigPanel.class);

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
        int density = GraphicsSettingsHolder.get().profile().targets().hologramPixelsPerMetre();
        if (density != cachedDensity) {
            sizes.clear();
            for (RigPanel sheet : RigPanel.values()) {
                if (sheet.sheet()) {
                    sizes.put(sheet, HologramTextureSize.forPanel(sheet, density));
                }
            }
            cachedDensity = density;
        }
        HologramTextureSize size = sizes.get(panel);
        RenderTarget previous = targets.get(panel);
        boolean replacement = previous == null || previous.width != size.width() || previous.height != size.height();
        if (!replacement) {
            failedDensity.remove(panel);
            if (previous != null && !failedPaint.contains(panel)) {
                GraphicsSettingsHolder.hologramReloads().applied(panel.ordinal());
            }
        }
        if (replacement && java.util.Objects.equals(failedDensity.get(panel), density)) {
            GraphicsSettingsHolder.hologramReloads().failed(panel.ordinal());
            if (previous == null) {
                return;
            }
            // Keep repainting the old texture after an allocation failure.
            replacement = false;
        }
        Long last = painted.get(panel);
        Integer hash = hashes.get(panel);
        boolean changed = replacement || hash == null || hash != contentHash || animating
                || failedPaint.contains(panel);
        long interval = failedPaint.contains(panel) ? 1000L : 1000L / MAX_HZ;
        boolean due = last == null || nowMs - last >= interval;
        if (!changed || !due || (last != null && paintedThisFrame >= PER_FRAME)) {
            return;
        }
        paintedThisFrame++;
        RenderTarget target = previous;
        if (replacement) {
            try {
                target = RecoverableRenderTarget.create(size.width(), size.height());
            } catch (RuntimeException | OutOfMemoryError failed) {
                failedDensity.put(panel, density);
                GraphicsSettingsHolder.hologramReloads().failed(panel.ordinal());
                LOGGER.warn("could not allocate seat panel at density {}; keeping the previous texture", density,
                        failed);
                return;
            }
        }
        boolean success = false;
        try {
            paintTarget(panel, target, painter);
            success = true;
        } catch (RuntimeException | OutOfMemoryError failed) {
            if (replacement) {
                failedDensity.put(panel, density);
            }
            boolean firstFailure = failedPaint.add(panel);
            painted.put(panel, nowMs);
            GraphicsSettingsHolder.hologramReloads().failed(panel.ordinal());
            if (firstFailure) {
                LOGGER.warn("could not paint seat panel; keeping the previous texture where possible", failed);
            }
        } finally {
            if (replacement) {
                if (success) {
                    targets.put(panel, target);
                    failedDensity.remove(panel);
                    GraphicsSettingsHolder.hologramReloads().applied(panel.ordinal());
                    if (previous != null) {
                        RecoverableRenderTarget.destroy(previous);
                    }
                } else {
                    RecoverableRenderTarget.destroy(target);
                }
            }
            if (success) {
                failedPaint.remove(panel);
                if (!failedDensity.containsKey(panel)) {
                    GraphicsSettingsHolder.hologramReloads().applied(panel.ordinal());
                }
                painted.put(panel, nowMs);
                hashes.put(panel, contentHash);
            }
        }
    }

    private static void paintTarget(RigPanel panel, RenderTarget target, Consumer<GuiGraphics> painter) {
        Minecraft minecraft = Minecraft.getInstance();
        RenderTarget main = minecraft.getMainRenderTarget();
        SAVED.set(RenderSystem.getProjectionMatrix());
        VertexSorting sorting = RenderSystem.getVertexSorting();
        float fogStart = RenderSystem.getShaderFogStart();
        float fogEnd = RenderSystem.getShaderFogEnd();
        com.mojang.blaze3d.shaders.FogShape fogShape = RenderSystem.getShaderFogShape();
        float[] fogColour = RenderSystem.getShaderFogColor().clone();
        PoseStack modelView = RenderSystem.getModelViewStack();
        boolean pushed = false;
        try {
            target.setClearColor(0.0f, 0.0f, 0.0f, 0.0f);
            target.clear(Minecraft.ON_OSX);
            target.bindWrite(true);
            RenderSystem.setProjectionMatrix(ORTHO.setOrtho(0.0f, panel.pixelsWide(), panel.pixelsHigh(), 0.0f,
                    1000.0f, 21000.0f), VertexSorting.ORTHOGRAPHIC_Z);
            FogRenderer.setupNoFog();
            modelView.pushPose();
            pushed = true;
            modelView.setIdentity();
            modelView.translate(0.0f, 0.0f, -11000.0f);
            RenderSystem.applyModelViewMatrix();
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
            GuiGraphics graphics = new GuiGraphics(minecraft, minecraft.renderBuffers().bufferSource());
            painter.accept(graphics);
            graphics.flush();
        } finally {
            if (pushed) {
                modelView.popPose();
            }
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

    /** Forgets what was painted, so every sheet is painted afresh: on a new seat. */
    void invalidate() {
        painted.clear();
        hashes.clear();
        failedDensity.clear();
        failedPaint.clear();
    }

    @Override
    public void close() {
        for (RenderTarget target : targets.values()) {
            RecoverableRenderTarget.destroy(target);
        }
        for (RigPanel panel : RigPanel.values()) {
            GraphicsSettingsHolder.hologramReloads().removed(panel.ordinal());
        }
        targets.clear();
        invalidate();
    }
}
