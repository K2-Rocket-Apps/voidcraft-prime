package dev.voidcraft.adapter.fabric.personal;

import dev.voidcraft.model.damage.PersonnelCombatTuning;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;

/**
 * Server-side stun doses (ADR-0149). A stun shot is a real shot that the body stops; the energy it stops becomes a
 * dose here instead of health lost. Doses decay; a dose that reaches the body's threshold incapacitates it for
 * {@link PersonnelCombatTuning#STUN_TICKS}, leaves it groggy, and grants a short immunity so a body cannot be held
 * down forever. Bosses ({@link PersonalCombatKeys#STUN_IMMUNE}) stop the energy and are not stunned.
 *
 * <p>Game thread only. The map holds only bodies hit recently and is pruned as it grows.
 */
public final class StunController {

    private static final int PRUNE_ABOVE = 1024;

    private final MobEffect stunned;
    private final Map<UUID, Dose> doses = new HashMap<>();

    private static final class Dose {
        private double dose;
        private long lastTick;
        private long immuneUntil;
    }

    /**
     * @param stunned the registered stun effect
     */
    public StunController(MobEffect stunned) {
        this.stunned = Objects.requireNonNull(stunned, "stunned");
    }

    /**
     * The energy a body stops from a stun shot: what is left to its threshold, at least 1.
     *
     * @param body the body
     * @param now the server tick
     * @return EU
     */
    public int capacity(LivingEntity body, long now) {
        double threshold = PersonnelCombatTuning.stunThreshold(body.getMaxHealth());
        Dose dose = doses.get(body.getUUID());
        double current = dose == null ? 0.0 : decayed(dose, now);
        return Math.max(1, (int) Math.ceil(threshold - current));
    }

    /**
     * Adds a dose and applies what it amounts to.
     *
     * @param body the body
     * @param energy EU it stopped, positive
     * @param now the server tick
     * @return true when this dose incapacitated it
     */
    public boolean apply(LivingEntity body, int energy, long now) {
        if (energy <= 0 || !body.isAlive()) {
            return false;
        }
        if (doses.size() > PRUNE_ABOVE) {
            prune(now);
        }
        Dose dose = doses.computeIfAbsent(body.getUUID(), ignored -> new Dose());
        dose.dose = decayed(dose, now) + energy;
        dose.lastTick = now;
        if (body.getType().is(PersonalCombatKeys.STUN_IMMUNE) || now < dose.immuneUntil
                || body.hasEffect(stunned)) {
            return false;
        }
        double threshold = PersonnelCombatTuning.stunThreshold(body.getMaxHealth());
        if (dose.dose >= threshold) {
            int total = PersonnelCombatTuning.STUN_TICKS + PersonnelCombatTuning.GROGGY_TICKS;
            body.addEffect(new MobEffectInstance(stunned, PersonnelCombatTuning.STUN_TICKS, 0, false, true,
                    true));
            body.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, total, 1, false, false, false));
            body.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, total, 0, false, false, false));
            dose.dose = 0.0;
            dose.immuneUntil = now + total + PersonnelCombatTuning.STUN_IMMUNITY_TICKS;
            return true;
        }
        int slowness = (int) Math.min(2, Math.floor(3.0 * dose.dose / threshold));
        body.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 30, slowness, false, false, false));
        return false;
    }

    /**
     * @param body a body
     * @return true while it is incapacitated
     */
    public boolean isStunned(LivingEntity body) {
        return body.hasEffect(stunned);
    }

    /** @return bodies currently tracked, for inspection */
    public int tracked() {
        return doses.size();
    }

    private static double decayed(Dose dose, long now) {
        long elapsed = Math.max(0L, now - dose.lastTick);
        return Math.max(0.0, dose.dose - elapsed * PersonnelCombatTuning.STUN_DOSE_DECAY_PER_TICK);
    }

    private void prune(long now) {
        Iterator<Map.Entry<UUID, Dose>> entries = doses.entrySet().iterator();
        while (entries.hasNext()) {
            Dose dose = entries.next().getValue();
            if (decayed(dose, now) <= 0.0 && now >= dose.immuneUntil) {
                entries.remove();
            }
        }
    }
}
