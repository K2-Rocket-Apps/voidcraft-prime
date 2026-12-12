package dev.voidcraft.adapter.fabric.client.drone;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.drone.RepairDroneEntity;
import dev.voidcraft.adapter.vs.client.defense.VsShipHide;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.model.drone.DroneState;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.renderer.GeoEntityRenderer;
import software.bernie.geckolib.util.RenderUtils;

/** Uses vanilla entity tracking for interest and the client's interpolated ship frame for the actual draw. */
final class RepairDroneRenderer extends GeoEntityRenderer<RepairDroneEntity> {

    private final RepairDroneModel droneModel;
    private final WeakHashMap<RepairDroneEntity, Long> effects = new WeakHashMap<>();

    RepairDroneRenderer(EntityRendererProvider.Context context) {
        this(context, new RepairDroneModel());
    }

    private RepairDroneRenderer(EntityRendererProvider.Context context, RepairDroneModel model) {
        super(context, model);
        droneModel = model;
        addRenderLayer(new GlowmaskLayer<>(this));
    }

    @Override
    public void render(RepairDroneEntity drone, float yaw, float partial, PoseStack poses,
            MultiBufferSource buffers, int light) {
        if (VsShipHide.hides(drone.ship())) {
            return;
        }
        var transform = VsClientShipTransforms.renderShipToWorld(drone.level(), drone.ship());
        if (transform.isEmpty()) {
            return;
        }
        var matrix = transform.orElseThrow();
        Vec3 local = drone.localPose(partial);
        Vector3d world = matrix.transformPosition(local.x, local.y, local.z, new Vector3d());
        poses.pushPose();
        poses.translate(world.x - Mth.lerp(partial, drone.xOld, drone.getX()),
                world.y - Mth.lerp(partial, drone.yOld, drone.getY()),
                world.z - Mth.lerp(partial, drone.zOld, drone.getZ()));
        poses.mulPose(new Quaternionf(matrix.getNormalizedRotation(new Quaterniond())));
        int frameLight = LevelRenderer.getLightColor(drone.level(), BlockPos.containing(world.x, world.y, world.z));
        super.render(drone, yaw, partial, poses, buffers, frameLight);
        if (!drone.paused() && (drone.state() == DroneState.VERIFYING
                || (drone.state() == DroneState.SCANNING && drone.stateTicks() < 10))) {
            scan(drone, poses.last(), buffers, local, partial);
        }
        poses.popPose();

        if (Minecraft.getInstance().gameRenderer.getMainCamera().getPosition()
                .distanceToSqr(world.x, world.y, world.z) > 32 * 32) {
            return;
        }
        long tick = drone.level().getGameTime();
        boolean reduced = AccessibilityHolder.get().flashReduced();
        if (tick % (reduced ? 10 : 3) != 0 || Long.valueOf(tick).equals(effects.put(drone, tick))) {
            return;
        }
        Vec3 contact = droneModel.contact();
        if (contact != null) {
            Vector3d tip = matrix.transformPosition(contact.x, contact.y, contact.z, new Vector3d());
            drone.level().addParticle(reduced ? ParticleTypes.WAX_ON : ParticleTypes.ELECTRIC_SPARK,
                    tip.x, tip.y, tip.z, 0, .018, 0);
        } else if (drone.thrust().x > .25f && drone.state() == DroneState.TRANSIT
                && drone.roofClearance(partial) >= .9f) {
            // The exhaust stays small enough to leave the articulated nozzles readable.
            Vec3 rear = local.add(rotate(drone, new Vec3(0, -.14, originHeight(drone)), partial));
            Vector3d exhaust = matrix.transformPosition(rear.x, rear.y, rear.z, new Vector3d());
            double angle = Math.toRadians(drone.orientation(partial).x);
            Vector3d velocity = matrix.transformDirection(Math.sin(angle) * .04, -.012,
                    Math.cos(angle) * .04, new Vector3d());
            drone.level().addParticle(ParticleTypes.END_ROD, exhaust.x, exhaust.y, exhaust.z,
                    velocity.x, velocity.y, velocity.z);
        }
    }

    private void scan(RepairDroneEntity drone, PoseStack.Pose pose, MultiBufferSource buffers, Vec3 local,
            float partial) {
        if (drone.target().isEmpty()) {
            return;
        }
        Vec3 lens = droneModel.sensor(drone, partial);
        if (lens == null) {
            return;
        }
        Vec3 center = Vec3.atCenterOf(drone.target().orElseThrow()).subtract(local);
        Vec3 outward = center.normalize().reverse();
        double face = Math.max(Math.abs(outward.x), Math.max(Math.abs(outward.y), Math.abs(outward.z)));
        if (face < .01 || center.lengthSqr() > 9) {
            return;
        }
        Vec3 side = Math.abs(outward.y) > .8 ? new Vec3(1, 0, 0) : outward.cross(new Vec3(0, 1, 0)).normalize();
        double sweep = .28 * (2 * Mth.clamp((drone.stateTicks() + partial) / 10, 0, 1) - 1);
        Vec3 end = center.add(outward.scale(.505 / face)).add(side.scale(sweep));
        Vec3 tangent = end.subtract(lens).normalize();
        int alpha = AccessibilityHolder.get().flashReduced() ? 75 : 120;
        VertexConsumer beam = buffers.getBuffer(RenderType.lines());
        scanVertex(beam, pose, lens, tangent, alpha);
        scanVertex(beam, pose, end, tangent, alpha);
    }

    private static void scanVertex(VertexConsumer beam, PoseStack.Pose pose, Vec3 point, Vec3 tangent, int alpha) {
        beam.vertex(pose.pose(), (float) point.x, (float) point.y, (float) point.z)
                .color(85, 218, 234, alpha)
                .normal(pose.normal(), (float) tangent.x, (float) tangent.y, (float) tangent.z).endVertex();
    }

    @Override
    protected void applyRotations(RepairDroneEntity drone, PoseStack poses, float age, float yaw, float partial) {
        // Bone evaluation follows this hook. Apply orientation and tool-contact correction together at the root.
    }

    @Override
    public void renderRecursively(PoseStack poses, RepairDroneEntity drone, GeoBone bone, RenderType type,
            MultiBufferSource buffers, VertexConsumer vertices, boolean rerender, float partial,
            int light, int overlay, float red, float green, float blue, float alpha) {
        poses.pushPose();
        if (bone.getParent() == null) {
            Vec3 adjust = droneModel.correction();
            poses.translate(adjust.x, adjust.y, adjust.z);
            Vec3 orientation = drone.orientation(partial);
            poses.mulPose(Axis.YP.rotationDegrees((float) orientation.x));
            poses.mulPose(Axis.XP.rotationDegrees((float) orientation.y));
            float fit = drone.cradleAlignment(partial);
            double platform = switch (drone.design()) {
                case BASTION -> 21;
                case STRAKE_PORT, STRAKE_STARBOARD -> 25.627;
                default -> 24.999;
            };
            double skid = switch (drone.grade()) {
                case LIGHT -> 2.1;
                case STANDARD -> 2.4;
                case CAPITAL -> 3.05;
                case SUPERCAPITAL, STRATEGIC -> throw dev.voidcraft.model.drone.DroneGrades.refuse(drone.grade());
            };
            double seated = 1.5 - (platform - skid) / 16;
            double z = drone.grade() == dev.voidcraft.model.component.ComponentGrade.CAPITAL ? 2.25 / 16 : 0;
            poses.translate(0, -Mth.lerp(fit, originHeight(drone), seated), fit * z);
        }
        super.renderRecursively(poses, drone, bone, type, buffers, vertices, rerender, partial,
                light, overlay, red, green, blue, alpha);
        if (!rerender && drone.state() == DroneState.REPAIRING && drone.componentWork() && !drone.paused()
                && bone.getName().equals("arm_left_tool_tip") && !drone.reservedPart().isEmpty()) {
            ResourceLocation part = ResourceLocation.tryParse(drone.reservedPart());
            if (part != null) {
                BuiltInRegistries.ITEM.getOptional(part).ifPresent(item -> {
                    RenderUtils.prepMatrixForBone(poses, bone);
                    poses.translate(bone.getPivotX() / 16, bone.getPivotY() / 16, bone.getPivotZ() / 16);
                    poses.scale(.23f, .23f, .23f);
                    Minecraft.getInstance().getItemRenderer().renderStatic(new ItemStack(item),
                            ItemDisplayContext.FIXED, light, OverlayTexture.NO_OVERLAY, poses, buffers,
                            drone.level(), drone.getId());
                });
            }
        }
        poses.popPose();
    }

    static Vec3 rotate(RepairDroneEntity drone, Vec3 point, float partial) {
        Vec3 orientation = drone.orientation(partial);
        return point.xRot((float) -Math.toRadians(orientation.y)).yRot((float) Math.toRadians(orientation.x));
    }

    static double originHeight(RepairDroneEntity drone) {
        return switch (drone.grade()) {
            case LIGHT -> .34;
            case STANDARD -> .45;
            case CAPITAL -> .85;
            case SUPERCAPITAL, STRATEGIC -> throw dev.voidcraft.model.drone.DroneGrades.refuse(drone.grade());
        };
    }
}
