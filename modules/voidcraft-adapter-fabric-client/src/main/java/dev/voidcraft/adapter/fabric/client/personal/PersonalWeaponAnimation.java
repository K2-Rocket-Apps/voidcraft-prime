package dev.voidcraft.adapter.fabric.client.personal;

import dev.voidcraft.adapter.fabric.client.gravity.CrewGravityAvatar;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.voidcraft.adapter.fabric.personal.PhaserItem;
import dev.voidcraft.client.personal.PhaserHold;
import dev.voidcraft.model.personal.PersonalWeaponFamily;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

/**
 * Applies {@link PhaserHold} to the game (ADR-0149 Amendment 2): the torso and arms of every humanoid holding a
 * phaser, the weapon drawn where those hands are, and the holder's own first-person weapon with their arms on it.
 *
 * <p>The weapon is placed by {@link PhaserHold} and drawn here with that placement, never through the item model's
 * hand display transforms, so the arms, the drawn mesh and the emitter the beam leaves from
 * ({@link PersonalWeaponClient#muzzleOf}) come from one calculation. Minecraft's own renderer and model are posed
 * procedurally, with no animation library, and nothing is added to a dedicated server.
 */
public final class PersonalWeaponAnimation {

    /** Models whose arms were stretched for a hold, so the next entity drawn with them gets its arms back. */
    private static final Set<HumanoidModel<?>> STRETCHED = Collections.newSetFromMap(new WeakHashMap<>());

    private static int lastPosedEntity = Integer.MIN_VALUE;
    private static PhaserHold.ThirdPerson lastPosedHold;

    /** The hand pass before vanilla's step bob and lag were added to it, and the stack they were added to. */
    private static final Matrix4f STEADY = new Matrix4f();
    private static final Matrix3f STEADY_NORMAL = new Matrix3f();
    private static PoseStack bobbed;

    private PersonalWeaponAnimation() {
    }

    /**
     * Poses a model's torso and arms for a held phaser.
     *
     * @param model the model
     * @param entity whose model it is
     * @param ageInTicks the entity's age with the partial tick
     */
    public static void poseArms(HumanoidModel<?> model, LivingEntity entity, float ageInTicks) {
        if (STRETCHED.remove(model)) {
            unstretch(model.rightArm);
            unstretch(model.leftArm);
        }
        // No hold carries over from an entity drawn earlier, nor from this one's last upright frame.
        lastPosedEntity = Integer.MIN_VALUE;
        lastPosedHold = null;
        ItemStack stack = PhaserItem.weapon(entity);
        if (ageInTicks != 0 && model instanceof PlayerModel<?>) {
            Aegis.pose(model, entity, ageInTicks);
        }
        // PlayerRenderer.renderHand poses the model with every argument zero to draw a first-person hand; that
        // pose is drawn here, by drawFirstPerson, so it is left alone. Only players are posed: a zombie's or an
        // illager's model rewrites the arms after this, and keeps vanilla's held item instead.
        if (!(stack.getItem() instanceof PhaserItem) || !(model instanceof PlayerModel<?>)
                || !holdsUpright(entity) || ageInTicks == 0.0f) {
            return;
        }
        float partial = ageInTicks - (float) Math.floor(ageInTicks);
        boolean right = PhaserItem.firingArm(entity) == HumanoidArm.RIGHT;
        double headYaw = right ? model.head.yRot : -model.head.yRot;
        WeaponHandling.showing(entity, partial);
        PhaserHold.ThirdPerson hold = hold(entity, stack, partial, headYaw, model.head.xRot, model.rightArm.y);
        lastPosedEntity = entity.getId();
        lastPosedHold = hold;
        double mirror = right ? 1.0 : -1.0;
        model.body.yRot = (float) (mirror * hold.bodyYaw());
        ModelPart firing = right ? model.rightArm : model.leftArm;
        ModelPart support = right ? model.leftArm : model.rightArm;
        apply(firing, hold.right(), mirror, 1.0);
        if (!Aegis.paired(entity)) {
            apply(support, hold.left(), mirror, hold.leftWeight());
        }
        if (hold.right().yScale() != 1.0 || hold.left().yScale() != 1.0) {
            STRETCHED.add(model);
        }
    }

    private static void apply(ModelPart arm, PhaserHold.Arm solved, double mirror, double weight) {
        if (weight <= 0.0) {
            return;
        }
        float w = (float) Math.min(1.0, weight);
        arm.x = Mth.lerp(w, arm.x, (float) (mirror * solved.pivot().x()));
        arm.y = Mth.lerp(w, arm.y, (float) solved.pivot().y());
        arm.z = Mth.lerp(w, arm.z, (float) solved.pivot().z());
        arm.xRot = Mth.lerp(w, arm.xRot, (float) solved.xRot());
        arm.yRot = Mth.lerp(w, arm.yRot, (float) (mirror * solved.yRot()));
        arm.zRot = Mth.lerp(w, arm.zRot, 0.0f);
        arm.yScale = Mth.lerp(w, 1.0f, (float) solved.yScale());
    }

    private static void unstretch(ModelPart arm) {
        arm.xScale = 1.0f;
        arm.yScale = 1.0f;
        arm.zScale = 1.0f;
    }

    /**
     * Draws a humanoid's main-hand phaser where its hands are, in place of vanilla's held item.
     *
     * @param model the holder's model, already posed this frame
     * @param entity the holder
     * @param stack the stack the layer is drawing
     * @param arm the arm the layer is drawing for
     * @param poses the layer's pose stack, in model space
     * @param buffers the buffers
     * @param light the packed light
     * @return true when the layer must not draw this stack itself
     */
    public static boolean drawThirdPerson(Object model, LivingEntity entity, ItemStack stack, HumanoidArm arm,
            PoseStack poses, MultiBufferSource buffers, int light) {
        ItemStack main = PhaserItem.weapon(entity);
        if (model instanceof PlayerModel<?> pm && Aegis.matches(entity, stack)) {
            Aegis.third(pm, entity, arm, poses, buffers, light);
            return true;
        }
        boolean ax = AnnihilatorRenderer.matches(main);
        if (!(main.getItem() instanceof PhaserItem) || !(model instanceof HumanoidModel<?>)) {
            return false;
        }
        PhaserHold.ThirdPerson hold = lastPosedEntity == entity.getId() && lastPosedHold != null ? lastPosedHold
                : null;
        if (hold == null) {
            // Not posed this frame (not a player, lying down, swimming, gliding): vanilla draws it.
            return false;
        }
        if (arm != PhaserItem.firingArm(entity)) {
            // The other hand is on the rifle, or cupping the aimed pistol: nothing else is held in it.
            return ax || ((PhaserItem) main.getItem()).family() == PersonalWeaponFamily.RIFLE
                    || hold.leftWeight() > 0.3;
        }
        if (stack != main) {
            return false;
        }
        boolean left = arm == HumanoidArm.LEFT;
        PhaserHold.Vec grip = left ? hold.weaponGrip().mirrored() : hold.weaponGrip();
        PhaserHold.Rot rotation = left ? hold.rotation().mirrored() : hold.rotation();
        poses.pushPose();
        poses.translate(grip.x() / 16.0, grip.y() / 16.0, grip.z() / 16.0);
        poses.mulPose(quaternion(rotation));
        poses.scale((float) hold.scale(), (float) hold.scale(), (float) hold.scale());
        PhaserHold.Vec meshGrip = hold.anchors().grip();
        poses.translate(-meshGrip.x() / 16.0, -meshGrip.y() / 16.0, -meshGrip.z() / 16.0);
        if (ax) {
            AnnihilatorRenderer.draw(main, entity, poses, buffers, light, false,
                    Minecraft.getInstance().getFrameTime());
        } else {
            PhaserMeshRenderer.drawMesh(main, poses, buffers, light, OverlayTexture.NO_OVERLAY, false,
                    entity, Minecraft.getInstance().getFrameTime());
        }
        poses.popPose();
        return true;
    }

    /**
     * The holder's third-person hold this frame, as their model is posed with it, for the beam's origin.
     *
     * @param entity the holder
     * @param partialTick the frame's partial tick
     * @return the hold, right-handed (mirror it for a left-handed holder), or null when not holding a phaser
     */
    static PhaserHold.ThirdPerson thirdPersonHold(LivingEntity entity, float partialTick) {
        ItemStack stack = PhaserItem.weapon(entity);
        if (!(stack.getItem() instanceof PhaserItem) || !(entity instanceof Player) || !holdsUpright(entity)) {
            return null;
        }
        float bodyYaw = renderedBodyYaw(entity, partialTick);
        float headYawWorld = Mth.rotLerp(partialTick, entity.yHeadRotO, entity.yHeadRot);
        var deck = CrewGravityAvatar.pose(entity, partialTick);
        if (deck.isPresent()) {
            headYawWorld = deck.get().yaw();
        }
        double netHeadYaw = Math.toRadians(Mth.wrapDegrees(headYawWorld - bodyYaw));
        double headPitch = Math.toRadians(deck.isPresent() ? deck.get().pitch() : entity.getViewXRot(partialTick));
        boolean right = PhaserItem.firingArm(entity) == HumanoidArm.RIGHT;
        return hold(entity, stack, partialTick, right ? netHeadYaw : -netHeadYaw, headPitch,
                entity.isCrouching() ? 5.2 : 2.0);
    }

    private static PhaserHold.ThirdPerson hold(LivingEntity entity, ItemStack stack, float partialTick,
            double headYaw, double headPitch, double shoulderY) {
        var motion = WeaponHandling.third(entity, partialTick);
        return AnnihilatorRenderer.matches(stack)
                ? PhaserHold.axThird(motion, headYaw, headPitch, shoulderY, slim(entity))
                : PhaserHold.thirdPerson(((PhaserItem) stack.getItem()).family(), motion, headYaw, headPitch,
                        shoulderY, slim(entity));
    }

    /**
     * Whether the holder stands, walks, crouches or sits upright: the poses the hold is made for. Lying down,
     * swimming, crawling, gliding and a riptide spin turn the whole body, and keep vanilla's held item.
     *
     * @param entity the holder
     * @return true when the hold applies
     */
    static boolean holdsUpright(LivingEntity entity) {
        return !entity.isSleeping() && !entity.isVisuallySwimming() && !entity.isFallFlying()
                && !entity.isAutoSpinAttack();
    }

    /**
     * The body yaw {@code LivingEntityRenderer} draws with: the entity's own, or, riding a living mount, the mount's
     * with the head held within 85 degrees of it.
     *
     * @param entity the holder
     * @param partialTick the frame's partial tick
     * @return degrees
     */
    static float renderedBodyYaw(LivingEntity entity, float partialTick) {
        var deck = CrewGravityAvatar.pose(entity, partialTick);
        if (deck.isPresent()) {
            return deck.get().yaw();
        }
        float body = Mth.rotLerp(partialTick, entity.yBodyRotO, entity.yBodyRot);
        if (entity.isPassenger() && entity.getVehicle() instanceof LivingEntity mount) {
            float head = Mth.rotLerp(partialTick, entity.yHeadRotO, entity.yHeadRot);
            body = Mth.rotLerp(partialTick, mount.yBodyRotO, mount.yBodyRot);
            float turn = Mth.clamp(Mth.wrapDegrees(head - body), -85.0f, 85.0f);
            body = head - turn;
            if (turn * turn > 2500.0f) {
                body += turn * 0.2f;
            }
        }
        return body;
    }

    /**
     * The holder's own first-person hold this frame.
     *
     * @param player the holder
     * @param partialTick the frame's partial tick
     * @return the hold, right-handed, or null when not holding a phaser
     */
    static PhaserHold.FirstPerson firstPersonHold(AbstractClientPlayer player, float partialTick) {
        ItemStack stack = PhaserItem.weapon(player);
        return stack.getItem() instanceof PhaserItem ? firstPersonHold(player, stack, partialTick) : null;
    }

    private static PhaserHold.FirstPerson firstPersonHold(AbstractClientPlayer player, ItemStack stack,
            float partialTick) {
        var motion = WeaponHandling.first(player, partialTick);
        return AnnihilatorRenderer.matches(stack) ? PhaserHold.axFirst(motion, slim(player))
                : PhaserHold.firstPerson(((PhaserItem) stack.getItem()).family(), motion, slim(player));
    }

    /**
     * Draws the holder's phaser in first person, with their arms on it, when the stack is a phaser in the firing hand.
     *
     * @return true when it was drawn here (or deliberately not drawn) and vanilla must not draw it again
     */
    public static boolean drawFirstPerson(EntityRenderDispatcher dispatcher, AbstractClientPlayer player,
            float partialTick, InteractionHand hand, ItemStack stack, PoseStack poses, MultiBufferSource buffers,
            int light) {
        if (Aegis.matches(player, stack)) {
            Aegis.first(player, hand, partialTick, poses, buffers, light);
            return true;
        }
        // Vanilla hands over the item it is still lowering or has not raised yet. A weapon just drawn comes up at
        // once, in our own hold; one just put away goes down in it.
        WeaponHandling.showing(player, partialTick);
        ItemStack held = PhaserItem.weapon(player);
        InteractionHand firing = PhaserItem.firingHand(player);
        if (!(held.getItem() instanceof PhaserItem)) {
            // A pistol that stays in the off hand was not put away: it is vanilla's to draw until it can fire again.
            if (!(stack.getItem() instanceof PhaserItem) || !WeaponHandling.holstering(player)
                    || player.getItemInHand(hand).getItem() instanceof PhaserItem) {
                return false;
            }
            held = stack;
            firing = hand;
        }
        boolean ax = AnnihilatorRenderer.matches(held);
        if (hand != firing) {
            // The off hand is on the rifle, or cupping the aimed pistol.
            return ax || ((PhaserItem) held.getItem()).family() == PersonalWeaponFamily.RIFLE
                    || WeaponHandling.aim(player, partialTick) > 0.3;
        }
        PhaserHold.FirstPerson hold = firstPersonHold(player, held, partialTick);
        if (hold.scoped() >= 0.999) {
            // Looking through the scope: the sight overlay is drawn instead (PersonalSightHud).
            return true;
        }
        // A left-handed holder's hold is the right-handed one's mirror image, mirrored in the maths so nothing is
        // drawn with a negative scale.
        boolean right = (firing == InteractionHand.MAIN_HAND) == (player.getMainArm() == HumanoidArm.RIGHT);
        poses.pushPose();
        // The gun has its own steps and its own lag. Whatever else is in the hands keeps vanilla's.
        poses.last().pose().set(STEADY);
        poses.last().normal().set(STEADY_NORMAL);
        EntityRenderer<? super AbstractClientPlayer> renderer = dispatcher.getRenderer(player);
        if (renderer instanceof PlayerRenderer playerRenderer && !player.isInvisible()) {
            PlayerModel<AbstractClientPlayer> model = playerRenderer.getModel();
            drawViewArm(model, player, poses, buffers, light, side(hold.right(), right), right ? HumanoidArm.RIGHT
                    : HumanoidArm.LEFT);
            if (hold.left() != null && !Aegis.paired(player)) {
                drawViewArm(model, player, poses, buffers, light, side(hold.left(), right), right ? HumanoidArm.LEFT
                        : HumanoidArm.RIGHT);
            }
        }
        poses.pushPose();
        PhaserHold.Vec grip = right ? hold.weaponGrip() : hold.weaponGrip().mirrored();
        poses.translate(grip.x(), grip.y(), grip.z());
        poses.mulPose(quaternion(right ? hold.rotation() : hold.rotation().mirrored()));
        float meshScale = (float) (hold.scale() * 16.0);
        poses.scale(meshScale, meshScale, meshScale);
        PhaserHold.Vec meshGrip = hold.anchors().grip();
        poses.translate(-meshGrip.x() / 16.0, -meshGrip.y() / 16.0, -meshGrip.z() / 16.0);
        if (ax) {
            AnnihilatorRenderer.draw(held, player, poses, buffers, light, true, partialTick);
        } else {
            PhaserMeshRenderer.drawMesh(held, poses, buffers, light, OverlayTexture.NO_OVERLAY, true,
                    player, partialTick);
        }
        poses.popPose();
        poses.popPose();
        return true;
    }

    private static PhaserHold.ViewArm side(PhaserHold.ViewArm arm, boolean right) {
        return right ? arm : new PhaserHold.ViewArm(arm.pivot().mirrored(), arm.rotation().mirrored());
    }

    /**
     * Draws one of the holder's arms (and its sleeve) where the hold puts it: the model part's own cubes, with its
     * pose set aside for the draw and put back after.
     */
    private static void drawViewArm(PlayerModel<AbstractClientPlayer> model, AbstractClientPlayer player,
            PoseStack poses, MultiBufferSource buffers, int light, PhaserHold.ViewArm arm, HumanoidArm side) {
        boolean modelRight = side == HumanoidArm.RIGHT;
        ModelPart part = modelRight ? model.rightArm : model.leftArm;
        ModelPart sleeve = modelRight ? model.rightSleeve : model.leftSleeve;
        poses.pushPose();
        poses.translate(arm.pivot().x(), arm.pivot().y(), arm.pivot().z());
        poses.mulPose(quaternion(arm.rotation()));
        drawAtOrigin(part, poses, buffers.getBuffer(RenderType.entitySolid(player.getSkinTextureLocation())), light);
        if (player.isModelPartShown(modelRight ? PlayerModelPart.RIGHT_SLEEVE : PlayerModelPart.LEFT_SLEEVE)) {
            drawAtOrigin(sleeve, poses,
                    buffers.getBuffer(RenderType.entityTranslucent(player.getSkinTextureLocation())), light);
        }
        poses.popPose();
    }

    static void drawAtOrigin(ModelPart part, PoseStack poses, VertexConsumer buffer, int light) {
        PartPose kept = part.storePose();
        float xScale = part.xScale;
        float yScale = part.yScale;
        float zScale = part.zScale;
        boolean visible = part.visible;
        part.setPos(0.0f, 0.0f, 0.0f);
        part.setRotation(0.0f, 0.0f, 0.0f);
        part.xScale = 1.0f;
        part.yScale = 1.0f;
        part.zScale = 1.0f;
        part.visible = true;
        part.render(poses, buffer, light, OverlayTexture.NO_OVERLAY);
        part.loadPose(kept);
        part.xScale = xScale;
        part.yScale = yScale;
        part.zScale = zScale;
        part.visible = visible;
    }

    /** A {@link PhaserHold.Rot} as the quaternion a pose stack takes. */
    static Quaternionf quaternion(PhaserHold.Rot r) {
        Matrix3f matrix = new Matrix3f((float) r.xx(), (float) r.yx(), (float) r.zx(), (float) r.xy(),
                (float) r.yy(), (float) r.zy(), (float) r.xz(), (float) r.yz(), (float) r.zz());
        return new Quaternionf().setFromNormalized(matrix);
    }

    private static boolean slim(LivingEntity entity) {
        return entity instanceof AbstractClientPlayer player && "slim".equals(player.getModelName());
    }

    /**
     * Vanilla is about to add its step bob to a stack.
     *
     * @param poses the stack: the world's, or the hand pass's
     */
    public static void beforeBob(PoseStack poses) {
        bobbed = poses;
        keep(poses);
    }

    /**
     * The hand pass begins, and vanilla is about to add its lag.
     *
     * @param poses the stack, with the step bob on it unless View Bobbing is off
     */
    public static void beforeHands(PoseStack poses) {
        if (bobbed != poses) {
            keep(poses);
        }
    }

    private static void keep(PoseStack poses) {
        STEADY.set(poses.last().pose());
        STEADY_NORMAL.set(poses.last().normal());
    }

    public static boolean axInHand() {
        var mc = Minecraft.getInstance();
        return mc.player != null && mc.getCameraEntity() == mc.player
                && AnnihilatorRenderer.matches(mc.player.getMainHandItem());
    }
}
