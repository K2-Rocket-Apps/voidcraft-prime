package dev.voidcraft.client.personal;

import dev.voidcraft.model.personal.PersonalFireSetting;
import dev.voidcraft.model.personal.PersonalWeaponFamily;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponTracerStyle;
import java.util.Objects;

/**
 * How a handheld phaser's discharge looks, by family and setting (ADR-0149). The same layered ribbon a ship's phaser
 * array draws (a white-hot core inside a coloured glow inside a faint halo, flashes at both ends), built by the same
 * geometry, at a person's scale: a rifle's maximum discharge is under a third of a light array's width, and a pistol's
 * standard shot a fifth of it, so the size of a beam says how much energy it carries.
 *
 * <ul>
 *   <li>Stun: cyan, thin, a quick electric flash.</li>
 *   <li>Low and standard: the gold of every Voidcraft phaser, thin and concentrated.</li>
 *   <li>Maximum: red-orange round a pure white core, thicker, a stronger flash.</li>
 *   <li>Cutting: a short, concentrated orange torch held on the surface, refreshed every pulse.</li>
 * </ul>
 */
public final class PersonalBeamStyles {

    /** The most handheld beams drawn at once; the oldest gives way. */
    public static final int MAX_ACTIVE_BEAMS = 16;

    /** How far a handheld beam is drawn at full detail before it falls back to one ribbon. */
    public static final double LOD_CORE_ONLY_METRES = 32.0;

    private PersonalBeamStyles() {
    }

    /**
     * @param family the weapon family
     * @param setting the setting fired
     * @return its discharge style
     */
    public static WeaponTracerStyle of(PersonalWeaponFamily family, PersonalFireSetting setting) {
        Objects.requireNonNull(family, "family");
        Objects.requireNonNull(setting, "setting");
        double scale = family == PersonalWeaponFamily.RIFLE ? 1.4 : 1.0;
        long extra = family == PersonalWeaponFamily.RIFLE ? 2L : 0L;
        return switch (setting) {
            case STUN -> style(0.010 * scale, 0.040 * scale, 0.07 * scale, 0.16 * scale, 8L + extra, 3L,
                    0xFFE6FBFF, 0xFF4FD8FF, 4);
            case LOW -> style(0.008 * scale, 0.030 * scale, 0.06 * scale, 0.12 * scale, 7L + extra, 3L,
                    0xFFFFF4DC, 0xFFFFB347, 3);
            case STANDARD -> style(0.012 * scale, 0.045 * scale, 0.08 * scale, 0.16 * scale, 8L + extra, 3L,
                    0xFFFFF8E6, 0xFFFFC23A, 5);
            case MAXIMUM -> style(0.020 * scale, 0.075 * scale, 0.13 * scale, 0.28 * scale, 10L + extra, 4L,
                    0xFFFFFFFF, 0xFFFF6A2A, 8);
            case CUTTING -> style(0.022 * scale, 0.070 * scale, 0.06 * scale, 0.22 * scale, 12L, 4L,
                    0xFFFFFFF2, 0xFFFF7A1E, 6);
        };
    }

    private static WeaponTracerStyle style(double core, double glow, double muzzle, double impact, long lifetime,
            long flash, int coreArgb, int glowArgb, int sparks) {
        return new WeaponTracerStyle(WeaponKind.PHASER_ARRAY, core, glow, muzzle, impact, lifetime, flash, coreArgb,
                glowArgb, 1.0, 0.6, LOD_CORE_ONLY_METRES, sparks);
    }
}
