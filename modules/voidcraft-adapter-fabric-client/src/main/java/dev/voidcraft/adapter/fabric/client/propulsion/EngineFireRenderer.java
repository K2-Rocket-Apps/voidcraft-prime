package dev.voidcraft.adapter.fabric.client.propulsion;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.propulsion.EngineShaders.Part;
import dev.voidcraft.adapter.fabric.client.render.EvenNoise;
import dev.voidcraft.adapter.fabric.client.render.LightLayer;
import dev.voidcraft.client.propulsion.ThrusterTrailHistory;
import dev.voidcraft.client.propulsion.ThrusterWakeGeometry;
import dev.voidcraft.model.propulsion.ThrusterPlumeStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.level.BlockGetter;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL32;

/**
 * Draws engines as fire that can be looked into: each jet is a box the shader walks the eye's way through, adding up
 * the light of the gas it meets. Jets light from the nozzle out, show the shock diamonds of a supersonic exhaust, surge
 * when thrust jumps, heat the throat, go dark at once when cut, cough when damaged, waver what is behind them, light
 * the hull and the ground, and break on whatever they blow against.
 *
 * <p>In order: what is behind the hot gas; the light on the world; then wakes and fire into the {@link LightLayer},
 * which lays them over the world with the shield's. Nothing is copied or drawn on a frame with no engine alight. Render
 * thread only.
 */
final class EngineFireRenderer {

    /** The most jets drawn in one view, the brightest and nearest first. */
    static final int MOST_JETS = 128;
    /** The most jets that light the world. */
    static final int MOST_LAMPS = 16;

    /** What the shader takes a slab of dust for, beside the {@link EngineLook.Act}s. */
    static final int DUST = EngineLook.Act.values().length;
    /** How far out the dust goes, in lengths of the flame. */
    private static final float DUST_WIDTH = 0.9f;

    /**
     * After this many metres the streaks' pattern across the world repeats, so that the camera's place can start over
     * there unseen: every scale of it in the shader is a whole number of sixteenths.
     */
    static final double STREAK_REPEAT = 4096.0;
    /** The same along a streak: the shader's REPEAT. */
    private static final double RUN_REPEAT = 256.0;
    private static final HullShade SHADE = new HullShade();

    private static VertexBuffer box;

    private EngineFireRenderer() {
    }

    /** Forgets the world that was left. */
    static void reset() {
        SHADE.forget();
    }

    /**
     * The ship round an engine, for what her hull keeps of its light.
     *
     * @param ship whose engine it is
     * @param level where her blocks are
     * @param source where its light comes from, in her blocks: a fixed place before the nozzle
     * @param from the same place, from the camera
     * @param turn from the world's directions to hers
     */
    record Hull(long ship, BlockGetter level, Vector3d source, Vector3d from, Quaternionf turn) {
    }

    /**
     * One jet as it is now.
     *
     * @param fire its state
     * @param look its sort of engine
     * @param palette its colours
     * @param mouth the middle of its nozzle, from the camera
     * @param along which way it blows, unit
     * @param wall the way out of what it blows against, unit; anything when there is nothing
     * @param clear how far off that is, metres, or {@link Double#POSITIVE_INFINITY}
     * @param ground the colour of what it blows against
     * @param hull what of her own hull may stand in its light
     */
    record Jet(EngineFires.Fire fire, EngineLook look, ThrusterPlumeStyle.Palette palette, Vector3d mouth,
            Vector3d along, Vector3d wall, double clear, int ground, Hull hull) {

        float length() {
            return look.lengthAt(fire.thrust());
        }

        /** How bright it is over all, for choosing which to draw and how much it lights. */
        double strength() {
            return fire.thrust() * Math.min(1.0, 0.25 + fire.age() * 6.0);
        }

        private double worth() {
            return strength() * length() / (10.0 + mouth.length());
        }
    }

    /** What one engine leaves behind it: what sort, and where. */
    record Streak(ThrusterTrailHistory.Trail trail, List<ThrusterWakeGeometry.Rib> ribs) {
    }

    /**
     * Draws this view's engines.
     *
     * @param pose the camera's pose
     * @param look which way the camera looks, unit
     * @param jets the jets in view
     * @param wakes the streaks they leave
     * @param camera where the camera is, world
     * @param seconds the clock of the flow, standing for a viewer who wants less motion
     * @param calm no flicker
     * @return whether it drew; false when the depth cannot be read or something failed, and the caller draws plain jets
     */
    static boolean draw(Matrix4f pose, Vector3f look, List<Jet> jets, List<Streak> wakes,
            Vector3d camera, float seconds, boolean calm) {
        LightLayer layer = LightLayer.now();
        boolean taken = false;
        boolean lighting = false;
        try {
            taken = layer.take();
            if (!taken) {
                return false;
            }
            List<Jet> drawn = jets.stream().sorted(Comparator.comparingDouble(Jet::worth).reversed())
                    .limit(MOST_JETS).toList();
            Matrix4f view = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(pose);
            Matrix4f projection = RenderSystem.getProjectionMatrix();
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            // The far side of each box is drawn, so that it is still there with the camera inside it.
            RenderSystem.enableCull();
            GL11.glCullFace(GL11.GL_FRONT);
            GL11.glEnable(GL32.GL_DEPTH_CLAMP);
            LightLayer.blend(GlStateManager.DestFactor.ZERO);
            ShaderInstance heat = shader(Part.HEAT, layer, look, seconds, calm);
            for (Jet jet : drawn) {
                if (jet.mouth().length() < 60.0) {
                    fire(heat, jet, view, projection);
                }
            }
            LightLayer.blend(GlStateManager.DestFactor.ONE);
            GL11.glCullFace(GL11.GL_BACK);
            light(layer, new Matrix4f(projection).mul(view).invert(), drawn, seconds, calm);
            lighting = true;
            layer.light(EngineShaders.get(Part.BLUR), EngineShaders.get(Part.GLOW), EngineShaders::failed);
            RenderSystem.disableCull();
            wakes(layer, wakes, view, projection, camera, seconds, calm);
            RenderSystem.enableCull();
            GL11.glCullFace(GL11.GL_FRONT);
            LightLayer.blend(GlStateManager.DestFactor.ONE);
            ShaderInstance fire = shader(Part.FIRE, layer, look, seconds, calm);
            for (Jet jet : drawn) {
                fire(fire, jet, view, projection);
                dust(fire, jet, view, projection);
            }
            GL11.glCullFace(GL11.GL_BACK);
            RenderSystem.disableCull();
            return true;
        } catch (RuntimeException | LinkageError failure) {
            if (lighting) {
                // What was half drawn into the light is not laid over; the caller draws in its place.
                layer.drop();
            }
            EngineShaders.failed(failure);
            return false;
        } finally {
            VertexBuffer.unbind();
            LightLayer.done();
            GL11.glCullFace(GL11.GL_BACK);
            GL11.glDisable(GL32.GL_DEPTH_CLAMP);
            RenderSystem.enableDepthTest();
            if (taken) {
                layer.world();
            }
        }
    }

    private static ShaderInstance shader(Part part, LightLayer layer, Vector3f look, float seconds, boolean calm) {
        ShaderInstance shader = EngineShaders.get(part);
        shader.setSampler("Scene", layer.scene());
        shader.setSampler("Depth", layer.depth());
        shader.setSampler("Noise", EvenNoise.id());
        shader.safeGetUniform("Screen").set((float) layer.width(), (float) layer.height());
        shader.safeGetUniform("Time").set(seconds);
        shader.safeGetUniform("Calm").set(calm ? 1.0f : 0.0f);
        shader.safeGetUniform("Lens").set(part == Part.HEAT ? 1.0f : 0.0f);
        shader.safeGetUniform("Look").set(look.x, look.y, look.z);
        return shader;
    }

    private static void fire(ShaderInstance shader, Jet jet, Matrix4f view, Matrix4f projection) {
        EngineFires.Fire fire = jet.fire();
        EngineLook look = jet.look();
        float radius = look.radius();
        float length = jet.length();
        float wide = radius * (1.6f + 2.2f * look.spread());
        float runs = length * 1.1f;
        if (look.act() == EngineLook.Act.BLAST && fire.since() < 0.3) {
            // Room for the ring of pressure as it snaps on.
            wide = Math.max(wide, 5.0f * radius);
        }
        boolean blocked = jet.clear() < length;
        if (blocked) {
            runs = (float) jet.clear() + 0.1f;
            wide = Math.max(Math.max(wide, 4.0f * radius),
                    (length - (float) jet.clear()) * 1.1f + 2.0f * radius);
        }
        put(shader, jet, wide, -radius, runs, blocked, view, projection);
    }

    /** What a lift engine blows up off the ground: a low slab over the ground, drawn apart from the flame. */
    private static void dust(ShaderInstance shader, Jet jet, Matrix4f view, Matrix4f projection) {
        float length = jet.length();
        if (jet.look().act() != EngineLook.Act.COLUMN || jet.clear() >= length * EngineLook.DUST_REACH) {
            return;
        }
        float wide = DUST_WIDTH * length;
        double square = jet.along().dot(jet.wall());
        float tilt = wide * (float) Math.sqrt(Math.max(0.0, 1.0 - square * square));
        float clear = (float) jet.clear();
        colour(shader, "Ground", jet.ground());
        shader.safeGetUniform("Day").set(LightLayer.day());
        put(shader, jet, wide, clear - 5.0f * jet.look().radius() - tilt, clear + 0.1f + tilt, true, view, projection,
                DUST);
    }

    private static void put(ShaderInstance shader, Jet jet, float wide, float from, float runs, boolean blocked,
            Matrix4f view, Matrix4f projection) {
        put(shader, jet, wide, from, runs, blocked, view, projection, jet.look().act().ordinal());
    }

    private static void put(ShaderInstance shader, Jet jet, float wide, float from, float runs, boolean blocked,
            Matrix4f view, Matrix4f projection, int act) {
        EngineFires.Fire fire = jet.fire();
        EngineLook look = jet.look();
        shader.safeGetUniform("From").set(from);
        shader.safeGetUniform("Act").set((float) act);
        vector(shader, "Mouth", jet.mouth());
        vector(shader, "Along", jet.along());
        shader.safeGetUniform("Size").set(look.radius(), jet.length(), wide, runs);
        shader.safeGetUniform("Burn").set((float) fire.thrust(), (float) fire.age(), (float) fire.heat());
        shader.safeGetUniform("Kick").set((float) fire.since(), (float) fire.jump(),
                fire.sample().impaired() ? 1.0f : 0.0f, fire.seed());
        shader.safeGetUniform("Kind").set(look.spread(), look.cells(), look.torn(), look.speed());
        Vector3d wall = blocked ? jet.wall() : new Vector3d(jet.along()).negate();
        shader.safeGetUniform("Wall").set((float) wall.x, (float) wall.y, (float) wall.z,
                blocked ? (float) jet.clear() : 1.0e4f);
        boolean hurt = fire.sample().impaired();
        colour(shader, "Core", hurt ? 0xFFB482 : jet.palette().coreColorArgb());
        colour(shader, "Body", hurt ? 0xED4935 : jet.palette().bodyColorArgb());
        colour(shader, "Fringe", hurt ? 0xA82E31 : jet.palette().fringeColorArgb());
        if (box == null) {
            box = LightLayer.triangles(corners());
        }
        box.bind();
        box.drawWithShader(view, projection, shader);
    }

    /** The light of the strongest jets on whatever is near them. */
    private static void light(LightLayer layer, Matrix4f back, List<Jet> jets, float seconds, boolean calm) {
        List<Jet> lamps = jets.stream().filter(jet -> jet.strength() > 0.03).limit(MOST_LAMPS).toList();
        if (lamps.isEmpty()) {
            return;
        }
        ShaderInstance shader = shader(Part.LIGHT, layer, new Vector3f(), seconds, calm);
        shader.safeGetUniform("Back").set(back);
        shader.safeGetUniform("Count").set((float) lamps.size());
        double now = System.nanoTime() / 1.0e9;
        HullShade.Picture[] shades = new HullShade.Picture[lamps.size()];
        BlockGetter level = lamps.get(0).hull().level();
        SHADE.in(level);
        for (int i = 0; i < shades.length; i++) {
            Hull hull = lamps.get(i).hull();
            shades[i] = SHADE.of(hull.ship(), hull.source(), lamps.get(i).look().lengthAt(1.0) * 1.7 + 3.0, now);
        }
        SHADE.work(HullShade.blocks(level), now);
        shader.setSampler("Shade", Math.max(SHADE.texture(), 0));
        for (int i = 0; i < MOST_LAMPS / 2; i++) {
            Matrix4f two = new Matrix4f().zero();
            Matrix4f turns = new Matrix4f().zero();
            for (int k = 0; k < 2 && 2 * i + k < lamps.size(); k++) {
                Jet jet = lamps.get(2 * i + k);
                float out = (float) Math.min(jet.length() * 0.25, jet.clear() * 0.8);
                int c = jet.fire().sample().impaired() ? 0xED4935 : jet.palette().bodyColorArgb();
                EngineLook.Act act = jet.look().act();
                float flicker = calm ? 1.0f : (float) act.beat(seconds, 7.0 * jet.fire().seed());
                HullShade.Picture shade = shades[2 * i + k];
                float[] at = {(float) jet.mouth().x + (float) jet.along().x * out,
                    (float) jet.mouth().y + (float) jet.along().y * out,
                    (float) jet.mouth().z + (float) jet.along().z * out, jet.length() * 1.7f + 3.0f,
                    (c >> 16 & 255) / 255.0f, (c >> 8 & 255) / 255.0f, (c & 255) / 255.0f,
                    (float) (jet.strength() * 0.8 * act.glow) * flicker * shade.shown(now)};
                for (int n = 0; n < 8; n++) {
                    two.set(2 * k + n / 4, n % 4, at[n]);
                }
                Hull hull = jet.hull();
                float[] past = HullShade.packed(hull.turn(), hull.from(), shade.slot);
                for (int n = 0; n < 8; n++) {
                    turns.set(2 * k + n / 4, n % 4, past[n]);
                }
            }
            shader.safeGetUniform("Lamp" + i).set(two);
            shader.safeGetUniform("Turn" + i).set(turns);
        }
        LightLayer.screen(shader);
    }

    /** The streaks: ribbons the shader fills, each sort of engine with its own. */
    private static void wakes(LightLayer layer, List<Streak> wakes, Matrix4f view,
            Matrix4f projection, Vector3d camera, float seconds, boolean calm) {
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, EngineShaders.STREAK);
        try {
            ribbons(buffer, wakes);
        } catch (RuntimeException broken) {
            // It is the game's own builder: left open, whoever draws next would fail for it.
            BufferBuilder.RenderedBuffer half = buffer.endOrDiscardIfEmpty();
            if (half != null) {
                half.release();
            }
            throw broken;
        }
        BufferBuilder.RenderedBuffer made = buffer.endOrDiscardIfEmpty();
        if (made == null) {
            return;
        }
        ShaderInstance shader = shader(Part.TRAIL, layer, new Vector3f(), seconds, calm);
        // The pattern lies still in the world. Only where the camera is within one repeat of it matters.
        shader.safeGetUniform("Camera").set((float) wrapped(camera.x, STREAK_REPEAT),
                (float) wrapped(camera.y, STREAK_REPEAT), (float) wrapped(camera.z, STREAK_REPEAT));
        VertexBuffer mesh = EngineShaders.STREAK.getImmediateDrawVertexBuffer();
        mesh.bind();
        mesh.upload(made);
        mesh.drawWithShader(view, projection, shader);
    }

    private static void ribbons(BufferBuilder buffer, List<Streak> wakes) {
        for (Streak streak : wakes) {
            List<ThrusterWakeGeometry.Rib> ribs = streak.ribs();
            // Whole repeats of the pattern are left out, once for all of it, so that no joint jumps.
            double whole = ribs.isEmpty() ? 0.0 : ribs.get(0).run() - wrapped(ribs.get(0).run(), RUN_REPEAT);
            for (int i = 1; i < ribs.size(); i++) {
                ThrusterWakeGeometry.Rib from = ribs.get(i - 1);
                ThrusterWakeGeometry.Rib to = ribs.get(i);
                if (to.joins() && (from.strength() > 0.0 || to.strength() > 0.0)) {
                    edge(buffer, streak.trail(), from, 1.0f, whole);
                    edge(buffer, streak.trail(), to, 1.0f, whole);
                    edge(buffer, streak.trail(), to, -1.0f, whole);
                    edge(buffer, streak.trail(), from, -1.0f, whole);
                }
            }
        }
    }

    private static void edge(BufferBuilder buffer, ThrusterTrailHistory.Trail trail, ThrusterWakeGeometry.Rib rib,
            float side, double whole) {
        ThrusterTrailHistory.Kind kind = trail.kind();
        Vector3d at = new Vector3d(rib.right()).mul(side * width(kind, rib.age())).add(rib.at());
        // A damaged engine leaves the colour it burns in.
        int c = trail.impaired() ? 0xED4935 : kind.palette().bodyColorArgb();
        buffer.vertex(at.x, at.y, at.z).uv(side, (float) rib.age())
                .color((c >> 16 & 255) / 255.0f, (c >> 8 & 255) / 255.0f, (c & 255) / 255.0f, (float) rib.strength())
                .uv((float) (rib.run() - whole), kind.act()).endVertex();
    }

    /** How far to each side a streak of this sort reaches at this age, metres. */
    static double width(ThrusterTrailHistory.Kind kind, double age) {
        return kind.radius() * switch (EngineLook.Act.values()[kind.act()]) {
            case PUFF -> 1.6 + 5.0 * age;
            case BLAST -> 2.0 + 3.6 * age;
            case BEAM -> 2.6 + 0.9 * age;
            case COLUMN -> 2.4 + 2.2 * age;
        };
    }

    private static double wrapped(double metres, double repeat) {
        return metres - Math.floor(metres / repeat) * repeat;
    }

    private static float[] corners() {
        int[][] square = {{-1, -1}, {1, -1}, {1, 1}, {-1, -1}, {1, 1}, {-1, 1}};
        List<Float> all = new ArrayList<>();
        for (int axis = 0; axis < 3; axis++) {
            for (int side = -1; side <= 1; side += 2) {
                for (int[] corner : square) {
                    float[] at = new float[3];
                    at[axis] = side;
                    at[(axis + 1) % 3] = corner[0] * side;
                    at[(axis + 2) % 3] = corner[1];
                    all.add(at[0]);
                    all.add(at[1]);
                    all.add(at[2] * 0.5f + 0.5f);
                }
            }
        }
        float[] flat = new float[all.size()];
        for (int i = 0; i < flat.length; i++) {
            flat[i] = all.get(i);
        }
        return flat;
    }

    private static void vector(ShaderInstance shader, String name, Vector3d v) {
        shader.safeGetUniform(name).set((float) v.x, (float) v.y, (float) v.z);
    }

    private static void colour(ShaderInstance shader, String name, int c) {
        shader.safeGetUniform(name).set((c >> 16 & 255) / 255.0f, (c >> 8 & 255) / 255.0f, (c & 255) / 255.0f);
    }
}
