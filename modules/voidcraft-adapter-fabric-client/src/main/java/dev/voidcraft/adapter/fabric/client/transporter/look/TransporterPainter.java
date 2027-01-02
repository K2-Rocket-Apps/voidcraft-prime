package dev.voidcraft.adapter.fabric.client.transporter.look;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexBuffer;
import dev.voidcraft.adapter.fabric.client.render.BeamMeshes;
import dev.voidcraft.adapter.fabric.client.render.EvenNoise;
import dev.voidcraft.adapter.fabric.client.render.LightLayer;
import dev.voidcraft.adapter.fabric.client.transporter.look.TransporterShaders.Part;
import java.util.List;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL32;

/**
 * Draws transporter beams, their motes and their light on the room into the {@link LightLayer} (#1114). Nothing is
 * copied or drawn on a frame without one. Render thread only.
 */
final class TransporterPainter {

    /** How many motes one end of one beam has. */
    static final int MOTES = 420;
    /** How wide the column is, metres from its middle: a pad's petals end at 0.41. */
    static final double RADIUS = 0.56;
    /** How far past its radius any of it is drawn: the shader's own bound. */
    private static final double ROOM = 1.45;
    /** Places looked at along one ray, close by. */
    private static final int LOOKS = 36;

    private static VertexBuffer box;
    private static VertexBuffer motes;
    private static VertexBuffer ball;

    private TransporterPainter() {
    }

    /**
     * One end of one beam in this view.
     *
     * @param feet where the passenger stands, from the camera, metres
     * @param up which way is up there, unit
     * @param high how high the beam reaches
     * @param emitter whether an emitter hangs at its top
     * @param height how tall the passenger is
     * @param seed sets it apart from the beam beside it
     * @param arriving whether it is the end they arrive at
     * @param torn whether its strands are torn: nobody asked for this transport
     * @param day how light the day is there, 0 to 1
     * @param seconds its own clock, standing for a viewer who wants less motion
     * @param pulse how much of the emergency's amber runs through it
     * @param gain how bright all of it is, as the player's settings have it
     * @param strands how much of the strands the settings leave
     * @param picture what it looks like now
     */
    record Drawn(Vector3d feet, Vector3f up, double high, boolean emitter, double height, float seed,
            boolean arriving, boolean torn, float day, float seconds, double pulse, double gain, double strands,
            TransportFilm.Picture picture) {

        /** How near the camera comes to its middle line. */
        double near() {
            double along = Math.max(0.0, Math.min(high, -(feet.x * up.x + feet.y * up.y + feet.z * up.z)));
            return new Vector3d(feet).add(up.x * along, up.y * along, up.z * along).length();
        }
    }

    /**
     * @param pose the camera's pose
     * @param look which way the camera looks, unit
     * @param above which way is up on its screen, unit
     * @param beams the beams in view, the nearest first
     * @param tints the beam's colour, and the emergency's
     * @param calm no flicker and no running waves
     * @param dust how many of the motes to draw, 0 to 1
     */
    static void draw(Matrix4f pose, Vector3f look, Vector3f above, List<Drawn> beams, Tints tints, boolean calm,
            float dust) {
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
            layer.light(TransporterShaders.get(Part.BLUR), TransporterShaders.get(Part.GLOW),
                    TransporterShaders::failed);
            LightLayer.blend(GlStateManager.DestFactor.ONE);
            // The far side of each shape is drawn, so that it is still there with the camera inside it.
            RenderSystem.enableCull();
            GL11.glCullFace(GL11.GL_FRONT);
            GL11.glEnable(GL32.GL_DEPTH_CLAMP);
            ShaderInstance shine = shader(Part.SHINE, layer);
            shine.setSampler("Scene", layer.scene());
            shine.safeGetUniform("Look").set(look.x, look.y, look.z);
            for (Drawn one : beams) {
                shine(shine, one, tints, calm);
                ball().bind();
                ball().drawWithShader(view, projection, shine);
            }
            ShaderInstance column = shader(Part.COLUMN, layer);
            column.setSampler("Noise", EvenNoise.id());
            column.safeGetUniform("Look").set(look.x, look.y, look.z);
            for (Drawn one : beams) {
                column(column, one, tints, looks(beams.size(), one.near()), calm);
                box().bind();
                box().drawWithShader(view, projection, column);
            }
            GL11.glCullFace(GL11.GL_BACK);
            GL11.glDisable(GL32.GL_DEPTH_CLAMP);
            RenderSystem.disableCull();
            ShaderInstance mote = shader(Part.MOTE, layer);
            Vector3f right = new Vector3f(look).cross(above).normalize();
            mote.safeGetUniform("Right").set(right.x, right.y, right.z);
            mote.safeGetUniform("Above").set(above.x, above.y, above.z);
            for (Drawn one : beams) {
                float many = (float) (MOTES * dust * share(beams.size(), one.near()));
                if (many < 1.0f || one.picture().motes() < 0.01) {
                    continue;
                }
                motes(mote, one, tints, many, calm);
                motes().bind();
                motes().drawWithShader(view, projection, mote);
            }
        } catch (RuntimeException | LinkageError failure) {
            if (lighting) {
                layer.drop();
            }
            TransporterShaders.failed(failure);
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

    /**
     * The passenger's own view: the light round them, over the finished picture.
     *
     * @param strength how strong it is, 0 to 1
     * @param flash how white the transfer is now, 0 to 1
     * @param run which way it streams, 0 to stand
     */
    static void veil(int width, int height, float[] tint, double strength, double flash, float seconds, float run,
            float seed) {
        try {
            ShaderInstance veil = TransporterShaders.get(Part.VEIL);
            veil.setSampler("Noise", EvenNoise.id());
            veil.safeGetUniform("Screen").set((float) width, (float) height);
            veil.safeGetUniform("Time").set(seconds);
            veil.safeGetUniform("Tint").set(tint[0], tint[1], tint[2]);
            veil.safeGetUniform("Veil").set((float) strength, (float) flash, run, seed);
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            LightLayer.blend(GlStateManager.DestFactor.ONE);
            LightLayer.screen(veil);
        } catch (RuntimeException | LinkageError failure) {
            TransporterShaders.failed(failure);
        } finally {
            VertexBuffer.unbind();
            LightLayer.done();
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
        }
    }

    /**
     * The colours of one kind of transport.
     *
     * @param beam the beam's own
     * @param alarm what an emergency's waves are
     */
    record Tints(float[] beam, float[] alarm) {
    }

    /** Fewer places along a ray for many beams and far ones, which cover less of the screen. */
    static int looks(int beams, double metres) {
        double share = Math.min(1.0, 3.0 / beams) * Math.max(0.35, Math.min(1.0, 1.25 - metres / 32.0));
        return (int) Math.max(12, Math.round(LOOKS * share));
    }

    /** Motes are less than a pixel far off, and many beams share what one may have. */
    static double share(int beams, double metres) {
        return Math.min(1.0, 4.0 / beams) * Math.max(0.0, Math.min(1.0, (72.0 - metres) / 48.0));
    }

    private static ShaderInstance shader(Part part, LightLayer layer) {
        ShaderInstance shader = TransporterShaders.get(part);
        shader.setSampler("Depth", layer.depth());
        shader.safeGetUniform("Screen").set((float) layer.width(), (float) layer.height());
        return shader;
    }

    private static void column(ShaderInstance shader, Drawn one, Tints tints, int looks, boolean calm) {
        TransportFilm.Picture now = one.picture();
        double radius = RADIUS * now.width();
        place(shader, one, tints, radius, Math.max(0.28, radius * ROOM), looks);
        shader.safeGetUniform("Time").set(one.seconds());
        shader.safeGetUniform("Light").set((float) (now.power() * one.gain()), (float) now.low(), (float) now.high(),
                (float) (now.thread() * one.gain()));
        wind(shader, one);
        body(shader, one);
        shader.safeGetUniform("Kind").set((float) (now.lens() * one.gain()), one.emitter() ? 1.0f : 0.0f,
                calm ? 1.0f : 0.0f, one.torn() ? 1.0f : 0.0f);
        shader.safeGetUniform("Wave").set(tints.alarm()[0], tints.alarm()[1], tints.alarm()[2], (float) one.pulse());
    }

    private static void motes(ShaderInstance shader, Drawn one, Tints tints, float many, boolean calm) {
        place(shader, one, tints, RADIUS * Math.max(0.35, one.picture().width()), 0.0, 0);
        shader.safeGetUniform("Time").set(one.seconds());
        wind(shader, one);
        body(shader, one);
        shader.safeGetUniform("Many").set(many, (float) (one.picture().motes() * one.gain()),
                (float) one.picture().tick(), calm ? 1.0f : 0.0f);
    }

    private static void shine(ShaderInstance shader, Drawn one, Tints tints, boolean calm) {
        TransportFilm.Picture now = one.picture();
        double reach = one.high() * 0.5 + 5.0;
        place(shader, one, tints, RADIUS * Math.min(1.0, now.width()), reach, 1.9f);
        shader.safeGetUniform("Time").set(one.seconds());
        // An emergency's waves light the room in turn with them.
        float wave = calm ? 0.0f : 0.35f * (float) Math.sin(one.seconds() * Math.PI * 4.0);
        float warm = (float) one.pulse() * (0.45f + wave);
        float[] own = tints.beam();
        float[] alarm = tints.alarm();
        shader.safeGetUniform("Tint").set(own[0] + (alarm[0] - own[0]) * warm, own[1] + (alarm[1] - own[1]) * warm,
                own[2] + (alarm[2] - own[2]) * warm);
        shader.safeGetUniform("Lamp").set((float) (now.lamp() * one.gain()), (float) now.ring(),
                (float) (now.ringLight() * one.gain()), calm ? 1.0f : 0.0f);
        shader.safeGetUniform("Body").set((float) one.height(), (float) (now.outline() * one.gain()),
                (float) now.low(), (float) now.high());
    }

    private static void place(ShaderInstance shader, Drawn one, Tints tints, double radius, double reach, float last) {
        shader.safeGetUniform("Day").set(one.day());
        shader.safeGetUniform("Feet").set((float) one.feet().x, (float) one.feet().y, (float) one.feet().z);
        shader.safeGetUniform("Up").set(one.up().x, one.up().y, one.up().z);
        shader.safeGetUniform("Shape").set((float) one.high(), (float) radius, (float) reach, last);
        float[] tint = tints.beam();
        shader.safeGetUniform("Tint").set(tint[0], tint[1], tint[2]);
    }

    private static void wind(ShaderInstance shader, Drawn one) {
        TransportFilm.Picture now = one.picture();
        // Leaving, all of it rises; arriving, it comes down.
        shader.safeGetUniform("Wind").set((float) (now.strands() * one.strands()), (float) now.climb(),
                one.arriving() ? -1.0f : 1.0f, one.seed());
    }

    private static void body(ShaderInstance shader, Drawn one) {
        TransportFilm.Picture now = one.picture();
        shader.safeGetUniform("Body").set((float) one.height(), (float) now.gone(),
                (float) (now.band() * one.gain()), one.arriving() ? 1.0f : 0.0f);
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

    private static VertexBuffer ball() {
        if (ball == null) {
            ball = LightLayer.triangles(BeamMeshes.ball(20, 12));
        }
        return ball;
    }
}
