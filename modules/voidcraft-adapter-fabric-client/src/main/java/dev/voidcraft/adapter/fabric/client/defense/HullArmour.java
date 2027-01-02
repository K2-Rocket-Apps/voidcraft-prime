package dev.voidcraft.adapter.fabric.client.defense;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexBuffer;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.defense.HullSkinShader.Part;
import dev.voidcraft.adapter.fabric.client.render.EvenNoise;
import dev.voidcraft.adapter.fabric.client.render.LightLayer;
import dev.voidcraft.client.hullfield.HullArmourLook;
import dev.voidcraft.client.hullfield.HullSkin;
import dev.voidcraft.client.hullfield.HullSkinLook;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Vector3d;

/**
 * Draws ADR-0148's polarization as charged armour: her own blocks turned to metal plates, then the light that gives off
 * and the sparks hits knock out of it, into the light our shields, engines and beams share ({@link LightLayer}). Each
 * ship is two draw calls, and only uniforms change between frames. Render thread only.
 */
final class HullArmour {

    /** The most hits whose sparks are drawn a frame, the newest. */
    static final int MOST_SPARKS = 12;
    private static final int SPARKS_A_HIT = 96;
    private static final double TICKS_A_SECOND = 20.0;

    private static VertexBuffer streaks;

    private HullArmour() {
    }

    /**
     * One ship's polarization and moments to draw this frame.
     *
     * @param mesh her skin on the card
     * @param skin her skin
     * @param toWorld from the shipyard to the world
     * @param polarization where she is polarized, null when nothing of it is drawn
     * @param sections how her sections look
     * @param near how much of the idle look her distance leaves
     * @param bare whether she herself is not in the picture, hidden by a cloak or a ghost
     * @param ripples the marks hits leave on her
     */
    record Job(HullSkinMesh mesh, HullSkin skin, Matrix4dc toWorld, HullSkinLook.Polarization polarization,
            HullArmourLook.Sections sections, double near, boolean bare, List<HullSkinLook.Ripple> ripples) {
    }

    /**
     * The sparks of one hit.
     *
     * @param at where, in the world
     * @param out out of the plating, in the world, one long
     * @param age its age, in ticks
     * @param size how big the hit is
     * @param seed its own number, 0 to 1
     */
    record Sparks(Vector3d at, Vector3d out, double age, double size, double seed) {
    }

    /** What was drawn, for the profile. */
    record Drawn(long faces, long draws) {
    }

    /**
     * Draws every ship's. Leaves the world bound with depth testing on, whatever happened.
     *
     * @param pose the camera's turn
     * @param eye where the camera is
     * @param now the client time, in ticks
     * @param jobs the ships
     * @param sparks the hits that throw sparks
     * @return what was drawn, null when the world's depth could not be had: nothing is drawn then
     */
    static Drawn draw(Matrix4f pose, Vector3d eye, double now, List<Job> jobs, List<Sparks> sparks) {
        LightLayer layer = LightLayer.now();
        boolean taken = layer.take();
        if (!taken) {
            return null;
        }
        boolean lit = false;
        boolean whole = false;
        long faces = 0;
        long draws = 0;
        RenderSystem.disableDepthTest();
        try {
            LightLayer.blend(GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
            for (Job job : jobs) {
                if (!job.bare()) {
                    int drawn = skin(HullSkinShader.get(Part.PLATE), 0.0f, layer, pose, eye, now, job);
                    faces += (long) drawn * job.mesh().faces();
                    draws += drawn;
                }
            }
            lit = true;
            layer.light(HullSkinShader.get(Part.BLUR), HullSkinShader.get(Part.GLOW), HullSkinShader::failed);
            for (Job job : jobs) {
                int drawn = skin(HullSkinShader.get(Part.LIGHT), 1.0f, layer, pose, eye, now, job);
                faces += (long) drawn * job.mesh().faces();
                draws += drawn;
            }
            if (!AccessibilityHolder.get().motionReduced()) {
                for (Sparks hit : newest(sparks)) {
                    sparks(layer, pose, eye, hit);
                    draws++;
                }
            }
            whole = true;
        } finally {
            if (lit && !whole) {
                layer.drop();
            }
            VertexBuffer.unbind();
            LightLayer.done();
            layer.world();
            RenderSystem.enableDepthTest();
        }
        return new Drawn(faces, draws);
    }

    /** The {@value #MOST_SPARKS} newest of these, or all. */
    static List<Sparks> newest(List<Sparks> sparks) {
        return sparks.stream().sorted(Comparator.comparingDouble(Sparks::age)).limit(MOST_SPARKS).toList();
    }

    /** One of a ship's two passes; returns its draw calls. */
    private static int skin(ShaderInstance shader, float pass, LightLayer layer, Matrix4f pose, Vector3d eye,
            double now, Job job) {
        HullSkin skin = job.skin();
        int ox = skin.originX();
        int oy = skin.originY();
        int oz = skin.originZ();
        // Camera-relative in double first: the shipyard puts her millions of blocks out, past what a float holds.
        Matrix4d model = new Matrix4d().translation(-eye.x, -eye.y, -eye.z).mul(job.toWorld()).translate(ox, oy, oz);
        Matrix4f projection = RenderSystem.getProjectionMatrix();
        Matrix4d back = new Matrix4d(projection).mul(new Matrix4d(pose)).mul(model).invert();
        Vector3d from = model.invert(new Matrix4d()).transformPosition(new Vector3d());
        HullSkinLook.Polarization polarization = job.polarization();
        boolean still = AccessibilityHolder.get().motionReduced();
        shader.safeGetUniform("ModelViewMat").set(new Matrix4f(pose).mul(new Matrix4f(model)));
        shader.safeGetUniform("ProjMat").set(projection);
        shader.safeGetUniform("Back").set(new Matrix4f(back));
        shader.safeGetUniform("Eye").set((float) from.x, (float) from.y, (float) from.z);
        shader.safeGetUniform("Anchor").set((float) HullArmourLook.anchor(ox), (float) HullArmourLook.anchor(oy),
                (float) HullArmourLook.anchor(oz));
        shader.safeGetUniform("Layer").set(pass);
        shader.safeGetUniform("Screen").set((float) layer.width(), (float) layer.height());
        shader.safeGetUniform("Time").set(still ? 0.0f
                : (float) (now % HullFieldRenderer.LOOK_PERIOD / TICKS_A_SECOND));
        shader.safeGetUniform("Fade").set(polarization == null ? 0.0f : (float) polarization.fade());
        shader.safeGetUniform("Near").set((float) job.near());
        shader.safeGetUniform("Calm").set(AccessibilityHolder.get().flashReduced() ? 1.0f : 0.0f);
        shader.safeGetUniform("Still").set(still ? 1.0f : 0.0f);
        shader.safeGetUniform("Day").set(LightLayer.day());
        shader.safeGetUniform("Bare").set(job.bare() ? 1.0f : 0.0f);
        shader.setSampler("Scene", layer.scene());
        shader.setSampler("Depth", layer.depth());
        shader.setSampler("Noise", EvenNoise.id());
        List<HullSkinLook.Ripple> ripples = job.ripples();
        int batches = Math.max(polarization != null ? 1 : 0,
                (ripples.size() + HullSkinShader.MAX_RIPPLES - 1) / HullSkinShader.MAX_RIPPLES);
        try {
            shader.apply();
            HullSkinShader.Locations at = HullSkinShader.locations(shader);
            polarized(at, job, ox, oy, oz);
            for (int batch = 0; batch < batches; batch++) {
                if (batch == 1) {
                    // Every further batch adds only its hits: the polarization is already in the frame.
                    shader.safeGetUniform("Fade").set(0.0f);
                    shader.apply();
                }
                hits(at, ripples, batch * HullSkinShader.MAX_RIPPLES, ox, oy, oz);
                job.mesh().draw();
            }
        } finally {
            shader.clear();
        }
        return batches;
    }

    private static void polarized(HullSkinShader.Locations at, Job job, int ox, int oy, int oz) {
        HullSkinLook.Polarization polarization = job.polarization();
        if (polarization == null) {
            HullSkinShader.setInt(at.emitterCount(), 0);
            return;
        }
        HullSkin.Emitter[] emitters = polarization.emitters();
        float[] cells = new float[emitters.length * 4];
        float[] fronts = new float[HullSkinShader.MAX_EMITTERS];
        for (int e = 0; e < emitters.length; e++) {
            cells[e * 4] = emitters[e].x() - ox;
            cells[e * 4 + 1] = emitters[e].y() - oy;
            cells[e * 4 + 2] = emitters[e].z() - oz;
            cells[e * 4 + 3] = emitters[e].radius() == HullSkin.UNLIMITED ? -1.0f : emitters[e].radius();
            fronts[e] = (float) polarization.fronts()[e];
        }
        HullSkinShader.setInt(at.emitterCount(), emitters.length);
        HullSkinShader.setVec4(at.emitters(), cells, emitters.length);
        HullSkinShader.setVec4(at.fronts(), fronts, (emitters.length + 3) / 4);
        HullSkinShader.setFloats(at.charge(), job.sections().charge());
        HullSkinShader.setFloats(at.worn(), job.sections().worn());
        HullSkinShader.setFloats(at.failing(), job.sections().failing());
    }

    private static void hits(HullSkinShader.Locations at, List<HullSkinLook.Ripple> ripples, int from, int ox, int oy,
            int oz) {
        int count = Math.max(0, Math.min(HullSkinShader.MAX_RIPPLES, ripples.size() - from));
        float[] a = new float[count * 4];
        float[] b = new float[count * 4];
        float[] c = new float[count * 4];
        for (int r = 0; r < count; r++) {
            HullSkinLook.Ripple ripple = ripples.get(from + r);
            a[r * 4] = (float) (ripple.x() - ox);
            a[r * 4 + 1] = (float) (ripple.y() - oy);
            a[r * 4 + 2] = (float) (ripple.z() - oz);
            a[r * 4 + 3] = (float) ripple.age();
            b[r * 4] = ((ripple.rgb() >> 16) & 0xFF) / 255.0f;
            b[r * 4 + 1] = ((ripple.rgb() >> 8) & 0xFF) / 255.0f;
            b[r * 4 + 2] = (ripple.rgb() & 0xFF) / 255.0f;
            // A ring's strength is the CPU path's peak alpha; here the light itself says how bright a hit is.
            b[r * 4 + 3] = ripple.ring() ? 1.0f : (float) ripple.strength();
            c[r * 4] = ripple.ring() ? 1.0f : 0.0f;
            c[r * 4 + 1] = (float) ripple.reach();
            c[r * 4 + 2] = (float) ripple.fade();
            c[r * 4 + 3] = (float) ripple.size();
        }
        HullSkinShader.setInt(at.rippleCount(), count);
        HullSkinShader.setVec4(at.rippleA(), a, count);
        HullSkinShader.setVec4(at.rippleB(), b, count);
        HullSkinShader.setVec4(at.rippleC(), c, count);
    }

    private static void sparks(LightLayer layer, Matrix4f pose, Vector3d eye, Sparks hit) {
        ShaderInstance shader = HullSkinShader.get(Part.SPARK);
        Matrix4f projection = RenderSystem.getProjectionMatrix();
        shader.safeGetUniform("At").set((float) (hit.at().x - eye.x), (float) (hit.at().y - eye.y),
                (float) (hit.at().z - eye.z));
        shader.safeGetUniform("Out").set((float) hit.out().x, (float) hit.out().y, (float) hit.out().z);
        shader.safeGetUniform("Age").set((float) hit.age());
        shader.safeGetUniform("Size").set((float) hit.size());
        shader.safeGetUniform("Seed").set((float) hit.seed());
        shader.safeGetUniform("Dot").set(2.0f / (projection.m11() * layer.height()));
        shader.safeGetUniform("Screen").set((float) layer.width(), (float) layer.height());
        shader.setSampler("Depth", layer.depth());
        if (streaks == null) {
            streaks = LightLayer.triangles(streaks());
        }
        streaks.bind();
        streaks.drawWithShader(pose, projection, shader);
    }

    /** Two triangles a spark: which one it is, which side of the streak, which end. */
    private static float[] streaks() {
        float[][] corners = {{-1, 0}, {1, 0}, {1, 1}, {1, 1}, {-1, 1}, {-1, 0}};
        float[] out = new float[SPARKS_A_HIT * corners.length * 3];
        int at = 0;
        for (int spark = 0; spark < SPARKS_A_HIT; spark++) {
            for (float[] corner : corners) {
                out[at++] = spark;
                out[at++] = corner[0];
                out[at++] = corner[1];
            }
        }
        return out;
    }
}
