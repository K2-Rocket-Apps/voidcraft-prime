package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

class RangeDigestTest {
    @Test
    void preservesWholeHullBytesAcrossCutsReplacementsAndFallback() throws Exception {
        var states = new HashMap<BlockPos, String>();
        var cache = new RangeDigest(32, 2048);
        var random = new Random(995);
        for (int i = 0; i < 500; i++) {
            int n = random.nextInt(80);
            var at = new BlockPos(-28669952 + n % 5, 128 + n % 4, 12290060 - n / 4);
            if (random.nextBoolean()) {
                states.put(at, "Block{voidcraft:test}[value=" + i + "]");
            } else {
                states.remove(at);
            }
            assertEquals(original(states), cache.digest(states, Set.of(at)));
            assertEquals(original(states), cache.digest(states, Set.of()));
        }
        assertFalse(cache.retainingLines());
        var removed = Set.copyOf(states.keySet());
        states.clear();
        assertEquals(original(states), cache.digest(states, removed));
        assertTrue(cache.retainingLines());
    }

    @Test
    void stableCellsAreNotFormattedAgainWhenAnAdjacentPlateChanges() throws Exception {
        var states = new HashMap<BlockPos, Object>();
        var cache = new RangeDigest(4, 160);
        var count = new int[1];
        states.put(BlockPos.ZERO, new Object() {
            @Override public String toString() { count[0]++; return "plate"; }
        });
        cache.digest(states, Set.of());
        var at = new BlockPos(1, 0, 0);
        states.put(at, "machinery");
        cache.digest(states, Set.of(at));
        assertEquals(1, count[0]);
        assertTrue(cache.retainingLines());
        states.put(at, "Ω".repeat(100));
        assertEquals(original(states), cache.digest(states, Set.of(at)));
        assertFalse(cache.retainingLines());
        states.remove(at);
        assertEquals(original(states), cache.digest(states, Set.of(at)));
        assertTrue(cache.retainingLines());
    }

    private static String original(Map<BlockPos, ?> states) throws Exception {
        var whole = MessageDigest.getInstance("SHA-256");
        states.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
                whole.update((entry.getKey().toShortString() + "=" + entry.getValue() + "\n")
                        .getBytes(StandardCharsets.UTF_8)));
        return HexFormat.of().formatHex(whole.digest());
    }
}
