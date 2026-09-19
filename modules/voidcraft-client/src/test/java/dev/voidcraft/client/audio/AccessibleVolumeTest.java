package dev.voidcraft.client.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ShieldImpactPresentation;
import dev.voidcraft.model.shield.ShieldImpactSeverity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AccessibleVolumeTest {

    @Test
    @DisplayName("scaleVolume multiplies by the viewer's configured volume")
    void scalesByConfiguredVolume() {
        AccessibilityConfig half = new AccessibilityConfig(false, false, false, 0.5, false, true);
        assertEquals(0.4, half.scaleVolume(0.8), 1.0e-12);
        assertEquals(0.0, new AccessibilityConfig(false, false, false, 0.0, false, true).scaleVolume(0.8));
        assertEquals(0.8, AccessibilityConfig.defaults().scaleVolume(0.8), 1.0e-12);
    }

    @Test
    @DisplayName("the shield cue's volume is that same damping, not a second path")
    void shieldVolumeUsesTheSameDamping() {
        AccessibilityConfig config = new AccessibilityConfig(false, false, false, 0.25, false, true);
        double undamped = ShieldImpactPresentation.audioVolume(
                ShieldImpactSeverity.HEAVY, AccessibilityConfig.defaults());
        assertEquals(config.scaleVolume(undamped),
                ShieldImpactPresentation.audioVolume(ShieldImpactSeverity.HEAVY, config), 1.0e-12);
    }
}
