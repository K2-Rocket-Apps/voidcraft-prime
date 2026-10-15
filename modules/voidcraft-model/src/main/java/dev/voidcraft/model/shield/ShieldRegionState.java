package dev.voidcraft.model.shield;

import dev.voidcraft.model.component.ComponentKey;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

/**
 * Independent base state of one shield region.
 *
 * <p>Charge, enabled, collapsed, frequency, and the Issue #21/#22 power and frequency stocks are
 * stored here and nowhere else. There is no ship-wide shield-health number. Charge and capacity
 * stay doubles for Issue #20 compatibility, but Issue #21 only ever moves them by whole
 * watt-ticks, so every value they hold is an exact integer and conservation tests compare
 * exactly. {@code frequency} is the region's current radiated frequency in GHz, recomputed each
 * tick by {@link ShieldFrequencyMath#step} from {@code targetFrequencyDeciGhz} and
 * {@code modulationPhaseTicks}; the Issue #20/#21 placeholder meaning is retired.
 *
 * @param region the face this state belongs to
 * @param capacity maximum charge, finite and positive
 * @param charge remaining charge, finite, in {@code 0..capacity}
 * @param enabled whether the region is intended to operate
 * @param collapsed whether the region has failed; independent of {@code enabled}
 * @param frequency the current radiated frequency in GHz, finite; meaningful inside
 *     {@link ShieldFrequencyTuning#MIN_FREQUENCY_DECI_GHZ}..{@link
 *     ShieldFrequencyTuning#MAX_FREQUENCY_DECI_GHZ} once modulation has run at least once
 * @param emitters associated emitter component keys, unique, ship-owned at association time
 * @param heat stored heat, non-negative exact integer units matching ADR-0017 reactor stocks
 * @param overcharge charge held above nominal capacity, non-negative watt-ticks
 * @param overchargeStress accumulated deterministic overcharge failure risk, non-negative
 * @param tripTicksRemaining ticks the region still refuses recharge and overcharge after a trip
 * @param recoveryTicksRemaining ticks a collapsed region still needs before it may recover; zero
 *     whenever the region is not collapsed
 * @param overchargeTargetPermille commanded charge ceiling, of nominal capacity; 1000 commands no
 *     overcharge
 * @param targetFrequencyDeciGhz Tactical's commanded frequency, tenths of a GHz, inside the fixed
 *     design range
 * @param modulationPhaseTicks the region's current position in its oscillation cycle,
 *     non-negative
 * @param reinforcementPermille Tactical's commanded reinforcement level, 0..the tuned maximum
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
        int overchargeTargetPermille,
        int targetFrequencyDeciGhz,
        int modulationPhaseTicks,
        int reinforcementPermille) {

    /**
     * Largest capacity a region may hold, in watt-ticks. A range bound in the ADR-0020 D3
     * style: it exists so the integer tick arithmetic is exact, and it is far above any real
     * balance value.
     */
    public static final double MAX_CAPACITY = 1_073_741_824.0;

    /** Most emitters one region may associate, matching the persistence codec's bound. */
    public static final int MAX_EMITTERS = 4_096;

    /** The absolute structural ceiling; a server's tuned maximum may sit below this. */
    public static final int MAX_REINFORCEMENT_PERMILLE = 1000;

    /** The commanded overcharge target that commands no overcharge: nominal capacity. */
    public static final int NOMINAL_OVERCHARGE_PERMILLE = 1000;

    /**
     * The frequency a fresh region radiates, in GHz: a quarter of the way up the design band.
     *
     * <p>Not the band's midpoint, and that is the whole point. Every freshly placed weapon mount and
     * every torpedo fires at the midpoint, 50.5 GHz ({@code WeaponDiscoveryRules} and
     * {@code ProjectileSystem} each chose it as the one frequency with no built-in bias). A shield
     * that also started at the midpoint — this used to be 50.0 GHz — sat 0.5 GHz from every default
     * weapon, inside {@link ShieldFrequencyTuning#excellentMatchDeciGhz()}, so every untuned hit on
     * every untuned shield was an excellent match and half of it skipped the field while the field
     * was up. At 25.0 GHz an untuned weapon is out of range of an untuned shield and bypasses
     * nothing; a crew earns a bypass by tuning toward the other ship's frequency, which is what
     * Issue #22's match curve exists to reward.
     */
    public static final double DEFAULT_FREQUENCY_GHZ = 25.0;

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
        if (targetFrequencyDeciGhz < ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ
                || targetFrequencyDeciGhz > ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ) {
            throw new IllegalArgumentException(
                    "target frequency must be " + ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ
                            + ".." + ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ
                            + " deci-GHz, got " + targetFrequencyDeciGhz);
        }
        if (modulationPhaseTicks < 0) {
            throw new IllegalArgumentException(
                    "modulation phase must not be negative, got " + modulationPhaseTicks);
        }
        if (reinforcementPermille < 0 || reinforcementPermille > MAX_REINFORCEMENT_PERMILLE) {
            throw new IllegalArgumentException(
                    "reinforcement permille must be 0.." + MAX_REINFORCEMENT_PERMILLE
                            + ", got " + reinforcementPermille);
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
     * Issue #20 base state with cold Issue #21 power stocks and neutral Issue #22 frequency
     * commands: no heat, no overcharge, no stress, no countdowns, no commanded overcharge, a
     * frequency target locked to {@code frequency}, no oscillation phase, and no reinforcement.
     *
     * @param region the face this state belongs to
     * @param capacity maximum charge
     * @param charge remaining charge
     * @param enabled whether the region is intended to operate
     * @param collapsed whether the region has failed
     * @param frequency the current radiated frequency in GHz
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
     * Issue #20/#21 base and power state with neutral Issue #22 frequency commands: a frequency
     * target locked to {@code frequency}, no oscillation phase, and no reinforcement.
     *
     * @param region the face this state belongs to
     * @param capacity maximum charge
     * @param charge remaining charge
     * @param enabled whether the region is intended to operate
     * @param collapsed whether the region has failed
     * @param frequency the current radiated frequency in GHz
     * @param emitters associated emitter component keys
     * @param heat stored heat
     * @param overcharge charge held above nominal capacity
     * @param overchargeStress accumulated overcharge failure risk
     * @param tripTicksRemaining ticks the region still refuses recharge and overcharge
     * @param recoveryTicksRemaining ticks a collapsed region still needs before it may recover
     * @param overchargeTargetPermille commanded charge ceiling, of nominal capacity
     */
    public ShieldRegionState(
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
        this(region, capacity, charge, enabled, collapsed, frequency, emitters, heat, overcharge,
                overchargeStress, tripTicksRemaining, recoveryTicksRemaining,
                overchargeTargetPermille, ShieldFrequencyMath.toDeciGhz(frequency), 0, 0);
    }

    /**
     * A fully charged, enabled, intact region with no emitters, cold power stocks, and the
     * {@linkplain #DEFAULT_FREQUENCY_GHZ default frequency} target with no oscillation phase and no
     * reinforcement.
     *
     * @param region the face
     * @param capacity the capacity and initial charge
     * @return the state
     */
    public static ShieldRegionState charged(ShieldRegion region, double capacity) {
        return new ShieldRegionState(
                region, capacity, capacity, true, false, DEFAULT_FREQUENCY_GHZ, List.of());
    }

    /**
     * This state with a different associated emitter list.
     *
     * @param newEmitters the replacement list, unique, ship-owned at association time
     * @return the updated state
     */
    public ShieldRegionState withEmitters(List<ComponentKey> newEmitters) {
        return new ShieldRegionState(region, capacity, charge, enabled, collapsed, frequency,
                newEmitters, heat, overcharge, overchargeStress, tripTicksRemaining,
                recoveryTicksRemaining, overchargeTargetPermille, targetFrequencyDeciGhz,
                modulationPhaseTicks, reinforcementPermille);
    }

    /**
     * This state with the region switched on or off.
     *
     * <p>Standing a region down vents what it holds above nominal: its overcharge and overcharge stress go
     * to zero and its commanded overcharge target returns to nominal, because a stood-down region holds no
     * field and the power simulation would otherwise keep heating and stressing it, and could collapse it,
     * while it is off. Base charge, collapse state and the other commanded levels are kept, so raising the
     * region again resumes from them at nominal.
     *
     * @param newEnabled whether the region is intended to operate
     * @return the updated state
     */
    public ShieldRegionState withEnabled(boolean newEnabled) {
        boolean standDown = !newEnabled;
        return new ShieldRegionState(region, capacity, charge, newEnabled, collapsed, frequency,
                emitters, heat, standDown ? 0 : overcharge, standDown ? 0 : overchargeStress,
                tripTicksRemaining, recoveryTicksRemaining,
                standDown ? NOMINAL_OVERCHARGE_PERMILLE : overchargeTargetPermille,
                targetFrequencyDeciGhz, modulationPhaseTicks, reinforcementPermille);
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
                recoveryTicksRemaining, permille, targetFrequencyDeciGhz, modulationPhaseTicks,
                reinforcementPermille);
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
                recoveryTicksRemaining, overchargeTargetPermille, targetFrequencyDeciGhz,
                modulationPhaseTicks, reinforcementPermille);
    }

    /**
     * This state with a different commanded frequency target.
     *
     * @param newTargetDeciGhz the commanded target, tenths of a GHz, inside the design range
     * @return the updated state
     */
    public ShieldRegionState withFrequencyTarget(int newTargetDeciGhz) {
        return new ShieldRegionState(region, capacity, charge, enabled, collapsed, frequency,
                emitters, heat, overcharge, overchargeStress, tripTicksRemaining,
                recoveryTicksRemaining, overchargeTargetPermille, newTargetDeciGhz,
                modulationPhaseTicks, reinforcementPermille);
    }

    /**
     * This state with a different commanded reinforcement level.
     *
     * @param newReinforcementPermille the commanded level, 0..{@link #MAX_REINFORCEMENT_PERMILLE}
     * @return the updated state
     */
    public ShieldRegionState withReinforcement(int newReinforcementPermille) {
        return new ShieldRegionState(region, capacity, charge, enabled, collapsed, frequency,
                emitters, heat, overcharge, overchargeStress, tripTicksRemaining,
                recoveryTicksRemaining, overchargeTargetPermille, targetFrequencyDeciGhz,
                modulationPhaseTicks, newReinforcementPermille);
    }
}
