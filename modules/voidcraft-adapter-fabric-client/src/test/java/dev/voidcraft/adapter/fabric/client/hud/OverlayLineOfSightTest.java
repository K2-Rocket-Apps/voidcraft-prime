package dev.voidcraft.adapter.fabric.client.hud;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0066 D5's line of sight asks whether the operator's <em>own</em> hull is in the way. Valkyrien
 * Skies' {@code Level.clip} hits every ship's blocks, so the first block the ray meets on a target in
 * plain sight is the target's own plating; that must not ghost the mark or drop its lead pip.
 */
class OverlayLineOfSightTest {

    private static final Optional<Long> OWN = Optional.of(7L);
    private static final Optional<Long> TARGET = Optional.of(12L);

    @Test
    @DisplayName("a bulkhead of the operator's own hull hides the mark")
    void ownHullOccludes() {
        assertTrue(OverlayLineOfSight.occludes(true, OWN, OWN));
    }

    @Test
    @DisplayName("the target's own hull, in plain sight inside reach, does not")
    void targetHullDoesNotOcclude() {
        assertFalse(OverlayLineOfSight.occludes(true, TARGET, OWN));
    }

    @Test
    @DisplayName("world terrain and open space do not")
    void worldBlocksAndMissesDoNotOcclude() {
        assertFalse(OverlayLineOfSight.occludes(true, Optional.empty(), OWN));
        assertFalse(OverlayLineOfSight.occludes(false, Optional.empty(), OWN));
    }

    @Test
    @DisplayName("an operator aboard no ship has no hull to look through")
    void noObserverShipNeverOccludes() {
        assertFalse(OverlayLineOfSight.occludes(true, TARGET, Optional.empty()));
        assertFalse(OverlayLineOfSight.occludes(true, Optional.empty(), Optional.empty()));
    }
}
