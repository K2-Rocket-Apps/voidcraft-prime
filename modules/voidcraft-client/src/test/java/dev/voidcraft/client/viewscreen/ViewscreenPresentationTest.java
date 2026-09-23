package dev.voidcraft.client.viewscreen;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import org.junit.jupiter.api.Test;

class ViewscreenPresentationTest {

    @Test
    void onlyLiveAndOrdinaryMotionDegradedFeedsRenderMotion() {
        AccessibilityConfig defaults = AccessibilityConfig.defaults();
        AccessibilityConfig reduced = new AccessibilityConfig(true, false, false, 1.0, false, true);

        assertFalse(ViewscreenPresentation.useStaticTreatment(ViewscreenSignalState.LIVE, defaults));
        assertFalse(ViewscreenPresentation.useStaticTreatment(ViewscreenSignalState.DEGRADED, defaults));
        assertTrue(ViewscreenPresentation.useStaticTreatment(ViewscreenSignalState.DEGRADED, reduced));
        assertTrue(ViewscreenPresentation.useStaticTreatment(ViewscreenSignalState.NO_SIGNAL, defaults));
        assertTrue(ViewscreenPresentation.useStaticTreatment(ViewscreenSignalState.UNPOWERED, defaults));
    }
}
