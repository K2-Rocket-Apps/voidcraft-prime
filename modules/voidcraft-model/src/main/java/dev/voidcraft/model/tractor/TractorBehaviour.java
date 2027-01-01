package dev.voidcraft.model.tractor;

/**
 * The part of a tractor emitter's tuning every emitter class shares: how the spring behaves, how
 * the beam is refused and broken, how it draws power and heats (ADR-0072).
 *
 * <p>Split from {@link TractorTuning} so that an emitter class — the owner's LIGHT, STANDARD and
 * CAPITAL — is only its force, its range and its power scale, and cannot quietly change the gain the
 * stability envelope was derived for. {@code TractorStabilityTest} proves the envelope for
 * {@link #DEFAULT}; a behaviour that raised {@link #naturalFrequencyRadiansPerSecond} past 2 rad/s or
 * lowered {@link #dampingRatio} below one would have to re-prove it.
 *
 * <p>Every duration is in Voidcraft ticks (ADR-0059 D2): a slowed simulation reels, strains, heats
 * and forgives more slowly together, and the spring gains are deliberately <b>not</b> rescaled by
 * the timescale (ADR-0059 D3), because the stability table already covers a 0.1× hold period.
 *
 * @param basePowerWatts watts an engaged emitter draws at zero strength and zero length
 * @param strengthPowerWatts further watts at full strength, scaled by {@code 0.5 + 0.5·L/R}
 * @param engageConeDegrees how far off the emitter's axis a designated engage may aim
 * @param holdConeDegrees how far off the axis a latched target may swing before the link breaks
 * @param minStandoffMetres the length a pull reels in to and then holds at
 * @param reelMetresPerSecond how fast a pull or a push changes the length at full strength
 * @param maxAccelerationMetresPerSecondSquared the most the beam may accelerate the lighter ship
 * @param naturalFrequencyRadiansPerSecond ω of the spring; one settles in five to six seconds
 * @param dampingRatio ζ of the spring; one is critically damped
 * @param loadIntegralPerSecondCubed κ of the load integral along the beam (ADR-0072 D13): how fast the
 *     beam takes up a steady load it is holding against, per second cubed, on the spring's own
 *     effective mass times the pair's mobility ratio along the beam; zero is the bare spring
 * @param loadDeadbandMetres how far along the beam the target may stand from its rest point before the
 *     load integral takes up anything
 * @param loadLeakPerSecond how fast the load integral lets go, per second, once the target stands within
 *     the deadband
 * @param angularDampingPerSecond how fast the relative spin of the two hulls is damped, per second
 * @param torqueArmMetres the lever the angular damping may use, times the force cap, as its cap
 * @param latchRampTicks how many ticks the force takes to ramp in after a latch
 * @param fullForceRangeFraction the fraction of range out to which the force cap is full
 * @param farForceFraction the force cap's fraction at full range
 * @param breakRangeFactor how far past range a latched link holds before {@code OUT_OF_RANGE}
 * @param pushReleaseRangeFraction the fraction of range a push reels out to before letting go
 * @param strainLimit the accumulated overload that breaks a link as {@code OVERSTRAINED}
 * @param strainDecayPerTick how fast strain bleeds off while the beam is not overloaded
 * @param powerLostServedPermille the served share below which the emitter counts as under-powered
 * @param powerLostTicks how many consecutive under-powered ticks break a link as {@code POWER_LOST}
 * @param occlusionGraceTicks how long a blocked line may stay blocked before it breaks the link
 * @param viewLostTicks how long either ship may go without a physics view before {@code VIEW_LOST}
 * @param lineCheckIntervalTicks how often each link's line is re-checked
 * @param lineChecksPerTick the server-wide budget of line checks one tick may spend
 * @param reLatchRadiusMetres how far along the line a destroyed latch cell may move to
 * @param maxLinksPerShip the most links one ship may hold at once
 * @param maxLinksServer the most links the whole server may hold at once
 * @param heatPerTickAtFullForce heat an emitter gains in a tick of delivering its full force
 * @param heatCoolingPerTick heat an emitter sheds every tick, engaged or not
 * @param heatWarning the heat at which the emitter reports a warning
 * @param heatDamage the heat at and above which it loses one health point a tick
 * @param heatTrip the heat that trips it and breaks its link as {@code EMITTER_OVERHEATED}
 * @param heatCeiling the most heat it can hold
 * @param heatQuantum how much heat must change before it is written back to the component
 * @param dockApproachMetresPerSecond how fast a DOCK beam carries its rest point toward the dock point
 *     (ADR-0081 D3): the closing speed a docking craft is led at
 * @param dockTurnRadiansPerSecond the fastest relative turn a DOCK beam's alignment asks for
 * @param dockLeadMetres how far a DOCK beam's rest point may run ahead of the craft before it waits for
 *     her, so a craft the ground holds back is not left behind a rest point already at the dock
 * @param dockedPositionMetres how near the dock point a craft must stand to be reported DOCKED
 * @param dockedAttitudeDegrees how near the dock's attitude a craft must lie to be reported DOCKED
 * @param dockedSpeedMetresPerSecond how slowly a craft must move relative to the carrier to be DOCKED
 */
public record TractorBehaviour(
        int basePowerWatts,
        int strengthPowerWatts,
        double engageConeDegrees,
        double holdConeDegrees,
        double minStandoffMetres,
        double reelMetresPerSecond,
        double maxAccelerationMetresPerSecondSquared,
        double naturalFrequencyRadiansPerSecond,
        double dampingRatio,
        double loadIntegralPerSecondCubed,
        double loadDeadbandMetres,
        double loadLeakPerSecond,
        double angularDampingPerSecond,
        double torqueArmMetres,
        int latchRampTicks,
        double fullForceRangeFraction,
        double farForceFraction,
        double breakRangeFactor,
        double pushReleaseRangeFraction,
        double strainLimit,
        double strainDecayPerTick,
        int powerLostServedPermille,
        int powerLostTicks,
        int occlusionGraceTicks,
        int viewLostTicks,
        int lineCheckIntervalTicks,
        int lineChecksPerTick,
        double reLatchRadiusMetres,
        int maxLinksPerShip,
        int maxLinksServer,
        int heatPerTickAtFullForce,
        int heatCoolingPerTick,
        int heatWarning,
        int heatDamage,
        int heatTrip,
        int heatCeiling,
        int heatQuantum,
        double dockApproachMetresPerSecond,
        double dockTurnRadiansPerSecond,
        double dockLeadMetres,
        double dockedPositionMetres,
        double dockedAttitudeDegrees,
        double dockedSpeedMetresPerSecond) {

    /** The seconds one Voidcraft tick stands for at 1.0×. */
    public static final double TICK_SECONDS = 0.05;

    /**
     * The shipped behaviour: the plan's numbers (ADR-0072 D4 records where each came from).
     *
     * <p>{@code a_max} is the Helm stick's own 20 m/s² ({@code AssistGains.STANDARD}), so a beam
     * never out-accelerates what a pilot can command. The heat thresholds are ordered warning,
     * damage, trip: past 800 an emitter holding its full force loses a health point a tick for the
     * dozen ticks it takes to reach its 900 trip, which is what holding on too long costs.
     *
     * <p>The load integral (κ = 0.4 s⁻³, a 0.25 m deadband, a 1/s leak inside it) is ADR-0072 D13's:
     * without it a grounded hull whose static friction exceeds what the spring asks at the reel's whole
     * travel, {@code μω²·(ℓ − standoff)}, is never moved at all, whatever the emitter is rated for. Its
     * gain is {@code μκr} (the D13 correction), which keeps its loop stable at every mobility ratio
     * {@code r} and makes the take-up {@code r} times slower along a mobile direction; κ was 0.2 before the
     * correction and is 0.4 after it, so the Tow scenario's Drone (r ≈ 0.4 on the Tug's stern beam) is
     * taken up in about half the time 0.2 would now take.
     *
     * <p>DOCK (ADR-0081 D3) leads a craft in at 1 m/s and turns her at no more than 0.15 rad/s (8.6°/s),
     * waits for her when she lags 2 m behind, and calls her DOCKED within 0.5 m, 3° and 0.2 m/s: inside a
     * hangar recovery's 1 m bay tolerance and 0.5 m/s, and the issue's 5°.
     */
    public static final TractorBehaviour DEFAULT = new TractorBehaviour(
            40, 200,
            45.0, 60.0,
            12.0, 2.0,
            20.0,
            1.0, 1.0,
            0.4, 0.25, 1.0,
            1.0, 4.0,
            20,
            0.5, 0.4, 1.1, 0.9,
            20.0, 0.05,
            250, 20,
            10, 10,
            5, 8,
            2.0,
            12, 128,
            10, 3, 600, 800, 900, 1000, 10,
            1.0, 0.15, 2.0, 0.5, 3.0, 0.2);

    public TractorBehaviour {
        requirePositive(basePowerWatts, "basePowerWatts");
        requireNonNegative(strengthPowerWatts, "strengthPowerWatts");
        if (!(engageConeDegrees > 0.0) || !(holdConeDegrees >= engageConeDegrees) || holdConeDegrees >= 180.0) {
            throw new IllegalArgumentException("cones must satisfy 0 < engage <= hold < 180 degrees");
        }
        requirePositive(minStandoffMetres, "minStandoffMetres");
        requirePositive(reelMetresPerSecond, "reelMetresPerSecond");
        requirePositive(maxAccelerationMetresPerSecondSquared, "maxAccelerationMetresPerSecondSquared");
        requirePositive(naturalFrequencyRadiansPerSecond, "naturalFrequencyRadiansPerSecond");
        requirePositive(dampingRatio, "dampingRatio");
        requireNonNegative(loadIntegralPerSecondCubed, "loadIntegralPerSecondCubed");
        // The load integral's closed loop along the beam (TractorSpringMath) is
        // (s² + 2ζωr·s + ω²r)(s + κr/ω²), with r = μ·(w_S + w_T) along the beam — any positive value, near one
        // along the worst axis and far below it at a boom's tip: the bare spring and one observer pole, stable
        // at any κ in continuous time. Before the D13 correction it was s³ + 2ζωr·s² + ω²r·s + κr, stable only
        // while κ < 2ζω³r. This bound is kept as the margin the discrete cadence and a hull the ground holds
        // still (counted in r, not moving: the observer's momentum term then misjudges it) spend;
        // TractorStabilityTest runs κ near it.
        if (!(loadIntegralPerSecondCubed < 0.5 * dampingRatio * Math.pow(naturalFrequencyRadiansPerSecond, 3))) {
            throw new IllegalArgumentException("loadIntegralPerSecondCubed must stay below ζω³/2, got "
                    + loadIntegralPerSecondCubed);
        }
        requireNonNegative(loadDeadbandMetres, "loadDeadbandMetres");
        requireNonNegative(loadLeakPerSecond, "loadLeakPerSecond");
        requireNonNegative(angularDampingPerSecond, "angularDampingPerSecond");
        requireNonNegative(torqueArmMetres, "torqueArmMetres");
        requirePositive(latchRampTicks, "latchRampTicks");
        if (!(fullForceRangeFraction > 0.0) || fullForceRangeFraction >= 1.0) {
            throw new IllegalArgumentException("fullForceRangeFraction must be in (0, 1)");
        }
        if (!(farForceFraction > 0.0) || farForceFraction > 1.0) {
            throw new IllegalArgumentException("farForceFraction must be in (0, 1]");
        }
        if (!(breakRangeFactor >= 1.0)) {
            throw new IllegalArgumentException("breakRangeFactor must be at least 1");
        }
        if (!(pushReleaseRangeFraction > 0.0) || pushReleaseRangeFraction > 1.0) {
            throw new IllegalArgumentException("pushReleaseRangeFraction must be in (0, 1]");
        }
        requirePositive(strainLimit, "strainLimit");
        requirePositive(strainDecayPerTick, "strainDecayPerTick");
        if (powerLostServedPermille < 0 || powerLostServedPermille > 1000) {
            throw new IllegalArgumentException("powerLostServedPermille must be 0..1000");
        }
        requirePositive(powerLostTicks, "powerLostTicks");
        requirePositive(occlusionGraceTicks, "occlusionGraceTicks");
        requirePositive(viewLostTicks, "viewLostTicks");
        requirePositive(lineCheckIntervalTicks, "lineCheckIntervalTicks");
        requirePositive(lineChecksPerTick, "lineChecksPerTick");
        requirePositive(reLatchRadiusMetres, "reLatchRadiusMetres");
        requirePositive(maxLinksPerShip, "maxLinksPerShip");
        if (maxLinksServer < maxLinksPerShip) {
            throw new IllegalArgumentException("the server-wide link cap must be at least the per-ship cap");
        }
        requireNonNegative(heatPerTickAtFullForce, "heatPerTickAtFullForce");
        requireNonNegative(heatCoolingPerTick, "heatCoolingPerTick");
        if (!(0 < heatWarning && heatWarning <= heatDamage && heatWarning <= heatTrip
                && heatDamage <= heatCeiling && heatTrip <= heatCeiling)) {
            throw new IllegalArgumentException("heat thresholds must satisfy 0 < warning <= damage, trip <= ceiling");
        }
        requirePositive(heatQuantum, "heatQuantum");
        requirePositive(dockApproachMetresPerSecond, "dockApproachMetresPerSecond");
        requirePositive(dockTurnRadiansPerSecond, "dockTurnRadiansPerSecond");
        requirePositive(dockLeadMetres, "dockLeadMetres");
        requirePositive(dockedPositionMetres, "dockedPositionMetres");
        requirePositive(dockedAttitudeDegrees, "dockedAttitudeDegrees");
        requirePositive(dockedSpeedMetresPerSecond, "dockedSpeedMetresPerSecond");
    }

    /**
     * The spring's natural frequency in radians per <em>tick</em>-second: the same number, named for
     * the place it is used so a reader does not look for a timescale factor that is deliberately
     * absent.
     *
     * @return ω in rad/s
     */
    public double omega() {
        return naturalFrequencyRadiansPerSecond;
    }

    /**
     * How much stiffer a TOW tether is than a hold's spring (ADR-0081 D2): its natural frequency is this many
     * times the hold's. A rope is stiffer than a hold's field. At the hold's ω a tether met a towed hull's load
     * with stretch alone until the load integral caught up: a corvette resisting with its engine and its
     * friction, {@code 2·μ_f·g/ω²} more once it stops being held and starts being dragged, stretched a 60 m
     * tether past a sixth of its length. At 1.5 ω the same step is 2.7 m. The ratio is bounded by the slowest
     * cadence a developer timescale asks of the spring (0.1×, a 0.5 s step): {@code 2ζωT} stays below 2 there,
     * so the held damping force still damps (TractorTowDockStabilityTest).
     */
    public static final double TETHER_FREQUENCY_RATIO = 1.5;

    /**
     * The behaviour a TOW tether solves with: this one with {@link #TETHER_FREQUENCY_RATIO} times the natural
     * frequency, and everything else as it is. Its load integral is still within {@code κ < ζω³/2}, with more room.
     *
     * @return the tether's behaviour
     */
    public TractorBehaviour tether() {
        return new TractorBehaviour(
                basePowerWatts, strengthPowerWatts, engageConeDegrees, holdConeDegrees, minStandoffMetres,
                reelMetresPerSecond, maxAccelerationMetresPerSecondSquared,
                naturalFrequencyRadiansPerSecond * TETHER_FREQUENCY_RATIO, dampingRatio, loadIntegralPerSecondCubed,
                loadDeadbandMetres, loadLeakPerSecond, angularDampingPerSecond, torqueArmMetres, latchRampTicks,
                fullForceRangeFraction, farForceFraction, breakRangeFactor, pushReleaseRangeFraction, strainLimit,
                strainDecayPerTick, powerLostServedPermille, powerLostTicks, occlusionGraceTicks, viewLostTicks,
                lineCheckIntervalTicks, lineChecksPerTick, reLatchRadiusMetres, maxLinksPerShip, maxLinksServer,
                heatPerTickAtFullForce, heatCoolingPerTick, heatWarning, heatDamage, heatTrip, heatCeiling,
                heatQuantum, dockApproachMetresPerSecond, dockTurnRadiansPerSecond, dockLeadMetres,
                dockedPositionMetres, dockedAttitudeDegrees, dockedSpeedMetresPerSecond);
    }

    /**
     * How far one tick of reeling moves the commanded length at a strength.
     *
     * @param strengthPermille the emitter's strength, 0..1000
     * @return metres per tick
     */
    public double reelMetresPerTick(int strengthPermille) {
        return reelMetresPerSecond * TICK_SECONDS * clampPermille(strengthPermille) / 1000.0;
    }

    /**
     * How far one tick of a DOCK approach carries the rest point.
     *
     * @return metres per tick
     */
    public double dockApproachMetresPerTick() {
        return dockApproachMetresPerSecond * TICK_SECONDS;
    }

    private static int clampPermille(int permille) {
        return Math.max(0, Math.min(1000, permille));
    }

    private static void requirePositive(double value, String name) {
        if (!(value > 0.0) || !Double.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be finite and positive, got " + value);
        }
    }

    private static void requireNonNegative(double value, String name) {
        if (!(value >= 0.0) || !Double.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be finite and non-negative, got " + value);
        }
    }
}
