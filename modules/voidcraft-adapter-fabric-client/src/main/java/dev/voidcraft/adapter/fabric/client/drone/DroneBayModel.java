package dev.voidcraft.adapter.fabric.client.drone;

import dev.voidcraft.adapter.fabric.drone.DroneBayControllerBlockEntity;
import dev.voidcraft.adapter.fabric.drone.DroneBayControllerBlockEntity.Motion;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import software.bernie.geckolib.core.animation.AnimationState;
import software.bernie.geckolib.model.GeoModel;

/** Positions the authored mechanisms at the server's actual travel, including a mid-stroke power loss. */
final class DroneBayModel extends GeoModel<DroneBayControllerBlockEntity> {

    private static final String[] ENDS = {"fore", "aft"};
    private static final String[] SIDES = {"left", "right"};

    private static String family(Motion motion) {
        return motion.variant().equals("endeavour_capital") ? "endeavour" : motion.variant();
    }

    @Override
    public ResourceLocation getModelResource(DroneBayControllerBlockEntity bay) {
        return new ResourceLocation("voidcraft", "geo/block/drone_bay_" + family(bay.motion()) + ".geo.json");
    }

    @Override
    public ResourceLocation getTextureResource(DroneBayControllerBlockEntity bay) {
        return new ResourceLocation("voidcraft", "textures/block/drone_bay_" + bay.motion().variant() + ".png");
    }

    @Override
    public ResourceLocation getAnimationResource(DroneBayControllerBlockEntity bay) {
        return new ResourceLocation("voidcraft",
                "animations/block/drone_bay_" + family(bay.motion()) + ".animation.json");
    }

    @Override
    public void setCustomAnimations(DroneBayControllerBlockEntity bay, long id,
            AnimationState<DroneBayControllerBlockEntity> state) {
        Motion now = bay.motion();
        Motion before = bay.previousMotion();
        float blend = bay.blend(state.getPartialTick()) / 100f;
        float outer = before.outer() / 100f + (now.outer() - before.outer()) * blend;
        float inner = before.inner() / 100f + (now.inner() - before.inner()) * blend;
        float raised = before.lift() / 100f + (now.lift() - before.lift()) * blend;
        float released = before.released() / 100f + (now.released() - before.released()) * blend;
        switch (family(now)) {
            case "bastion" -> bastion(outer, inner, raised);
            case "strake" -> strake(outer, raised);
            default -> endeavour(outer, raised);
        }
        float clamp = now.variant().equals("strake") ? 50 : 55;
        for (String end : ENDS) {
            rotate("clamp_" + end + "_left", 0, 0, clamp * released);
            rotate("clamp_" + end + "_right", 0, 0, -clamp * released);
        }
        float guide = now.variant().equals("bastion") ? 5 : now.variant().equals("strake") ? 14 : 12;
        float jaw = now.variant().equals("bastion") ? 7 : now.variant().equals("strake") ? 24 : 22;
        rotate("capture_guide_right", 0, 0, guide * released);
        rotate("capture_guide_left", 0, 0, -guide * released);
        rotate("capture_guide_right_jaw", 0, 0, jaw * released);
        rotate("capture_guide_left_jaw", 0, 0, -jaw * released);
        boolean approach = now.outer() == 100 && now.released() == 100 && !now.fault();
        for (int index = 1; index <= 12; index++) {
            visible("guide_light_" + index, approach);
        }
        for (int index = 1; index <= 4; index++) {
            visible("beacon_" + index + "_lamp", now.fault());
            visible("pad_light_" + index, !now.fault() && now.released() == 0);
        }
        visible("iris_seal", inner == 0);
        visible("outer_door_seal", outer == 0);
        visible("door_north_seal", outer == 0);
        visible("door_south_seal", outer == 0);
        visible("door_outboard_seal", outer == 0);
        visible("door_inboard_seal", outer == 0);
    }

    private void visible(String name, boolean show) {
        getBone(name).ifPresent(bone -> bone.setHidden(!show));
    }

    private void endeavour(float outer, float lift) {
        for (int index = 1; index <= 3; index++) {
            float u = Mth.clamp((stroke(outer) - (3 - index) * .15f) / .7f, 0, 1);
            move("door_south_seg_" + index, 0, liftDoor(outer), 24.5f * u);
            move("door_north_seg_" + index, 0, liftDoor(outer), -24.5f * u);
        }
        for (int index = 1; index <= 4; index++) {
            move("bolt_" + index, 0, 0, -2.6f * Math.min(1, outer * 8));
        }
        float angle = 19.3f * lift;
        float rise = 40 * (sin(4.3f + angle) - sin(4.3f));
        move("cradle_platform", 0, rise, 0);
        for (String side : SIDES) {
            move("scissor_" + side, 0, rise / 2, 0);
            rotate("scissor_" + side + "_a", angle, 0, 0);
            rotate("scissor_" + side + "_b", -angle, 0, 0);
        }
    }

    private void strake(float outer, float lift) {
        float slide = stroke(outer);
        float first = Mth.clamp(slide / .85f, 0, 1);
        float second = Mth.clamp((slide - .15f) / .85f, 0, 1);
        move("door_outboard", 24.6f * first, liftDoor(outer), 0);
        move("door_inboard", 48.6f * second, 12.8f * Math.min(1, outer * 5), 0);
        for (int index = 1; index <= 3; index++) {
            move("bolt_" + index, 2.6f * Math.min(1, outer * 8), 0, 0);
        }
        float angle = 48 * lift;
        for (String side : SIDES) {
            rotate("cradle_link_" + side + "_a", angle, 0, 0);
            rotate("cradle_link_" + side + "_b", angle, 0, 0);
        }
        move("cradle_platform", 0, 16 * (sin(12 + angle) - sin(12)), 16 * (sin(78) - sin(78 - angle)));
    }

    private void bastion(float outer, float inner, float lift) {
        for (int index = 1; index <= 2; index++) {
            float u = Mth.clamp((stroke(outer) - (index == 1 ? .2f : 0)) / .8f, 0, 1);
            move("outer_door_east_seg_" + index, 32.4f * u, liftDoor(outer), 0);
            move("outer_door_west_seg_" + index, -32.4f * u, liftDoor(outer), 0);
        }
        for (int index = 1; index <= 3; index++) {
            move("bolt_" + index, 2.6f * Math.min(1, outer * 8), 0, 0);
        }
        for (int index = 0; index < 4; index++) {
            int x = index < 2 ? 1 : -1;
            int z = index == 1 || index == 2 ? 1 : -1;
            int bx = index == 0 ? 1 : index == 1 ? -1 : 0;
            int bz = index == 2 ? 1 : index == 3 ? -1 : 0;
            float unlocked = Math.min(1, inner * 8);
            move("iris_bolt_" + (index + 1), bx * 2.4f * unlocked, 0, bz * 2.4f * unlocked);
            String name = "iris_petal_" + (index + 1);
            move(name, x * 32.4f * stroke(inner), -5 * Math.min(1, inner * 5), z * 5 * stroke(inner));
            rotate(name, 0, 12 * sin(stroke(inner) * 180) * x * z, 0);
        }
        move("lift_platform", 0, 106 * lift, 0);
    }

    private static float liftDoor(float openness) {
        return 6.35f * Math.min(1, openness * 5);
    }

    private static float stroke(float openness) {
        return Mth.clamp((openness - .2f) / .8f, 0, 1);
    }

    private static float sin(float degrees) {
        return (float) Math.sin(Math.toRadians(degrees));
    }

    private void move(String name, float x, float y, float z) {
        getBone(name).ifPresent(bone -> {
            bone.setPosX(-x);
            bone.setPosY(y);
            bone.setPosZ(z);
        });
    }

    private void rotate(String name, float x, float y, float z) {
        getBone(name).ifPresent(bone -> {
            var rest = bone.getInitialSnapshot();
            bone.setRotX(rest.getRotX() + (float) Math.toRadians(x));
            bone.setRotY(rest.getRotY() + (float) Math.toRadians(y));
            bone.setRotZ(rest.getRotZ() + (float) Math.toRadians(z));
        });
    }
}
