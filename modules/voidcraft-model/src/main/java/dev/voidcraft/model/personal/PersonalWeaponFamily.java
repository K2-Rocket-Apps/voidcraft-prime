package dev.voidcraft.model.personal;

/** The two handheld phaser families (ADR-0149). */
public enum PersonalWeaponFamily {

    /** A one-handed sidearm: quick, light, a small cell. */
    PISTOL(0),

    /** A two-handed rifle: more output, more reach, a larger cell, slower handling, a cutting beam. */
    RIFLE(1);

    private final int wireCode;

    PersonalWeaponFamily(int wireCode) {
        this.wireCode = wireCode;
    }

    /** @return the stable code written to the wire and to item data, never the ordinal */
    public int wireCode() {
        return wireCode;
    }

    /**
     * @param code a stable code
     * @return the family, or {@link #PISTOL} for a code no build wrote
     */
    public static PersonalWeaponFamily fromWireCode(int code) {
        for (PersonalWeaponFamily family : values()) {
            if (family.wireCode == code) {
                return family;
            }
        }
        return PISTOL;
    }
}
