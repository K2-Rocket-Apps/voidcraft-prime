package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The electronic-warfare extension point: alters what an observation reports, never what is true.
 *
 * <p>It sits between a sensor implementation and {@link KnowledgeLedger}. Its whole surface takes
 * an {@link Observation} and returns an {@link Observation}, so the only thing it can change is a
 * belief. A jammer cannot write to a ship, a decoy cannot move a hull, and a future spoof that
 * tried to would have nothing to write to.
 *
 * <p>Effects are keyed by target and bounded. A registration replaces the previous effect for that
 * target rather than stacking, because stacked caps and decoys compose into behaviour nobody can
 * predict from any one effect — and an unbounded per-target list is a leak of a different kind.
 */
public final class SpoofOverlay {

    private final Map<ShipKey, SpoofEffect> effects = new LinkedHashMap<>();

    /**
     * Registers or replaces the effect on one target.
     *
     * @param effect the effect
     */
    public void apply(SpoofEffect effect) {
        Objects.requireNonNull(effect, "effect");
        effects.put(effect.target(), effect);
    }

    /**
     * Removes any effect on one target.
     *
     * @param target the ship
     */
    public void clear(ShipKey target) {
        effects.remove(Objects.requireNonNull(target, "target"));
    }

    /**
     * Drops effects that have expired.
     *
     * @param now the current tick
     * @return how many were dropped
     */
    public int expire(TickStamp now) {
        Objects.requireNonNull(now, "now");
        List<ShipKey> expired = new ArrayList<>();
        effects.forEach((target, effect) -> {
            if (!effect.activeAt(now)) {
                expired.add(target);
            }
        });
        expired.forEach(effects::remove);
        return expired.size();
    }

    /**
     * The effect in force on one target.
     *
     * @param target the ship
     * @param now the current tick
     * @return the effect, empty when none is in force
     */
    public Optional<SpoofEffect> effectOn(ShipKey target, TickStamp now) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(now, "now");
        return Optional.ofNullable(effects.get(target)).filter(effect -> effect.activeAt(now));
    }

    /**
     * Rewrites one observation according to whatever is in force.
     *
     * @param observation the genuine return
     * @return the return the observer will actually get, marked spoofed when anything changed
     */
    public Observation distort(Observation observation) {
        Objects.requireNonNull(observation, "observation");
        Optional<SpoofEffect> held = effectOn(observation.target(), observation.at());
        if (held.isEmpty()) {
            return observation;
        }
        SpoofEffect effect = held.get();
        ScanTier tier = observation.tier().atLeast(effect.tierCap())
                ? effect.tierCap()
                : observation.tier();
        if (tier == ScanTier.NONE) {
            tier = ScanTier.BASIC;
        }
        List<BelievedField> believed = new ArrayList<>(observation.believed().size());
        for (BelievedField field : observation.believed()) {
            if (!effect.suppressed().contains(field.field()) && field.survivesAt(tier)) {
                believed.add(field);
            }
        }
        return new Observation(
                observation.target(),
                tier,
                observation.confidence().atLeast(effect.confidenceCap())
                        ? effect.confidenceCap()
                        : observation.confidence(),
                effect.falseEstimate().orElse(observation.estimate()),
                observation.provenance(),
                believed,
                observation.at(),
                true);
    }
}
