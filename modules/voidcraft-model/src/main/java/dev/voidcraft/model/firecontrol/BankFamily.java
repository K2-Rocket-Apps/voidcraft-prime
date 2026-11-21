package dev.voidcraft.model.firecontrol;

import dev.voidcraft.model.weapon.WeaponKind;
import java.util.Objects;

/**
 * Which kind of weapon a bank groups: the other half of a weapon bank (Issue #272, ADR-0071).
 *
 * <p>One family per energy-weapon kind, and one for every launcher, whatever it chambers: a bank is
 * what a gunner fires together, and a torpedo tube and a missile rack on one face are both "the port
 * tubes". Point defense is not a family — it engages by itself, and its whole-ship control is
 * {@code pointdefense.set_mode_all}, not a bank fire.
 *
 * <p>Ordinals ride the readiness and fire-result wire, so constants are appended, never inserted.
 */
public enum BankFamily {
    /** Phaser arrays: wide-arc, server-aimed. */
    PHASER,
    /** Beam turrets. */
    BEAM,
    /** Spinal mounts: fixed along their facing. */
    SPINAL,
    /** Launchers: torpedo tubes and missile racks. */
    LAUNCHER;

    /**
     * The family an energy-weapon kind fires in.
     *
     * @param kind the mount's kind
     * @return its family
     */
    public static BankFamily of(WeaponKind kind) {
        return switch (Objects.requireNonNull(kind, "kind")) {
            case PHASER_ARRAY -> PHASER;
            case BEAM -> BEAM;
            case SPINAL -> SPINAL;
            // ADR-0151: of() still answers SPINAL for exhaustiveness / wire tests, but
            // WeaponBankIndex excludes Nullstar mounts so they never join a spinal bank fire.
            // A dedicated BankFamily.NULLSTAR needs a Tactical button-id redesign first.
            case NULLSTAR -> SPINAL;
            // Issue #716: answered for exhaustiveness only, as Nullstar's is. WeaponBankIndex keeps
            // flak cannons out of every bank: a beam-bank fire must not also launch shells.
            case FLAK -> BEAM;
        };
    }

    /** @return which of the console's two numberings (W, L) a mount of this family is slotted in */
    public FireMount mount() {
        return this == LAUNCHER ? FireMount.LAUNCHER : FireMount.WEAPON;
    }
}
