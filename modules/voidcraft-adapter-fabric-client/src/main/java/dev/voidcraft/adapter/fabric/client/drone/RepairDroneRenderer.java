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
        } else if (drone.thrust().x > .25f && drone.state() == DroneState.TRANSIT) {
            // The exhaust stays small enough to leave the articulated nozzles readable.
            Vec3 rear = local.add(rotate(drone, new Vec3(0, -.14, originHeight(drone))));
            Vector3d exhaust = matrix.transformPosition(rear.x, rear.y, rear.z, new Vector3d());
            Vector3d velocity = matrix.transformDirection(Math.sin(Math.toRadians(drone.bearing())) * .04,
                    -.012, Math.cos(Math.toRadians(drone.bearing())) * .04, new Vector3d());
            drone.level().addParticle(ParticleTypes.END_ROD, exhaust.x, exhaust.y, exhaust.z,
                    velocity.x, velocity.y, velocity.z);
        }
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
            poses.mulPose(Axis.YP.rotationDegrees(drone.bearing()));
            poses.mulPose(Axis.XP.rotationDegrees(drone.elevation()));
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

    static Vec3 rotate(RepairDroneEntity drone, Vec3 point) {
        return point.xRot((float) -Math.toRadians(drone.elevation()))
                .yRot((float) Math.toRadians(drone.bearing()));
    }

    static double originHeight(RepairDroneEntity drone) {
        return switch (drone.grade()) {
            case LIGHT -> .34;
            case STANDARD -> .45;
            case CAPITAL -> .85;
        };
    }
}
