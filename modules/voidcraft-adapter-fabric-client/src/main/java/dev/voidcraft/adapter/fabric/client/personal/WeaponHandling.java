package dev.voidcraft.adapter.fabric.client.personal;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.gravity.CrewGravityClient;
import dev.voidcraft.adapter.fabric.personal.AxEvent;
import dev.voidcraft.adapter.fabric.personal.AxMode;
import dev.voidcraft.adapter.fabric.personal.PersonalWeaponStacks;
import dev.voidcraft.adapter.fabric.personal.PhaserItem;
import dev.voidcraft.client.personal.HeldWeapon;
import dev.voidcraft.client.personal.WeaponMotion;
import dev.voidcraft.model.personal.PersonalEnergyMath;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * One {@link WeaponMotion} for each holder this client can see, fed once a tick from what the client already knows of
 * them and struck by the shots the server reports. Everything that draws a held gun, its beam or its sight samples
 * the same one, so they cannot disagree about where it is.
 */
final class WeaponHandling {

    /** How far off a holder is still followed, blocks: as far as shots are reported. */
    private static final double FOLLOWED = 96.0;

    /** Ticks the muzzle stays on the look after a shot from the hip. */
    private static final int READY_TICKS = 16;

    /** Ticks a cutting beam is held between two of its pulses. */
    private static final int BEAM_TICKS = 12;

    /** Ticks a cell is out of the weapon. */
    private static final int RELOAD_TICKS = 13;

    /** {@code HumanoidModel}'s stride: radians of leg swing for each unit of the walk animation. */
    private static final double LEG_STRIDE = 0.6662;

    /** The walk animation's speed at a full walk. */
    private static final double WALKING = 0.86;

    /** By entity id, which a player keeps when they respawn as another entity. */
    private static final Map<Integer, Holder> HOLDERS = new HashMap<>();

    /** A weapon nobody has been followed with: up and at rest. */
    private static final WeaponMotion STILL = new WeaponMotion(WeaponMotion.Feel.RIFLE);

    /** A weapon that came to hand since the last frame: not up yet. */
    private static final WeaponMotion DOWN = new WeaponMotion(WeaponMotion.Feel.RIFLE);

    static {
        DOWN.draw(1.0);
    }

    /** What one body holds, and how it is moving. Kept while the hands are empty, to know a weapon being drawn. */
    private static final class Holder {
        private final HeldWeapon weapon;
        private long readyUntil;
        private long beamUntil;
        private long reloadUntil;
        private long selectedAt;
        private AnnihilatorRenderer.Playing handRig;
        private AnnihilatorRenderer.Playing bodyRig;

        Holder(ItemStack stack) {
            weapon = new HeldWeapon(kind(stack), feel(stack));
            fresh();
        }

        /** What is in the hand at this moment of the tick. */
        void follow(ItemStack stack, double moment) {
            if (weapon.follow(kind(stack), feel(stack), moment)) {
                fresh();
            }
        }

        private void fresh() {
            readyUntil = Long.MIN_VALUE;
            beamUntil = Long.MIN_VALUE;
            reloadUntil = Long.MIN_VALUE;
            selectedAt = -100L;
            handRig = new AnnihilatorRenderer.Playing();
            bodyRig = new AnnihilatorRenderer.Playing();
        }
    }

    private WeaponHandling() {
    }

    static void reset() {
        HOLDERS.clear();
    }

    /** One tick for everybody near enough to be worth following; anyone further off is drawn at rest. */
    static void tick(ClientLevel level, Player self) {
        HOLDERS.keySet().removeIf(id -> level.getEntity(id) == null);
        for (Player player : level.players()) {
            if (player.distanceToSqr(self) > FOLLOWED * FOLLOWED) {
                HOLDERS.remove(player.getId());
            } else {
                tick(player);
            }
        }
    }

    private static void tick(LivingEntity body) {
        ItemStack stack = PhaserItem.weapon(body);
        Holder holder = HOLDERS.get(body.getId());
        if (holder == null) {
            holder = new Holder(stack);
            HOLDERS.put(body.getId(), holder);
        } else {
            holder.follow(stack, 1.0);
        }
        if (stack.getItem() instanceof PhaserItem phaser) {
            AxEffects.heatSpill(body);
            holder.weapon.tick(drive(body, stack, phaser, holder));
        } else {
            holder.weapon.tick(null);
        }
    }

    /** @return the kind of weapon a stack is, or null when it is none */
    private static Item kind(ItemStack stack) {
        return stack.getItem() instanceof PhaserItem phaser ? phaser : null;
    }

    private static WeaponMotion.Drive drive(LivingEntity body, ItemStack stack, PhaserItem phaser, Holder holder) {
        long now = PersonalWeaponClientState.now();
        boolean afoot = !body.isPassenger();
        var tuning = phaser.tuning(stack);
        long time = body.level().getGameTime();
        var state = PersonalEnergyMath.advance(PersonalWeaponStacks.read(stack, tuning, time), tuning, time);
        boolean ax = AnnihilatorRenderer.matches(stack);
        var action = ax ? AxEffects.motion(body.getId()) : null;
        boolean charging = action != null && action.kind() == AxEvent.Kind.CHARGE;
        boolean discharging = action != null && action.kind() == AxEvent.Kind.FIRE
                && action.age(0) < action.duration();
        // The legs already leave out a ship's own motion, which the body's position does not. Walking about under
        // a ship's gravity, up is hers, and the body's own y says nothing about a jump.
        return new WeaponMotion.Drive(afoot ? body.walkAnimation.speed() / WALKING : 0.0,
                body.onGround() || !afoot || CrewGravityClient.holds(body), body.getY() - body.yOld, -body.xxa,
                body.isSprinting(), body.isUsingItem() && body.getUseItem().getItem() instanceof PhaserItem,
                body.isCrouching(), charging || discharging || now < holder.readyUntil,
                now < holder.beamUntil || discharging && action.mode() == AxMode.HEAVY_BEAM,
                now < holder.reloadUntil, !ax && state.tripped(),
                (double) state.heat() / tuning.tripHeat(), body.getYRot(), body.getXRot());
    }

    private static WeaponMotion.Feel feel(ItemStack stack) {
        return !(stack.getItem() instanceof PhaserItem phaser) ? null
                : AnnihilatorRenderer.matches(stack) ? WeaponMotion.Feel.HEAVY
                : WeaponMotion.Feel.of(phaser.family());
    }

    private static Holder holding(int entityId) {
        var level = Minecraft.getInstance().level;
        if (level == null || !(level.getEntity(entityId) instanceof LivingEntity body)) {
            return null;
        }
        Holder holder = HOLDERS.get(entityId);
        if (holder == null) {
            return null;
        }
        // The news may come before the next frame or tick has seen what it is about.
        var motion = holder.weapon.motion();
        holder.follow(PhaserItem.weapon(body), motion == null ? 0.0 : motion.shown());
        return holder.weapon.inHand() ? holder : null;
    }

    /** The holder pulled the trigger here, a moment before the server answers. */
    static void trigger(LivingEntity body) {
        Holder holder = holding(body.getId());
        if (holder != null) {
            holder.weapon.motion().ready();
            holder.readyUntil = PersonalWeaponClientState.now() + READY_TICKS;
        }
    }

    /**
     * A shot the server resolved.
     *
     * @param shooter whose
     * @param strength its kick, 1 for a heavy shot
     * @param sustained whether it is one pulse of a continuous beam, which leans on the weapon instead of striking it
     */
    static void fired(int shooter, double strength, boolean sustained) {
        Holder holder = holding(shooter);
        if (holder == null) {
            return;
        }
        long now = PersonalWeaponClientState.now();
        holder.readyUntil = now + READY_TICKS;
        if (sustained) {
            holder.beamUntil = now + BEAM_TICKS;
            holder.weapon.motion().ready();
        } else {
            holder.weapon.motion().fire(strength);
        }
    }

    static void reloading(int body) {
        Holder holder = holding(body);
        if (holder != null) {
            holder.reloadUntil = PersonalWeaponClientState.now() + RELOAD_TICKS;
        }
    }

    static void selected(int body) {
        Holder holder = holding(body);
        long now = PersonalWeaponClientState.now();
        // The AX-07 reports its own holder's change twice, as a setting and as a mode.
        if (holder != null && now >= holder.selectedAt + 4) {
            holder.selectedAt = now;
            holder.weapon.motion().select();
        }
    }

    /** @return how much of the running tick has been on screen with this body's weapon, 0 to 1 */
    static double shown(int body) {
        Holder holder = holding(body);
        return holder == null ? 0.0 : holder.weapon.motion().shown();
    }

    /** A frame is about to be drawn with this body in it. Comes before anything else is asked about the frame. */
    static void showing(LivingEntity body, float partialTick) {
        Holder holder = HOLDERS.get(body.getId());
        if (holder != null) {
            holder.follow(PhaserItem.weapon(body), partialTick);
            if (holder.weapon.motion() != null) {
                holder.weapon.motion().shown(partialTick);
            }
        }
    }

    /**
     * How far a holder's weapon is to their eye.
     *
     * @param body the holder
     * @param partialTick the frame's partial tick
     * @return 0 to 1
     */
    static double aim(LivingEntity body, float partialTick) {
        return PhaserItem.weapon(body).getItem() instanceof PhaserItem ? motion(body).aim(partialTick) : 0.0;
    }

    /** @return whether a weapon that has just left this body's hand is still being lowered */
    static boolean holstering(LivingEntity body) {
        Holder holder = HOLDERS.get(body.getId());
        return holder != null && holder.weapon.lowering();
    }

    /**
     * What the AX-07's mechanism was last seen doing. The holder's own view and their body are drawn apart, sometimes
     * in the same frame, and do not play the same clips.
     *
     * @param body the holder
     * @param hand whether in their own view
     * @return its state, or null for a body that is not followed
     */
    static AnnihilatorRenderer.Playing rig(LivingEntity body, boolean hand) {
        Holder holder = HOLDERS.get(body.getId());
        return holder == null ? null : hand ? holder.handRig : holder.bodyRig;
    }

    /** The motion in the holder's own view: in step with the camera's bob, and as calm as they asked for. */
    static WeaponMotion.Pose first(Player player, float partialTick) {
        boolean calm = AccessibilityHolder.get().motionReduced();
        double phase = Math.PI * Mth.lerp(partialTick, player.walkDistO, player.walkDist);
        return sided(player, motion(player).sample(partialTick, phase, player.tickCount + (double) partialTick,
                calm || !Minecraft.getInstance().options.bobView().get() ? 0.0 : 1.0, calm ? 0.0 : 1.0));
    }

    /** The motion as anyone else sees it: in step with the legs. */
    static WeaponMotion.Pose third(LivingEntity body, float partialTick) {
        return sided(body, motion(body).sample(partialTick, body.walkAnimation.position(partialTick) * LEG_STRIDE,
                body.tickCount + (double) partialTick, 1.0, 1.0));
    }

    private static WeaponMotion.Pose sided(LivingEntity body, WeaponMotion.Pose pose) {
        return PhaserItem.firingArm(body) == HumanoidArm.LEFT ? pose.mirrored() : pose;
    }

    private static WeaponMotion motion(LivingEntity body) {
        Holder holder = HOLDERS.get(body.getId());
        if (holder == null) {
            return STILL;
        }
        if (!holder.weapon.holds(kind(PhaserItem.weapon(body)))) {
            return DOWN;
        }
        return holder.weapon.motion() == null ? STILL : holder.weapon.motion();
    }
}
