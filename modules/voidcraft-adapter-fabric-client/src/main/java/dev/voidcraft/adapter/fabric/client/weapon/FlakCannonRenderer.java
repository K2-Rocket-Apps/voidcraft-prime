package dev.voidcraft.adapter.fabric.client.weapon;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.weapon.FlakCannonBlockEntity;
import dev.voidcraft.adapter.fabric.weapon.WeaponMountBlock;
import dev.voidcraft.adapter.fabric.weapon.WeaponRegistrations;
import dev.voidcraft.client.weapon.FlakShellLook;
import dev.voidcraft.client.weapon.FlakTurretLod;
import dev.voidcraft.client.weapon.FlakTurretMotion;
import dev.voidcraft.model.component.ComponentGrade;
import java.util.function.Function;
import net.fabricmc.fabric.api.client.rendering.v1.BlockEntityRendererRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Draws a flak cannon's turret (Issue #716): the housing that traverses about the block's facing, the
 * barrels that elevate inside the class's arc and recoil one by one on the server's shots, the capacitor
 * glow along the housing and the heat at each muzzle. The fixed base and traverse ring are the block
 * model. Everything it draws comes from a pure read of {@link FlakTurretClientState}; it moves nothing, so
 * a viewscreen's nested pass draws the same turret again rather than a second one a tick ahead.
 */
public final class FlakCannonRenderer implements BlockEntityRenderer<FlakCannonBlockEntity> {

    private static final int CHARGE_RGB = 0x4FD8FF;
    private static final int TRACK_RGB = 0xFF9A3C;
    private static final int HEAT_RGB = 0xFF6A1E;

    /** Housing half-width, height, barrel count spacing, barrel width and length, in sixteenths. */
    private record Shape(float halfWidth, float height, float[] barrelOffsets, float barrelWidth, float barrelLength,
            String suffix) {
    }

    private static final Shape LIGHT = new Shape(4f, 5f, new float[] {0f}, 2f, 10f, "_light");
    private static final Shape STANDARD = new Shape(5f, 5f, new float[] {-2.5f, 2.5f}, 2f, 11f, "");
    private static final Shape CAPITAL = new Shape(6f, 6f, new float[] {-3.75f, 0f, 3.75f}, 2.5f, 13f, "_capital");
    /** ADR-0174: a broader, taller housing with four barrels. */
    private static final Shape SUPERCAPITAL = new Shape(6.5f, 6.5f, new float[] {-4.5f, -1.5f, 1.5f, 4.5f}, 2.25f,
            14f, "_supercapital");
    /** ADR-0174: the widest housing, five barrels and the longest reach. */
    private static final Shape STRATEGIC = new Shape(7f, 7f, new float[] {-5f, -2.5f, 0f, 2.5f, 5f}, 2f, 15f,
            "_strategic");

    @SuppressWarnings("deprecation")
    static void registerAll() {
        BlockEntityRendererRegistry.register(FlakCannonBlockEntity.type(), context -> new FlakCannonRenderer());
    }

    /**
     * @param block a block
     * @return its flak class, or null when it is not a flak cannon
     */
    static ComponentGrade gradeOf(Block block) {
        if (block == WeaponRegistrations.FLAK_CANNON_LIGHT_BLOCK) {
            return ComponentGrade.LIGHT;
        }
        if (block == WeaponRegistrations.FLAK_CANNON_BLOCK) {
            return ComponentGrade.STANDARD;
        }
        if (block == WeaponRegistrations.FLAK_CANNON_CAPITAL_BLOCK) {
            return ComponentGrade.CAPITAL;
        }
        return null;
    }

    /**
     * @param state a block state
     * @return the flak mount it is, or null
     */
    static FlakTurretClientState.Mount mountOf(BlockState state) {
        ComponentGrade grade = gradeOf(state.getBlock());
        if (grade == null || !state.hasProperty(WeaponMountBlock.FACING)) {
            return null;
        }
        return new FlakTurretClientState.Mount(state.getValue(WeaponMountBlock.FACING).get3DDataValue(), grade);
    }

    @Override
    public void render(FlakCannonBlockEntity entity, float partialTick, PoseStack poses, MultiBufferSource buffers,
            int light, int overlay) {
        FlakTurretClientState.Mount mount = mountOf(entity.getBlockState());
        if (mount == null) {
            return;
        }
        boolean reduced = AccessibilityHolder.get().motionReduced();
        FlakTurretClientState.Pose pose = FlakTurretClientState.pose(entity.getBlockPos().asLong(), mount,
                partialTick, reduced);
        // The pose stack's translation is the block's offset from the camera, in the ship's frame on a hull.
        double metres = poses.last().pose().getTranslation(new Vector3f()).length();
        draw(mount, pose, poses, buffers, light, overlay, FlakTurretLod.of(metres, FlakTurretClient.quality()));
    }

    @Override
    public int getViewDistance() {
        return FlakTurretLod.VIEW_BLOCKS;
    }

    /**
     * Draws one turret in a pose; also used by the preview harness.
     *
     * @param mount the block's facing and class
     * @param pose what to draw
     * @param poses the pose stack, at the block's corner
     * @param buffers the buffers
     * @param light packed light
     * @param overlay packed overlay
     */
    public static void draw(FlakTurretClientState.Mount mount, FlakTurretClientState.Pose pose, PoseStack poses,
            MultiBufferSource buffers, int light, int overlay) {
        draw(mount, pose, poses, buffers, light, overlay, FlakTurretLod.NEAR);
    }

    /**
     * Draws one turret in a pose at a level of detail.
     *
     * @param mount the block's facing and class
     * @param pose what to draw
     * @param poses the pose stack, at the block's corner
     * @param buffers the buffers
     * @param light packed light
     * @param overlay packed overlay
     * @param lod how much of it to draw
     */
    public static void draw(FlakTurretClientState.Mount mount, FlakTurretClientState.Pose pose, PoseStack poses,
            MultiBufferSource buffers, int light, int overlay, FlakTurretLod lod) {
        draw(mount, pose, poses, buffers, light, overlay, lod,
                Minecraft.getInstance().getTextureAtlas(InventoryMenu.BLOCK_ATLAS));
    }

    static void draw(FlakTurretClientState.Mount mount, FlakTurretClientState.Pose pose, PoseStack poses,
            MultiBufferSource buffers, int light, int overlay, FlakTurretLod lod,
            Function<ResourceLocation, TextureAtlasSprite> atlas) {
        Shape shape = switch (mount.grade()) {
            case LIGHT -> LIGHT;
            case STANDARD -> STANDARD;
            case CAPITAL -> CAPITAL;
            case SUPERCAPITAL -> SUPERCAPITAL;
            case STRATEGIC -> STRATEGIC;
        };
        TextureAtlasSprite housing = atlas.apply(texture("flak_cannon_housing" + shape.suffix()));
        TextureAtlasSprite barrel = atlas.apply(texture("flak_cannon_barrel" + shape.suffix()));
        TextureAtlasSprite muzzle = atlas.apply(texture("flak_cannon_muzzle"));
        VertexConsumer solid = buffers.getBuffer(RenderType.entityCutout(InventoryMenu.BLOCK_ATLAS));

        poses.pushPose();
        poses.translate(0.5, 0.5, 0.5);
        switch (mount.facing()) {
            case 0 -> poses.mulPose(Axis.XP.rotationDegrees(180f));
            case 2 -> poses.mulPose(Axis.XP.rotationDegrees(-90f));
            case 3 -> poses.mulPose(Axis.XP.rotationDegrees(90f));
            case 4 -> poses.mulPose(Axis.ZP.rotationDegrees(90f));
            case 5 -> poses.mulPose(Axis.ZP.rotationDegrees(-90f));
            default -> {
            }
        }
        poses.scale(1f / 16f, 1f / 16f, 1f / 16f);
        poses.mulPose(Axis.YP.rotationDegrees((float) pose.yaw()));
        poses.translate(0.0, 0.0, -pose.housingKick());

        float w = shape.halfWidth();
        float h = shape.height();
        box(solid, poses, -w, 0f, -w, w, h, w, housing, light, overlay, 1f);
        // Trunnion cheeks either side of the barrels.
        float cheek = w + 0.01f;
        if (lod.drawsCheeks()) {
            box(solid, poses, -cheek, h * 0.35f, -1.5f, -w + 1f, h * 0.85f, 1.5f, housing, light, overlay, 0.8f);
            box(solid, poses, w - 1f, h * 0.35f, -1.5f, cheek, h * 0.85f, 1.5f, housing, light, overlay, 0.8f);
        }

        Matrix4f housingPose = poses.last().pose();
        poses.pushPose();
        poses.translate(0.0, h * 0.6, 0.0);
        poses.mulPose(Axis.XP.rotationDegrees((float) -pose.elevation()));
        float half = shape.barrelWidth() / 2f;
        float length = shape.barrelLength();
        float[] offsets = shape.barrelOffsets();
        // A mantlet the barrels pass through.
        box(solid, poses, offsets[0] - half - 1f, -half - 1f, -2f, offsets[offsets.length - 1] + half + 1f,
                half + 1f, 1.5f, housing, light, overlay, 0.9f);
        for (int i = 0; i < offsets.length; i++) {
            float back = barrelRecoil(pose, i);
            float x = offsets[i];
            float z0 = -3f - back;
            float z1 = length - back;
            box(solid, poses, x - half, -half, z0, x + half, half, z1 - 1f, barrel, light, overlay, 1f);
            box(solid, poses, x - half - 0.25f, -half - 0.25f, z1 - 1f, x + half + 0.25f, half + 0.25f, z1, muzzle,
                    light, overlay, 1f);
        }

        // The buffer source can reuse one builder for these layers.
        // Submit each layer's vertices before requesting another format.
        if (lod.drawsGlow()) {
            VertexConsumer glow = buffers.getBuffer(RenderType.lightning());
            int strip = pose.tracking() ? TRACK_RGB : CHARGE_RGB;
            float alpha = (float) (0.75 * pose.charge());
            glowBox(glow, housingPose, -w - 0.05f, 0.8f, -w + 1f, -w + 0.15f, 1.6f, w - 1f, strip, alpha);
            glowBox(glow, housingPose, w - 0.15f, 0.8f, -w + 1f, w + 0.05f, 1.6f, w - 1f, strip, alpha);
            glowBox(glow, housingPose, -w + 1f, 0.8f, -w - 0.05f, w - 1f, 1.6f, -w + 0.15f, strip, alpha);
            Matrix4f barrelPose = poses.last().pose();
            for (int i = 0; i < offsets.length; i++) {
                double heat = i < pose.heat().length ? pose.heat()[i] : 0.0;
                if (heat > 0.01) {
                    float x = offsets[i];
                    float tip = length - barrelRecoil(pose, i);
                    glowBox(glow, barrelPose, x - half - 0.3f, -half - 0.3f, tip - 3f, x + half + 0.3f,
                            half + 0.3f, tip + 0.05f, HEAT_RGB, (float) (0.5 * heat));
                }
            }
        }

        FlakShellLook look = FlakShellLook.of(mount.grade());
        double flashScale = AccessibilityHolder.get().flashReduced() ? 0.45 : 1.0;
        for (int i = 0; i < offsets.length; i++) {
            float tip = length - barrelRecoil(pose, i);
            double since = i < pose.sinceShot().length ? pose.sinceShot()[i] : -1.0;
            muzzle(buffers, poses, look, offsets[i], tip, half, since, flashScale, overlay, lod.drawsFlashDetail());
        }
        poses.popPose();
        poses.popPose();
    }

    private static float barrelRecoil(FlakTurretClientState.Pose pose, int barrel) {
        return (float) (barrel < pose.recoil().length ? pose.recoil()[barrel] : 0.0);
    }

    private static final ResourceLocation FX = new ResourceLocation("voidcraft", "textures/effect/flak_fx.png");
    /** The same tiles with the shape in the colour: eyes adds colour and ignores alpha. */
    private static final ResourceLocation FX_ADD = new ResourceLocation("voidcraft",
            "textures/effect/flak_fx_add.png");

    /**
     * The layered muzzle flash at one barrel's tip, in the barrel's frame (+Z out of the muzzle): a forward
     * flame of crossed planes, a star disc across the bore, flame petals thrown off at an angle, side jets
     * from a capital's muzzle brake, and a smoke puff that lingers after the flash. Drawn in the ship's
     * frame with the turret, so it stays on the barrel on a moving hull.
     */
    private static void muzzle(MultiBufferSource buffers, PoseStack poses, FlakShellLook look, float x, float tip,
            float half, double since, double flashScale, int overlay, boolean detail) {
        double flash = look.flash(since) * flashScale;
        double smoke = detail ? look.smoke(since) : 0.0;
        if (flash <= 0.0 && smoke <= 0.0) {
            return;
        }
        poses.pushPose();
        poses.translate(x, 0.0, tip);
        int full = 0xF000F0;
        if (flash > 0.0) {
            VertexConsumer add = buffers.getBuffer(RenderType.eyes(FX_ADD));
            float t = (float) (since / look.flashTicks());
            float length = (float) (look.flashLength() * (0.7 + 0.5 * t));
            float width = (float) (look.flashWidth() * (1.0 - 0.3 * t));
            float a = (float) flash;
            for (int plane = 0; plane < 3; plane++) {
                poses.pushPose();
                poses.mulPose(Axis.ZP.rotationDegrees(plane * 60f + (float) since * 25f));
                fxGlow(add, poses, -width / 2, 0f, -length * 0.2f, width / 2, 0f, length, 0, 0xFFE6A0, a, overlay,
                        full);
                fxGlow(add, poses, -width / 4, 0f, -length * 0.15f, width / 4, 0f, length * 0.55f, 0, 0xFFFFF0, a,
                        overlay,
                        full);
                poses.popPose();
            }
            // The star across the bore, seen from ahead as the flash itself.
            float disc = width * 1.8f;
            fxDisc(add, poses, disc * 1.6f, 0, 0xFF9A40, a * 0.7f, overlay, full);
            fxDisc(add, poses, disc, 1, 0xFFF4D0, a, overlay, full);
            for (int petal = 0; detail && petal < look.flashPetals(); petal++) {
                poses.pushPose();
                poses.mulPose(Axis.ZP.rotationDegrees(360f * petal / look.flashPetals() + 17f));
                poses.mulPose(Axis.XP.rotationDegrees(-38f));
                fxGlow(add, poses, -width / 5, 0f, 0f, width / 5, 0f, length * 0.45f, 0, 0xFFB050, a * 0.8f, overlay,
                        full);
                poses.popPose();
            }
            if (detail && look.sideJets()) {
                for (int side = -1; side <= 1; side += 2) {
                    poses.pushPose();
                    poses.mulPose(Axis.YP.rotationDegrees(side * 90f));
                    fxGlow(add, poses, -width / 4, 0f, 0f, width / 4, 0f, width * 1.3f, 0, 0xFFC060, a * 0.9f,
                            overlay, full);
                    poses.popPose();
                }
            }
        }
        if (smoke > 0.0) {
            VertexConsumer haze = buffers.getBuffer(RenderType.entityTranslucent(FX));
            float grow = (float) (since / look.smokeTicks());
            float size = (float) (look.flashWidth() * (1.0 + 2.2 * grow));
            poses.pushPose();
            poses.translate(0.0, 0.0, look.flashLength() * (0.2 + 0.6 * grow));
            for (int plane = 0; plane < 3; plane++) {
                poses.pushPose();
                if (plane == 1) {
                    poses.mulPose(Axis.YP.rotationDegrees(90f));
                } else if (plane == 2) {
                    poses.mulPose(Axis.XP.rotationDegrees(90f));
                }
                poses.mulPose(Axis.ZP.rotationDegrees(grow * 40f + plane * 33f));
                fxQuad(haze, poses, -size / 2, -size / 2, 0f, size / 2, size / 2, 0f, 2 + (plane & 1), 0x8A8680,
                        (float) smoke, overlay, 0xF000F0);
                poses.popPose();
            }
            poses.popPose();
        }
        poses.popPose();
    }

    /** A flat quad from one corner to the other in the XY or XZ plane, textured by one atlas tile. */
    private static void fxQuad(VertexConsumer out, PoseStack poses, float x0, float y0, float z0, float x1, float y1,
            float z1, int tile, int rgb, float alpha, int overlay, int light) {
        Matrix4f m = poses.last().pose();
        Matrix3f n = poses.last().normal();
        float u0 = (tile % 2) * 0.5f + 1f / 128f;
        float v0 = (tile / 2) * 0.5f + 1f / 128f;
        float u1 = u0 + 0.5f - 2f / 128f;
        float v1 = v0 + 0.5f - 2f / 128f;
        float r = ((rgb >> 16) & 0xFF) / 255f;
        float g = ((rgb >> 8) & 0xFF) / 255f;
        float b = (rgb & 0xFF) / 255f;
        // Either a plane along the bore (y fixed, x across, z along) or a plane across it (z fixed).
        float[][] corners = {{x0, y0, z0}, {x1, y0, z0}, {x1, y1, z1}, {x0, y1, z1}};
        float[][] uv = {{u0, v1}, {u1, v1}, {u1, v0}, {u0, v0}};
        // Both windings: the effect render types cull back faces, and a flash is seen from every side.
        for (int k = 0; k < 8; k++) {
            int i = k < 4 ? k : 7 - k;
            out.vertex(m, corners[i][0], corners[i][1], corners[i][2]).color(r, g, b, alpha).uv(uv[i][0], uv[i][1])
                    .overlayCoords(overlay).uv2(light).normal(n, 0f, 1f, 0f).endVertex();
        }
    }

    /** An additive quad: the fade goes into the colour, since the eyes blend ignores alpha. */
    private static void fxGlow(VertexConsumer out, PoseStack poses, float x0, float y0, float z0, float x1, float y1,
            float z1, int tile, int rgb, float alpha, int overlay, int light) {
        float a = Math.max(0f, Math.min(1f, alpha));
        int r = Math.round(((rgb >> 16) & 0xFF) * a);
        int g = Math.round(((rgb >> 8) & 0xFF) * a);
        int b = Math.round((rgb & 0xFF) * a);
        fxQuad(out, poses, x0, y0, z0, x1, y1, z1, tile, (r << 16) | (g << 8) | b, 1f, overlay, light);
    }

    /** An additive square across the bore, centred on it. */
    private static void fxDisc(VertexConsumer out, PoseStack poses, float size, int tile, int rgb, float alpha,
            int overlay, int light) {
        fxGlow(out, poses, -size / 2, -size / 2, 0.05f, size / 2, size / 2, 0.05f, tile, rgb, alpha, overlay, light);
    }

    private static ResourceLocation texture(String name) {
        return new ResourceLocation("voidcraft", "block/" + name);
    }

    private static void box(VertexConsumer out, PoseStack poses, float x0, float y0, float z0, float x1, float y1,
            float z1, TextureAtlasSprite sprite, int light, int overlay, float shade) {
        Matrix4f m = poses.last().pose();
        Matrix3f n = poses.last().normal();
        float u0 = sprite.getU0();
        float u1 = sprite.getU1();
        float v0 = sprite.getV0();
        float v1 = sprite.getV1();
        quad(out, m, n, x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0, 0, 1, 0, u0, u1, v0, v1, light, overlay, shade);
        quad(out, m, n, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, 0, -1, 0, u0, u1, v0, v1, light, overlay,
                shade * 0.5f);
        quad(out, m, n, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, 0, 0, 1, u0, u1, v0, v1, light, overlay,
                shade * 0.8f);
        quad(out, m, n, x0, y0, z0, x0, y1, z0, x1, y1, z0, x1, y0, z0, 0, 0, -1, u0, u1, v0, v1, light, overlay,
                shade * 0.8f);
        quad(out, m, n, x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1, 1, 0, 0, u0, u1, v0, v1, light, overlay,
                shade * 0.6f);
        quad(out, m, n, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, -1, 0, 0, u0, u1, v0, v1, light, overlay,
                shade * 0.6f);
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    private static void quad(VertexConsumer out, Matrix4f m, Matrix3f n, float ax, float ay, float az, float bx,
            float by, float bz, float cx, float cy, float cz, float dx, float dy, float dz, float nx, float ny,
            float nz, float u0, float u1, float v0, float v1, int light, int overlay, float shade) {
        float c = Math.max(0f, Math.min(1f, shade));
        out.vertex(m, ax, ay, az).color(c, c, c, 1f).uv(u0, v0).overlayCoords(overlay).uv2(light)
                .normal(n, nx, ny, nz).endVertex();
        out.vertex(m, bx, by, bz).color(c, c, c, 1f).uv(u0, v1).overlayCoords(overlay).uv2(light)
                .normal(n, nx, ny, nz).endVertex();
        out.vertex(m, cx, cy, cz).color(c, c, c, 1f).uv(u1, v1).overlayCoords(overlay).uv2(light)
                .normal(n, nx, ny, nz).endVertex();
        out.vertex(m, dx, dy, dz).color(c, c, c, 1f).uv(u1, v0).overlayCoords(overlay).uv2(light)
                .normal(n, nx, ny, nz).endVertex();
    }

    private static void glowBox(VertexConsumer out, Matrix4f m, float x0, float y0, float z0, float x1,
            float y1, float z1, int rgb, float alpha) {
        if (alpha <= 0.01f) {
            return;
        }
        float r = ((rgb >> 16) & 0xFF) / 255f;
        float g = ((rgb >> 8) & 0xFF) / 255f;
        float b = (rgb & 0xFF) / 255f;
        float a = Math.min(1f, alpha);
        float[][] faces = {
            {x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0},
            {x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1},
            {x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1},
            {x0, y0, z0, x0, y1, z0, x1, y1, z0, x1, y0, z0},
            {x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1},
            {x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0},
        };
        for (float[] f : faces) {
            for (int v = 0; v < 12; v += 3) {
                out.vertex(m, f[v], f[v + 1], f[v + 2]).color(r, g, b, a).endVertex();
            }
        }
    }
}
