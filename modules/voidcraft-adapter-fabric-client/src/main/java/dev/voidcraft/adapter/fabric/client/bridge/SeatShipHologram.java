package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.voidcraft.model.space.BlockRegion;
import java.util.Optional;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

/**
 * The seat rig's own-ship hologram (ADR-0130 D4): the same hull the Master Systems Display draws (ADR-0084), from the
 * same kept {@link ShipHologram} and its vertex buffers, drawn in the world as a miniature of the ship standing in her
 * own cockpit.
 *
 * <p>The miniature keeps the ship's own axes, so from the pilot's seat it points the way she points and rolls with
 * her. Its matrix is built in double, from the mesh's cells to the ship's block space ({@code anchor}, {@code scale}),
 * through the client's ship transform to the world, and relative to the camera, before anything is cast to float.
 *
 * <p>It is drawn with vanilla's position-colour shader, additive, tested against the world's depth and writing none:
 * light that adds to what is behind it, hidden by a bulkhead between it and the eye, needing no sort. That is the path
 * every renderer takes, Iris's included; the MSD's own hull shaders work in GUI pixels and are not used here.
 */
public final class SeatShipHologram {

    private static final Matrix4f IDENTITY = new Matrix4f();

    private SeatShipHologram() {
    }

    /**
     * Moves the kept hologram on by a frame and draws it, if it has a mesh yet.
     *
     * @param level the client level
     * @param shipId the ship's id
     * @param shipToWorld the client's render transform for her
     * @param cameraX the camera's world x
     * @param cameraY the camera's world y
     * @param cameraZ the camera's world z
     * @param view the camera's rotation, as the world pass's pose stack holds it
     * @param projection the world's projection
     * @param anchor where the miniature's keel stands, ship block space
     * @param lengthMetres the miniature's longest side
     * @param alpha how bright it is drawn
     * @param assembled how much of it has risen, 0 to 1, bottom up
     * @return whether a hull was drawn
     */
    public static boolean draw(ClientLevel level, long shipId, Matrix4dc shipToWorld, double cameraX, double cameraY,
            double cameraZ, Matrix4f view, Matrix4f projection, double[] anchor, double lengthMetres, float alpha,
            double assembled) {
        ShipHologram hologram = ShipHologram.of(shipId);
        hologram.update(level);
        Optional<HologramBuffers> mesh = hologram.mesh();
        BlockRegion extent = hologram.extent();
        if (mesh.isEmpty() || extent == null || alpha <= 0.01f || assembled <= 0.0) {
            return false;
        }
        double sizeX = extent.max().x() - extent.min().x() + 1.0;
        double sizeY = extent.max().y() - extent.min().y() + 1.0;
        double sizeZ = extent.max().z() - extent.min().z() + 1.0;
        double scale = lengthMetres / Math.max(sizeX, Math.max(sizeY, sizeZ));
        double centreX = (extent.min().x() + extent.max().x() + 1.0) / 2.0;
        double centreZ = (extent.min().z() + extent.max().z() + 1.0) / 2.0;
        HologramBuffers buffers = mesh.get();
        Matrix4d model = new Matrix4d()
                .translate(-cameraX, -cameraY, -cameraZ)
                .mul(shipToWorld)
                .translate(anchor[0], anchor[1], anchor[2])
                .scale(scale, scale * Math.min(1.0, assembled), scale)
                .translate(buffers.origin().x() - centreX, buffers.origin().y() - extent.min().y(),
                        buffers.origin().z() - centreZ);
        Matrix4f modelView = new Matrix4f(view).mul(new Matrix4f(model));
        ShaderInstance shader = GameRenderer.getPositionColorShader();
        if (shader == null) {
            return false;
        }
        if (shader.MODEL_VIEW_MATRIX != null) {
            shader.MODEL_VIEW_MATRIX.set(modelView);
        }
        if (shader.PROJECTION_MATRIX != null) {
            shader.PROJECTION_MATRIX.set(projection);
        }
        if (shader.COLOR_MODULATOR != null) {
            shader.COLOR_MODULATOR.set(0.55f, 0.95f, 1.0f, alpha);
        }
        shader.apply();
        try {
            RenderSystem.disableCull();
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(false);
            RenderSystem.enableBlend();
            RenderSystem.blendEquation(GL14.GL_FUNC_ADD);
            RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
            buffers.drawFaces();
        } finally {
            shader.clear();
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
            if (shader.MODEL_VIEW_MATRIX != null) {
                shader.MODEL_VIEW_MATRIX.set(IDENTITY);
            }
        }
        return true;
    }
}
