package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #279: the Cosco froze a kilometre out while her forces were still applied, because Valkyrien Skies
 * keeps a chunk in its physics world only while the chunk holds a ticket at its own position.
 * {@link ShipPhysicsResidency} is the arithmetic of the tickets the adapter adds: which world chunks a moving
 * hull needs, and when each chunk's ticket is renewed. What those tickets do inside the engine is a live
 * question these cannot answer; that every chunk is covered and renewed in time is not.
 */
class ShipPhysicsResidencyTest {

    @Test
    void releasingOneWreckCannotRevokeTheOtherHullsTicketAtTheSameChunk() {
        // DistanceManager orders tickets within each position. Equal entries
        // coalesce, so a key consisting only of that position loses one owner.
        var tickets = new TreeSet<>(VsShipAdapter.PHYSICS_RESIDENCY_TICKET.getComparator());
        assertTrue(tickets.add(new ShipKey(6)));
        assertTrue(tickets.add(new ShipKey(7)));
        tickets.add(new ShipKey(7));
        assertEquals(2, tickets.size());
        assertTrue(tickets.remove(new ShipKey(6)));
        assertEquals(1, tickets.size());
        assertTrue(tickets.contains(new ShipKey(7)));
    }

    @Test
    @DisplayName("the world footprint covers her bound, padded, and reaches ahead along her velocity only")
    void theFootprintCoversHerBoundAndReachesAhead() {
        // A 523 m hull flying north (-z) at 25 m/s: 75 m of lookahead is under five chunks.
        ShipPhysicsResidency.ChunkRect rect =
                ShipPhysicsResidency.worldFootprint(-140.0, -1400.0, 140.0, -877.0, 0.0, -25.0);
        for (double x = -140.0; x <= 140.0; x += 7.0) {
            for (double z = -1475.0; z <= -877.0; z += 7.0) {
                assertTrue(rect.contains((int) Math.floor(x / 16), (int) Math.floor(z / 16)),
                        "a point she spans or will within three seconds: " + x + ", " + z);
            }
        }
        assertEquals((int) Math.floor(-1475.0 / 16) - 1, rect.minZ(), "ahead of her, padded by a chunk");
        assertEquals((int) Math.floor(-877.0 / 16) + 1, rect.maxZ(), "behind her, only the padding");
        assertEquals((int) Math.floor(-140.0 / 16) - 1, rect.minX());
        assertEquals((int) Math.floor(140.0 / 16) + 1, rect.maxX());
        assertTrue(rect.count() <= ShipPhysicsResidency.MAX_WORLD_CHUNKS,
                "the Cosco at speed fits the cap: " + rect.count());
    }

    @Test
    @DisplayName("a footprint the size of a patrol hull is a few chunks")
    void aSmallHullNeedsAFewChunks() {
        ShipPhysicsResidency.ChunkRect rect = ShipPhysicsResidency.worldFootprint(3.0, 3.0, 12.0, 12.0, 0.5, 0.0);
        assertEquals(9, rect.count(), "one chunk and its ring: " + rect);
    }

    @Test
    @DisplayName("every chunk is renewed exactly once a period, spread over the period")
    void everyChunkRenewsOncePerPeriod() {
        int period = ShipPhysicsResidency.RENEW_PERIOD_TICKS;
        int[] perTick = new int[period];
        for (int x = -40; x < 40; x++) {
            for (int z = -60; z < 60; z++) {
                int renewals = 0;
                for (long tick = 1_000; tick < 1_000 + period; tick++) {
                    if (ShipPhysicsResidency.renewsOn(x, z, tick)) {
                        renewals++;
                        perTick[(int) (tick % period)]++;
                    }
                }
                assertEquals(1, renewals, "chunk " + x + ", " + z);
            }
        }
        int chunks = 80 * 120;
        for (int count : perTick) {
            assertTrue(count < 2 * chunks / period, "no tick renews more than twice its share: " + count);
        }
        assertTrue(ShipPhysicsResidency.TICKET_LIFESPAN_TICKS > period,
                "a ticket outlives the wait for its next renewal");
    }

    @Test
    @DisplayName("a hull at rest keeps the whole footprint under her, padded, and nothing ahead")
    void aHullAtRestKeepsHerFootprint() {
        // Live run 6: the Cosco at rest at x 227.57, her 266-wide beam across it, froze once the world half
        // stopped at rest. At rest the footprint is her bound and its padding, every chunk of it.
        ShipPhysicsResidency.ChunkRect rect =
                ShipPhysicsResidency.worldFootprint(94.0, -224.0, 361.0, 299.0, 0.0071, 0.0);
        assertEquals((int) Math.floor(94.0 / 16) - 1, rect.minX());
        assertEquals((int) Math.floor(361.0 / 16) + 1, rect.maxX());
        assertEquals((int) Math.floor(-224.0 / 16) - 1, rect.minZ());
        assertEquals((int) Math.floor(299.0 / 16) + 1, rect.maxZ());
        assertTrue(rect.count() <= ShipPhysicsResidency.MAX_WORLD_CHUNKS, "she fits the cap at rest: " + rect.count());
        assertEquals(rect, ShipPhysicsResidency.worldFootprint(94.0, -224.0, 361.0, 299.0, 0.0, 0.0),
                "stopped dead, the same chunks");
    }
}
