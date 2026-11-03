package dev.voidcraft.model.personal;

import dev.voidcraft.model.damage.PersonnelEffect;

/**
 * One selectable setting of a handheld phaser: a firing mode and its output (ADR-0149).
 *
 * <p>Every setting is a physical shot. Stun differs only in what a living body does with the energy it stops; it
 * meets shields, hull fields and blocks exactly as a damage shot of the same energy does.
 */
public enum PersonalFireSetting {

    /** A stun discharge. */
    STUN(0, PersonnelEffect.STUN, false, "stun"),

    /** Damage, low output. */
    LOW(1, PersonnelEffect.LETHAL, false, "low"),

    /** Damage, standard output. */
    STANDARD(2, PersonnelEffect.LETHAL, false, "standard"),

    /** Damage, maximum output. */
    MAXIMUM(3, PersonnelEffect.LETHAL, false, "maximum"),

    /** A sustained cutting beam, fired in pulses while held. */
    CUTTING(4, PersonnelEffect.LETHAL, true, "cutting");

    private final int wireCode;
    private final PersonnelEffect effect;
    private final boolean sustained;
    private final String key;

    PersonalFireSetting(int wireCode, PersonnelEffect effect, boolean sustained, String key) {
        this.wireCode = wireCode;
        this.effect = effect;
        this.sustained = sustained;
        this.key = key;
    }

    /** @return the stable code written to the wire and to item data */
    public int wireCode() {
        return wireCode;
    }

    /** @return what a living body does with the energy it stops */
    public PersonnelEffect effect() {
        return effect;
    }

    /** @return true for a beam fired in pulses while the trigger is held */
    public boolean sustained() {
        return sustained;
    }

    /** @return the lower-case name used in translation keys */
    public String key() {
        return key;
    }

    /**
     * @param code a stable code
     * @return the setting, or {@link #STANDARD} for a code no build wrote
     */
    public static PersonalFireSetting fromWireCode(int code) {
        for (PersonalFireSetting setting : values()) {
            if (setting.wireCode == code) {
                return setting;
            }
        }
        return STANDARD;
    }
}
