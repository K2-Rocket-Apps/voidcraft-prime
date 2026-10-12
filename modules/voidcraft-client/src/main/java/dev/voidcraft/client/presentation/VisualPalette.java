package dev.voidcraft.client.presentation;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import java.util.Locale;
import java.util.Objects;

/**
 * The Issue #139 colour language, in the default palette and the colour-safe palette.
 *
 * <p>Block textures are baked from the default column, whose roles already differ in luminance
 * so a colour-vision deficiency does not collapse power into danger. The colour-safe column is
 * what {@link AccessibilityConfig#colorSafePalette()} selects for any UI that paints the same
 * roles. {@link #label(VisualRole)} is the text alternative, and it does not depend on colour.
 */
public final class VisualPalette {

    /** What a colour means on a Voidcraft block or display. */
    public enum VisualRole {
        /** Power, heat, and generation. */
        POWER,
        /** Coolant and life-support flow. */
        COOLANT,
        /** Damage, hazard, and weapons. */
        DANGER,
        /** Structure that carries no system meaning. */
        NEUTRAL;

        /**
         * The word drawn beside the colour. Unique per role.
         *
         * @return a short lower-case label
         */
        public String label() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private static final int POWER = 0xFFE8A317;
    private static final int COOLANT = 0xFF2E9ED6;
    private static final int DANGER = 0xFFD64545;
    private static final int NEUTRAL = 0xFF8A929C;
    private static final int SAFE_POWER = 0xFFF0E442;
    private static final int SAFE_COOLANT = 0xFF56B4E9;
    private static final int SAFE_DANGER = 0xFFD55E00;
    private static final int SAFE_NEUTRAL = 0xFF0072B2;

    private VisualPalette() {
    }

    /**
     * The colour one role reads as for this viewer.
     *
     * @param role the semantic role
     * @param config the viewer's accessibility settings
     * @return packed {@code 0xAARRGGBB}
     */
    public static int argb(VisualRole role, AccessibilityConfig config) {
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(config, "config");
        return argb(role, config.colorSafePalette());
    }

    /**
     * The colour one role reads as.
     *
     * @param role the semantic role
     * @param colorSafe whether the colour-safe column is in use
     * @return packed {@code 0xAARRGGBB}
     */
    public static int argb(VisualRole role, boolean colorSafe) {
        Objects.requireNonNull(role, "role");
        return switch (role) {
            case POWER -> colorSafe ? SAFE_POWER : POWER;
            case COOLANT -> colorSafe ? SAFE_COOLANT : COOLANT;
            case DANGER -> colorSafe ? SAFE_DANGER : DANGER;
            case NEUTRAL -> colorSafe ? SAFE_NEUTRAL : NEUTRAL;
        };
    }

    /**
     * The text alternative for a role.
     *
     * @param role the semantic role
     * @return the label, never blank
     */
    public static String label(VisualRole role) {
        Objects.requireNonNull(role, "role");
        return role.label();
    }
}
