package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.bridge.AlertPalette;

/**
 * The console-border presentation effect Issue #19's screens gate on accessibility settings: a
 * pulsing border at critical ship alert. Every screen calls the same helper so the settings apply
 * uniformly rather than each screen re-deciding whether to pulse.
 *
 * <p>Two settings now apply, not one. {@code flashReduced} still replaces the pulse with a steady
 * colour, and {@code colorSafePalette} decides <i>which</i> colour through
 * {@link AlertPalette} — the same colour-vision path Issue #22's shield feedback uses, so the
 * bridge does not answer that question two different ways.
 */
final class BridgeAccessibleEffects {

    private static final int CRITICAL_LEVEL = 3;

    private BridgeAccessibleEffects() {
    }

    /**
     * The console border color for the current tick.
     *
     * @param alertLevelOrdinal the ship's current {@link dev.voidcraft.model.bridge.AlertLevel} ordinal
     * @param baseColor the console's own steady accent color
     * @return a pulsing red at critical alert unless flash is reduced, otherwise a steady color
     */
    static int borderColor(int alertLevelOrdinal, int baseColor) {
        if (alertLevelOrdinal < CRITICAL_LEVEL) {
            return baseColor;
        }
        int critical = AlertPalette.criticalArgb(AccessibilityHolder.get());
        if (AccessibilityHolder.get().flashReduced()) {
            return critical;
        }
        // The pulse darkens the viewer's own critical colour rather than driving a hard-coded red,
        // so a colour-safe viewer pulses in the hue the rest of their bridge already uses.
        double phase = (System.currentTimeMillis() % 900L) / 900.0;
        double intensity = 0.5 + 0.5 * Math.sin(phase * Math.PI * 2.0);
        double dim = 0.45 + 0.55 * intensity;
        int red = (int) Math.round(((critical >> 16) & 0xFF) * dim);
        int green = (int) Math.round(((critical >> 8) & 0xFF) * dim);
        int blue = (int) Math.round((critical & 0xFF) * dim);
        return 0xFF000000 | (red << 16) | (green << 8) | blue;
    }
}
