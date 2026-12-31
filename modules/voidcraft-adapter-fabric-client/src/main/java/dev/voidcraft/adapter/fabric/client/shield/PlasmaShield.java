package dev.voidcraft.adapter.fabric.client.shield;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.render.LightLayer;
import dev.voidcraft.adapter.fabric.client.shield.ShieldPlasmaShaders.Part;
import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldHitSource;
import java.util.List;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL32;

/**
 * Draws the Plasma shield, which behaves as the skin of a star does: a hit dents it and sends a wave round the ship,
 * heats it until it comes apart into threads, throws arcs and sparks off it and lights the hull below. When it falls it
 * cracks and breaks into plates that burn out, and when it returns they fly in and lock.
 *
 * <p>In order: the light of the hits on the world, from the picture's own depth; what is behind the skin, bent by its
 * dents; then the shield's light, into a layer of its own that can hold more than white, which is blurred twice for its
 * glow and laid over the picture. The light layer has no depth of its own: every shader drops what the copied depth
 * says is hidden, and thins what comes close to it.
 *
 * <p>Nothing is copied or drawn on a frame with no shield lit. Render thread only.
 */
final class PlasmaShield {

    private static VertexBuffer skin;
    private static VertexBuffer flares;
    private static VertexBuffer sparks;
    private static VertexBuffer plates;

    private PlasmaShield() {
    }

    /**
     * One lit bubble.
     *
     * @param shipToWorld her render transform
     * @param shape her bubble
     * @param hits her live events, from {@link PlasmaEvents}
     * @param ground the top of the ground she rests on, world y, or negative infinity
     */
    record Bubble(Matrix4dc shipToWorld, ShieldBubbleShape shape, List<Matrix4f> hits, double ground) {
    }

    /**
     * How a viewer wants it.
     *
     * @param seconds the clock of its patterns
     * @param still less motion: the skin lies flat, nothing flies
     * @param calm less flashing: no flicker, and the brightest instant is left out
     * @param flashes the most hits that throw arcs and sparks
     */
    record Style(float seconds, boolean still, boolean calm, int flashes) {
    }

    /**
     * Draws this frame's bubbles.
     *
     * @param pose the camera's pose
     * @param camera where the camera is, world
     * @param bubbles the bubbles, nearest first, each with something to show
     * @param style how the viewer wants it
     * @return whether it drew; false when the depth cannot be read or something failed, and the caller draws Legacy
     */
    static boolean draw(Matrix4f pose, Vector3d camera, List<Bubble> bubbles, Style style) {
        LightLayer layer = LightLayer.now();
        boolean taken = false;
        boolean lighting = false;
        try {
            taken = layer.take();
            if (!taken) {
                return false;
            }
            Matrix4f view = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(pose);
            Pass pass = new Pass(layer, view, RenderSystem.getProjectionMatrix(), camera, style);
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            GL11.glEnable(GL32.GL_DEPTH_CLAMP);
            // Bent first: what it bends is the world before any light falls on it, and would wipe that light off.
            for (Bubble bubble : bubbles) {
                LightLayer.blend(GlStateManager.DestFactor.ZERO);
                skin(pass, Part.LENS, bubble);
            }
            Matrix4f back = new Matrix4f(pass.projection()).mul(view).invert();
            for (Bubble bubble : bubbles) {
                if (bubble.hits().stream().anyMatch(PlasmaShield::shines)) {
                    LightLayer.blend(GlStateManager.DestFactor.ONE);
                    ShaderInstance light = pass.shader(Part.LIGHT, bubble);
                    light.safeGetUniform("Back").set(back);
                    events(light, bubble);
                    LightLayer.screen(light);
                }
            }
            lighting = true;
            layer.light(ShieldPlasmaShaders.get(Part.BLUR), ShieldPlasmaShaders.get(Part.GLOW),
                    ShieldPlasmaShaders::failed);
            int left = style.flashes();
            for (Bubble bubble : bubbles) {
                skin(pass, Part.PLASMA, bubble);
                left = parts(pass, bubble, left);
            }
            return true;
        } catch (RuntimeException | LinkageError failure) {
            if (lighting) {
                // What was half drawn into the light is not laid over; the caller draws in its place.
                layer.drop();
            }
            ShieldPlasmaShaders.failed(failure);
            return false;
        } finally {
            VertexBuffer.unbind();
            LightLayer.done();
            GL11.glDisable(GL32.GL_DEPTH_CLAMP);
            RenderSystem.enableDepthTest();
            if (taken) {
                layer.world();
            }
        }
    }

    /** One view's draw. */
    private record Pass(LightLayer layer, Matrix4f view, Matrix4f projection, Vector3d camera, Style style) {

        /** A part's shader with everything about the view and this ship set. */
        ShaderInstance shader(Part part, Bubble bubble) {
            ShaderInstance shader = ShieldPlasmaShaders.get(part);
            shader.setSampler("Scene", layer.scene());
            shader.setSampler("Depth", layer.depth());
            shader.safeGetUniform("Screen").set((float) layer.width(), (float) layer.height());
            shader.safeGetUniform("Time").set(style.seconds());
            shader.safeGetUniform("Still").set(style.still() ? 1.0f : 0.0f);
            shader.safeGetUniform("Calm").set(style.calm() ? 1.0f : 0.0f);
            shader.safeGetUniform("Lens").set(part == Part.LENS ? 1.0f : 0.0f);
            ShieldBubbleShape shape = bubble.shape();
            Matrix4dc place = bubble.shipToWorld();
            vector(shader, "Center", place.transformPosition(
                    new Vector3d(shape.centre().x(), shape.centre().y(), shape.centre().z())).sub(camera));
            vector(shader, "AxisX", place.transformDirection(new Vector3d(shape.radii().x(), 0, 0)));
            vector(shader, "AxisY", place.transformDirection(new Vector3d(0, shape.radii().y(), 0)));
            vector(shader, "AxisZ", place.transformDirection(new Vector3d(0, 0, shape.radii().z())));
            shader.safeGetUniform("Radii").set((float) shape.radii().x(), (float) shape.radii().y(),
                    (float) shape.radii().z());
            shader.safeGetUniform("Girth").set((float) PlasmaEvents.girth(shape));
            shader.safeGetUniform("Ground").set((float) Math.max(-1.0e6, bubble.ground() - camera.y));
            return shader;
        }

        void mesh(VertexBuffer mesh, ShaderInstance shader) {
            mesh.bind();
            mesh.drawWithShader(view, projection, shader);
        }
    }

    private static void events(ShaderInstance shader, Bubble bubble) {
        int count = Math.min(PlasmaEvents.MOST, bubble.hits().size());
        shader.safeGetUniform("Count").set((float) count);
        for (int i = 0; i < count; i++) {
            shader.safeGetUniform("Hit" + i).set(bubble.hits().get(i));
        }
    }

    private static void skin(Pass pass, Part part, Bubble bubble) {
        ShaderInstance shader = pass.shader(part, bubble);
        events(shader, bubble);
        if (skin == null) {
            skin = LightLayer.triangles(PlasmaMeshes.skin());
        }
        pass.mesh(skin, shader);
    }

    /** The plates of a fall or a recovery, and the arcs and sparks of as many hits as are left to give them. */
    private static int parts(Pass pass, Bubble bubble, int left) {
        for (Matrix4f hit : bubble.hits()) {
            float kind = hit.m03();
            if (kind == 1.0f || kind == 2.0f) {
                if (plates == null) {
                    plates = plates();
                }
                one(pass, Part.SHARD, bubble, hit, plates);
            } else if (kind == 0.0f && left > 0 && !pass.style().still() && above(bubble, hit)) {
                left--;
                if (flares == null) {
                    flares = LightLayer.triangles(PlasmaMeshes.flares());
                    sparks = LightLayer.triangles(PlasmaMeshes.sparks());
                }
                one(pass, Part.FLARE, bubble, hit, flares);
                one(pass, Part.SPARK, bubble, hit, sparks);
            }
        }
        return left;
    }

    private static void one(Pass pass, Part part, Bubble bubble, Matrix4f hit, VertexBuffer mesh) {
        ShaderInstance shader = pass.shader(part, bubble);
        shader.safeGetUniform("Hit").set(hit);
        pass.mesh(mesh, shader);
    }

    private static boolean above(Bubble bubble, Matrix4f hit) {
        ShieldBubbleShape shape = bubble.shape();
        return bubble.shipToWorld().transformPosition(new Vector3d(
                shape.centre().x() + shape.radii().x() * hit.m00(),
                shape.centre().y() + shape.radii().y() * hit.m01(),
                shape.centre().z() + shape.radii().z() * hit.m02())).y >= bubble.ground();
    }

    /** Whether an event throws light worth a pass over the whole picture. */
    private static boolean shines(Matrix4f hit) {
        boolean drawn = (int) hit.m23() == ShieldHitSource.NULLSTAR.wireId();
        double age = Math.max(0.0, hit.m10() - (drawn ? PlasmaEvents.DRAWN_SECONDS : 0.0));
        return hit.m03() == 0.0f ? hit.m12() * Math.exp(-2.6 * age) + hit.m13() > 0.03
                : hit.m03() == 1.0f && hit.m10() < 2.0f;
    }

    private static void vector(ShaderInstance shader, String name, Vector3d v) {
        shader.safeGetUniform(name).set((float) v.x, (float) v.y, (float) v.z);
    }

    private static VertexBuffer plates() {
        List<PlasmaMeshes.Corner> corners = PlasmaMeshes.plates();
        BufferBuilder buffer = new BufferBuilder(
                corners.size() * DefaultVertexFormat.POSITION_TEX_COLOR_NORMAL.getVertexSize());
        buffer.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_TEX_COLOR_NORMAL);
        for (PlasmaMeshes.Corner corner : corners) {
            buffer.vertex(corner.at().x, corner.at().y, corner.at().z)
                    .uv(corner.inward(), corner.chance())
                    .color(255, 255, 255, 255)
                    .normal((float) corner.middle().x, (float) corner.middle().y, (float) corner.middle().z)
                    .endVertex();
        }
        return LightLayer.upload(buffer);
    }
}
