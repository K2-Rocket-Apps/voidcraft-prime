package dev.voidcraft.domain.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.sensor.silhouette.AppearanceShellService;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.transporter.HullAppearanceShell;
import dev.voidcraft.model.transporter.TransportStage;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0154 D3 and decision D-04: what an operator is shown of a hostile contact. */
class ContactAppearanceTest {

    private static final AppearanceShellService.Shells SHELLS = new AppearanceShellService.Shells(1,
            HullAppearanceShell.atOrigin(9, 1, false, 1, 1, 1, 1f, List.of(), new byte[1]),
            HullAppearanceShell.atOrigin(9, 1, true, 1, 1, 1, 1f, List.of(), new byte[1]));

    @Test
    @DisplayName("nothing below BETTER, the BETTER shell at BETTER, the DEEP one at DEEP, nothing before it is built")
    void theShellByTier() {
        assertEquals(Optional.empty(), ContactAppearance.shellFor(ScanTier.BASIC, Optional.of(SHELLS)));
        assertFalse(ContactAppearance.shellFor(ScanTier.BETTER, Optional.of(SHELLS)).orElseThrow().deep());
        assertTrue(ContactAppearance.shellFor(ScanTier.DEEP, Optional.of(SHELLS)).orElseThrow().deep());
        assertEquals(Optional.empty(), ContactAppearance.shellFor(ScanTier.DEEP, Optional.empty()));
    }

    @Test
    @DisplayName("her attitude only at DEEP, and only while a transporter or fire-control lock holds")
    void theAttitude() {
        assertFalse(ContactAppearance.attitudeDisclosed(ScanTier.DEEP, Optional.empty(), false), "no lock");
        assertFalse(ContactAppearance.attitudeDisclosed(ScanTier.DEEP, Optional.of(TransportStage.LOCKING), false),
                "locking is not locked");
        assertTrue(ContactAppearance.attitudeDisclosed(ScanTier.DEEP, Optional.of(TransportStage.LOCKED), false));
        assertTrue(ContactAppearance.attitudeDisclosed(ScanTier.DEEP, Optional.of(TransportStage.MATERIALIZING),
                false));
        assertFalse(ContactAppearance.attitudeDisclosed(ScanTier.DEEP, Optional.of(TransportStage.CANCELLED), false));
        assertTrue(ContactAppearance.attitudeDisclosed(ScanTier.DEEP, Optional.empty(), true), "a fire-control lock");
        assertFalse(ContactAppearance.attitudeDisclosed(ScanTier.BETTER, Optional.of(TransportStage.LOCKED), true),
                "never below DEEP");
    }
}
