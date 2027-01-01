package dev.voidcraft.model.damage;

import java.util.Objects;

/**
 * The cause references handheld shots carry (ADR-0149). A {@link DamageRequest}'s cause reference is persisted with
 * it, so naming a handheld shot's setting there carries what a body inside a struck hull does with the energy it
 * stops (a stun dose or health) across a deferred resolve and a restart without a new field in the damage schema.
 */
public final class PersonnelCauses {

    /** A handheld phaser shot's cause starts with this. */
    public static final String PREFIX = "personal:";

    /** A stun shot's cause starts with this. */
    public static final String STUN_PREFIX = PREFIX + "stun:";

    private PersonnelCauses() {
    }

    /**
     * @param setting the setting's lower-case name ({@code stun}, {@code standard}, ...)
     * @param family the family's lower-case name
     * @return the cause reference for a handheld shot
     */
    public static String of(String setting, String family) {
        return PREFIX + Objects.requireNonNull(setting, "setting") + ":" + Objects.requireNonNull(family, "family");
    }

    /**
     * @param causeRef a request's cause
     * @return true for a handheld shot
     */
    public static boolean isPersonal(String causeRef) {
        return causeRef.startsWith(PREFIX) || isAnnihilator(causeRef);
    }

    /** AX-07 stress requests retain the handheld shooter through hull resolution. */
    public static boolean isAnnihilator(String causeRef) {
        return causeRef.startsWith("ax07/");
    }

    /**
     * @param causeRef a request's cause
     * @return what a living body does with the energy it stops from it
     */
    public static PersonnelEffect effectOf(String causeRef) {
        return causeRef.startsWith(STUN_PREFIX) ? PersonnelEffect.STUN : PersonnelEffect.LETHAL;
    }
}
