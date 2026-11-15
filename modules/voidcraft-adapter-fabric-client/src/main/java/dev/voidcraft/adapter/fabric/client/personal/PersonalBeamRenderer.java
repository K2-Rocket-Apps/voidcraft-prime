package dev.voidcraft.adapter.fabric.client.personal;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.weapon.WeaponFlashAtlas;
import dev.voidcraft.adapter.vs.client.weapon.WeaponTracerGeometry;
import dev.voidcraft.client.personal.PersonalBeamStyles;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.weapon.WeaponBeamDetail;
import dev.voidcraft.model.weapon.WeaponTracerStyle;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Vector3d;

/**
 * Draws handheld phaser discharges (ADR-0149) with the same layered geometry a ship's beam uses
 * ({@link WeaponTracerGeometry}): a halo, a coloured glow, a white-hot core and soft flashes at the muzzle and, only on
 * a committed hit, at the impact. Additive, depth-tested, unlit, with no texture but the shared flash falloff, so it
 * needs no shader pack and draws the same on vanilla, Sodium and Iris with shaders off.
 *
 * <p>The far end is the server's; the near end is the shooter's muzzle this frame, so the beam leaves the weapon in
 * the shooter's hand as their arm and view move. A shooter this client cannot see is drawn from the eye the server
 * fired from. At most {@link PersonalBeamStyles#MAX_ACTIVE_BEAMS} are drawn.
 */
public final class PersonalBeamRenderer {

    private static final ResourceLocation FLASH_TEXTURE =
            new ResourceLocation("voidcraft", WeaponFlashAtlas.TEXTURE_PATH);

    private PersonalBeamRenderer() {
    }

    /** Registers the pass. */
    public static void registerAll() {
        WorldRenderEvents.AFTER_TRANSLUCENT.register(PersonalBeamRenderer::render);
    }

    private record Prepared(List<WeaponTracerGeometry.Quad> ribbons, List<WeaponTracerGeometry.Quad> flashes,
            WeaponTracerStyle style, double beamAlpha, double flashAlpha) {
    }

    private static void render(WorldRenderContext context) {
        if (context.world() == null || context.matrixStack() == null || context.camera() == null) {
            return;
        }
        List<PersonalWeaponClientState.Beam> beams = PersonalWeaponClientState.beams();
        if (beams.isEmpty()) {
            return;
        }
        Vec3 camera = context.camera().getPosition();
        Vector3d viewpoint = new Vector3d(camera.x, camera.y, camera.z);
        float partial = Math.max(0.0f, Math.min(1.0f, context.tickDelta()));
        double now = PersonalWeaponClientState.now() + partial;
        List<Prepared> prepared = new ArrayList<>();
        for (PersonalWeaponClientState.Beam beam : beams) {
            WeaponTracerStyle style = PersonalBeamStyles.of(beam.family(), beam.setting());
            double age = now - beam.startTick();
            double beamAlpha = fade(age, style.lifetimeTicks());
            if (beamAlpha <= 0.0) {
                continue;
            }
            double flashAlpha = fade(age, style.flashLifetimeTicks());
            Vec3 origin = PersonalWeaponClient.muzzleOf(context.world(), beam.shooterEntityId(), beam.family(),
                    partial).orElse(beam.origin());
            if (origin.distanceToSqr(beam.endpoint()) < 1.0e-6) {
                continue;
            }
            WeaponTracerGeometry.Layered geometry = WeaponTracerGeometry.buildLayered(new Matrix4d(),
                    new ModelPoint(origin.x, origin.y, origin.z),
                    new ModelPoint(beam.endpoint().x, beam.endpoint().y, beam.endpoint().z), style, viewpoint,
                    null);
            WeaponBeamDetail detail = WeaponBeamDetail.selectForSpan(geometry.core().origin().length(),
                    geometry.core().endpoint().length(), style.lodCoreOnlyMetres(), 128.0);
            if (!detail.drawsCore()) {
                continue;
            }
            List<WeaponTracerGeometry.Quad> ribbons = new ArrayList<>();
            List<WeaponTracerGeometry.Quad> flashes = new ArrayList<>();
            for (WeaponTracerGeometry.Quad quad : geometry.quads(detail, beam.hit())) {
                boolean flash = quad.layer() == WeaponTracerGeometry.Layer.MUZZLE_FLASH
                        || quad.layer() == WeaponTracerGeometry.Layer.IMPACT_FLASH;
                (flash ? flashes : ribbons).add(quad);
            }
            prepared.add(new Prepared(ribbons, flashes, style, beamAlpha, flashAlpha));
        }
        if (prepared.isEmpty()) {
            return;
        }
        PoseStack poses = context.matrixStack();
        poses.pushPose();
        try {
            RenderSystem.enableBlend();
            RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
            RenderSystem.disableCull();
            RenderSystem.depthMask(false);
            Matrix4f pose = poses.last().pose();
            Tesselator tesselator = Tesselator.getInstance();
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            BufferBuilder buffer = tesselator.getBuilder();
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            for (Prepared discharge : prepared) {
                for (WeaponTracerGeometry.Quad quad : discharge.ribbons()) {
                    float[] rgba = rgba(quad, discharge);
                    if (rgba == null) {
                        continue;
                    }
                    float[] edge = quad.feathered() ? new float[] {rgba[0], rgba[1], rgba[2], 0.0f} : rgba;
                    vertex(buffer, pose, quad.a(), rgba);
                    vertex(buffer, pose, quad.b(), rgba);
                    vertex(buffer, pose, quad.c(), edge);
                    vertex(buffer, pose, quad.d(), edge);
                }
            }
            tesselator.end();
            RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
            RenderSystem.setShaderTexture(0, FLASH_TEXTURE);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
            for (Prepared discharge : prepared) {
                for (WeaponTracerGeometry.Quad quad : discharge.flashes()) {
                    float[] rgba = rgba(quad, discharge);
                    if (rgba == null) {
                        continue;
                    }
                    textured(buffer, pose, quad.a(), WeaponFlashAtlas.u(0), WeaponFlashAtlas.v(0), rgba);
                    textured(buffer, pose, quad.b(), WeaponFlashAtlas.u(1), WeaponFlashAtlas.v(1), rgba);
                    textured(buffer, pose, quad.c(), WeaponFlashAtlas.u(2), WeaponFlashAtlas.v(2), rgba);
                    textured(buffer, pose, quad.d(), WeaponFlashAtlas.u(3), WeaponFlashAtlas.v(3), rgba);
                }
            }
            tesselator.end();
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
            poses.popPose();
        }
    }

    /** Full brightness for the first 40% of a life, then a linear fade to nothing. */
    static double fade(double age, long lifetime) {
        if (!(age >= 0.0) || age >= lifetime) {
            return 0.0;
        }
        double hold = lifetime * 0.4;
        return age <= hold ? 1.0 : 1.0 - (age - hold) / (lifetime - hold);
    }

    private static float[] rgba(WeaponTracerGeometry.Quad quad, Prepared discharge) {
        WeaponTracerGeometry.Layer layer = quad.layer();
        int argb = layer.colorArgb(discharge.style());
        double clock = layer.fadesOnTheFlashClock() ? discharge.flashAlpha() : discharge.beamAlpha();
        double alpha = clock * layer.alphaScale(discharge.style());
        if (alpha <= 0.0) {
            return null;
        }
        return new float[] {((argb >> 16) & 0xFF) / 255.0f, ((argb >> 8) & 0xFF) / 255.0f, (argb & 0xFF) / 255.0f,
                (float) (((argb >>> 24) & 0xFF) / 255.0 * alpha)};
    }

    private static void vertex(BufferBuilder buffer, Matrix4f pose, Vector3d point, float[] rgba) {
        buffer.vertex(pose, (float) point.x, (float) point.y, (float) point.z)
                .color(rgba[0], rgba[1], rgba[2], rgba[3]).endVertex();
    }

    private static void textured(BufferBuilder buffer, Matrix4f pose, Vector3d point, float u, float v,
            float[] rgba) {
        buffer.vertex(pose, (float) point.x, (float) point.y, (float) point.z).uv(u, v)
                .color(rgba[0], rgba[1], rgba[2], rgba[3]).endVertex();
    }
}
