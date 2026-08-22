package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.level.ChunkPos;
import org.joml.primitives.AABBi;
import org.joml.primitives.AABBic;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #95: every run of the Issue #25 live weapon-combat harness resolved a legitimate fire to
 * {@code REGION_NOT_RESIDENT} at {@code WEAPON_PROJECTILE}, because nothing kept a ship's shipyard
 * chunks force-loaded between ticks — Valkyrien Skies loads them the same way vanilla loads any
 * other chunk, by player proximity, and nobody ever stands in the shipyard dimension itself.
 * {@code VsShipAdapter#keepBlockRegionResident} fixes that with a per-tick, per-ship forced-chunk
 * ticket; this holds its pure arithmetic — {@link VsShipAdapter#chunkTicketFootprintFor} — to the
 * one property a live dedicated-server run cannot cheaply prove in a fast unit test: every chunk
 * the ship's own voxel bound touches sits within the returned radius of the returned centre, so the
 * ticket this feeds to {@code ServerChunkCache#addRegionTicket} always covers the whole ship.
 *
 * <p>A first attempt at this fix used too small a margin — bounding the ticket to the ship's own
 * solid-block extent plus vanilla {@code TicketType.FORCED}'s own radius of 2 — and a live re-run
 * still resolved {@code REGION_NOT_RESIDENT}, one chunk short, because a weapon's occupancy scan
 * reaches well past its ship's own hull (see {@code BLOCK_RESIDENCY_TICKET_RADIUS_MARGIN}'s own doc
 * comment). {@link #theProductionMarginCoversTheExactLiveGapTheFirstFixAttemptLeftOpen} pins that
 * exact live measurement down as a regression case.
 */
class VsShipAdapterChunkResidencyTest {

    @Test
    @DisplayName("a ship that fits in one chunk gets a footprint of exactly the radius margin")
    void aSingleChunkShipGetsExactlyTheMargin() {
        AABBic voxels = new AABBi(0, 60, 0, 8, 68, 8);

        VsShipAdapter.ChunkTicketFootprint footprint = VsShipAdapter.chunkTicketFootprintFor(voxels, 2);

        assertEquals(0, footprint.centre().x);
        assertEquals(0, footprint.centre().z);
        assertEquals(2, footprint.radius());
    }

    @Test
    @DisplayName("every chunk a multi-chunk ship's voxel bound touches is within the footprint radius")
    void everyTouchedChunkIsWithinRadius() {
        // A 40x1x40-block ship spans a 3x3 block of chunks, not one.
        AABBic voxels = new AABBi(0, 60, 0, 40, 61, 40);

        assertFootprintCoversWholeBound(voxels, 2);
    }

    @Test
    @DisplayName("an elongated ship far from any chunk-grid alignment stays fully covered")
    void anElongatedMisalignedShipStaysFullyCovered() {
        // 200 blocks along X, 9 along Z, starting mid-chunk on both axes: nothing here lines up with
        // a chunk boundary by construction.
        AABBic voxels = new AABBi(5, 60, 11, 205, 68, 20);

        assertFootprintCoversWholeBound(voxels, 2);
    }

    @Test
    @DisplayName("the exact 7x7x1 shipyard-scale bound this repo measured live stays covered")
    void theMeasuredShipyardScaleFixtureBoundStaysCovered() {
        // BlockAccess#extentOf's own doc comment records this exact live measurement for a 7x7x1
        // stone plate, tens of millions of blocks from both the world build site and model origin —
        // reusing it here roots this test in a real, previously-observed shipyard coordinate rather
        // than an arbitrary one.
        AABBic voxels = new AABBi(-28669955, 128, 12290044, -28669948, 129, 12290051);

        assertFootprintCoversWholeBound(voxels, 2);
    }

    @Test
    @DisplayName("a mount at the last cell of its own chunk sits well inside the footprint, not on its edge")
    void aMountAtItsOwnChunksLastCellStaysWellInsideTheFootprint() {
        // Issue #95's own diagnosis: the beam mount sat at a ship-local cell that was independently
        // the last block of its own 16-cell chunk on one axis. Modelled directly: a one-cell ship
        // whose bound sits on a chunk boundary (cell (15, 15) is chunk (0, 0)'s last cell).
        AABBic voxels = new AABBi(15, 60, 15, 16, 61, 16);

        VsShipAdapter.ChunkTicketFootprint footprint = VsShipAdapter.chunkTicketFootprintFor(voxels, 2);

        // The fix must not merely reach chunk (0, 0) — a radius of exactly the distance to it would
        // already have been true before this fix existed, and is exactly the zero-margin case Issue
        // #95 diagnosed as unsafe. It must reach it with margin to spare.
        assertTrue(
                chebyshevDistanceInChunks(footprint.centre(), 0, 0) < footprint.radius(),
                "the mount's own chunk must be strictly inside the footprint, not on its boundary");
    }

    @Test
    @DisplayName("the production margin covers the exact live gap this issue's first fix attempt left open")
    void theProductionMarginCoversTheExactLiveGapTheFirstFixAttemptLeftOpen() {
        // A live dedicated-server run of this exact ship (BlockAccess#extentOf's measured 7x7x1 bound)
        // logged DamageEngine still resolving to REGION_NOT_RESIDENT at chunk (-1791868, 768127) — a
        // WeaponRaycast/DamagePipeline.resolveOccupied read reaching well past the ship's own solid
        // hull, not merely a boundary-adjacent cell of it — under this fix's own first attempt, whose
        // margin of 2 chunks produced centre (-1791872, 768127) radius 3: a Chebyshev distance of 4,
        // one short. BLOCK_RESIDENCY_TICKET_RADIUS_MARGIN exists because of this exact measurement.
        AABBic voxels = new AABBi(-28669955, 128, 12290044, -28669948, 129, 12290051);

        VsShipAdapter.ChunkTicketFootprint footprint = VsShipAdapter.chunkTicketFootprintFor(
                voxels, VsShipAdapter.BLOCK_RESIDENCY_TICKET_RADIUS_MARGIN);

        assertTrue(
                chebyshevDistanceInChunks(footprint.centre(), -1791868, 768127) <= footprint.radius(),
                "the production margin must cover the live-measured failing chunk (-1791868, 768127)");
    }

    private static void assertFootprintCoversWholeBound(AABBic voxels, int radiusMargin) {
        VsShipAdapter.ChunkTicketFootprint footprint =
                VsShipAdapter.chunkTicketFootprintFor(voxels, radiusMargin);
        int minChunkX = voxels.minX() >> 4;
        int maxChunkX = (voxels.maxX() - 1) >> 4;
        int minChunkZ = voxels.minZ() >> 4;
        int maxChunkZ = (voxels.maxZ() - 1) >> 4;
        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                assertTrue(
                        chebyshevDistanceInChunks(footprint.centre(), chunkX, chunkZ) <= footprint.radius(),
                        "chunk (" + chunkX + ", " + chunkZ + ") is outside the force-loaded footprint "
                                + "(centre " + footprint.centre().x + "," + footprint.centre().z
                                + ", radius " + footprint.radius() + ")");
            }
        }
    }

    private static int chebyshevDistanceInChunks(ChunkPos centre, int chunkX, int chunkZ) {
        return Math.max(Math.abs(centre.x - chunkX), Math.abs(centre.z - chunkZ));
    }
}
