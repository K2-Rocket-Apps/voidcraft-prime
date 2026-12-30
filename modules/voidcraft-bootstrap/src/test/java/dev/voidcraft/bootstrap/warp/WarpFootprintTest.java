package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The Cosco hang (2026-12-29): the chunks a warp prepares for a place are every chunk her physics residency will ask
 * for there, whichever way she is turned, and they are asked for a few a tick.
 */
class WarpFootprintTest {

    /** A hull the Cosco's size, 560 by 120 by 200 blocks: her bubble's radius is 307 m. */
    private static final BlockRegion COSCO = BlockRegion.between(new BlockCell(-28_670_230, 80, 12_289_890),
            new BlockCell(-28_669_671, 199, 12_290_089));

    private static ModelPoint middle(BlockRegion extent) {
        return new ModelPoint((extent.min().x() + extent.max().x() + 1) / 2.0,
                (extent.min().y() + extent.max().y() + 1) / 2.0, (extent.min().z() + extent.max().z() + 1) / 2.0);
    }

    /** What her residency asks for: her world bound, turned by {@code yaw}, padded by a chunk. */
    private static Set<ChunkPos> residency(BlockRegion extent, ModelPoint anchor, double x, double z, double yaw) {
        double low0 = Double.MAX_VALUE;
        double high0 = -Double.MAX_VALUE;
        double low2 = Double.MAX_VALUE;
        double high2 = -Double.MAX_VALUE;
        for (int corner = 0; corner < 8; corner++) {
            double cx = ((corner & 1) == 0 ? extent.min().x() : extent.max().x() + 1) - anchor.x();
            double cz = ((corner & 4) == 0 ? extent.min().z() : extent.max().z() + 1) - anchor.z();
            double wx = x + cx * Math.cos(yaw) - cz * Math.sin(yaw);
            double wz = z + cx * Math.sin(yaw) + cz * Math.cos(yaw);
            low0 = Math.min(low0, wx);
            high0 = Math.max(high0, wx);
            low2 = Math.min(low2, wz);
            high2 = Math.max(high2, wz);
        }
        Set<ChunkPos> chunks = new HashSet<>();
        for (int cx = (int) Math.floor(low0 / 16) - 1; cx <= (int) Math.floor(high0 / 16) + 1; cx++) {
            for (int cz = (int) Math.floor(low2 / 16) - 1; cz <= (int) Math.floor(high2 / 16) + 1; cz++) {
                chunks.add(new ChunkPos(cx, cz));
            }
        }
        return chunks;
    }

    @Test
    @DisplayName("the Cosco's corridor place covers everything her residency asks for there, however she is turned")
    void theCoscosWholeFootprintIsPrepared() {
        ModelPoint anchor = new ModelPoint(-28_669_950.3, 141.7, 12_289_990.8);
        double reach = WarpFootprint.reach(COSCO, anchor);
        assertTrue(reach > 260, "her reach is her half-diagonal from the anchor: " + reach);
        List<ChunkPos> prepared = WarpFootprint.chunks(5_600_000.5, 5_600_000.5, reach,
                WarpRuntime.trackChunks(5_600_000.5, 5_600_000.5, 0, 0));
        assertTrue(prepared.size() <= WarpFootprint.MAX_CHUNKS);
        assertTrue(prepared.size() > 1_000, "today's 256 is a fraction of it: " + prepared.size());
        assertEquals(prepared.size(), new HashSet<>(prepared).size(), "no chunk twice");
        for (int degrees = 0; degrees < 360; degrees += 15) {
            Set<ChunkPos> asked = residency(COSCO, anchor, 5_600_000.5, 5_600_000.5, Math.toRadians(degrees));
            assertTrue(prepared.containsAll(asked), "turned " + degrees + " degrees");
        }
    }

    @Test
    @DisplayName("an arrival at speed covers her coast too, nearest her arrival first")
    void anArrivalAtSpeedCoversHerCoast() {
        BlockRegion small = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(31, 15, 15));
        ModelPoint anchor = middle(small);
        double reach = WarpFootprint.reach(small, anchor);
        List<ChunkPos> track = WarpRuntime.trackChunks(1_000.5, -2_000.5, 60, 0);
        List<ChunkPos> prepared = WarpFootprint.chunks(1_000.5, -2_000.5, reach, track);
        for (double t = 0; t <= WarpRuntime.TRACK_SECONDS; t += 0.25) {
            assertTrue(prepared.containsAll(residency(small, anchor, 1_000.5 + 60 * t, -2_000.5, 0)), "at " + t);
        }
        assertEquals(new ChunkPos(Math.floorDiv(1_000, 16), Math.floorDiv(-2_001, 16)), prepared.get(0),
                "her own chunk first");
    }

    @Test
    @DisplayName("over the cap, the far corners are cut and never the chunks under her")
    void aCapCutsTheCornersFirst() {
        BlockRegion huge = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(2_047, 15, 2_047));
        ModelPoint anchor = middle(huge);
        List<ChunkPos> prepared = WarpFootprint.chunks(0.5, 0.5, WarpFootprint.reach(huge, anchor),
                List.of(new ChunkPos(0, 0)));
        assertEquals(WarpFootprint.MAX_CHUNKS, prepared.size());
        for (int cx = -20; cx <= 20; cx++) {
            for (int cz = -20; cz <= 20; cz++) {
                assertTrue(prepared.contains(new ChunkPos(cx, cz)), cx + " " + cz);
            }
        }
    }

    /** Tickets as a list, as the level's chunk source would have them. */
    private static final class Recorded implements ChunkTicketMeter.Tickets {
        private final List<ChunkPos> down = new ArrayList<>();
        private int added;
        private int removed;

        @Override
        public void add(ChunkPos pos) {
            assertFalse(down.contains(pos), "a ticket put down twice: " + pos);
            down.add(pos);
            added++;
        }

        @Override
        public void remove(ChunkPos pos) {
            assertTrue(down.remove(pos), "a ticket taken up that was not down: " + pos);
            removed++;
        }
    }

    private static List<ChunkPos> square(int from, int size) {
        List<ChunkPos> chunks = new ArrayList<>();
        for (int x = from; x < from + size; x++) {
            for (int z = 0; z < size; z++) {
                chunks.add(new ChunkPos(x, z));
            }
        }
        return chunks;
    }

    @Test
    @DisplayName("tickets go down a few a tick, and a place is prepared only once all of its are down")
    void ticketsGoDownAFewATick() {
        ChunkTicketMeter meter = new ChunkTicketMeter();
        Recorded tickets = new Recorded();
        List<ChunkPos> place = square(0, 43);
        meter.hold(place);
        int ticks = 0;
        while (!meter.placed(place)) {
            int put = meter.pump(tickets, 32, 16);
            assertTrue(put <= 32, "no tick puts down more than its share");
            ticks++;
        }
        assertEquals(1_849, tickets.added);
        assertEquals((1_849 + 31) / 32, ticks);
    }

    @Test
    @DisplayName("a chunk two places share keeps its ticket until both let go, and one let go of early never goes down")
    void sharedAndEarlyReleases() {
        ChunkTicketMeter meter = new ChunkTicketMeter();
        Recorded tickets = new Recorded();
        List<ChunkPos> a = square(0, 4);
        List<ChunkPos> b = square(2, 4);
        meter.hold(a);
        meter.pump(tickets, 100, 100);
        meter.hold(b);
        assertFalse(meter.placed(b));
        meter.pump(tickets, 100, 100);
        assertTrue(meter.placed(b));
        assertEquals(24, tickets.down.size());
        meter.release(a);
        meter.pump(tickets, 100, 100);
        assertEquals(new HashSet<>(b), new HashSet<>(tickets.down), "b's chunks stay down");
        List<ChunkPos> c = square(10, 3);
        meter.hold(c);
        meter.release(c);
        meter.pump(tickets, 100, 100);
        assertEquals(new HashSet<>(b), new HashSet<>(tickets.down), "c's never went down");
        meter.release(b);
        meter.pump(tickets, 100, 100);
        assertTrue(tickets.down.isEmpty());
        assertEquals(tickets.added, tickets.removed);
        assertEquals(0, meter.held());
    }
}
