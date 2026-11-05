package dev.voidcraft.client.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class HologramCachePolicyTest {

    @Test
    void theLeastRecentlyDrawnShipGoesFirstAndThePinnedOneStays() {
        HologramCachePolicy<Long> cache = new HologramCachePolicy<>();
        Set<Long> own = Set.of(1L);
        assertTrue(cache.touch(1L, 10, own).isEmpty());
        assertTrue(cache.touch(2L, 10, own).isEmpty());
        assertTrue(cache.touch(3L, 10, own).isEmpty());
        assertTrue(cache.touch(4L, 10, own).isEmpty());
        cache.touch(2L, 10, own);
        assertEquals(List.of(3L), cache.touch(5L, 10, own), "3 was drawn least recently; 1 is pinned");
        assertEquals(List.of(1L, 4L, 2L, 5L), cache.kept());
    }

    @Test
    void theGpuMemoryCapEvictsEvenWithinTheShipCountAndThePinnedShipOnlyLast() {
        HologramCachePolicy<String> cache = new HologramCachePolicy<>(4, 100);
        Set<String> own = Set.of("own");
        cache.touch("own", 40, own);
        cache.touch("a", 40, own);
        assertEquals(List.of("a"), cache.touch("b", 40, own));
        assertEquals(80, cache.total());
        assertEquals(List.of("own"), cache.touch("b", 90, own), "the pinned ship goes when nothing else can");
        assertEquals(List.of("b"), cache.kept(), "the ship drawn now always stays, even over the cap");
        cache.clear();
        assertEquals(0, cache.total());
    }
}
