package dev.voidcraft.adapter.fabric.client.transporter;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.transporter.look.TransporterLook;
import dev.voidcraft.adapter.fabric.transporter.BeaconSignal;
import dev.voidcraft.adapter.fabric.transporter.TransportBeaconBlock;
import dev.voidcraft.adapter.fabric.transporter.TransporterCondition;
import dev.voidcraft.adapter.fabric.transporter.TransporterEmitterBlock;
import dev.voidcraft.adapter.fabric.transporter.TransporterEquipmentBlockEntity;
import dev.voidcraft.adapter.fabric.transporter.TransporterMachineBlock;
import dev.voidcraft.adapter.fabric.transporter.TransporterMotion;
import dev.voidcraft.adapter.fabric.transporter.TransporterPadBlock;
import dev.voidcraft.adapter.fabric.transporter.TransporterRegistrations;
import dev.voidcraft.client.transporter.TransporterEquipmentAnimation;
import dev.voidcraft.client.transporter.TransporterEquipmentAnimation.Motion;
import net.fabricmc.fabric.api.client.rendering.v1.BlockEntityRendererRegistry;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix4f;

/**
 * Animates a transporter core, pad, emitter and pattern buffer (plan sections 5.2 to 5.5, ADR-0152 Amendment 17) from
 * the {@code condition}, {@code motion} and {@code charge} block states the server writes and the level's game time,
 * so every client draws the same moment. Valkyrien Skies draws block entities in their ship's own frame, so it rides a
 * moving deck. Additive light only, over the block's own model; a dark part draws nothing. Render thread only.
 */
public final class TransporterEquipmentRenderer implements BlockEntityRenderer<TransporterEquipmentBlockEntity> {

    private static final int CYAN = 0x8CE6FF;
    private static final int AMBER = 0xFFB833;
    private static final int RED = 0xFF4433;
    private static final int BEACON_GREEN = 0x40EC78;

    /** Registers the renderer; once. */
    @SuppressWarnings("deprecation")
    static void registerAll() {
        BlockEntityRendererRegistry.register(TransporterEquipmentBlockEntity.type(),
                context -> new TransporterEquipmentRenderer());
    }

    @Override
    public void render(TransporterEquipmentBlockEntity entity, float partialTick, PoseStack poses,
            MultiBufferSource buffers, int light, int overlay) {
        BlockState state = entity.getBlockState();
        if (entity.getLevel() != null && state.getBlock() instanceof TransportBeaconBlock) {
            beacon(buffers.getBuffer(RenderType.lightning()), poses.last().pose(), state, entity, partialTick);
            return;
        }
        if (!state.hasProperty(TransporterCondition.PROPERTY) || entity.getLevel() == null) {
            return;
        }
        TransporterCondition condition = state.getValue(TransporterCondition.PROPERTY);
        if (condition == TransporterCondition.OFFLINE) {
            return;
        }
        boolean damaged = condition == TransporterCondition.DAMAGED;
        long gameTime = entity.getLevel().getGameTime();
        int seed = entity.getBlockPos().hashCode();
        if (TransporterEquipmentAnimation.flickerOut(damaged, gameTime, seed)) {
            return;
        }
        double time = gameTime + partialTick;
        boolean reducedMotion = TransporterSettingsHolder.get().motionReduced(AccessibilityHolder.get());
        Motion motion = state.hasProperty(TransporterMotion.PROPERTY)
                ? Motion.named(state.getValue(TransporterMotion.PROPERTY).getSerializedName()) : Motion.IDLE;
        VertexConsumer glow = buffers.getBuffer(RenderType.lightning());
        Block block = state.getBlock();
        if (block instanceof TransporterPadBlock && block != TransporterRegistrations.BRIG_RECEIVER_BLOCK) {
            pad(glow, poses.last().pose(), motion, time, damaged, reducedMotion);
        } else if (block instanceof TransporterEmitterBlock
                && state.getValue(TransporterEmitterBlock.FACING) == Direction.DOWN) {
            // The beam itself comes from the lens where it is drawn as light (#1114).
            boolean beam = TransporterLook.loaded() && TransportEffects.beamAt(entity.getBlockPos());
            emitter(glow, poses.last().pose(), motion, time, damaged, reducedMotion, beam);
        } else if (block instanceof TransporterMachineBlock) {
            poses.pushPose();
            Direction facing = state.getValue(TransporterMachineBlock.FACING);
            poses.translate(0.5, 0.0, 0.5);
            poses.mulPose(Axis.YP.rotationDegrees(180.0f - facing.toYRot()));
            poses.translate(-0.5, 0.0, -0.5);
            if (isBuffer(block)) {
                buffer(glow, poses.last().pose(), motion, time, damaged);
            } else {
                core(glow, poses.last().pose(), motion, state.getValue(TransporterMachineBlock.CHARGE), time,
                        damaged, reducedMotion);
            }
            poses.popPose();
        }
    }

    /**
     * The beacon's antenna head (plan section 5.9): two crossed vanes over its status light, turning once every two
     * seconds while it transmits (still under reduced motion), green, amber on a low cell, red and flickering damaged.
     */
    private static void beacon(VertexConsumer glow, Matrix4f pose, BlockState state, TransporterEquipmentBlockEntity
            entity, float partialTick) {
        BeaconSignal signal = state.getValue(BeaconSignal.PROPERTY);
        if (signal == BeaconSignal.OFFLINE) {
            return;
        }
        long gameTime = entity.getLevel().getGameTime();
        boolean damaged = signal == BeaconSignal.DAMAGED;
        if (TransporterEquipmentAnimation.flickerOut(damaged, gameTime, entity.getBlockPos().hashCode())) {
            return;
        }
        boolean reducedMotion = TransporterSettingsHolder.get().motionReduced(AccessibilityHolder.get());
        double angle = reducedMotion ? 0.0 : (gameTime + partialTick) / 40.0 * Math.PI * 2;
        int rgb = switch (signal) {
            case LOW -> AMBER;
            case DAMAGED -> RED;
            default -> BEACON_GREEN;
        };
        float y = 12.6f / 16.0f;
        for (int vane = 0; vane < 2; vane++) {
            double a = angle + Math.PI * vane;
            annulus(glow, pose, 0.5, y, 0.5, 0.06, 0.34, a - 0.16, a + 0.16, 2, rgb, 0.85);
        }
        disc(glow, pose, 0.5, y + 0.002f, 0.5, 0.06, rgb, 0.9);
    }

    /** Whether a machine is a pattern buffer, whose lights are motes, rather than a core. */
    static boolean isBuffer(Block block) {
        return block == TransporterRegistrations.BUFFER_BLOCK
                || block == TransporterRegistrations.BUFFER_CAPITAL_BLOCK
                || block == TransporterRegistrations.BUFFER_SUPERCAPITAL_BLOCK
                || block == TransporterRegistrations.BUFFER_STRATEGIC_BLOCK;
    }

    /** Six petals round the lens, on the pad's top face, and the ring it sends up while charging or beaming. */
    private static void pad(VertexConsumer glow, Matrix4f pose, Motion motion, double time, boolean damaged,
            boolean reducedMotion) {
        int rgb = damaged ? RED : TransporterEquipmentAnimation.petalsAmber(motion) ? AMBER : CYAN;
        float y = 1.003f;
        int petals = TransporterEquipmentAnimation.PETALS;
        for (int petal = 0; petal < petals; petal++) {
            double brightness = TransporterEquipmentAnimation.petal(motion, petal, reducedMotion ? 0.0 : time, damaged);
            if (brightness <= 0.0) {
                continue;
            }
            // Clockwise from north seen from above: north is -Z, and clockwise turns toward +X.
            double from = -Math.PI / 2 + Math.PI * 2 * petal / petals + 0.08;
            double to = -Math.PI / 2 + Math.PI * 2 * (petal + 1) / petals - 0.08;
            annulus(glow, pose, 0.5, y, 0.5, 0.14, 0.41, from, to, 4, rgb, brightness * 0.75);
        }
        if (motion == Motion.BEAMING || motion == Motion.CHARGING) {
            disc(glow, pose, 0.5, y + 0.001f, 0.5, 0.12, rgb, motion == Motion.BEAMING ? 0.9 : 0.5);
        }
        double[] ring = TransporterEquipmentAnimation.risingRing(motion, reducedMotion ? 0.0 : time);
        if (ring[1] > 0.0) {
            float ringY = (float) (1.02 + ring[0] * 1.8);
            annulus(glow, pose, 0.5, ringY, 0.5, 0.40, 0.46, 0.0, Math.PI * 2, 24, rgb, ring[1]);
        }
    }

    /** Eight vanes round the emitter's lens, turning, and the bright cone under it while beaming. */
    private static void emitter(VertexConsumer glow, Matrix4f pose, Motion motion, double time, boolean damaged,
            boolean reducedMotion, boolean beam) {
        double turns = reducedMotion ? 0.0 : TransporterEquipmentAnimation.vaneTurnsPerSecond(motion);
        double angle = time / 20.0 * turns * Math.PI * 2;
        double glowShare = TransporterEquipmentAnimation.vaneGlow(motion);
        float y = 1.0f - TransporterEmitterBlock.PLATE_PIXELS / 16.0f - 0.004f;
        int vanes = TransporterEquipmentAnimation.VANES;
        for (int vane = 0; vane < vanes; vane++) {
            boolean sparking = damaged && vane == 0;
            double a = angle + Math.PI * 2 * vane / vanes;
            annulus(glow, pose, 0.5, y, 0.5, 0.16, 0.38, a - 0.12, a + 0.12, 1, sparking ? RED : CYAN,
                    sparking ? 0.9 : glowShare * 0.7);
        }
        disc(glow, pose, 0.5, y - 0.002f, 0.5, 0.12, CYAN, Math.max(0.15, glowShare));
        double cone = TransporterEquipmentAnimation.cone(motion);
        if (cone > 0.0 && !beam) {
            cone(glow, pose, 0.5, y - 0.01f, 0.5, 0.14, 0.42, 1.0f, CYAN, cone * 0.45);
        }
    }

    /** The core's glass column on its front face, its coil turning inside, and the status lens under it. */
    private static void core(VertexConsumer glow, Matrix4f pose, Motion motion, int charge, double time,
            boolean damaged, boolean reducedMotion) {
        double[] column = TransporterEquipmentAnimation.column(motion, charge, reducedMotion ? 0.0 : time);
        float z = -0.004f;
        float x0 = 0.375f;
        float x1 = 0.625f;
        float bottom = 0.2f;
        float top = bottom + (float) (0.65 * column[0]);
        quadZ(glow, pose, x0, bottom, x1, top, z, damaged ? RED : CYAN, column[1] * 0.6);
        double turns = reducedMotion ? 0.0 : TransporterEquipmentAnimation.coilTurnsPerSecond(motion, charge);
        double phase = time / 20.0 * turns;
        for (int bar = 0; bar < 4; bar++) {
            double height = ((phase + bar / 4.0) % 1.0 + 1.0) % 1.0;
            float barY = bottom + (float) (0.65 * height);
            double across = Math.abs(Math.cos((phase + bar / 4.0) * Math.PI * 2));
            float half = (float) (0.02 + 0.1 * across);
            quadZ(glow, pose, 0.5f - half, barY, 0.5f + half, barY + 0.025f, z - 0.001f, CYAN, column[1] * 0.8);
        }
        int lens = TransporterEquipmentAnimation.lens(motion, damaged).rgb();
        quadZ(glow, pose, 0.3f, 0.08f, 0.7f, 0.13f, z, lens, 0.85);
    }

    /** A buffer's motes in its column, drifting idle and streaming upward while beaming. */
    private static void buffer(VertexConsumer glow, Matrix4f pose, Motion motion, double time, boolean damaged) {
        int rgb = damaged ? RED : CYAN;
        for (int mote = 0; mote < TransporterEquipmentAnimation.MOTES; mote++) {
            double height = TransporterEquipmentAnimation.moteHeight(motion, mote, time);
            float y = 0.18f + (float) (0.64 * height);
            double around = mote * 2.39996;
            float x = 0.5f + (float) (Math.cos(around) * 0.12);
            float zz = 0.5f + (float) (Math.sin(around) * 0.12);
            double strength = (motion == Motion.BEAMING ? 0.9 : 0.5) * Math.sin(Math.PI * height);
            float size = 0.025f;
            quadZ(glow, pose, x - size, y - size, x + size, y + size, zz, rgb, strength);
            quadX(glow, pose, zz - size, y - size, zz + size, y + size, x, rgb, strength);
        }
    }

    private static void annulus(VertexConsumer glow, Matrix4f pose, double cx, float y, double cz, double inner,
            double outer, double from, double to, int segments, int rgb, double strength) {
        int a = alpha(strength);
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        for (int i = 0; i < segments; i++) {
            double a0 = from + (to - from) * i / segments;
            double a1 = from + (to - from) * (i + 1) / segments;
            quad(glow, pose, r, g, b,
                    new double[] {cx + Math.cos(a0) * inner, y, cz + Math.sin(a0) * inner, a},
                    new double[] {cx + Math.cos(a0) * outer, y, cz + Math.sin(a0) * outer, a},
                    new double[] {cx + Math.cos(a1) * outer, y, cz + Math.sin(a1) * outer, a},
                    new double[] {cx + Math.cos(a1) * inner, y, cz + Math.sin(a1) * inner, a});
        }
    }

    private static void disc(VertexConsumer glow, Matrix4f pose, double cx, float y, double cz, double radius,
            int rgb, double strength) {
        annulus(glow, pose, cx, y, cz, 0.0, radius, 0.0, Math.PI * 2, 12, rgb, strength);
    }

    /** A downward cone, bright at the lens and gone at its foot. */
    private static void cone(VertexConsumer glow, Matrix4f pose, double cx, float y, double cz, double top,
            double foot, float length, int rgb, double strength) {
        int a = alpha(strength);
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        int sides = 12;
        for (int i = 0; i < sides; i++) {
            double a0 = Math.PI * 2 * i / sides;
            double a1 = Math.PI * 2 * (i + 1) / sides;
            quad(glow, pose, r, g, b,
                    new double[] {cx + Math.cos(a0) * top, y, cz + Math.sin(a0) * top, a},
                    new double[] {cx + Math.cos(a1) * top, y, cz + Math.sin(a1) * top, a},
                    new double[] {cx + Math.cos(a1) * foot, y - length, cz + Math.sin(a1) * foot, 0},
                    new double[] {cx + Math.cos(a0) * foot, y - length, cz + Math.sin(a0) * foot, 0});
        }
    }

    /** A rectangle facing -Z (a machine's front once turned to its facing). */
    private static void quadZ(VertexConsumer glow, Matrix4f pose, float x0, float y0, float x1, float y1, float z,
            int rgb, double strength) {
        int a = alpha(strength);
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        quad(glow, pose, r, g, b,
                new double[] {x0, y0, z, a},
                new double[] {x0, y1, z, a},
                new double[] {x1, y1, z, a},
                new double[] {x1, y0, z, a});
    }

    /** A rectangle facing -X. */
    private static void quadX(VertexConsumer glow, Matrix4f pose, float z0, float y0, float z1, float y1, float x,
            int rgb, double strength) {
        int a = alpha(strength);
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        quad(glow, pose, r, g, b,
                new double[] {x, y0, z0, a},
                new double[] {x, y1, z0, a},
                new double[] {x, y1, z1, a},
                new double[] {x, y0, z1, a});
    }

    /**
     * One quad, drawn with both windings: the light is seen from either side, and the render type culls back faces.
     *
     * @param corners four corners in order, each {x, y, z, alpha}
     */
    private static void quad(VertexConsumer glow, Matrix4f pose, int r, int g, int b, double[]... corners) {
        for (int i = 0; i < 4; i++) {
            corner(glow, pose, corners[i], r, g, b);
        }
        for (int i = 3; i >= 0; i--) {
            corner(glow, pose, corners[i], r, g, b);
        }
    }

    private static void corner(VertexConsumer glow, Matrix4f pose, double[] at, int r, int g, int b) {
        glow.vertex(pose, (float) at[0], (float) at[1], (float) at[2]).color(r, g, b, (int) at[3]).endVertex();
    }

    private static int alpha(double strength) {
        return (int) Math.round(Math.max(0.0, Math.min(1.0, strength)) * 255);
    }

    @Override
    public boolean shouldRenderOffScreen(TransporterEquipmentBlockEntity entity) {
        // The pad's rising ring climbs 1.8 m above its own cell.
        return true;
    }
}
