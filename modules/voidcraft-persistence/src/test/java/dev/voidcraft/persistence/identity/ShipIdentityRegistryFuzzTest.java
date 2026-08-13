package dev.voidcraft.persistence.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Property tests for {@link ShipIdentityRegistry}'s resolution algorithm, run over randomised
 * sequences of engine ids rather than hand-picked cases.
 *
 * <p>Same rationale as {@link ShipIdentityCodecFuzzTest}: this is Issue #8's own "property/fuzz tests
 * for IDs" requirement, hand-rolled with a declared seed rather than a framework this repository does
 * not depend on.
 *
 * <p>The invariant under test is the entire content of Issue #8's core guarantee: resolving the same
 * engine id twice — in any order, mixed with any number of other engine ids, starting from either an
 * empty snapshot or one seeded with a prior session's mappings — always returns the same {@link
 * ShipKey}, no two different engine ids ever resolve to the same key, and the registry's own counter
 * never repeats a key it has already handed out.
 */
class ShipIdentityRegistryFuzzTest {

    private static final long SEED = 20260813L;
    private static final int ITERATIONS = 200;
    private static final int MAX_CALLS_PER_ITERATION = 300;
    private static final int MAX_DISTINCT_ENGINE_IDS = 40;

    @Test
    @DisplayName("across a long random sequence of resolutions, every engine id always maps to exactly"
            + " one key and every key belongs to exactly one engine id")
    void resolutionIsAConsistentBijectionUnderRandomTraffic() {
        Random random = new Random(SEED);
        for (int iteration = 0; iteration < ITERATIONS; iteration++) {
            ShipIdentityRegistry registry = new ShipIdentityRegistry(ShipIdentitySnapshot.EMPTY);
            Map<Long, ShipKey> keyByEngineId = new HashMap<>();
            Set<ShipKey> usedKeys = new HashSet<>();
            long highestMinted = 0L;

            int calls = 1 + random.nextInt(MAX_CALLS_PER_ITERATION);
            for (int call = 0; call < calls; call++) {
                long engineId = 1 + random.nextInt(MAX_DISTINCT_ENGINE_IDS);
                ShipKey resolved = registry.resolve(engineId);

                ShipKey previouslyBoundKey = keyByEngineId.get(engineId);
                if (previouslyBoundKey != null) {
                    assertEquals(previouslyBoundKey, resolved,
                            "iteration " + iteration + " call " + call + ": engine id " + engineId
                                    + " resolved to a different key than it did earlier in the same run");
                } else {
                    assertTrue(usedKeys.add(resolved),
                            "iteration " + iteration + " call " + call + ": newly minted key " + resolved
                                    + " for engine id " + engineId + " was already bound to a different"
                                    + " engine id");
                    keyByEngineId.put(engineId, resolved);
                }
                highestMinted = Math.max(highestMinted, resolved.value());
            }

            assertTrue(registry.nextKeyValue() > highestMinted,
                    "iteration " + iteration + ": nextKeyValue " + registry.nextKeyValue()
                            + " must be strictly greater than the highest minted key " + highestMinted);
        }
    }

    @Test
    @DisplayName("seeding the registry from a random persisted snapshot never lets a freshly minted key"
            + " collide with one already in the snapshot")
    void freshMintsNeverCollideWithARandomPersistedSnapshot() {
        Random random = new Random(SEED + 1);
        for (int iteration = 0; iteration < ITERATIONS; iteration++) {
            ShipIdentitySnapshot seed = randomNonEmptySnapshot(random);
            ShipIdentityRegistry registry = new ShipIdentityRegistry(seed);

            Set<Long> persistedEngineIds = new HashSet<>();
            Set<ShipKey> persistedKeys = new HashSet<>();
            for (ShipIdentityRecord record : seed.ships()) {
                persistedEngineIds.add(record.engineId());
                persistedKeys.add(record.key());
            }

            // Resolve every persisted engine id first: each must return its stored key, not mint.
            for (ShipIdentityRecord record : seed.ships()) {
                assertEquals(record.key(), registry.resolve(record.engineId()),
                        "iteration " + iteration + ": a persisted engine id did not resolve to its"
                                + " stored key");
            }
            assertEquals(seed.nextKeyValue(), registry.nextKeyValue(),
                    "iteration " + iteration + ": resolving only persisted engine ids must not advance"
                            + " the counter");

            // Now resolve genuinely new engine ids and confirm none of the minted keys collide with
            // anything the snapshot already claimed.
            int freshCalls = 1 + random.nextInt(20);
            for (int call = 0; call < freshCalls; call++) {
                long freshEngineId = engineIdNotIn(random, persistedEngineIds);
                ShipKey minted = registry.resolve(freshEngineId);
                assertTrue(!persistedKeys.contains(minted),
                        "iteration " + iteration + " call " + call + ": freshly minted key " + minted
                                + " collides with one already in the persisted snapshot");
                persistedEngineIds.add(freshEngineId);
            }
        }
    }

    private static ShipIdentitySnapshot randomNonEmptySnapshot(Random random) {
        int shipCount = 1 + random.nextInt(15);
        java.util.List<ShipIdentityRecord> ships = new java.util.ArrayList<>(shipCount);
        Set<Long> usedKeys = new HashSet<>();
        Set<Long> usedEngineIds = new HashSet<>();
        long highestKey = 0L;
        dev.voidcraft.model.space.DimensionKey overworld =
                new dev.voidcraft.model.space.DimensionKey("minecraft", "overworld");
        for (int i = 0; i < shipCount; i++) {
            long key;
            do {
                key = 1 + random.nextInt(1_000_000);
            } while (!usedKeys.add(key));
            long engineId;
            do {
                engineId = random.nextLong();
            } while (!usedEngineIds.add(engineId));
            highestKey = Math.max(highestKey, key);
            ships.add(new ShipIdentityRecord(new ShipKey(key), engineId, overworld));
        }
        return new ShipIdentitySnapshot(ships, highestKey + 1 + random.nextInt(5), 0L);
    }

    private static long engineIdNotIn(Random random, Set<Long> excluded) {
        long candidate;
        do {
            candidate = random.nextLong();
        } while (excluded.contains(candidate));
        return candidate;
    }
}
