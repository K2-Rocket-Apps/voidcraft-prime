package dev.voidcraft.adapter.fabric.client.tractor.look;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexBuffer;
import dev.voidcraft.adapter.fabric.client.render.EvenNoise;
import dev.voidcraft.adapter.fabric.client.render.LightLayer;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorShaders.Part;
import java.io.IOException;
import java.util.List;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL32;

/**
 * Draws tractor beams and the motes in them into the {@link LightLayer}, which lays them over the world with the
 * shields' and the engines' light. Nothing is copied or drawn on a frame without a beam. Render thread only.
 */
final class BeamPainter {

    /** How many motes the film gives one beam. */
    static final int MOTES = 900;

    private static VertexBuffer box;
    private static VertexBuffer motes;

    private BeamPainter() {
    }

    /**
     * One piece of a beam in this view.
     *
     * @param from the middle of its emitter, from the camera, metres
     * @param to the middle of its grip, from the camera, metres
     * @param width how wide it is
     * @param piece what it looks like now
     * @param seed sets it apart from the beam beside it
     */
    record Drawn(Vector3d from, Vector3d to, BeamFilm.Width width, BeamFilm.Piece piece, float seed) {

        /** How near the camera comes to it. */
        double near() {
            Vector3d axis = new Vector3d(to).sub(from);
            double along = Math.max(0.0, Math.min(1.0, -from.dot(axis) / Math.max(1e-6, axis.lengthSquared())));
            return axis.mul(along).add(from).length();
        }
    }

    /**
     * @param pose the camera's pose
     * @param look which way the camera looks, unit
     * @param up which way is up on its screen, unit
     * @param beams the beams in view
     * @param seconds the clock of the flow, standing for a viewer who wants less motion
     * @param calm no shaking and no flicker
     * @param dust how many of the motes to draw, 0 to 1
     * @param emitters the emitters in view
     */
    static void draw(Matrix4f pose, Vector3f look, Vector3f up, List<Drawn> beams, float seconds, boolean calm,
            float dust, List<EmitterPainter.Drawn> emitters) {
        LightLayer layer = LightLayer.now();
        boolean taken = false;
        boolean lighting = false;
        try {
            taken = layer.take();
            if (!taken) {
                throw new IllegalStateException("the depth of the picture cannot be copied");
            }
            Matrix4f view = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(pose);
            Matrix4f projection = RenderSystem.getProjectionMatrix();
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            lighting = true;
            layer.light(TractorShaders.get(Part.BLUR), TractorShaders.get(Part.GLOW), TractorShaders::failed);
            LightLayer.blend(GlStateManager.DestFactor.ONE);
            // The far side of each box is drawn, so that it is still there with the camera inside it.
            RenderSystem.enableCull();
            GL11.glCullFace(GL11.GL_FRONT);
            GL11.glEnable(GL32.GL_DEPTH_CLAMP);
            ShaderInstance beam = shader(Part.BEAM, layer, seconds);
            beam.setSampler("Noise", EvenNoise.id());
            beam.safeGetUniform("Look").set(look.x, look.y, look.z);
            for (Drawn one : beams) {
                place(beam, one, BeamFilm.looks(beams.size(), one.near()), calm);
                box().bind();
                box().drawWithShader(view, projection, beam);
            }
            GL11.glCullFace(GL11.GL_BACK);
            GL11.glDisable(GL32.GL_DEPTH_CLAMP);
            RenderSystem.disableCull();
            ShaderInstance mote = shader(Part.MOTE, layer, seconds);
            Vector3f right = new Vector3f(look).cross(up).normalize();
            mote.safeGetUniform("Right").set(right.x, right.y, right.z);
            mote.safeGetUniform("Up").set(up.x, up.y, up.z);
            for (Drawn one : beams) {
                float many = (float) (MOTES * dust * share(beams.size(), one.near()));
                if (many < 1.0f || one.piece().motes() < 0.01) {
                    continue;
                }
                place(mote, one, 0, calm);
                float size = (float) Math.min(1.0, one.width().grip() / 7.6 * 0.7 + 0.3);
                mote.safeGetUniform("Many").set(many, size, (float) (one.piece().motes() * one.piece().power()));
                motes().bind();
                motes().drawWithShader(view, projection, mote);
            }
            if (!emitters.isEmpty()) {
                EmitterPainter.light(layer, view, emitters, seconds, new Vector3d(right), new Vector3d(up));
            }
        } catch (RuntimeException | LinkageError | IOException failure) {
            if (lighting) {
                layer.drop();
            }
            TractorShaders.failed(failure);
        } finally {
            VertexBuffer.unbind();
            LightLayer.done();
            GL11.glCullFace(GL11.GL_BACK);
            GL11.glDisable(GL32.GL_DEPTH_CLAMP);
            if (taken) {
                layer.world();
            }
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
        }
    }

    /** Motes are less than a pixel far off, and many beams share what one may have. */
    private static double share(int beams, double metres) {
        return Math.min(1.0, 4.0 / beams) * Math.max(0.0, Math.min(1.0, (320.0 - metres) / 200.0));
    }

    private static ShaderInstance shader(Part part, LightLayer layer, float seconds) {
        ShaderInstance shader = TractorShaders.get(part);
        shader.setSampler("Depth", layer.depth());
        shader.safeGetUniform("Screen").set((float) layer.width(), (float) layer.height());
        shader.safeGetUniform("Time").set(seconds);
        return shader;
    }

    private static void place(ShaderInstance shader, Drawn one, int looks, boolean calm) {
        BeamFilm.Piece piece = one.piece();
        float grip = (float) one.width().grip();
        Vector3d axis = new Vector3d(one.to()).sub(one.from());
        double length = axis.length();
        Vector3d bow = axis.div(length).cross(0.0, 1.0, 0.0);
        bow = bow.lengthSquared() < 1e-6 ? new Vector3d(1.0, 0.0, 0.0) : bow.normalize();
        // Beams beside one another bow apart.
        bow.mul(piece.bow() * length * (one.seed() % 2.0f < 1.0f ? 1.0 : -1.0));
        float strain = (float) piece.strain();
        float reach = (float) (one.width().reach(length, strain) + bow.length());
        shader.safeGetUniform("From").set((float) one.from().x, (float) one.from().y, (float) one.from().z);
        shader.safeGetUniform("To").set((float) one.to().x, (float) one.to().y, (float) one.to().z);
        shader.safeGetUniform("Shape").set((float) one.width().emitter(), grip, reach, looks);
        shader.safeGetUniform("State").set((float) piece.power(), strain, (float) piece.way(), one.seed());
        shader.safeGetUniform("Reach").set((float) piece.from(), (float) piece.to(), (float) piece.front(),
                calm ? 1.0f : 0.0f);
        shader.safeGetUniform("Bow").set((float) bow.x, (float) bow.y, (float) bow.z);
    }

    private static VertexBuffer box() {
        if (box == null) {
            box = LightLayer.triangles(BeamMeshes.box());
        }
        return box;
    }

    private static VertexBuffer motes() {
        if (motes == null) {
            motes = LightLayer.triangles(BeamMeshes.squares(MOTES));
        }
        return motes;
    }
}
