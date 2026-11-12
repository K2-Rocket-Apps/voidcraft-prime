package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexBuffer;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.schematic.DisplayTransition;
import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import dev.voidcraft.client.schematic.SystemsDisplayMode.Overlay;
import dev.voidcraft.client.schematic.hologram.HoloCamera;
import dev.voidcraft.client.schematic.hologram.HologramLook;
import dev.voidcraft.model.space.BlockCell;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

/**
 * Draws the hologram in its own depth, inside the display's GUI (ADR-0084).
 *
 * <p>{@link #begin} points the GPU's viewport at the hologram's viewport and clears the depth there
 * only — the scissor the display set stays on, so nothing is drawn or cleared outside it. The hull is
 * then drawn twice from its vertex buffers: a depth pre-pass that writes only depth, and a colour pass
 * that keeps only the fragments of the nearest surface, so each pixel shows one plate lit by its normal
 * rather than every plate behind it added together. Its feature edges follow, pulled a hair toward the
 * eye and blended by taking the brighter. Every overlay is drawn after, from marks placed with the same
 * camera: once where the hull is in front of it, dimmed, and once where it is not, in full — so a reactor
 * inside the hull glows through the plate over it, and the far side of the shield bubble passes behind
 * the ship. {@link #end} clears the depth it wrote and puts the viewport and render state back, so the
 * labels, chips and card drawn after are untouched.
 *
 * <p>Every render state a pass depends on is set after its shader is applied, because a core shader's
 * own blend mode is applied then, and set back at {@link #end}. A shader of this display that did not
 * load falls back to vanilla's position-colour shader ({@link HologramShaders}).
 */
final class HologramRenderer implements AutoCloseable {

    /** How much of its light an overlay line keeps behind a hull at full weight. */
    static final double FIELDS_THROUGH_HULL = 0.3;

    /** How much of its light a system's mark keeps behind a hull at full weight. */
    static final double MARKS_THROUGH_HULL = 0.55;

    private static final Matrix4f IDENTITY = new Matrix4f();

    private VertexBuffer fields;
    private VertexBuffer marks;
    private final int[] saved = new int[4];
    private int viewportWidth;
    private int viewportHeight;
    private double guiScale = 1.0;

    /**
     * Points the GPU at the hologram's viewport and clears its depth there.
     *
     * @param viewport the hologram's viewport, GUI pixels; the GUI's scissor must already hold it
     */
    void begin(Rect viewport) {
        RenderSystem.assertOnRenderThread();
        Window window = Minecraft.getInstance().getWindow();
        guiScale = window.getGuiScale();
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, saved);
        int x = (int) Math.round(viewport.x() * guiScale);
        int top = (int) Math.round(viewport.y() * guiScale);
        int right = (int) Math.round(viewport.right() * guiScale);
        int bottom = (int) Math.round(viewport.bottom() * guiScale);
        viewportWidth = Math.max(1, right - x);
        viewportHeight = Math.max(1, bottom - top);
        RenderSystem.viewport(x, window.getHeight() - bottom, viewportWidth, viewportHeight);
        clearDepth();
    }

    /** Clears the depth the hologram wrote and restores the viewport and the GUI's render state. */
    void end() {
        clearDepth();
        RenderSystem.viewport(saved[0], saved[1], saved[2], saved[3]);
        RenderSystem.colorMask(true, true, true, true);
        RenderSystem.depthMask(true);
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.blendEquation(GL14.GL_FUNC_ADD);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
    }

    private static void clearDepth() {
        // A depth clear is masked by the depth write mask: whatever left it off would leave the last
        // frame's hull in the buffer, and every plate behind it would fail the pre-pass.
        RenderSystem.depthMask(true);
        RenderSystem.clearDepth(1.0);
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
    }

    /**
     * Draws the hull: its depth, its lit surface and its feature edges.
     *
     * @param mesh the hull's buffers
     * @param camera the hologram's camera
     * @param view the mode, eased
     * @param accessibility the viewer's accessibility settings
     * @param seconds the display's clock
     * @param height the hull's height, blocks
     * @param cut the deck cut's height in blocks from the hull's lowest, or positive infinity for none
     */
    void drawHull(HologramBuffers mesh, HoloCamera camera, DisplayTransition view, AccessibilityConfig accessibility,
            double seconds, double height, double cut) {
        drawHull(mesh, camera, view, accessibility, seconds, height, cut, NO_VEIL, NO_VEIL_TINT);
    }

    /** No stealth field veils the hull. */
    static final float[] NO_VEIL = {0.0f, 0.0f, 0.0f, 0.0f};
    private static final float[] NO_VEIL_TINT = {0.5f, 1.0f, 0.7f, 0.0f};

    /**
     * Draws the hull veiled by her stealth field (ADR-0158).
     *
     * @param mesh the hull's buffers
     * @param camera the hologram's camera
     * @param view the mode, eased
     * @param accessibility the viewer's accessibility settings
     * @param seconds the display's clock
     * @param height the hull's height, blocks
     * @param cut the deck cut's height in blocks from the hull's lowest, or positive infinity for none
     * @param veil how far, 0 to 1; 1 for the cloak, 0 for camouflage; the ripple; the tearing
     * @param tint camouflage's tint, rgb, and the veil's clock in seconds
     */
    void drawHull(HologramBuffers mesh, HoloCamera camera, DisplayTransition view, AccessibilityConfig accessibility,
            double seconds, double height, double cut, float[] veil, float[] tint) {
        double weight = view.weight(Overlay.HULL);
        if (weight < 0.01) {
            return;
        }
        BlockCell origin = mesh.origin();
        float[] modelView = camera.modelView(origin.x(), origin.y(), origin.z());
        float[] projection = camera.projection();
        boolean still = accessibility.motionReduced();
        float flicker = (float) HologramLook.flicker(seconds, still, accessibility.flashReduced());
        Optional<ShaderInstance> custom = HologramShaders.hull();
        ShaderInstance shader = custom.orElseGet(GameRenderer::getPositionColorShader);
        if (shader == null) {
            return;
        }
        matrix(shader.MODEL_VIEW_MATRIX, modelView);
        matrix(shader.PROJECTION_MATRIX, projection);
        float[] band = HologramLook.band(seconds, still, height, cut);
        if (custom.isPresent()) {
            float[] table = HologramLook.familyTable(view);
            float[] low = new float[16];
            float[] high = new float[16];
            System.arraycopy(table, 0, low, 0, 16);
            System.arraycopy(table, 16, high, 0, 16);
            shader.safeGetUniform("FamilyLow").set(low);
            shader.safeGetUniform("FamilyHigh").set(high);
            shader.safeGetUniform("HoloLight").set(HologramLook.light());
            shader.safeGetUniform("HoloShade").set(HologramLook.shade(seconds, still, guiScale));
            shader.safeGetUniform("HoloBand").set(band);
            shader.safeGetUniform("HoloCut").set(HologramLook.cap());
            shader.safeGetUniform("HoloGrid").set(HologramLook.panelLines(camera.scale() * guiScale,
                    mesh.cellSize()));
            shader.safeGetUniform("HoloVeil").set(veil);
            shader.safeGetUniform("HoloVeilTint").set(tint);
            modulate(shader, 1.0f, 1.0f, 1.0f, flicker);
        } else {
            // Vanilla shading: the vertices' own lit family colours, as bright as the hull is weighted, and
            // dimmed by a stealth field's veil, which only the hologram's own shader can draw.
            modulate(shader, 1.0f, 1.0f, 1.0f, (float) (0.55 * weight * flicker * (1.0 - 0.6 * veil[0])));
        }
        shader.apply();
        try {
            RenderSystem.disableCull();
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            // The depth pre-pass: only the nearest surface will pass the colour pass's test.
            RenderSystem.depthMask(true);
            RenderSystem.colorMask(false, false, false, false);
            RenderSystem.disableBlend();
            mesh.drawFaces();
            // The colour pass, added as light.
            RenderSystem.colorMask(true, true, true, true);
            RenderSystem.depthMask(false);
            RenderSystem.enableBlend();
            RenderSystem.blendEquation(GL14.GL_FUNC_ADD);
            if (custom.isPresent()) {
                RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
            } else {
                RenderSystem.defaultBlendFunc();
            }
            mesh.drawFaces();
        } finally {
            shader.clear();
        }
        drawEdges(mesh, view, modelView, projection, band);
    }

    private void drawEdges(HologramBuffers mesh, DisplayTransition view, float[] modelView, float[] projection,
            float[] band) {
        Optional<ShaderInstance> edgeShader = HologramShaders.edge();
        float[] look = HologramLook.edges(view);
        if (edgeShader.isEmpty() || look[3] < 0.01f || !mesh.hasEdges()) {
            return;
        }
        ShaderInstance shader = edgeShader.get();
        matrix(shader.MODEL_VIEW_MATRIX, modelView);
        matrix(shader.PROJECTION_MATRIX, projection);
        // Half a GUI pixel either side: a line one GUI pixel wide at any scale. It is pulled a sixth of a
        // mesh cell toward the eye, enough to beat the plate it lies on and too little to show through one.
        shader.safeGetUniform("EdgeParams").set(new float[] {(float) (0.5 * guiScale), viewportWidth, viewportHeight,
            0.16f * mesh.cellSize()});
        shader.safeGetUniform("HoloBand").set(band);
        modulate(shader, look[0], look[1], look[2], look[3]);
        shader.apply();
        try {
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(false);
            RenderSystem.colorMask(true, true, true, true);
            RenderSystem.enableBlend();
            RenderSystem.blendFunc(GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE);
            RenderSystem.blendEquation(GL14.GL_MAX);
            mesh.drawEdges();
        } finally {
            RenderSystem.blendEquation(GL14.GL_FUNC_ADD);
            shader.clear();
        }
    }

    /**
     * Draws a batch of overlay marks built with {@link HoloDraw#beginDepth()}: dimmed where the hull is in
     * front of them, in full where it is not.
     *
     * @param batch the batch, finished; null when it was empty
     * @param isMarks whether it is the systems' marks rather than the lines and fields
     * @param camera the hologram's camera
     * @param view the mode, eased: the fainter the hull, the less it hides
     */
    void drawOverlay(BufferBuilder.RenderedBuffer batch, boolean isMarks, HoloCamera camera, DisplayTransition view) {
        if (batch == null) {
            return;
        }
        if (fields == null) {
            fields = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
            marks = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        }
        VertexBuffer buffer = isMarks ? marks : fields;
        ShaderInstance shader = HologramShaders.overlay().orElseGet(GameRenderer::getPositionColorShader);
        buffer.bind();
        try {
            buffer.upload(batch);
            if (shader == null) {
                return;
            }
            Matrix4f projection = new Matrix4f().set(camera.overlayProjection());
            double through = 1.0 - (1.0 - (isMarks ? MARKS_THROUGH_HULL : FIELDS_THROUGH_HULL))
                    * Math.min(1.0, view.weight(Overlay.HULL));
            RenderSystem.disableCull();
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.colorMask(true, true, true, true);
            RenderSystem.enableBlend();
            RenderSystem.blendEquation(GL14.GL_FUNC_ADD);
            // Behind the hull: dimmed by how much of the hull is drawn.
            RenderSystem.depthFunc(GL11.GL_GREATER);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, (float) through);
            buffer.drawWithShader(IDENTITY, projection, shader);
            // In front of it, or where there is none: in full.
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            buffer.drawWithShader(IDENTITY, projection, shader);
        } finally {
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            VertexBuffer.unbind();
        }
    }

    private static void matrix(com.mojang.blaze3d.shaders.Uniform uniform, float[] values) {
        if (uniform != null) {
            uniform.set(values);
        }
    }

    private static void modulate(ShaderInstance shader, float r, float g, float b, float a) {
        if (shader.COLOR_MODULATOR != null) {
            shader.COLOR_MODULATOR.set(r, g, b, a);
        }
    }

    @Override
    public void close() {
        if (fields != null) {
            fields.close();
            marks.close();
            fields = null;
            marks = null;
        }
    }
}
