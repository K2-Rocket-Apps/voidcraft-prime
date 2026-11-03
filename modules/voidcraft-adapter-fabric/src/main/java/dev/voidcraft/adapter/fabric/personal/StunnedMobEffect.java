package dev.voidcraft.adapter.fabric.personal;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;

/**
 * Incapacitated by a stun discharge (ADR-0149). The body cannot walk (its movement speed is taken to nothing, which
 * vanilla synchronises to a player's own client so prediction agrees), a mob forgets its target and stands, and a
 * player cannot attack, use or break anything ({@link PersonalCombatRegistrations} refuses those while this is on).
 * It wears off by itself.
 */
public final class StunnedMobEffect extends MobEffect {

    /** The effect's registry id. */
    public static final ResourceLocation ID = PersonalCombatIds.id("stunned");

    /** Stable modifier id, so the modifier is replaced rather than stacked. */
    static final String SPEED_MODIFIER = "a9c1d6a2-6e5b-4b34-9a0e-4f2b8d7c1e01";

    /** The colour of the effect's particles and icon tint: the stun beam's cyan. */
    public static final int COLOUR = 0x4FD8FF;

    public StunnedMobEffect() {
        super(MobEffectCategory.HARMFUL, COLOUR);
        addAttributeModifier(Attributes.MOVEMENT_SPEED, SPEED_MODIFIER, -1.0,
                AttributeModifier.Operation.MULTIPLY_TOTAL);
        addAttributeModifier(Attributes.ATTACK_SPEED, "c3b0e9f4-2d7e-4a51-8f6c-1b9e3a7d5c02", -1.0,
                AttributeModifier.Operation.MULTIPLY_TOTAL);
    }

    @Override
    public boolean isDurationEffectTick(int duration, int amplifier) {
        return true;
    }

    @Override
    public void applyEffectTick(LivingEntity body, int amplifier) {
        if (body instanceof Mob mob) {
            mob.getNavigation().stop();
            mob.setTarget(null);
        }
        if (!(body instanceof net.minecraft.world.entity.player.Player)) {
            Vec3 motion = body.getDeltaMovement();
            body.setDeltaMovement(0.0, Math.min(0.0, motion.y), 0.0);
        }
        body.setJumping(false);
    }
}
