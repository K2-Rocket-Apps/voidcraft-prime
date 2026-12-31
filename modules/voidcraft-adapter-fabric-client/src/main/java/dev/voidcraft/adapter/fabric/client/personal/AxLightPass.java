package dev.voidcraft.adapter.fabric.client.personal;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.personal.AxEvent;
import dev.voidcraft.adapter.fabric.personal.PersonalCombatIds;
import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

/** One depth-aware light and plasma pass per view. New impacts take priority over old marks. */
final class AxLightPass {
    private static final int LIMIT = 16;
    private static final float[] START = new float[LIMIT * 4];
    private static final float[] END = new float[LIMIT * 4];
    private static final float[] TINT = new float[LIMIT * 4];
    private static final float[] WIDTH = new float[LIMIT];
    private static final float[] INTENSITY = new float[LIMIT];
    private static final java.util.Map<Integer, Vec3> SOCKETS = new java.util.HashMap<>();
    private static TextureTarget scene;
    private static ShaderInstance shader;

    private AxLightPass() {
    }

    static void register() {
        CoreShaderRegistrationCallback.EVENT.register(ctx -> ctx.register(PersonalCombatIds.id("ax07"),
                DefaultVertexFormat.POSITION, instance -> shader = instance));
    }

    static void release() {
        if (scene != null) {
            scene.destroyBuffers();
            scene = null;
        }
    }

    private static void vector(float[] array, int offset, Vec3 v, float w) {
        array[offset] = (float) v.x;
        array[offset + 1] = (float) v.y;
        array[offset + 2] = (float) v.z;
        array[offset + 3] = w;
    }

    static void draw(WorldRenderContext ctx, List<AxEffects.Effect> effects) {
        if (shader == null || ctx.matrixStack() == null) {
            return;
        }
        Vec3 eye = ctx.camera().getPosition();
        float tick = ctx.tickDelta();
        SOCKETS.clear();
        int count = 0;
        boolean rocketDrawn = false;
        for (int i = effects.size() - 1; i >= 0 && count < LIMIT; --i) {
            var fx = effects.get(i);
            float age = fx.age(tick);
            if (age < 0 || age >= fx.life()) {
                continue;
            }
            AxEvent e = fx.event();
            Vec3 end = e.to();
            Vec3 start = switch (fx.type()) {
                case 6, 7, 9, 10 -> end;
                case 4 -> e.from();
                default -> SOCKETS.computeIfAbsent(e.shooter(), ignored -> AxEffects.muzzle(e, tick));
            };
            if (fx.type() == 8 || fx.type() == 5 || fx.type() >= 11) {
                end = start;
            }
            if (ctx.frustum() != null && !ctx.frustum().isVisible(
                    new net.minecraft.world.phys.AABB(start, end).inflate(fx.type() == 7 ? 24 : 9))) {
                continue;
            }
            if (fx.type() == 4) {
                Vec3 forward = end.subtract(start).normalize();
                end = start.lerp(end, Math.min(1, age));
                start = end.subtract(forward.scale(Math.min(5, end.distanceTo(eye) * .76)));
                if (!e.hit() && age < 2.5 && eye.distanceToSqr(end) < 16384 && forward.lengthSqr() > .99) {
                    rocket(ctx, end.subtract(eye), forward);
                    rocketDrawn = true;
                }
            } else if (fx.type() <= 2) {
                double head = Math.min(1, (age + .4) / (fx.type() == 1 ? 1.8 : 3.3));
                Vec3 tip = start.lerp(end, head);
                if (fx.type() == 2) {
                    start = start.lerp(end, Math.max(0, head - .38));
                }
                end = tip;
            } else if (fx.type() == 8 && e.kind() == AxEvent.Kind.CHARGE) {
                age = fx.life() - age;
            }
            WIDTH[count] = fx.type() == 7 ? e.profile().radius() : e.profile().width() * .1f;
            INTENSITY[count] = e.profile().intensity() * .01f;
            if (fx.type() == 12) {
                var entity = Minecraft.getInstance().level.getEntity(e.shooter());
                if (entity instanceof net.minecraft.world.entity.LivingEntity body) {
                    INTENSITY[count] *= AxEffects.heat(body);
                    age = (body.tickCount % 360) + tick;
                }
            }
            int j = count++ * 4;
            vector(START, j, start.subtract(eye), age);
            vector(END, j, end.subtract(eye), fx.type());
            int color = e.mode().rgb();
            TINT[j] = (color >> 16 & 255) / 255f;
            TINT[j + 1] = (color >> 8 & 255) / 255f;
            TINT[j + 2] = (color & 255) / 255f;
            TINT[j + 3] = fx.life();
        }
        // Same depth copy and light budget as the AX. Native ribbons remain the long-range fallback.
        if (count < LIMIT && PersonalWeaponClientState.hasBeams()) {
            var beams = PersonalWeaponClientState.beams();
            int room = Math.min(4, LIMIT - count);
            for (int i = beams.size() - 1; i >= 0 && room > 0; --i) {
                var beam = beams.get(i);
                float age = PersonalWeaponClientState.now() - beam.startTick() + tick;
                if (age < 0 || age >= 7 || Math.min(beam.origin().distanceToSqr(eye),
                        beam.endpoint().distanceToSqr(eye)) > 48 * 48) {
                    continue;
                }
                Vec3 muzzle = PersonalWeaponClient.muzzleOf(ctx.world(), beam.shooterEntityId(), beam.family(),
                        tick).orElse(beam.origin());
                var style = dev.voidcraft.client.personal.PersonalBeamStyles.of(beam.family(), beam.setting());
                int color = style.glowColorArgb();
                int j = count * 4;
                vector(START, j, muzzle.subtract(eye), age);
                vector(END, j, beam.endpoint().subtract(eye), 13);
                WIDTH[count] = (float) style.glowHalfWidthMetres();
                INTENSITY[count] = beam.hit() ? 1 : 0;
                TINT[j] = (color >> 16 & 255) / 255f;
                TINT[j + 1] = (color >> 8 & 255) / 255f;
                TINT[j + 2] = (color & 255) / 255f;
                TINT[j + 3] = 7;
                count++;
                room--;
            }
        }
        if (rocketDrawn) {
            Minecraft.getInstance().renderBuffers().bufferSource().endBatch();
        }
        if (count != 0) {
            composite(ctx, count);
            if (!effects.isEmpty()) {
                AxParticles.draw(ctx, effects);
            }
        }
    }

    private static void rocket(WorldRenderContext ctx, Vec3 at, Vec3 dir) {
        var poses = ctx.matrixStack();
        var buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        poses.pushPose();
        poses.translate(at.x, at.y, at.z);
        poses.mulPose(new Quaternionf().rotationTo(0, 0, -1, (float) dir.x, (float) dir.y, (float) dir.z));
        poses.mulPose(com.mojang.math.Axis.ZP.rotation((Minecraft.getInstance().level.getGameTime() % 360
                + ctx.tickDelta()) * (float) (Math.PI / 6)));
        poses.scale(1.6f, 1.6f, 1.6f);
        AnnihilatorRenderer.rocket(poses, buffers, 0x00d000d0);
        poses.popPose();
    }

    private static void composite(WorldRenderContext ctx, int count) {
        var main = Minecraft.getInstance().getMainRenderTarget();
        int w = main.width;
        int h = main.height;
        if (scene == null || scene.width != w || scene.height != h) {
            release();
            scene = new TextureTarget(w, h, true, Minecraft.ON_OSX);
        }
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.frameBufferId);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, scene.frameBufferId);
        GL30.glBlitFramebuffer(0, 0, w, h, 0, 0, w, h,
                GL30.GL_COLOR_BUFFER_BIT | GL30.GL_DEPTH_BUFFER_BIT, GL30.GL_NEAREST);
        main.bindWrite(false);
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableBlend();
        try {
            shader.setSampler("Scene", scene.getColorTextureId());
            shader.setSampler("Depth", scene.getDepthTextureId());
            RenderSystem.setShader(() -> shader);
            shader.apply();
            int program = shader.getId();
            Matrix4f inverse = new Matrix4f(ctx.projectionMatrix()).mul(ctx.matrixStack().last().pose()).invert();
            GL20.glUniformMatrix4fv(GL20.glGetUniformLocation(program, "AxInverse"), false,
                    inverse.get(new float[16]));
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "AxCount"), count);
            GL20.glUniform4fv(GL20.glGetUniformLocation(program, "Start[0]"), START);
            GL20.glUniform4fv(GL20.glGetUniformLocation(program, "End[0]"), END);
            GL20.glUniform4fv(GL20.glGetUniformLocation(program, "Tint[0]"), TINT);
            GL20.glUniform1fv(GL20.glGetUniformLocation(program, "Width[0]"), WIDTH);
            GL20.glUniform1fv(GL20.glGetUniformLocation(program, "Intensity[0]"), INTENSITY);
            var tess = Tesselator.getInstance();
            var out = tess.getBuilder();
            out.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
            out.vertex(-1, -1, 0).endVertex();
            out.vertex(1, -1, 0).endVertex();
            out.vertex(1, 1, 0).endVertex();
            out.vertex(-1, 1, 0).endVertex();
            tess.end();
        } finally {
            shader.clear();
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
        }
    }
}
