package dev.voidcraft.adapter.fabric.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.scenario.ScenarioStage.ShipyardClaim;
import dev.voidcraft.model.space.DimensionKey;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Issue #315's shipyard purge deletes only the region files wholly inside a deleted ship's claim (ADR-0124 D7).
 * Valkyrien Skies hands claims out from x index -7000, so a shipyard's x is negative on every server: the review found
 * that a truncating division named one region of the next ship's claim there.
 */
class ShipyardPurgeRegionsTest {

    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");

    @Test
    void aNegativeClaimNamesExactlyItsOwnSixtyFourRegions() {
        // Claim x index -7000: chunks -1,792,000 to -1,791,745; z as live, 768,000 to 768,255.
        ShipyardClaim claim = new ShipyardClaim(SPACE, -1_792_000, 768_000, -1_791_745, 768_255);
        List<int[]> regions = FabricScenarioStage.regionsOf(claim);
        assertEquals(64, regions.size(), "a 256-chunk claim is 8 x 8 region files");
        int minX = regions.stream().mapToInt(r -> r[0]).min().orElseThrow();
        int maxX = regions.stream().mapToInt(r -> r[0]).max().orElseThrow();
        assertEquals(-56_000, minX);
        assertEquals(-55_993, maxX, "not -55,992, which is the next claim's first region");
        for (int[] region : regions) {
            assertTrue(region[0] * 32 >= claim.minChunkX() && region[0] * 32 + 31 <= claim.maxChunkX());
            assertTrue(region[1] * 32 >= claim.minChunkZ() && region[1] * 32 + 31 <= claim.maxChunkZ());
        }
    }

    @Test
    void aPositiveClaimToo() {
        ShipyardClaim claim = new ShipyardClaim(SPACE, 256, 512, 511, 767);
        List<int[]> regions = FabricScenarioStage.regionsOf(claim);
        assertEquals(64, regions.size());
        assertEquals(8, regions.stream().mapToInt(r -> r[0]).min().orElseThrow());
        assertEquals(15, regions.stream().mapToInt(r -> r[0]).max().orElseThrow());
    }

    @Test
    void aRegionReachingOutsideTheClaimIsNeverNamed() {
        ShipyardClaim misaligned = new ShipyardClaim(SPACE, -1_792_016, 768_000, -1_791_745, 768_255);
        assertThrows(IllegalStateException.class, () -> FabricScenarioStage.regionsOf(misaligned));
    }
}
