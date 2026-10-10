package dev.voidcraft.domain.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.Discovery;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0109 D9: a discovery is one player's, durable, never shared, and counted against the durable cap.
 */
class DiscoveryLedgerTest {

    private static final ActorKey A = new ActorKey(11);
    private static final ActorKey B = new ActorKey(12);
    private static final CelestialKey ION = new CelestialKey("voidcraft", "cradle_current");
    private static final CelestialKey OTHER = new CelestialKey("voidcraft", "other_current");

    private static DiscoveryLedger ledger(int capacity) {
        return new DiscoveryLedger(new RecordCap(capacity));
    }

    @Test
    @DisplayName("a pair is recorded once, remembered, and recording it again changes nothing")
    void recordedOnce() {
        DiscoveryLedger ledger = ledger(100);
        assertFalse(ledger.discovered(A, ION));
        long before = ledger.version();
        assertEquals(DiscoveryLedger.Outcome.RECORDED, ledger.record(A, ION));
        assertTrue(ledger.discovered(A, ION));
        assertEquals(before + 1, ledger.version());
        assertEquals(DiscoveryLedger.Outcome.ALREADY, ledger.record(A, ION));
        assertEquals(before + 1, ledger.version());
        assertEquals(1, ledger.size());
    }

    @Test
    @DisplayName("players are independent: what A found is not B's, and not another object")
    void perPlayer() {
        DiscoveryLedger ledger = ledger(100);
        ledger.record(A, ION);
        assertFalse(ledger.discovered(B, ION));
        assertFalse(ledger.discovered(A, OTHER));
        ledger.record(B, OTHER);
        assertEquals(List.of(ION), ledger.discoveriesOf(A));
        assertEquals(List.of(OTHER), ledger.discoveriesOf(B));
        assertEquals(List.of(), ledger.discoveriesOf(new ActorKey(99)));
    }

    @Test
    @DisplayName("a player's visibility version moves with their own discoveries only, and not on a restore")
    void visibilityVersion() {
        DiscoveryLedger ledger = ledger(100);
        assertEquals(0L, ledger.visibilityVersion(A));
        ledger.record(A, ION);
        long first = ledger.visibilityVersion(A);
        assertTrue(first > 0L);
        assertEquals(0L, ledger.visibilityVersion(B), "B found nothing");
        ledger.record(B, ION);
        assertEquals(first, ledger.visibilityVersion(A), "B's discovery is not A's change");
        ledger.record(A, ION);
        assertEquals(first, ledger.visibilityVersion(A), "a repeat is no change");
        ledger.record(A, OTHER);
        assertTrue(ledger.visibilityVersion(A) > first);
        DiscoveryLedger restored = ledger(100);
        restored.restore(ledger.snapshot());
        assertEquals(0L, restored.visibilityVersion(A), "a restore is not a discovery: nobody is owed a sky");
        assertTrue(restored.discovered(A, ION));
        assertTrue(restored.version() > 0L, "but the persisted state did change");
    }

    @Test
    @DisplayName("at the shared cap a new discovery is refused STATE_CAP, a known pair is still ALREADY, "
            + "and nothing is lost")
    void cap() {
        RecordCap cap = new RecordCap(3);
        AtomicInteger others = new AtomicInteger(1);
        cap.add(others::get);
        DiscoveryLedger ledger = new DiscoveryLedger(cap);
        assertEquals(DiscoveryLedger.Outcome.RECORDED, ledger.record(A, ION));
        assertEquals(DiscoveryLedger.Outcome.RECORDED, ledger.record(B, ION));
        assertEquals(DiscoveryLedger.Outcome.STATE_CAP, ledger.record(A, OTHER));
        assertFalse(ledger.discovered(A, OTHER));
        assertEquals(DiscoveryLedger.Outcome.ALREADY, ledger.record(A, ION), "a known pair needs no room");
        assertEquals(2, ledger.size());
        long visibility = ledger.visibilityVersion(A);
        ledger.record(A, OTHER);
        assertEquals(visibility, ledger.visibilityVersion(A), "a refused discovery is no change to what A may see");
        others.set(0);
        assertEquals(DiscoveryLedger.Outcome.RECORDED, ledger.record(A, OTHER), "room again, so it records");
    }

    @Test
    @DisplayName("a restore keeps every record even past the cap, and a repeated pair is refused")
    void restore() {
        DiscoveryLedger ledger = ledger(2);
        List<Discovery> saved = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            saved.add(new Discovery(new ActorKey(i), ION));
        }
        ledger.restore(saved);
        assertEquals(5, ledger.size());
        assertEquals(DiscoveryLedger.Outcome.STATE_CAP, ledger.record(new ActorKey(9), ION));
        assertThrows(IllegalArgumentException.class, () -> ledger(5).restore(
                List.of(new Discovery(A, ION), new Discovery(A, ION))));
    }

    @Test
    @DisplayName("the snapshot is sorted by player then key whatever order discoveries came in")
    void snapshotOrder() {
        List<Discovery> pairs = new ArrayList<>(List.of(new Discovery(B, OTHER), new Discovery(A, OTHER),
                new Discovery(B, ION), new Discovery(A, ION)));
        List<List<Discovery>> snapshots = new ArrayList<>();
        for (int round = 0; round < 6; round++) {
            Collections.shuffle(pairs, new java.util.Random(round));
            DiscoveryLedger ledger = ledger(100);
            pairs.forEach(pair -> ledger.record(pair.player(), pair.object()));
            snapshots.add(ledger.snapshot());
        }
        for (List<Discovery> snapshot : snapshots) {
            assertEquals(snapshots.get(0), snapshot);
        }
        assertEquals(List.of(new Discovery(A, ION), new Discovery(A, OTHER), new Discovery(B, ION),
                new Discovery(B, OTHER)), snapshots.get(0));
    }

    @Test
    @DisplayName("the snapshot is in the file's order whatever order records came in, and is the same instance until "
            + "a record changes (review I1: no sort, no copy, on the server thread)")
    void snapshotIsInOrderAndCached() {
        DiscoveryLedger ledger = ledger(100);
        CelestialKey beta = new CelestialKey("zeta", "b");
        CelestialKey alpha = new CelestialKey("alpha", "z");
        ledger.record(B, beta);
        ledger.record(A, ION);
        ledger.record(B, alpha);
        ledger.record(A, OTHER);
        List<Discovery> first = ledger.snapshot();
        assertEquals(List.of(new Discovery(A, ION), new Discovery(A, OTHER), new Discovery(B, alpha),
                new Discovery(B, beta)), first);
        assertTrue(first == ledger.snapshot(), "unchanged, the same immutable list comes back");
        ledger.record(A, ION);
        assertTrue(first == ledger.snapshot(), "a pair already known changes nothing");
        ledger.record(A, new CelestialKey("voidcraft", "third"));
        assertEquals(5, ledger.snapshot().size());
        assertFalse(first == ledger.snapshot());
        assertEquals(ledger.snapshot(), List.copyOf(ledger.snapshot()));
        DiscoveryLedger restored = ledger(100);
        restored.restore(new ArrayList<>(List.of(new Discovery(B, beta), new Discovery(A, OTHER))));
        assertEquals(List.of(new Discovery(A, OTHER), new Discovery(B, beta)), restored.snapshot());
        assertEquals(List.of(OTHER), restored.discoveriesOf(A));
    }
}
