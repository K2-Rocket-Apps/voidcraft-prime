package dev.voidcraft.adapter.fabric.client.personal;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.voidcraft.adapter.fabric.personal.PersonalWeaponStacks;
import dev.voidcraft.adapter.fabric.personal.PhaserItem;
import dev.voidcraft.client.personal.PersonalWeaponPose;
import dev.voidcraft.model.personal.PersonalEnergyMath;
import dev.voidcraft.model.personal.PersonalWeaponFamily;
import dev.voidcraft.model.personal.PersonalWeaponState;
import dev.voidcraft.model.personal.PersonalWeaponTuning;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

/**
 * Applies {@link PersonalWeaponPose} to the game (ADR-0149): the arms of every player model holding a phaser, and the
 * holder's own first-person weapon with their arms on it.
 *
 * <p>The approach is Minecraft's own renderer and model, posed procedurally, with no animation library: it draws
 * through the same item renderer and player model every renderer Voidcraft supports already draws, and adds nothing to
 * a dedicated server. Whether a keyframe library would read better is left open (ADR-0149's animation question); this
 * class is the one place that would change.
 */
public final class PersonalWeaponAnimation {

    private PersonalWeaponAnimation() {
    }

    /**
     * Poses a model's arms for a held phaser.
     *
     * @param model the model
     * @param entity whose model it is
     * @param limbSwing the walk cycle
     * @param limbSwingAmount how much the body is walking
     * @param ageInTicks the entity's age with the partial tick
     */
    public static void poseArms(HumanoidModel<?> model, LivingEntity entity, float limbSwing, float limbSwingAmount,
            float ageInTicks) {
        ItemStack stack = entity.getMainHandItem();
        if (!(stack.getItem() instanceof PhaserItem phaser) || entity.isPassenger() && entity.isSleeping()) {
            return;
        }
        PersonalWeaponPose.Inputs inputs = inputs(entity, phaser, stack, limbSwing, limbSwingAmount, ageInTicks,
                ageInTicks - (float) Math.floor(ageInTicks));
        PersonalWeaponPose.Arms arms = PersonalWeaponPose.thirdPerson(inputs, model.head.xRot, model.head.yRot);
        boolean right = entity.getMainArm() == HumanoidArm.RIGHT;
        if (right) {
            model.rightArm.xRot = (float) arms.rightX();
            model.rightArm.yRot = (float) arms.rightY();
            model.leftArm.xRot = (float) arms.leftX();
            model.leftArm.yRot = (float) arms.leftY();
        } else {
            model.leftArm.xRot = (float) arms.rightX();
            model.leftArm.yRot = (float) -arms.rightY();
            model.rightArm.xRot = (float) arms.leftX();
            model.rightArm.yRot = (float) -arms.leftY();
        }
        model.rightArm.zRot = 0.0f;
        model.leftArm.zRot = 0.0f;
    }

    /**
     * Draws the holder's phaser in first person, with their arms, when the stack is a phaser in the main hand.
     *
     * @return true when it was drawn here and vanilla must not draw it again
     */
    public static boolean drawFirstPerson(ItemRenderer itemRenderer, EntityRenderDispatcher dispatcher,
            AbstractClientPlayer player, float partialTick, InteractionHand hand, ItemStack stack, PoseStack poses,
            MultiBufferSource buffers, int light) {
        ItemStack main = player.getMainHandItem();
        if (hand == InteractionHand.OFF_HAND) {
            // A rifle takes both hands; a pistol leaves the off hand as it is.
            return main.getItem() instanceof PhaserItem phaser && phaser.family() == PersonalWeaponFamily.RIFLE;
        }
        if (!(stack.getItem() instanceof PhaserItem phaser)) {
            return false;
        }
        PersonalWeaponPose.Inputs inputs = inputs(player, phaser, stack, player.walkDist * 0.6f, Math.min(1.0f,
                (float) player.getDeltaMovement().horizontalDistance() * 6.0f), player.tickCount + partialTick,
                partialTick);
        PersonalWeaponPose.Offset offset = PersonalWeaponPose.firstPerson(inputs);
        boolean right = player.getMainArm() == HumanoidArm.RIGHT;
        float side = right ? 1.0f : -1.0f;
        boolean rifle = phaser.family() == PersonalWeaponFamily.RIFLE;

        poses.pushPose();
        poses.translate(side * (0.56f + offset.x()), -0.52f + offset.y(), -0.72f + offset.z());
        poses.mulPose(Axis.XP.rotationDegrees((float) offset.pitch()));
        poses.mulPose(Axis.YP.rotationDegrees(side * (float) offset.yaw()));
        poses.mulPose(Axis.ZP.rotationDegrees(side * (float) offset.roll()));
        // The hand that holds the grip, then the support hand forward under a rifle's barrel or, when aiming, under a
        // pistol's grip, then the weapon over them.
        drawArm(dispatcher, player, poses, buffers, light, right ? HumanoidArm.RIGHT : HumanoidArm.LEFT, side, 0.0,
                0.0, 0.0);
        double aim = PersonalWeaponClient.blends(player.getId())[0];
        if (rifle) {
            drawArm(dispatcher, player, poses, buffers, light, right ? HumanoidArm.LEFT : HumanoidArm.RIGHT, -side,
                    -0.38, 0.02, -0.34);
        } else if (aim > 0.3) {
            drawArm(dispatcher, player, poses, buffers, light, right ? HumanoidArm.LEFT : HumanoidArm.RIGHT, -side,
                    -0.26, -0.06, 0.02);
        }
        itemRenderer.renderStatic(player, stack, right ? ItemDisplayContext.FIRST_PERSON_RIGHT_HAND
                : ItemDisplayContext.FIRST_PERSON_LEFT_HAND, !right, poses, buffers, player.level(), light,
                OverlayTexture.NO_OVERLAY, player.getId());
        poses.popPose();
        return true;
    }

    private static void drawArm(EntityRenderDispatcher dispatcher, AbstractClientPlayer player, PoseStack poses,
            MultiBufferSource buffers, int light, HumanoidArm arm, float side, double dx, double dy, double dz) {
        if (player.isInvisible()) {
            return;
        }
        EntityRenderer<? super AbstractClientPlayer> renderer = dispatcher.getRenderer(player);
        if (!(renderer instanceof PlayerRenderer playerRenderer)) {
            return;
        }
        poses.pushPose();
        poses.translate(dx * side, dy - 0.04, dz + 0.12);
        // Vanilla's empty-hand arm transform, reached forward onto the grip.
        poses.mulPose(Axis.YP.rotationDegrees(side * 45.0f));
        poses.translate(side * -1.0f, 3.6f, 3.5f);
        poses.mulPose(Axis.ZP.rotationDegrees(side * 120.0f));
        poses.mulPose(Axis.XP.rotationDegrees(200.0f));
        poses.mulPose(Axis.YP.rotationDegrees(side * -135.0f));
        poses.translate(side * 5.6f, 0.0f, 0.0f);
        boolean modelRight = side > 0;
        if (modelRight) {
            playerRenderer.renderRightHand(poses, buffers, light, player);
        } else {
            playerRenderer.renderLeftHand(poses, buffers, light, player);
        }
        poses.popPose();
    }

    private static PersonalWeaponPose.Inputs inputs(LivingEntity entity, PhaserItem phaser, ItemStack stack,
            float walkPhase, float walk, float time, float partialTick) {
        Minecraft client = Minecraft.getInstance();
        double[] blends = PersonalWeaponClient.blends(entity.getId());
        PersonalWeaponClientState.ShotMemo shot = PersonalWeaponClientState.lastShot(entity.getId());
        double sinceShot = shot == null ? 1000.0 : PersonalWeaponClientState.now() - shot.tick() + partialTick;
        boolean self = entity == client.player;
        PersonalWeaponTuning tuning = phaser.tuning();
        long now = entity.level().getGameTime();
        PersonalWeaponState state = PersonalEnergyMath.advance(PersonalWeaponStacks.read(stack, tuning, now), tuning,
                now);
        double sinceEquip = self ? PersonalWeaponClientState.ticksSinceEquip() + partialTick : 1000.0;
        double sinceSwap = self ? PersonalWeaponClientState.ticksSinceSwap() + partialTick : 1000.0;
        double sinceSetting = self ? PersonalWeaponClientState.ticksSinceSetting() + partialTick : 1000.0;
        return new PersonalWeaponPose.Inputs(phaser.family(), sinceEquip, blends[0], sinceShot,
                shot == null ? 0.0 : shot.energy(), walkPhase, Math.min(1.0, walk), blends[1], blends[2],
                Math.min(1.0, (double) state.heat() / tuning.tripHeat()), state.tripped() ? 1.0 : 0.0, sinceSwap,
                sinceSetting, time);
    }
}
