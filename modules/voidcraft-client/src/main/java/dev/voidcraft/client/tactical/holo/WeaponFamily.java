package dev.voidcraft.client.tactical.holo;

import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.weapon.WeaponKind;
import java.util.Locale;
import java.util.Optional;

/**
 * The weapon families the fire control board shows a card for (ADR-0135 Amendment 3), in card order.
 *
 * <p>The first four are the bank families (ADR-0071): a card of one opens that family's six side keys. Flak, the
 * Nullstar and point defense belong to no bank: flak fires only as a Barrage (Issue #716), the Nullstar only from its
 * own key (ADR-0151), and point defense engages by itself.
 */
public enum WeaponFamily {

    /** Phaser arrays. */
    PHASERS(BankFamily.PHASER),
    /** Beam turrets. */
    BEAMS(BankFamily.BEAM),
    /** Spinal mounts. */
    SPINAL(BankFamily.SPINAL),
    /** Torpedo tubes and missile racks. */
    TUBES(BankFamily.LAUNCHER),
    /** Flak cannons. */
    FLAK(null),
    /** Nullstar launchers. */
    NULLSTAR(null),
    /** Point-defense mounts. */
    POINT_DEFENSE(null);

    private final BankFamily bank;

    WeaponFamily(BankFamily bank) {
        this.bank = bank;
    }

    /** @return the bank family this card fires by its side keys, empty for a family with no banks */
    public Optional<BankFamily> bank() {
        return Optional.ofNullable(bank);
    }

    /** @return the family's name, as a translation key */
    public String nameKey() {
        return "voidcraft.tactical.holo.family." + name().toLowerCase(Locale.ROOT);
    }

    /** @return one line on how the family is fired, as a translation key */
    public String noteKey() {
        return "voidcraft.tactical.holo.family_note." + name().toLowerCase(Locale.ROOT);
    }

    /**
     * @param kind an energy weapon's kind
     * @return the card it is counted on. Unlike {@link BankFamily#of}, a Nullstar and a flak cannon have their own
     */
    public static WeaponFamily of(WeaponKind kind) {
        return switch (kind) {
            case PHASER_ARRAY -> PHASERS;
            case BEAM -> BEAMS;
            case SPINAL -> SPINAL;
            case NULLSTAR -> NULLSTAR;
            case FLAK -> FLAK;
        };
    }

    /**
     * @param family a bank family
     * @return its card
     */
    public static WeaponFamily of(BankFamily family) {
        return switch (family) {
            case PHASER -> PHASERS;
            case BEAM -> BEAMS;
            case SPINAL -> SPINAL;
            case LAUNCHER -> TUBES;
        };
    }

    /**
     * The family a placed block belongs to, by its registry path: how the blueprint knows which of the ship's own
     * mount blocks to light for a card.
     *
     * @param path the block's registry path, such as {@code phaser_array_capital}
     * @return its family, empty for a block that is not a weapon mount
     */
    public static Optional<WeaponFamily> ofBlock(String path) {
        if (path == null) {
            return Optional.empty();
        }
        if (path.startsWith("phaser_array")) {
            return Optional.of(PHASERS);
        }
        if (path.startsWith("beam_mount")) {
            return Optional.of(BEAMS);
        }
        if (path.startsWith("spinal_mount")) {
            return Optional.of(SPINAL);
        }
        if (path.startsWith("launcher_mount")) {
            return Optional.of(TUBES);
        }
        if (path.startsWith("flak_cannon")) {
            return Optional.of(FLAK);
        }
        if (path.startsWith("nullstar_launcher")) {
            return Optional.of(NULLSTAR);
        }
        if (path.startsWith("pointdefense_mount")) {
            return Optional.of(POINT_DEFENSE);
        }
        return Optional.empty();
    }
}
