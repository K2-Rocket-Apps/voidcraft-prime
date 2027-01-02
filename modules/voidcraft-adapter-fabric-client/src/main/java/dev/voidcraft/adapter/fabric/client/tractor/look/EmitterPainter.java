package dev.voidcraft.adapter.fabric.client.tractor.look;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.render.BeamMeshes;
import dev.voidcraft.adapter.fabric.client.render.EvenNoise;
import dev.voidcraft.adapter.fabric.client.render.LightLayer;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorShaders.Part;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;

/**
 * Draws Graviton emitters: their metal among the world's solid things, then their lamps, field and small lights into
 * the {@link LightLayer}. The model is on the card once, a mesh a part and level; a frame only says where each part is.
 * Render thread only.
 */
final class EmitterPainter {

    private static final ResourceLocation MODEL = new ResourceLocation("voidcraft", "tractor/graviton.emitter");
    /** How much of the sun's own light the metal shows: in space the sunlight pass lights every hull after this. */
    private static final float DAY = 0.55f;

    private static @Nullable Map<String, Level[]> parts;
    private static VertexBuffer ball;
    private static VertexBuffer sparks;

    private EmitterPainter() {
    }

    /** A part at one level: all of it, and its lamps alone if it has any. */
    private record Level(VertexBuffer whole, @Nullable VertexBuffer lamps) {
    }

    /**
     * One emitter in this view.
     *
     * @param stand from its own measure to metres from the camera, along the world's axes
     * @param level which level of its model
     * @param pose how it stands
     * @param sprites its small lights
     * @param block the light of lamps where it stands, 0 to 15
     * @param sky the light of the sky there, 0 to 15
     */
    record Drawn(Matrix4f stand, int level, GravitonPose pose, List<EmitterSparks.Sprite> sprites, int block,
            int sky) {

        float width() {
            return stand.getColumn(1, new Vector4f()).length();
        }
    }

    /**
     * The metal, with the world's depth.
     *
     * @param camera the camera's pose
     * @param emitters those in view
     * @param sun towards the sun, unit
     * @param day how much of it there is, 0 to 1
     */
    static void metal(Matrix4f camera, List<Drawn> emitters, Vector3f sun, float day) {
        try {
            Minecraft.getInstance().gameRenderer.lightTexture().turnOnLightLayer();
            ShaderInstance shader = metal(Part.METAL, 0.0f);
            shader.safeGetUniform("Sun").set(sun.x, sun.y, sun.z, DAY * day);
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            RenderSystem.enableCull();
            Matrix4f view = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(camera);
            for (Drawn one : emitters) {
                parts(shader, view, one, false);
            }
        } catch (RuntimeException | LinkageError | IOException failure) {
            TractorShaders.failed(failure);
        } finally {
            VertexBuffer.unbind();
            LightLayer.done();
            Minecraft.getInstance().gameRenderer.lightTexture().turnOffLightLayer();
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
        }
    }

    /**
     * What shines of them. The light layer has been taken, its blend is set and depth is off.
     *
     * @param view the camera's pose in the picture's own axes
     * @param emitters those in view
     * @param seconds the clock of the field's flow
     * @param right what is right on the screen, unit
     * @param up what is up on it, unit
     */
    static void shine(LightLayer layer, Matrix4f view, List<Drawn> emitters, float seconds, Vector3d right,
            Vector3d up) throws IOException {
        Matrix4f projection = RenderSystem.getProjectionMatrix();
        RenderSystem.enableCull();
        ShaderInstance lamp = metal(Part.LAMP, 1.0f);
        screen(lamp, layer);
        for (Drawn one : emitters) {
            parts(lamp, view, one, true);
        }
        RenderSystem.disableCull();
        ShaderInstance shader = TractorShaders.get(Part.FIELD);
        screen(shader, layer);
        shader.setSampler("Noise", EvenNoise.id());
        shader.safeGetUniform("Time").set(seconds);
        List<EmitterSparks.Sprite> all = new ArrayList<>();
        for (Drawn one : emitters) {
            GravitonPose.Field field = one.pose().field();
            if (field != null) {
                shader.safeGetUniform("Place").set(new Matrix4f(one.stand()).translate(new Vector3f(
                        (float) field.centre().x, (float) field.centre().y, (float) field.centre().z)).scale(
                        (float) field.radii().x, (float) field.radii().y, (float) field.radii().z));
                shader.safeGetUniform("Lamp").set((float) field.colour().x, (float) field.colour().y,
                        (float) field.colour().z, (float) field.strength());
                ball().bind();
                ball().drawWithShader(view, projection, shader);
            }
            for (EmitterSparks.Sprite s : one.sprites()) {
                all.add(new EmitterSparks.Sprite(s.kind(), placed(one.stand(), s.at()), s.to() == null ? null
                        : placed(one.stand(), s.to()), s.size() * one.width(), s.red(), s.green(), s.blue(),
                        s.strength(), null, s.stretch()));
            }
        }
        sprites(layer, view, all, right, up);
    }

    /** Lays small lights, placed from the camera, into the light layer. */
    static void sprites(LightLayer layer, Matrix4f view, List<EmitterSparks.Sprite> all, Vector3d right, Vector3d up) {
        if (all.isEmpty()) {
            return;
        }
        float[] mesh = EmitterSparks.mesh(all, right, up);
        BufferBuilder buffer = LightLayer.corners(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        for (int i = 0; i < mesh.length; i += EmitterSparks.FLOATS) {
            buffer.vertex(mesh[i], mesh[i + 1], mesh[i + 2]).uv(mesh[i + 3], mesh[i + 4]).color(mesh[i + 5],
                    mesh[i + 6], mesh[i + 7], mesh[i + 8]).endVertex();
        }
        if (sparks == null) {
            sparks = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        }
        ShaderInstance shader = TractorShaders.get(Part.SPARK);
        screen(shader, layer);
        sparks.bind();
        sparks.upload(buffer.end());
        sparks.drawWithShader(view, RenderSystem.getProjectionMatrix(), shader);
    }

    private static ShaderInstance metal(Part part, float only) {
        ShaderInstance shader = TractorShaders.get(part);
        shader.setSampler("Noise", EvenNoise.id());
        shader.setSampler("Sky", RenderSystem.getShaderTexture(2));
        shader.safeGetUniform("Only").set(only);
        return shader;
    }

    private static void screen(ShaderInstance shader, LightLayer layer) {
        shader.setSampler("Depth", layer.depth());
        shader.safeGetUniform("Screen").set((float) layer.width(), (float) layer.height());
        shader.safeGetUniform("Day").set(LightLayer.day());
    }

    private static void parts(ShaderInstance shader, Matrix4f view, Drawn one, boolean lamps)
            throws IOException {
        GravitonPose pose = one.pose();
        Vector3d core = placed(one.stand(), pose.core());
        shader.safeGetUniform("Core").set((float) core.x, (float) core.y, (float) core.z, 2.4f * one.width());
        shader.safeGetUniform("Glow").set(pose.field() == null ? 0.0f : (float) (pose.lens() * 1.1 + 0.2));
        shader.safeGetUniform("Lit").set((float) one.block(), (float) one.sky());
        for (GravitonPose.Part part : pose.parts()) {
            Level level = model().get(part.name())[one.level()];
            VertexBuffer mesh = lamps ? level.lamps() : level.whole();
            if (mesh == null) {
                continue;
            }
            shader.safeGetUniform("Place").set(new Matrix4f(one.stand()).mul(part.at()));
            shader.safeGetUniform("Lamp").set((float) pose.colour().x, (float) pose.colour().y,
                    (float) pose.colour().z, (float) part.light());
            mesh.bind();
            mesh.drawWithShader(view, RenderSystem.getProjectionMatrix(), shader);
        }
    }

    private static Vector3d placed(Matrix4f stand, Vector3d at) {
        Vector3f out = stand.transformPosition(new Vector3f((float) at.x, (float) at.y, (float) at.z));
        return new Vector3d(out);
    }

    /** The game's resources are loaded again: the model may be another one now. */
    static void forget() {
        if (parts != null) {
            for (Level[] levels : parts.values()) {
                for (Level level : levels) {
                    level.whole().close();
                    if (level.lamps() != null) {
                        level.lamps().close();
                    }
                }
            }
            parts = null;
        }
    }

    private static Map<String, Level[]> model() throws IOException {
        if (parts == null) {
            EmitterModel model;
            try (InputStream stream = Minecraft.getInstance().getResourceManager().open(MODEL)) {
                model = EmitterModel.read(stream);
            }
            List<EmitterMesh> stuff = model.materials().stream().map(EmitterMesh::of).toList();
            IntPredicate lamp = of -> stuff.get(of).lamp() > 0.0f;
            Map<String, Level[]> made = new HashMap<>();
            model.parts().forEach((name, levels) -> {
                Level[] buffers = new Level[levels.length];
                for (int i = 0; i < levels.length; i++) {
                    int[] lamps = levels[i].only(lamp);
                    buffers[i] = new Level(upload(levels[i], levels[i].indices(), stuff),
                            lamps.length == 0 ? null : upload(levels[i], lamps, stuff));
                }
                made.put(name, buffers);
            });
            parts = made;
        }
        return parts;
    }

    private static VertexBuffer upload(EmitterModel.Mesh mesh, int[] corners, List<EmitterMesh> stuff) {
        BufferBuilder buffer = LightLayer.corners(VertexFormat.Mode.TRIANGLES,
                DefaultVertexFormat.POSITION_TEX_COLOR_NORMAL);
        for (int index : corners) {
            EmitterMesh of = stuff.get(mesh.materials()[index]);
            int at = index * 3;
            buffer.vertex(mesh.places()[at], mesh.places()[at + 1], mesh.places()[at + 2]).uv(of.rough(), of.lamp())
                    .color(of.red(), of.green(), of.blue(), of.fourth()).normal(mesh.normals()[at],
                    mesh.normals()[at + 1], mesh.normals()[at + 2]).endVertex();
        }
        return LightLayer.upload(buffer);
    }

    static VertexBuffer ball() {
        if (ball == null) {
            ball = LightLayer.triangles(BeamMeshes.ball(48, 32));
        }
        return ball;
    }
}
