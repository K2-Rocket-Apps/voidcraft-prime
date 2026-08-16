package dev.voidcraft.adapter.fabric.client.bridge;

/**
 * The one presentation effect Issue #19's console screens gate on
 * {@link dev.voidcraft.client.bridge.AccessibilityConfig#flashReduced()}: a pulsing border at
 * critical ship alert. Every screen calls the same helper so accessibility settings apply
 * uniformly rather than each screen re-deciding whether to pulse.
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
        if (AccessibilityHolder.get().flashReduced()) {
            return 0xFFFF3030;
        }
        double phase = (System.currentTimeMillis() % 900L) / 900.0;
        double intensity = 0.5 + 0.5 * Math.sin(phase * Math.PI * 2.0);
        int alpha = 0xFF;
        int red = 0xFF;
        int green = (int) Math.round(0x30 * (1.0 - intensity));
        int blue = (int) Math.round(0x30 * (1.0 - intensity));
        return (alpha << 24) | (red << 16) | (green << 8) | blue;
    }
}
