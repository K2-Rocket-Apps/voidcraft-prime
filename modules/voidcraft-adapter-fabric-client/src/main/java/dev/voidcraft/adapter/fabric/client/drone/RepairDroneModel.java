package dev.voidcraft.adapter.fabric.client.drone;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.voidcraft.adapter.fabric.drone.RepairDroneEntity;
import dev.voidcraft.model.drone.DroneState;
import java.util.WeakHashMap;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.core.animation.AnimationState;
import software.bernie.geckolib.model.GeoModel;
import software.bernie.geckolib.util.RenderUtils;

/** Resolves the active tool's articulated tip in the same bone transforms used to draw it. */
final class RepairDroneModel extends GeoModel<RepairDroneEntity> {

    private Vec3 contact;
    private Vec3 correction = Vec3.ZERO;
    private record LastContact(Vec3 correction, double tick) {
    }
    private final WeakHashMap<RepairDroneEntity, LastContact> previous = new WeakHashMap<>();
    private static final String[] PODS = {"thruster_front_right", "thruster_front_left",
        "thruster_rear_right", "thruster_rear_left"};
    private static final String[] LIGHT_PODS = {"thruster_right", "thruster_left"};

    private static ResourceLocation asset(RepairDroneEntity drone, String folder, String suffix) {
        return new ResourceLocation("voidcraft", folder + "/entity/repair_drone_" + drone.grade().id() + suffix);
    }

    @Override
    public ResourceLocation getModelResource(RepairDroneEntity drone) {
        return asset(drone, "geo", ".geo.json");
    }

    @Override
    public ResourceLocation getAnimationResource(RepairDroneEntity drone) {
        return asset(drone, "animations", ".animation.json");
    }

    @Override
    public ResourceLocation getTextureResource(RepairDroneEntity drone) {
        return asset(drone, "textures", ".png");
    }

    @Override
    public void setCustomAnimations(RepairDroneEntity drone, long id, AnimationState<RepairDroneEntity> animation) {
        float partial = animation.getPartialTick();
        thrust(drone, partial);
        contact = null;
        correction = Vec3.ZERO;
        if (drone.target().isEmpty() || drone.paused()
                || (drone.state() != DroneState.SCANNING && drone.state() != DroneState.REPAIRING)) {
            LastContact last = previous.get(drone);
            if (last != null) {
                double elapsed = drone.level().getGameTime() + partial - last.tick;
                correction = last.correction.scale(Mth.clamp(1 - elapsed / 8, 0, 1));
                if (elapsed >= 8) {
                    previous.remove(drone);
                }
            }
            return;
        }
        GeoBone tip = getBone(drone.componentWork() ? "arm_left_tool_tip" : "arm_right_tool_tip").orElse(null);
        if (tip == null) {
            return;
        }
        Vec3 end = bonePosition(tip);
        Vec3 at = drone.localPose(partial);
        Vec3 pivot = Vec3.atCenterOf(drone.target().orElseThrow());
        Vec3 outward = at.subtract(pivot).normalize();
        double nearestFace = Math.max(Math.abs(outward.x), Math.max(Math.abs(outward.y), Math.abs(outward.z)));
        if (nearestFace < .5) {
            return;
        }
        Vec3 face = pivot.add(outward.scale(.5 / nearestFace));
        Vec3 along = Math.abs(outward.y) > .8 ? new Vec3(1, 0, 0) : outward.cross(new Vec3(0, 1, 0)).normalize();
        if (drone.support().isPresent() && !drone.support().equals(drone.target())) {
            // A missing plate has no centre face to weld. Follow its shared seam with the surviving hull.
            Vec3 edgeNormal = Vec3.atCenterOf(drone.support().orElseThrow()).subtract(pivot).normalize();
            face = face.add(edgeNormal.scale(.505));
            along = outward.cross(edgeNormal).normalize();
        }
        double seam = drone.weldContact() ? .14 * Math.sin((drone.stateTicks() + partial) * .075) : 0;
        Vec3 goal = face.add(along.scale(seam));
        Vec3 tool = RepairDroneRenderer.rotate(drone, end
                .subtract(0, RepairDroneRenderer.originHeight(drone), 0), partial);
        Vec3 offset = goal.subtract(at.add(tool));
        double reach = switch (drone.grade()) {
            case LIGHT -> .52;
            case STANDARD -> .96;
            case CAPITAL -> 1.38;
            case SUPERCAPITAL, STRATEGIC -> throw dev.voidcraft.model.drone.DroneGrades.refuse(drone.grade());
        };
        double weight = drone.state() == DroneState.SCANNING
                ? Mth.clamp((drone.stateTicks() + partial - 10) / 10, 0, 1) : 1;
        correction = offset.scale(weight * Math.min(1, reach / Math.max(.001, offset.length())));
        previous.put(drone, new LastContact(correction, drone.level().getGameTime() + partial));
        Vec3 actual = at.add(tool).add(correction);
        if (drone.weldContact() && drone.support().isPresent() && actual.distanceToSqr(goal) < .0036) {
            contact = actual;
        }
    }

    private void thrust(RepairDroneEntity drone, float partial) {
        var state = drone.state();
        boolean cold = state == DroneState.DISABLED_ADRIFT || state == DroneState.RECOVERING
                || state == DroneState.DOCKED_IDLE || state == DroneState.DOCKED_CHARGING
                || state == DroneState.SERVICING;
        boolean moving = state == DroneState.TRANSIT || state.homebound();
        var sample = drone.thrust();
        float clearance = drone.roofClearance(partial);
        float tilt = (float) Math.toRadians(18 * sample.x + 46 * sample.y);
        String[] pods = drone.grade() == dev.voidcraft.model.component.ComponentGrade.LIGHT ? LIGHT_PODS : PODS;
        for (String pod : pods) {
            if (moving) {
                getBone(pod).ifPresent(bone -> bone.setRotX(bone.getInitialSnapshot().getRotX() - tilt));
            }
            if (clearance < 1) {
                getBone(pod).ifPresent(bone -> bone.setRotX(bone.getRotX() * clearance));
                String boom = pod.replace("thruster_", "boom_");
                getBone(boom).ifPresent(bone -> {
                    float folded = (float) Math.toRadians(boom.endsWith("right") ? 75 : -75);
                    bone.setRotZ(Mth.lerp(clearance, folded, bone.getRotZ()));
                });
            }
            getBone(pod + "_flame").ifPresent(bone -> {
                bone.setHidden(cold);
                if (moving) {
                    bone.setScaleY(.25f + .8f * sample.x + .4f * Math.max(0, sample.z));
                }
                if (clearance < 1) {
                    bone.setScaleY(Math.min(bone.getScaleY(), .05f + 1.5f * clearance));
                }
            });
        }
        String main = pods == LIGHT_PODS ? "booster_flame" : "main_engines_flame";
        getBone(main).ifPresent(bone -> {
            bone.setHidden(cold || clearance == 0);
            if (moving) {
                bone.setScaleZ((.15f + 1.25f * sample.x) * clearance);
            } else if (clearance < 1) {
                bone.setScaleZ(Math.min(bone.getScaleZ(), .05f + 1.5f * clearance));
            }
        });
    }

    Vec3 sensor(RepairDroneEntity drone, float partial) {
        GeoBone eye = getBone("sensor_iris").orElse(null);
        if (eye == null) {
            return null;
        }
        return RepairDroneRenderer.rotate(drone,
                bonePosition(eye).subtract(0, RepairDroneRenderer.originHeight(drone), 0), partial).add(correction);
    }

    private static Vec3 bonePosition(GeoBone bone) {
        PoseStack arm = new PoseStack();
        poseAncestors(arm, bone);
        Vector3f end = arm.last().pose().transformPosition(bone.getPivotX() / 16, bone.getPivotY() / 16,
                bone.getPivotZ() / 16, new Vector3f());
        return new Vec3(end.x, end.y, end.z);
    }

    Vec3 contact() {
        return contact;
    }

    Vec3 correction() {
        return correction;
    }

    private static void poseAncestors(PoseStack stack, GeoBone bone) {
        if (bone.getParent() != null) {
            poseAncestors(stack, bone.getParent());
        }
        RenderUtils.prepMatrixForBone(stack, bone);
    }
}
