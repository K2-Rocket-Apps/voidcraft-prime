package dev.voidcraft.adapter.fabric.client.personal;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.personal.AxEvent;
import java.util.List;
import java.util.Random;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/** Analytic, seeded ballistic fragments. No persistent world entities or terrain edits. */
final class AxParticles {
    private AxParticles() {
    }

    static void draw(WorldRenderContext ctx, List<AxEffects.Effect> effects) {
        var tess = Tesselator.getInstance();
        var out = tess.getBuilder();
        var pose = ctx.matrixStack().last().pose();
        Vec3 eye = ctx.camera().getPosition();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.depthMask(false);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        try {
            out.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            int remaining = 420;
            for (int index = effects.size() - 1; index >= 0 && remaining > 0; index--) {
                var fx = effects.get(index);
                float age = fx.age(ctx.tickDelta());
                boolean blast = fx.type() == 7;
                boolean vent = fx.type() == 8 && fx.event().kind()
                        == AxEvent.Kind.COOL;
                if (age < 0 || age > 18 || !blast && !vent && fx.type() != 6) {
                    continue;
                }
                var e = fx.event();
                Vec3 origin = (vent ? AxEffects.muzzle(e, ctx.tickDelta()) : e.to()).subtract(eye);
                int limit = e.profile().particles();
                if (limit == 0 || origin.lengthSqr() > 256 * 256 || ctx.frustum() != null
                        && !ctx.frustum().isVisible(new net.minecraft.world.phys.AABB(
                                origin.add(eye), origin.add(eye)).inflate(blast ? 20 : 6))) {
                    continue;
                }
                Random seed = new Random(e.serial() ^ Double.doubleToLongBits(e.to().x));
                int n = Math.min(remaining, Math.min(limit, blast ? 160 : vent ? 14 : 24));
                n = Math.max(1, (int) (n * Math.min(1, 40 / Math.max(1, origin.length()))));
                remaining -= n;
                Vec3 direction = e.to().subtract(e.from()).normalize();
                for (int i = 0; i < n; i++) {
                    boolean chip = blast && i % 4 == 0;
                    double speed = blast ? .42 : vent ? .038 : .18;
                    Vec3 v = new Vec3(seed.nextGaussian(), seed.nextDouble() * 2 - .55,
                            seed.nextGaussian()).scale(speed);
                    if (!vent && !blast) {
                        v = v.add(direction.scale(e.kind() == AxEvent.Kind.EXIT ? .24 : -.12));
                    }
                    double life = (blast ? 18 : 11) * (.46 + .54 * seed.nextDouble());
                    if (age >= life) {
                        continue;
                    }
                    double g = vent ? 0 : .016;
                    Vec3 a = origin.add(v.scale(age)).add(0, -g * age * age, 0);
                    Vec3 along = v.add(0, -2 * g * age, 0).normalize();
                    Vec3 side = along.cross(a).normalize().scale(chip ? .072 : blast ? .023 : .011);
                    Vec3 b = a.subtract(along.scale(chip ? .14 : speed * .84));
                    int rgb = chip ? 0x333932 : i % 5 == 0 ? 0xfff7dc : e.mode().rgb();
                    int alpha = (int) (255 * (1 - age / life));
                    point(out, pose, a.add(side), rgb, alpha);
                    point(out, pose, a.subtract(side), rgb, alpha);
                    point(out, pose, b.subtract(side), rgb, chip ? alpha : 0);
                    point(out, pose, b.add(side), rgb, chip ? alpha : 0);
                }
            }
            tess.end();
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
        }
    }

    private static void point(BufferBuilder out, Matrix4f pose, Vec3 p, int rgb, int alpha) {
        out.vertex(pose, (float) p.x, (float) p.y, (float) p.z)
                .color(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255, alpha).endVertex();
    }
}
