package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.world.level.ChunkPos;
import org.joml.primitives.AABBi;
import org.joml.primitives.AABBic;
import org.junit.jupiter.api.BeforeAll;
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
 * <p>Since ADR-0030's fifth amendment a long hull is held by a row of square tickets as wide as her narrow side
 * ({@link VsShipAdapter#chunkTicketTilesFor}) rather than one square as wide as her long side, and the margin is two
 * chunks: what the engine holds for her is counted exactly here.
 */
class VsShipAdapterChunkResidencyTest {

    @BeforeAll
    static void bootstrapVanilla() {
        ShipBlockResidencyTest.bootstrapVanilla();
    }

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
    @DisplayName("the cell Issue #95 measured live is beyond the two-chunk margin, so it is read as open space")
    void theIssue95CellIsBeyondTheMargin() {
        // A live run logged DamageEngine resolving REGION_NOT_RESIDENT at chunk (-1791868, 768127), a beam's walk past
        // a 7x7x1 plate. The nine-chunk margin was sized to hold it; since ADR-0057 D4 every walk that leaves the hull
        // takes such a cell as the open space it is, and CrossHullBeamIntegrationTest fires through it on a fake world
        // that keeps nothing beyond her extent resident. Here: it is not resident, and her own chunk ticks entities.
        AABBic voxels = new AABBi(-28669955, 128, 12290044, -28669948, 129, 12290051);
        List<VsShipAdapter.ChunkTicketFootprint> tiles = VsShipAdapter.chunkTicketTilesFor(voxels);
        ShipBlockResidencyTest.Engine engine = new ShipBlockResidencyTest.Engine();
        ShipBlockResidency<String> residency = new ShipBlockResidency<>(engine);
        tiles.forEach(tile -> residency.keep("space", tile.centre(), tile.radius()));
        residency.settle(true);
        engine.endTick(true);

        assertFalse(engine.statusAt("space", -1791868, 768127).isOrAfter(FullChunkStatus.FULL));
        assertEquals(FullChunkStatus.ENTITY_TICKING, engine.statusAt("space", -28669955 >> 4, 12290044 >> 4));
    }

    @Test
    @DisplayName("a long hull growing chunk by chunk, her narrow side too, has every chunk of hers ticking every tick")
    void aGrowingLongHullIsTickingEveryTick() {
        // Streamed as a capital hull is: a chunk longer every other tick and a chunk wider every eighth, so her tiles'
        // width, number and centres all change while she grows, and an even narrow side gives tiles a row more.
        ShipBlockResidencyTest.Engine engine = new ShipBlockResidencyTest.Engine();
        ShipBlockResidency<String> residency = new ShipBlockResidency<>(engine);
        int x0 = 4_000;
        int z0 = -3_000;
        for (int step = 0; step < 64; step++) {
            int length = 1 + step / 2;
            int width = 1 + step / 8;
            AABBic voxels = new AABBi(x0 * 16 + 3, 0, z0 * 16 + 5, (x0 + length) * 16 - 2, 40, (z0 + width) * 16 - 7);
            VsShipAdapter.chunkTicketTilesFor(voxels).forEach(tile -> residency.keep("space", tile.centre(),
                    tile.radius()));
            residency.settle(true);
            engine.endTick(true);
            for (int x = x0 - 2; x < x0 + length + 2; x++) {
                for (int z = z0 - 2; z < z0 + width + 2; z++) {
                    FullChunkStatus status = engine.statusAt("space", x, z);
                    boolean hers = x >= x0 && x < x0 + length && z >= z0 && z < z0 + width;
                    assertTrue(hers ? status == FullChunkStatus.ENTITY_TICKING : status.isOrAfter(FullChunkStatus.FULL),
                            "step " + step + ", chunk " + x + ", " + z + " is " + status);
                }
            }
        }
    }

    @Test
    @DisplayName("the USS Cosco's shipyard is held by two square tickets: 2,745 chunks, 777 whole, 561 ticking")
    void aCapitalHullIsHeldByTilesNotOneSquare() {
        // Her bound: 33 x 17 chunks (523 x 266 m). One square ticket round it, as before, was 33 chunks on a side
        // before its margin: 75 x 75 = 5,625 chunks held with the nine-chunk margin, 2,209 of them ticking.
        int x0 = -1_792_000;
        int z0 = 768_000;
        AABBic voxels = new AABBi(x0 * 16, 0, z0 * 16, (x0 + 33) * 16, 220, (z0 + 17) * 16);

        List<VsShipAdapter.ChunkTicketFootprint> tiles = VsShipAdapter.chunkTicketTilesFor(voxels);

        assertEquals(2, tiles.size());
        ShipBlockResidencyTest.Engine engine = new ShipBlockResidencyTest.Engine();
        ShipBlockResidency<String> residency = new ShipBlockResidency<>(engine);
        tiles.forEach(tile -> residency.keep("space", tile.centre(), tile.radius()));
        residency.settle(true);
        engine.endTick(true);
        assertEquals(61 * 45, engine.held().size(), "every chunk the engine holds, the rim included");
        int margin = ShipBlockResidency.MARGIN_CHUNKS;
        assertEquals(37 * 21, within(tiles, margin).size(), "whole chunks: her own and two round them");
        int ticking = 0;
        for (int x = x0 - margin; x < x0 + 33 + margin; x++) {
            for (int z = z0 - margin; z < z0 + 17 + margin; z++) {
                boolean hers = x >= x0 && x < x0 + 33 && z >= z0 && z < z0 + 17;
                FullChunkStatus status = engine.statusAt("space", x, z);
                if (status == FullChunkStatus.ENTITY_TICKING) {
                    ticking++;
                }
                assertTrue(hers ? status == FullChunkStatus.ENTITY_TICKING : status.isOrAfter(FullChunkStatus.FULL),
                        "chunk " + x + ", " + z + " is " + status);
            }
        }
        assertEquals(33 * 17, ticking, "chunks whose entities tick, by the engine's own levels: exactly her own");
    }

    @Test
    @DisplayName("tiles cover every chunk of any bound, and reach at most one chunk past it")
    void tilesCoverEveryBound() {
        Random random = new Random(473);
        for (int i = 0; i < 2_000; i++) {
            int minX = random.nextInt(4_000) - 2_000;
            int minZ = random.nextInt(4_000) - 2_000;
            AABBic voxels = new AABBi(minX, 0, minZ, minX + 1 + random.nextInt(800), 10,
                    minZ + 1 + random.nextInt(800));
            List<VsShipAdapter.ChunkTicketFootprint> tiles = VsShipAdapter.chunkTicketTilesFor(voxels);
            int cx0 = voxels.minX() >> 4;
            int cx1 = (voxels.maxX() - 1) >> 4;
            int cz0 = voxels.minZ() >> 4;
            int cz1 = (voxels.maxZ() - 1) >> 4;
            int shortSide = Math.min(cx1 - cx0, cz1 - cz0) + 1;
            int longSide = Math.max(cx1 - cx0, cz1 - cz0) + 1;
            int side = 2 * (shortSide / 2) + 1;
            assertEquals((longSide + side - 1) / side, tiles.size(), "as few tiles as cover her " + voxels);
            Set<Long> own = within(tiles, 0);
            for (int x = cx0; x <= cx1; x++) {
                for (int z = cz0; z <= cz1; z++) {
                    assertTrue(own.contains(ChunkPos.asLong(x, z)), "chunk " + x + ", " + z + " of " + voxels);
                }
            }
            for (long chunk : own) {
                int x = ChunkPos.getX(chunk);
                int z = ChunkPos.getZ(chunk);
                assertTrue(x >= cx0 - 1 && x <= cx1 + 1 && z >= cz0 - 1 && z <= cz1 + 1,
                        "chunk " + x + ", " + z + " is beyond " + voxels);
            }
        }
    }

    @Test
    @DisplayName("a region held for a template 64 cells from her plate is tiled with her own bound, chunk by chunk")
    void aHeldRegionIsTiledWithHerBound() {
        // A 7x7 plate at shipyard (1000..1006, 64, 2000..2006) and a keel held 64 cells to either side along z.
        AABBic plate = new AABBi(1000, 64, 2000, 1007, 65, 2007);
        BlockRegion keel = BlockRegion.between(new BlockCell(1002, 65, 1939), new BlockCell(1004, 65, 2067));
        Set<Long> held = within(VsShipAdapter.chunkTicketTilesFor(VsShipAdapter.heldBound(plate, keel)), 0);
        for (int z = keel.min().z(); z <= keel.max().z(); z++) {
            for (int x = keel.min().x(); x <= keel.max().x(); x++) {
                assertTrue(held.contains(ChunkPos.asLong(x >> 4, z >> 4)), "cell " + x + ", " + z);
            }
        }
        Set<Long> plateOnly = within(VsShipAdapter.chunkTicketTilesFor(plate), VsShipAdapter
                .BLOCK_RESIDENCY_TICKET_RADIUS_MARGIN);
        assertFalse(plateOnly.contains(ChunkPos.asLong(1003 >> 4, 1939 >> 4)),
                "without the hold her keel's far end is beyond what is resident");
    }

    @Test
    @DisplayName("a hold reaches at most 128 cells beyond her bound")
    void aHoldHasAReach() {
        AABBic plate = new AABBi(1000, 64, 2000, 1007, 65, 2007);
        assertTrue(VsShipAdapter.withinHoldReach(plate,
                BlockRegion.between(new BlockCell(872, 0, 1872), new BlockCell(1134, 300, 2134))));
        assertFalse(VsShipAdapter.withinHoldReach(plate,
                BlockRegion.between(new BlockCell(871, 64, 2000), new BlockCell(1000, 64, 2000))));
        assertFalse(VsShipAdapter.withinHoldReach(plate,
                BlockRegion.between(new BlockCell(1000, 64, 2000), new BlockCell(1000, 64, 2135))));
    }

    /** Every chunk within each tile's own radius, plus {@code margin}. */
    private static Set<Long> within(List<VsShipAdapter.ChunkTicketFootprint> tiles, int margin) {
        Set<Long> chunks = new HashSet<>();
        for (VsShipAdapter.ChunkTicketFootprint tile : tiles) {
            int reach = tile.radius() + margin;
            for (int x = -reach; x <= reach; x++) {
                for (int z = -reach; z <= reach; z++) {
                    chunks.add(ChunkPos.asLong(tile.centre().x + x, tile.centre().z + z));
                }
            }
        }
        return chunks;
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
