package dev.voidcraft.model.shield;

/**
 * Complete Issue #21 balance configuration for the per-quadrant shield power simulation.
 *
 * <p>Every threshold the quadrant step enforces is a field here, never a constant inside
 * {@link ShieldPowerMath}: an operator rebalances a server without a code change, and a test can
 * prove which limit did the work. Nothing in this record is an architectural contract; the maximum
 * overcharge in particular is data, as the issue's non-goals require. Units are watts per tick for
 * rates, watt-ticks for stocks, and abstract heat units matching ADR-0017's reactor stocks.
 *
 * @param perEmitterCapacityWattTicks nominal capacity each operational emitter adds to its region
 * @param perEmitterRechargeWatts most recharge watts one operational emitter can draw per tick
 * @param maxOverchargePermille hardest overcharge ceiling a command may ask for, of nominal
 *     capacity, at least 1000 (1000 = no overcharge)
 * @param rechargeHeatPerHundredWattTicks heat produced per hundred watt-ticks stored, floored
 * @param overchargeHoldHeatPermille heat produced per tick per thousand overcharge watt-ticks held
 * @param passiveHeatRemovalPerTick heat every region sheds per tick regardless of emitters
 * @param emitterCoolingPerTick additional heat removal each operational emitter contributes
 * @param warningHeat heat at or above which the region alarms
 * @param tripHeat heat at or above which a protected region trips
 * @param collapseHeat heat at or above which the region collapses and emitters take damage
 * @param autoTripEnabled whether protection trips the region at {@link #tripHeat()} and at
 *     {@link #overchargeTripStress()}; disabling it is how a crew reaches collapse
 * @param overchargeStressGainPermille stress gained per tick per thousand permille of overcharge
 *     above nominal
 * @param hotOverchargeStressBonus extra stress per tick while overcharged at or above
 *     {@link #warningHeat()}
 * @param stressDecayPerTick stress removed per tick while no overcharge is held
 * @param overchargeTripStress stress at which a protected region trips
 * @param overchargeCollapseStress stress at which the region collapses
 * @param tripCooldownTicks ticks a tripped region refuses recharge and overcharge
 * @param collapseRecoveryTicks ticks a collapsed region needs before it can recover
 * @param unsupportedDecayPerTick charge lost per tick while a region has no operational emitter
 * @param emitterDamagePerDamagingTick health each queued emitter damage intent removes
 * @param relayDamageOnCollapse health the adjacent conducting relay node loses on an
 *     overcharge-driven collapse, zero to disable
 * @param consoleDamageOnCollapse health a component at the commanding station's cell loses on an
 *     overcharge-driven collapse, zero to disable
 * @param damageIntentBudgetPerTick most damage intents one ship commits in one tick
 */
public record ShieldTuning(
        int perEmitterCapacityWattTicks,
        int perEmitterRechargeWatts,
        int maxOverchargePermille,
        int rechargeHeatPerHundredWattTicks,
        int overchargeHoldHeatPermille,
        int passiveHeatRemovalPerTick,
        int emitterCoolingPerTick,
        int warningHeat,
        int tripHeat,
        int collapseHeat,
        boolean autoTripEnabled,
        int overchargeStressGainPermille,
        int hotOverchargeStressBonus,
        int stressDecayPerTick,
        int overchargeTripStress,
        int overchargeCollapseStress,
        int tripCooldownTicks,
        int collapseRecoveryTicks,
        int unsupportedDecayPerTick,
        int emitterDamagePerDamagingTick,
        int relayDamageOnCollapse,
        int consoleDamageOnCollapse,
        int damageIntentBudgetPerTick) {

    /**
     * Range bounds in the ADR-0020 D3 style: each keeps the integer tick arithmetic exact for
     * any legal combination (4096 emitters at the capacity bound still fits an {@code int}
     * with the maximum overcharge applied), and each sits far above any real balance value. A
     * tuning outside them is refused at construction rather than truncating silently at run
     * time.
     */
    public static final int MAX_PER_EMITTER_CAPACITY = 262_144;

    /** Largest per-emitter recharge rate, watts per tick. */
    public static final int MAX_PER_EMITTER_RECHARGE = 65_536;

    /** Largest commanded overcharge ceiling the architecture can account exactly. */
    public static final int MAX_OVERCHARGE_PERMILLE_BOUND = 2_000;

    public ShieldTuning {
        if (perEmitterCapacityWattTicks <= 0
                || perEmitterCapacityWattTicks > MAX_PER_EMITTER_CAPACITY
                || perEmitterRechargeWatts <= 0
                || perEmitterRechargeWatts > MAX_PER_EMITTER_RECHARGE) {
            throw new IllegalArgumentException(
                    "per-emitter capacity and recharge must be positive and inside the "
                            + "exactness bounds");
        }
        if (maxOverchargePermille < 1000
                || maxOverchargePermille > MAX_OVERCHARGE_PERMILLE_BOUND) {
            throw new IllegalArgumentException(
                    "max overcharge permille must be in [1000, "
                            + MAX_OVERCHARGE_PERMILLE_BOUND + "], got " + maxOverchargePermille);
        }
        if (rechargeHeatPerHundredWattTicks < 0 || rechargeHeatPerHundredWattTicks > 100
                || overchargeHoldHeatPermille < 0 || overchargeHoldHeatPermille > 1000) {
            throw new IllegalArgumentException(
                    "heat production rates must not be negative or above their exactness bounds");
        }
        if (passiveHeatRemovalPerTick < 0 || emitterCoolingPerTick < 0) {
            throw new IllegalArgumentException("heat removal rates must not be negative");
        }
        if (warningHeat <= 0 || warningHeat >= tripHeat || tripHeat >= collapseHeat) {
            throw new IllegalArgumentException(
                    "heat thresholds must satisfy 0 < warning < trip < collapse");
        }
        if (overchargeStressGainPermille < 0 || hotOverchargeStressBonus < 0) {
            throw new IllegalArgumentException("stress gains must not be negative");
        }
        if (stressDecayPerTick <= 0) {
            throw new IllegalArgumentException(
                    "stress decay must be positive, got " + stressDecayPerTick);
        }
        if (overchargeTripStress <= 0 || overchargeTripStress >= overchargeCollapseStress) {
            throw new IllegalArgumentException(
                    "stress thresholds must satisfy 0 < trip < collapse");
        }
        if (tripCooldownTicks <= 0 || collapseRecoveryTicks <= 0) {
            throw new IllegalArgumentException("trip and recovery countdowns must be positive");
        }
        if (unsupportedDecayPerTick < 0) {
            throw new IllegalArgumentException(
                    "unsupported decay must not be negative, got " + unsupportedDecayPerTick);
        }
        if (emitterDamagePerDamagingTick <= 0) {
            throw new IllegalArgumentException(
                    "emitter damage must be positive, got " + emitterDamagePerDamagingTick);
        }
        if (relayDamageOnCollapse < 0 || consoleDamageOnCollapse < 0) {
            throw new IllegalArgumentException("collapse damage amounts must not be negative");
        }
        if (damageIntentBudgetPerTick <= 0) {
            throw new IllegalArgumentException(
                    "damage intent budget must be positive, got " + damageIntentBudgetPerTick);
        }
    }

    /** The name {@link #named} knows {@link #defaults()} by. */
    public static final String STANDARD_PROFILE = "standard";

    /** The name {@link #named} knows {@link #issue21Reference()} by. */
    public static final String ISSUE_21_PROFILE = "issue21";

    /**
     * The shipped default balance: a field worth fighting through.
     *
     * <p>Each operational emitter holds 1000 watt-ticks, so a face absorbs real weapons before it
     * gives way: one emitter half a torpedo (2000), two emitters a whole one, four emitters two
     * torpedoes or one spinal shot (4000), and a beam shot (250) is a quarter of one emitter.
     *
     * <p>Each emitter recharges its face at up to 4 W per tick, so an emptied face refills in 250
     * ticks whatever its emitter count. That rate is what makes sustained fire matter: a beam firing
     * every 20 ticks puts 12.5 W per tick into a face, which a one-emitter face (4 W) loses in about
     * six shots and a two-emitter face (8 W) in about twenty; a launcher cycling every 100 ticks
     * puts 20 W per tick in, which even a three-emitter face (12 W) loses by its third round. At
     * Issue #21's 8 W a three-emitter face refilled between every round and a lone launcher could
     * never bring it down. Every other value is {@link #issue21Reference()}'s, so heat, trips,
     * overcharge and the ten-second collapse recovery behave exactly as Issue #21 proved them.
     *
     * <p>Issue #21 chose 96 watt-ticks before any weapon existed. Issues #25 and #26 then tuned the
     * weapons against hull armour — 250 a beam shot, 2000 a torpedo, 4000 a spinal shot — and nothing
     * went back to the shields, so every real hit collapsed a face outright. Tests that exercise a
     * threshold still build stricter tunings of their own.
     *
     * @return the default balance
     */
    public static ShieldTuning defaults() {
        return new ShieldTuning(
                1000, 4, 1500, 25, 30, 2, 1, 60, 120, 200, true,
                40, 10, 25, 2_000, 4_000, 100, 200, 4, 2, 10, 6, 8);
    }

    /**
     * Issue #21's original balance, 96 watt-ticks per emitter, kept by name.
     *
     * <p>A face this light is defeated by any single weapon hit, which is exactly what Issue #31's
     * canonical cascade fixture was designed against: one torpedo through a one-emitter port face
     * leaves about 1900 of its 2000 to carry through the armour, the conduit and Deck 6. That fixture
     * names this profile rather than depending on whatever the default happens to be, and a server
     * can select it with {@code -Dvoidcraft.shieldTuning=issue21}.
     *
     * @return the Issue #21 reference balance
     */
    public static ShieldTuning issue21Reference() {
        return new ShieldTuning(
                96, 8, 1500, 25, 30, 2, 1, 60, 120, 200, true,
                40, 10, 25, 2_000, 4_000, 100, 200, 4, 2, 10, 6, 8);
    }

    /**
     * A balance by its profile name, so an operator rebalances a server without a code change.
     *
     * @param name {@value #STANDARD_PROFILE} or {@value #ISSUE_21_PROFILE}, case-insensitive
     * @return the tuning, empty for a name no profile has
     */
    public static java.util.Optional<ShieldTuning> named(String name) {
        java.util.Objects.requireNonNull(name, "name");
        return switch (name.trim().toLowerCase(java.util.Locale.ROOT)) {
            case STANDARD_PROFILE -> java.util.Optional.of(defaults());
            case ISSUE_21_PROFILE -> java.util.Optional.of(issue21Reference());
            default -> java.util.Optional.empty();
        };
    }
}
