package dev.voidcraft.model.shield;

import java.util.Objects;

/**
 * Pure Issue #22 shield frequency math: deterministic oscillation, the match-distance-to-bypass
 * curve, and impact resolution against a region's remaining charge.
 *
 * <p>Frequencies and distances are exact integers in tenths of a GHz over the fixed
 * {@link ShieldFrequencyTuning#MIN_FREQUENCY_DECI_GHZ}..{@link
 * ShieldFrequencyTuning#MAX_FREQUENCY_DECI_GHZ} design range, so every boundary is testable
 * without floating-point comparison. There is no randomness anywhere, matching
 * {@link ShieldPowerMath}'s rule: oscillation is a deterministic function of a stored phase
 * counter, and bypass is a deterministic function of real commanded state, never chance.
 */
public final class ShieldFrequencyMath {

    private ShieldFrequencyMath() {
    }

    /**
     * Clamps a tenths-of-a-GHz value into the fixed design range.
     *
     * @param deciGhz the value
     * @return the clamped value
     */
    public static int clampDeciGhz(int deciGhz) {
        return Math.max(ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ,
                Math.min(ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ, deciGhz));
    }

    /**
     * Converts a GHz value to clamped tenths of a GHz, for reading a region's stored
     * double-precision current frequency.
     *
     * @param ghz the frequency in GHz
     * @return the clamped tenths-of-a-GHz value
     */
    public static int toDeciGhz(double ghz) {
        if (!Double.isFinite(ghz)) {
            return ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ;
        }
        return clampDeciGhz((int) Math.round(ghz * 10.0));
    }

    /**
     * Requires a tenths-of-a-GHz value to already sit inside the fixed design range.
     *
     * @param deciGhz the value to check
     */
    public static void requireInRange(int deciGhz) {
        if (deciGhz < ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ
                || deciGhz > ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ) {
            throw new IllegalArgumentException(
                    "frequency must be " + ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ + ".."
                            + ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ + " deci-GHz, got "
                            + deciGhz);
        }
    }

    /**
     * The next modulation phase, wrapping at the configured period.
     *
     * @param phase the current phase, non-negative
     * @param periodTicks the configured period, positive
     * @return the next phase, in {@code [0, periodTicks)}
     */
    public static int nextPhase(int phase, int periodTicks) {
        if (periodTicks <= 0) {
            throw new IllegalArgumentException("period must be positive, got " + periodTicks);
        }
        return Math.floorMod(phase + 1, periodTicks);
    }

    /**
     * The radiated frequency at one phase of a deterministic triangle-wave oscillation around a
     * commanded target, clamped to the fixed design range.
     *
     * @param targetDeciGhz the commanded target, tenths of a GHz
     * @param amplitudeDeciGhz how far the wave swings from the target, non-negative
     * @param phase the current phase
     * @param periodTicks the configured period, positive
     * @return the clamped current frequency, tenths of a GHz
     */
    public static int modulatedFrequencyDeciGhz(
            int targetDeciGhz, int amplitudeDeciGhz, int phase, int periodTicks) {
        if (amplitudeDeciGhz < 0) {
            throw new IllegalArgumentException(
                    "amplitude must not be negative, got " + amplitudeDeciGhz);
        }
        if (periodTicks <= 0) {
            throw new IllegalArgumentException("period must be positive, got " + periodTicks);
        }
        if (amplitudeDeciGhz == 0) {
            return clampDeciGhz(targetDeciGhz);
        }
        int p = Math.floorMod(phase, periodTicks);
        int half = Math.max(1, periodTicks / 2);
        int offset;
        if (p <= half) {
            offset = -amplitudeDeciGhz + (int) ((2L * amplitudeDeciGhz * p) / half);
        } else {
            int down = p - half;
            int downSpan = Math.max(1, periodTicks - half);
            offset = amplitudeDeciGhz - (int) ((2L * amplitudeDeciGhz * down) / downSpan);
        }
        return clampDeciGhz(targetDeciGhz + offset);
    }

    /**
     * Advances one region's modulation by one tick, recomputing its radiated frequency from its
     * commanded target and phase. Every other field is passed through unchanged.
     *
     * <p>When {@code tuning.modulationAmplitudeDeciGhz()} is zero the phase never advances and the
     * frequency locks to the clamped target, so a server that disables oscillation reaches a
     * stable state and stops producing per-tick changes — the same "idle quadrant does not churn"
     * property {@link ShieldPowerMath} keeps for the power stocks.
     *
     * @param state the region state after the last commit
     * @param tuning the frequency balance configuration
     * @return the successor state, value-equal to {@code state} once modulation has converged
     */
    public static ShieldRegionState step(ShieldRegionState state, ShieldFrequencyTuning tuning) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(tuning, "tuning");
        int amplitude = tuning.modulationAmplitudeDeciGhz();
        int phase = amplitude > 0
                ? nextPhase(state.modulationPhaseTicks(), tuning.modulationPeriodTicks())
                : 0;
        int frequencyDeciGhz = modulatedFrequencyDeciGhz(
                state.targetFrequencyDeciGhz(), amplitude, phase, tuning.modulationPeriodTicks());
        double frequencyGhz = frequencyDeciGhz / 10.0;
        if (phase == state.modulationPhaseTicks() && frequencyGhz == state.frequency()) {
            return state;
        }
        return new ShieldRegionState(
                state.region(), state.capacity(), state.charge(), state.enabled(),
                state.collapsed(), frequencyGhz, state.emitters(), state.heat(),
                state.overcharge(), state.overchargeStress(), state.tripTicksRemaining(),
                state.recoveryTicksRemaining(), state.overchargeTargetPermille(),
                state.targetFrequencyDeciGhz(), phase, state.reinforcementPermille());
    }

    /**
     * The absolute distance between two tenths-of-a-GHz frequencies.
     *
     * @param attackerDeciGhz the incoming weapon's frequency
     * @param defenderDeciGhz the region's radiated frequency
     * @return the non-negative distance
     */
    public static int matchDistanceDeciGhz(int attackerDeciGhz, int defenderDeciGhz) {
        return Math.abs(attackerDeciGhz - defenderDeciGhz);
    }

    /**
     * The bypass permille for one match distance and commanded reinforcement level, from the
     * tuned excellent/partial/poor/out-of-range step curve, reduced by reinforcement.
     *
     * @param tuning the frequency balance configuration
     * @param distanceDeciGhz the match distance, non-negative
     * @param reinforcementPermille the region's commanded reinforcement, clamped to the tuned
     *     maximum
     * @return the bypass permille, 0..1000
     */
    public static int bypassPermille(
            ShieldFrequencyTuning tuning, int distanceDeciGhz, int reinforcementPermille) {
        Objects.requireNonNull(tuning, "tuning");
        if (distanceDeciGhz < 0) {
            throw new IllegalArgumentException(
                    "distance must not be negative, got " + distanceDeciGhz);
        }
        int base;
        if (distanceDeciGhz <= tuning.excellentMatchDeciGhz()) {
            base = tuning.excellentBypassPermille();
        } else if (distanceDeciGhz <= tuning.partialMatchDeciGhz()) {
            base = tuning.partialBypassPermille();
        } else if (distanceDeciGhz <= tuning.poorMatchDeciGhz()) {
            base = tuning.poorBypassPermille();
        } else {
            base = tuning.outOfRangeBypassPermille();
        }
        int reinforcement = Math.max(0, Math.min(reinforcementPermille, tuning.maxReinforcementPermille()));
        int reduction = (int) ((long) reinforcement * tuning.reinforcementReductionPerHundredPermille() / 100L);
        return Math.max(0, Math.min(1000, base - reduction));
    }

    /**
     * Resolves one privileged impact stimulus against a region: the match curve, the energy
     * split, and the region's actual-state consequence (charge drained, and a collapse when the
     * hit overflows a region protection has not already taken down).
     *
     * <p>An already-collapsed or disabled region absorbs nothing — every bit of energy that does
     * not bypass overflows — matching the rule that no quadrant is granted a defense it does not
     * physically have.
     *
     * <p>A face with no emitter and no charge ({@link #nothingToBreak}) has no shield to break: the
     * hit leaves its state as it was, never collapses it and reads {@link ShieldImpactSeverity#NONE},
     * while its energy is split exactly as for any other empty face.
     *
     * @param state the region state after the last commit
     * @param tuning the Issue #21 power/collapse balance configuration
     * @param frequencyTuning the frequency balance configuration
     * @param incomingEnergy the stimulus energy, non-negative
     * @param attackerFrequencyDeciGhz the attacker's frequency, inside the fixed design range
     * @return the resolved outcome, including the committed successor state
     */
    public static ShieldImpactOutcome resolveImpact(
            ShieldRegionState state,
            ShieldTuning tuning,
            ShieldFrequencyTuning frequencyTuning,
            int incomingEnergy,
            int attackerFrequencyDeciGhz) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(tuning, "tuning");
        Objects.requireNonNull(frequencyTuning, "frequencyTuning");
        if (incomingEnergy < 0) {
            throw new IllegalArgumentException(
                    "incoming energy must not be negative, got " + incomingEnergy);
        }
        requireInRange(attackerFrequencyDeciGhz);

        int defenderDeciGhz = toDeciGhz(state.frequency());
        int distance = matchDistanceDeciGhz(attackerFrequencyDeciGhz, defenderDeciGhz);
        int bypassPermille = bypassPermille(frequencyTuning, distance, state.reinforcementPermille());

        int bypassed = (int) ((long) incomingEnergy * bypassPermille / 1000L);
        int intoShield = incomingEnergy - bypassed;

        boolean canAbsorb = state.enabled() && !state.collapsed();
        int chargeBefore = canAbsorb ? (int) Math.floor(state.charge()) : 0;
        int absorbed = Math.min(intoShield, chargeBefore);
        int overflow = intoShield - absorbed;

        if (nothingToBreak(state)) {
            // No emitter and no charge: there is no shield on this face, so nothing collapses, no
            // countdown starts and nothing is shown or heard. Every joule still goes on exactly as
            // above (absorbed is zero), so the hull is handed the same energy it always was.
            return new ShieldImpactOutcome(
                    state.region(), state, incomingEnergy, attackerFrequencyDeciGhz, defenderDeciGhz,
                    distance, bypassPermille, bypassed, absorbed, overflow, false,
                    ShieldImpactSeverity.NONE);
        }

        int newCharge = (int) Math.floor(state.charge()) - absorbed;
        boolean collapsed = state.collapsed();
        boolean collapsedThisImpact = false;
        int overcharge = state.overcharge();
        int stress = state.overchargeStress();
        int recovery = state.recoveryTicksRemaining();
        if (!collapsed && state.enabled() && overflow > 0) {
            // The region's remaining charge could not hold this hit: the same collapse Issue #21
            // already defines, not a second one — vent everything and start recovery.
            collapsed = true;
            collapsedThisImpact = true;
            recovery = tuning.collapseRecoveryTicks();
            newCharge = 0;
            overcharge = 0;
            stress = 0;
        }
        newCharge = Math.max(0, newCharge);

        ShieldImpactSeverity severity;
        if (collapsedThisImpact) {
            severity = ShieldImpactSeverity.COLLAPSE;
        } else if (overflow > 0) {
            severity = ShieldImpactSeverity.OVERLOAD;
        } else if (absorbed <= 0) {
            severity = ShieldImpactSeverity.NONE;
        } else {
            int nominal = (int) Math.round(state.capacity());
            int absorbedPermille = nominal > 0 ? (int) ((long) absorbed * 1000L / nominal) : 1000;
            severity = absorbedPermille >= frequencyTuning.heavyImpactPermilleOfCapacity()
                    ? ShieldImpactSeverity.HEAVY
                    : ShieldImpactSeverity.WEAK;
        }

        ShieldRegionState next = new ShieldRegionState(
                state.region(), state.capacity(), newCharge, state.enabled(), collapsed,
                state.frequency(), state.emitters(), state.heat(), overcharge, stress,
                state.tripTicksRemaining(), collapsed ? recovery : 0,
                state.overchargeTargetPermille(), state.targetFrequencyDeciGhz(),
                state.modulationPhaseTicks(), state.reinforcementPermille());

        return new ShieldImpactOutcome(
                state.region(), next, incomingEnergy, attackerFrequencyDeciGhz, defenderDeciGhz,
                distance, bypassPermille, bypassed, absorbed, overflow, collapsedThisImpact,
                severity);
    }

    /**
     * Whether a face has no shield at all for a hit to meet: no emitter associated with it and no
     * whole unit of charge left. Such a face is not a drained shield (that one still has emitters
     * and collapses as before); it is an empty placeholder, as {@code ShieldSystem}'s field lookup
     * already treats it.
     *
     * @param state the region state
     * @return true when the face has nothing a hit could break
     */
    public static boolean nothingToBreak(ShieldRegionState state) {
        Objects.requireNonNull(state, "state");
        return state.emitters().isEmpty() && Math.floor(state.charge()) <= 0.0;
    }
}
