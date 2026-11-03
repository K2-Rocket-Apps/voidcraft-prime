package dev.voidcraft.model.personal;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * One handheld family's balance (ADR-0149). Not persisted: every weapon of a family shares it.
 *
 * <p><b>Energy path.</b> A weapon holds a replaceable energy cell (its finite store) and a small capacitor (what one
 * burst can spend). The capacitor refills from the cell at {@code rechargeMilliEuPerTick}; that transfer moves energy,
 * it never makes any, so a weapon whose cell is empty fires only what its capacitor still holds. Energy is counted in
 * milli-EU so a recharge of a fraction of an EU a tick stays exact.
 *
 * <p><b>Heat.</b> Each shot adds heat; heat falls by {@code coolingPerTick}; at {@code tripHeat} the weapon trips and
 * refuses to fire until it has cooled to {@code recoverHeat}.
 *
 * @param family the family
 * @param cellCapacityEu the largest cell charge, EU
 * @param capacitorCapacityEu the largest capacitor charge, EU
 * @param rechargeMilliEuPerTick milli-EU moved from cell to capacitor a tick
 * @param coolingPerTick heat lost a tick
 * @param warningHeat heat at which the weapon warns
 * @param tripHeat heat at which the weapon trips
 * @param recoverHeat heat at or below which a tripped weapon recovers
 * @param shots each setting the family offers, and its shot
 */
public record PersonalWeaponTuning(
        PersonalWeaponFamily family,
        int cellCapacityEu,
        int capacitorCapacityEu,
        int rechargeMilliEuPerTick,
        int coolingPerTick,
        int warningHeat,
        int tripHeat,
        int recoverHeat,
        Map<PersonalFireSetting, PersonalShotProfile> shots) {

    /** Milli-EU in one EU. */
    public static final int MILLI = 1000;

    public PersonalWeaponTuning {
        Objects.requireNonNull(family, "family");
        Objects.requireNonNull(shots, "shots");
        if (cellCapacityEu < 1 || capacitorCapacityEu < 1 || rechargeMilliEuPerTick < 1 || coolingPerTick < 0) {
            throw new IllegalArgumentException("capacities and recharge must be positive, cooling non-negative");
        }
        if (!(0 <= recoverHeat && recoverHeat < warningHeat && warningHeat < tripHeat)) {
            throw new IllegalArgumentException("heat thresholds must satisfy 0 <= recover < warning < trip");
        }
        if (shots.isEmpty()) {
            throw new IllegalArgumentException("a family offers at least one setting");
        }
        for (PersonalShotProfile shot : shots.values()) {
            if (shot.energyEu() > capacitorCapacityEu) {
                throw new IllegalArgumentException("a shot must fit in the capacitor");
            }
        }
        shots = Collections.unmodifiableMap(new EnumMap<>(shots));
    }

    /**
     * The phaser pistol: 120 EU cell, 24 EU capacitor refilled at 2 EU a second.
     *
     * @return the pistol tuning
     */
    public static PersonalWeaponTuning pistol() {
        Map<PersonalFireSetting, PersonalShotProfile> shots = new EnumMap<>(PersonalFireSetting.class);
        shots.put(PersonalFireSetting.STUN, new PersonalShotProfile(4, 10, 4, 32.0));
        shots.put(PersonalFireSetting.LOW, new PersonalShotProfile(3, 8, 4, 48.0));
        shots.put(PersonalFireSetting.STANDARD, new PersonalShotProfile(6, 8, 8, 48.0));
        shots.put(PersonalFireSetting.MAXIMUM, new PersonalShotProfile(12, 12, 18, 48.0));
        return new PersonalWeaponTuning(PersonalWeaponFamily.PISTOL, 120, 24, 100, 1, 50, 80, 30, shots);
    }

    /**
     * The phaser rifle: 300 EU cell, 60 EU capacitor refilled at 5 EU a second, and a short cutting beam.
     *
     * @return the rifle tuning
     */
    public static PersonalWeaponTuning rifle() {
        Map<PersonalFireSetting, PersonalShotProfile> shots = new EnumMap<>(PersonalFireSetting.class);
        shots.put(PersonalFireSetting.STUN, new PersonalShotProfile(8, 14, 6, 48.0));
        shots.put(PersonalFireSetting.LOW, new PersonalShotProfile(8, 12, 6, 96.0));
        shots.put(PersonalFireSetting.STANDARD, new PersonalShotProfile(15, 14, 12, 96.0));
        shots.put(PersonalFireSetting.MAXIMUM, new PersonalShotProfile(22, 24, 30, 96.0));
        shots.put(PersonalFireSetting.CUTTING, new PersonalShotProfile(18, 10, 16, 4.0));
        return new PersonalWeaponTuning(PersonalWeaponFamily.RIFLE, 300, 60, 250, 1, 60, 100, 40, shots);
    }

    /**
     * @param family a family
     * @return its tuning
     */
    public static PersonalWeaponTuning forFamily(PersonalWeaponFamily family) {
        return switch (Objects.requireNonNull(family, "family")) {
            case PISTOL -> pistol();
            case RIFLE -> rifle();
        };
    }

    /**
     * @param setting a setting
     * @return its shot, empty when this family does not offer it
     */
    public Optional<PersonalShotProfile> shot(PersonalFireSetting setting) {
        return Optional.ofNullable(shots.get(Objects.requireNonNull(setting, "setting")));
    }

    /** @return the settings this family offers, in selection order */
    public List<PersonalFireSetting> settings() {
        return List.copyOf(shots.keySet());
    }

    /**
     * The setting after (or before) one, wrapping, among those the family offers.
     *
     * @param from the current setting
     * @param step +1 or -1
     * @return the next offered setting
     */
    public PersonalFireSetting cycle(PersonalFireSetting from, int step) {
        List<PersonalFireSetting> offered = settings();
        int index = offered.indexOf(from);
        if (index < 0) {
            return offered.get(0);
        }
        int size = offered.size();
        return offered.get(Math.floorMod(index + Integer.signum(step), size));
    }

    /** @return the cell capacity in milli-EU */
    public long cellCapacityMilli() {
        return (long) cellCapacityEu * MILLI;
    }

    /** @return the capacitor capacity in milli-EU */
    public long capacitorCapacityMilli() {
        return (long) capacitorCapacityEu * MILLI;
    }
}
