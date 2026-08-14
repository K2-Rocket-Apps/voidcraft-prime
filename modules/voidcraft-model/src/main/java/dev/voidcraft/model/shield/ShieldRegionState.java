package dev.voidcraft.model.shield;

import dev.voidcraft.model.component.ComponentKey;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

/**
 * Independent base state of one shield region.
 *
 * <p>Charge, enabled, collapsed, and the frequency placeholder are stored here and nowhere else.
 * There is no ship-wide shield-health number. Recharge, heat, overcharge, and frequency bypass are
 * Issue #21 and #22; this record only holds the values those issues will mutate.
 *
 * @param region the face this state belongs to
 * @param capacity maximum charge, finite and positive
 * @param charge remaining charge, finite, in {@code 0..capacity}
 * @param enabled whether the region is intended to operate
 * @param collapsed whether the region has failed; independent of {@code enabled}
 * @param frequency placeholder scalar; Issue #22 owns its meaning. Finite.
 * @param emitters associated emitter component keys, unique, ship-owned at association time
 */
public record ShieldRegionState(
        ShieldRegion region,
        double capacity,
        double charge,
        boolean enabled,
        boolean collapsed,
        double frequency,
        List<ComponentKey> emitters) {

    public ShieldRegionState {
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(emitters, "emitters");
        if (!Double.isFinite(capacity) || !(capacity > 0.0)) {
            throw new IllegalArgumentException(
                    "shield capacity must be finite and positive, got " + capacity);
        }
        if (!Double.isFinite(charge) || charge < 0.0 || charge > capacity) {
            throw new IllegalArgumentException(
                    "shield charge " + charge + " is outside 0.." + capacity);
        }
        if (!Double.isFinite(frequency)) {
            throw new IllegalArgumentException("shield frequency placeholder must be finite");
        }
        LinkedHashSet<ComponentKey> unique = new LinkedHashSet<>();
        for (ComponentKey emitter : emitters) {
            Objects.requireNonNull(emitter, "emitter");
            if (!unique.add(emitter)) {
                throw new IllegalArgumentException("duplicate emitter " + emitter);
            }
        }
        emitters = List.copyOf(new ArrayList<>(unique));
    }

    /**
     * A fully charged, enabled, intact region with no emitters.
     *
     * @param region the face
     * @param capacity the capacity and initial charge
     * @return the state
     */
    public static ShieldRegionState charged(ShieldRegion region, double capacity) {
        return new ShieldRegionState(region, capacity, capacity, true, false, 0.0, List.of());
    }
}
