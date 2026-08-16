package dev.voidcraft.model.shield;

import dev.voidcraft.model.component.ComponentKey;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

/**
 * Independent base state of one shield region.
 *
 * <p>Charge, enabled, collapsed, the frequency placeholder, and the Issue #21 power stocks are
 * stored here and nowhere else. There is no ship-wide shield-health number. Charge and capacity
 * stay doubles for Issue #20 compatibility, but Issue #21 only ever moves them by whole
 * watt-ticks, so every value they hold is an exact integer and conservation tests compare
 * exactly. Frequency bypass remains Issue #22.
 *
 * @param region the face this state belongs to
 * @param capacity maximum charge, finite and positive
 * @param charge remaining charge, finite, in {@code 0..capacity}
 * @param enabled whether the region is intended to operate
 * @param collapsed whether the region has failed; independent of {@code enabled}
 * @param frequency placeholder scalar; Issue #22 owns its meaning. Finite.
 * @param emitters associated emitter component keys, unique, ship-owned at association time
 * @param heat stored heat, non-negative exact integer units matching ADR-0017 reactor stocks
 * @param overcharge charge held above nominal capacity, non-negative watt-ticks
 * @param overchargeStress accumulated deterministic overcharge failure risk, non-negative
 * @param tripTicksRemaining ticks the region still refuses recharge and overcharge after a trip
 * @param recoveryTicksRemaining ticks a collapsed region still needs before it may recover; zero
 *     whenever the region is not collapsed
 * @param overchargeTargetPermille commanded charge ceiling, of nominal capacity; 1000 commands no
 *     overcharge
 */
public record ShieldRegionState(
        ShieldRegion region,
        double capacity,
        double charge,
        boolean enabled,
        boolean collapsed,
        double frequency,
        List<ComponentKey> emitters,
        int heat,
        int overcharge,
        int overchargeStress,
        int tripTicksRemaining,
        int recoveryTicksRemaining,
        int overchargeTargetPermille) {

    /**
     * Largest capacity a region may hold, in watt-ticks. A range bound in the ADR-0020 D3
     * style: it exists so the integer tick arithmetic is exact, and it is far above any real
     * balance value.
     */
    public static final double MAX_CAPACITY = 1_073_741_824.0;

    /** Most emitters one region may associate, matching the persistence codec's bound. */
    public static final int MAX_EMITTERS = 4_096;

    public ShieldRegionState {
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(emitters, "emitters");
        if (!Double.isFinite(capacity) || !(capacity > 0.0) || capacity > MAX_CAPACITY) {
            throw new IllegalArgumentException(
                    "shield capacity must be finite, positive, and at most "
                            + MAX_CAPACITY + ", got " + capacity);
        }
        if (!Double.isFinite(charge) || charge < 0.0 || charge > capacity) {
            throw new IllegalArgumentException(
                    "shield charge " + charge + " is outside 0.." + capacity);
        }
        if (!Double.isFinite(frequency)) {
            throw new IllegalArgumentException("shield frequency placeholder must be finite");
        }
        if (heat < 0 || overcharge < 0 || overchargeStress < 0) {
            throw new IllegalArgumentException("shield power stocks must not be negative");
        }
        if (tripTicksRemaining < 0 || recoveryTicksRemaining < 0) {
            throw new IllegalArgumentException("shield countdowns must not be negative");
        }
        if (!collapsed && recoveryTicksRemaining != 0) {
            throw new IllegalArgumentException(
                    "an intact region cannot carry a recovery countdown");
        }
        if (overchargeTargetPermille < 1000) {
            throw new IllegalArgumentException(
                    "overcharge target permille must be at least 1000, got "
                            + overchargeTargetPermille);
        }
        if (emitters.size() > MAX_EMITTERS) {
            throw new IllegalArgumentException(
                    "a region may associate at most " + MAX_EMITTERS + " emitters, got "
                            + emitters.size());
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
     * Issue #20 base state with cold Issue #21 power stocks: no heat, no overcharge, no stress,
     * no countdowns, and no commanded overcharge.
     *
     * @param region the face this state belongs to
     * @param capacity maximum charge
     * @param charge remaining charge
     * @param enabled whether the region is intended to operate
     * @param collapsed whether the region has failed
     * @param frequency placeholder scalar
     * @param emitters associated emitter component keys
     */
    public ShieldRegionState(
            ShieldRegion region,
            double capacity,
            double charge,
            boolean enabled,
            boolean collapsed,
            double frequency,
            List<ComponentKey> emitters) {
        this(region, capacity, charge, enabled, collapsed, frequency, emitters,
                0, 0, 0, 0, 0, 1000);
    }

    /**
     * A fully charged, enabled, intact region with no emitters and cold power stocks.
     *
     * @param region the face
     * @param capacity the capacity and initial charge
     * @return the state
     */
    public static ShieldRegionState charged(ShieldRegion region, double capacity) {
        return new ShieldRegionState(region, capacity, capacity, true, false, 0.0, List.of());
    }

    /**
     * This state with a different commanded overcharge ceiling.
     *
     * @param permille the commanded ceiling, at least 1000
     * @return the updated state
     */
    public ShieldRegionState withOverchargeTarget(int permille) {
        return new ShieldRegionState(region, capacity, charge, enabled, collapsed, frequency,
                emitters, heat, overcharge, overchargeStress, tripTicksRemaining,
                recoveryTicksRemaining, permille);
    }

    /**
     * This state with a different heat stock, for SERVER-origin fault injection.
     *
     * @param newHeat the replacement heat, non-negative
     * @return the updated state
     */
    public ShieldRegionState withHeat(int newHeat) {
        return new ShieldRegionState(region, capacity, charge, enabled, collapsed, frequency,
                emitters, newHeat, overcharge, overchargeStress, tripTicksRemaining,
                recoveryTicksRemaining, overchargeTargetPermille);
    }
}
