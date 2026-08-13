package dev.voidcraft.persistence.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Property tests for {@link ShipIdentityCodec}, run over randomised input rather than hand-picked
 * cases.
 *
 * <p>Issue #8's own required tests ask for "property/fuzz tests for IDs and schema validation". No
 * fuzzing framework is on this repository's classpath — adding one is a dependency change subject to
 * CONTRIBUTING.md's own policy, not something this issue's scope covers — so this hand-rolls the
 * pattern ADR-0003 Decision D8 already uses for fixture generation: deterministic from a declared
 * seed, so a failure is reproducible rather than a flake nobody can chase down.
 *
 * <p>Two properties, over many random snapshots: encoding then decoding is the identity function, and
 * decoding never succeeds on bytes that were not produced by encoding a valid snapshot — it either
 * reproduces the original exactly or throws one of the two named exceptions, never a third thing and
 * never a silently different snapshot.
 */
class ShipIdentityCodecFuzzTest {

    /** Declared, not left to the JVM's default: a failure here must be reproducible on any machine. */
    private static final long SEED = 20260813L;
    private static final int ITERATIONS = 500;
    private static final int MAX_SHIPS_PER_SNAPSHOT = 12;

    private static final List<String> NAMESPACES = List.of("minecraft", "voidcraft", "a");
    private static final List<String> PATHS = List.of("overworld", "the_nether", "the_end", "x");

    @Test
    @DisplayName("encoding then decoding a random valid snapshot always reproduces it exactly")
    void randomSnapshotsRoundTrip() {
        Random random = new Random(SEED);
        ShipIdentityCodec codec = new ShipIdentityCodec();
        for (int iteration = 0; iteration < ITERATIONS; iteration++) {
            ShipIdentitySnapshot snapshot = randomSnapshot(random);
            byte[] encoded = codec.encode(snapshot);
            ShipIdentitySnapshot decoded;
            try {
                decoded = codec.decode(encoded);
            } catch (RuntimeException e) {
                fail("iteration " + iteration + " failed to round-trip " + snapshot, e);
                return;
            }
            assertEquals(snapshot, decoded, "iteration " + iteration + " did not round-trip");
        }
    }

    @Test
    @DisplayName("random byte corruption of a valid encoding never decodes to a different snapshot"
            + " than the one encoded — it always either reproduces it exactly or refuses")
    void randomCorruptionNeverSilentlyDecodesWrong() {
        Random random = new Random(SEED + 1);
        ShipIdentityCodec codec = new ShipIdentityCodec();
        int refusals = 0;
        for (int iteration = 0; iteration < ITERATIONS; iteration++) {
            ShipIdentitySnapshot snapshot = randomSnapshot(random);
            byte[] encoded = codec.encode(snapshot);
            byte[] corrupted = encoded.clone();
            int flips = 1 + random.nextInt(3);
            for (int flip = 0; flip < flips; flip++) {
                corrupted[random.nextInt(corrupted.length)] ^= (byte) (1 + random.nextInt(255));
            }
            try {
                ShipIdentitySnapshot decoded = codec.decode(corrupted);
                // A flipped byte can coincidentally reconstruct the original checksum-and-content
                // pairing only astronomically rarely; if it ever does, the only acceptable outcome is
                // that it decoded to the SAME snapshot the checksum actually covers.
                assertEquals(snapshot, decoded,
                        "iteration " + iteration + " decoded corrupted bytes to a DIFFERENT snapshot"
                                + " than the one that was corrupted, rather than refusing");
            } catch (CorruptShipIdentityDataException | UnsupportedSchemaVersionException expected) {
                refusals++;
            }
        }
        // Anti-vacuity: if corruption never actually landed anywhere the checksum or version field
        // would catch it, this test would pass having proven nothing about the refusal path.
        org.junit.jupiter.api.Assertions.assertTrue(refusals > ITERATIONS / 2,
                "expected most random corruptions to be refused; only " + refusals + "/" + ITERATIONS
                        + " were");
    }

    @Test
    @DisplayName("decoding entirely random bytes never throws anything other than the two named"
            + " refusal exceptions")
    void randomBytesNeverThrowAnUnexpectedException() {
        Random random = new Random(SEED + 2);
        ShipIdentityCodec codec = new ShipIdentityCodec();
        for (int iteration = 0; iteration < ITERATIONS; iteration++) {
            byte[] garbage = new byte[random.nextInt(200)];
            random.nextBytes(garbage);
            try {
                codec.decode(garbage);
                // A random byte array decoding cleanly would mean the checksum collided by chance,
                // which at 2^-64 odds across 500 iterations essentially never happens; if it does,
                // there is nothing further to assert — an accidentally valid snapshot is still valid.
            } catch (CorruptShipIdentityDataException | UnsupportedSchemaVersionException expected) {
                // The only acceptable refusals.
            } catch (RuntimeException unexpected) {
                fail("iteration " + iteration + " threw an undeclared exception on random bytes: "
                        + unexpected, unexpected);
            }
        }
    }

    private static ShipIdentitySnapshot randomSnapshot(Random random) {
        int shipCount = random.nextInt(MAX_SHIPS_PER_SNAPSHOT + 1);
        List<ShipIdentityRecord> ships = new ArrayList<>(shipCount);
        Set<Long> usedKeys = new HashSet<>();
        Set<Long> usedEngineIds = new HashSet<>();
        long highestKey = 0L;
        for (int i = 0; i < shipCount; i++) {
            long key = uniqueRandomLong(random, usedKeys, true);
            long engineId = uniqueRandomLong(random, usedEngineIds, false);
            highestKey = Math.max(highestKey, key);
            ships.add(new ShipIdentityRecord(
                    new ShipKey(key),
                    engineId,
                    new DimensionKey(
                            NAMESPACES.get(random.nextInt(NAMESPACES.size())),
                            PATHS.get(random.nextInt(PATHS.size())))));
        }
        long nextKeyValue = highestKey + 1 + random.nextInt(5);
        long admissionCursor = random.nextInt(1000);
        return new ShipIdentitySnapshot(ships, nextKeyValue, admissionCursor);
    }

    /** A random value guaranteed not to collide with one already used in this snapshot. */
    private static long uniqueRandomLong(Random random, Set<Long> used, boolean positiveOnly) {
        long value;
        do {
            value = positiveOnly ? 1L + Math.abs(random.nextLong() % 1_000_000L) : random.nextLong();
        } while (!used.add(value));
        return value;
    }
}
