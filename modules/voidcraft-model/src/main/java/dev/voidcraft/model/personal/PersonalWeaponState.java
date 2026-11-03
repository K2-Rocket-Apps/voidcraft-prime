package dev.voidcraft.model.personal;

import java.util.Objects;

/**
 * One handheld phaser's authoritative state, as its item stack carries it (ADR-0149).
 *
 * <p>Charge and heat are integrated lazily from {@code lastTick}: nothing writes the stack every tick, so a held
 * weapon does not resend its slot to its holder and every watcher twenty times a second. {@link PersonalEnergyMath}
 * is the only code that advances it.
 *
 * @param cellInstalled whether an energy cell is in the weapon
 * @param cellMilli the installed cell's charge, milli-EU (zero when none is installed)
 * @param capacitorMilli the capacitor's charge, milli-EU
 * @param heat the weapon's heat
 * @param tripped whether the weapon has tripped on heat and is cooling to recover
 * @param cooldownUntilTick the first server tick a shot may be fired again
 * @param lastTick the server tick this state was integrated to
 * @param setting the selected firing setting
 */
public record PersonalWeaponState(
        boolean cellInstalled,
        long cellMilli,
        long capacitorMilli,
        int heat,
        boolean tripped,
        long cooldownUntilTick,
        long lastTick,
        PersonalFireSetting setting) {

    public PersonalWeaponState {
        Objects.requireNonNull(setting, "setting");
        if (cellMilli < 0 || capacitorMilli < 0 || heat < 0) {
            throw new IllegalArgumentException("charge and heat must not be negative");
        }
        if (!cellInstalled && cellMilli != 0) {
            throw new IllegalArgumentException("a weapon with no cell holds no cell charge");
        }
    }

    /**
     * A weapon as it comes from a factory: a full cell, a full capacitor, cold, at its standard setting.
     *
     * @param tuning its family's tuning
     * @param tick the server tick
     * @return the state
     */
    public static PersonalWeaponState factoryFresh(PersonalWeaponTuning tuning, long tick) {
        Objects.requireNonNull(tuning, "tuning");
        return new PersonalWeaponState(true, tuning.cellCapacityMilli(), tuning.capacitorCapacityMilli(), 0, false,
                0L, tick, PersonalFireSetting.STANDARD);
    }

    /**
     * @param next the setting
     * @return this state at another setting
     */
    public PersonalWeaponState withSetting(PersonalFireSetting next) {
        return new PersonalWeaponState(cellInstalled, cellMilli, capacitorMilli, heat, tripped, cooldownUntilTick,
                lastTick, next);
    }

    /** @return whole EU in the cell */
    public int cellEu() {
        return (int) (cellMilli / PersonalWeaponTuning.MILLI);
    }

    /** @return whole EU in the capacitor */
    public int capacitorEu() {
        return (int) (capacitorMilli / PersonalWeaponTuning.MILLI);
    }
}
