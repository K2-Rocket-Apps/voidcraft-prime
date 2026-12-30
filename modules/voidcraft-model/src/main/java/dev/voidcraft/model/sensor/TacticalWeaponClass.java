package dev.voidcraft.model.sensor;

import dev.voidcraft.model.weapon.WeaponKind;
import java.util.Optional;

/** The upper five WEAPON_CLASS bands on DEEP Tactical reports name firing families.
 * A legacy WEAPON mount was always bucket 1. A family is never a catalog id or grade. */
public final class TacticalWeaponClass {
    private TacticalWeaponClass() {
    }

    /** @return the disclosed firing family, empty for coarse, generic and unknown classifications */
    public static Optional<WeaponKind> family(DisclosedValue value) {
        if (!(value instanceof DisclosedValue.Bucket band) || band.bucketCount() != 16) {
            return Optional.empty();
        }
        return switch (band.index()) {
            case 11 -> Optional.of(WeaponKind.BEAM);
            case 12 -> Optional.of(WeaponKind.SPINAL);
            case 13 -> Optional.of(WeaponKind.PHASER_ARRAY);
            case 14 -> Optional.of(WeaponKind.NULLSTAR);
            case 15 -> Optional.of(WeaponKind.FLAK);
            default -> Optional.empty();
        };
    }

    /** @return the existing sixteen-way classification bucket for a resolved family */
    public static DisclosedValue.Bucket band(WeaponKind kind) {
        return new DisclosedValue.Bucket(switch (kind) {
            case BEAM -> 11;
            case SPINAL -> 12;
            case PHASER_ARRAY -> 13;
            case NULLSTAR -> 14;
            case FLAK -> 15;
        }, 16);
    }
}
