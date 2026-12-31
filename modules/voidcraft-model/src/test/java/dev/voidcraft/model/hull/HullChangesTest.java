package dev.voidcraft.model.hull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class HullChangesTest {

    private final ShipId ship = new ShipId(3, 9);
    private final CellBox cell = new CellBox(12_582_912, 1280, 12_582_912, 12_582_912, 1280, 12_582_912);
    private final FrozenSection fixed = section(1, 1);

    private FrozenSection section(int number, int version) {
        int[] states = new int[4096];
        states[9] = version;
        return new FrozenSection(number, version, states, new byte[4096], Map.of());
    }

    private HullView view(int version) {
        return new HullView(ship, 14, 1, version, version, cell, Map.of(1, fixed, 2, section(2, version)));
    }

    private CellChange edit(int version) {
        return new CellChange(2, (short) 9, (byte) 1, version, (byte) 0, (byte) 1);
    }

    @Test
    void frozenViewsKeepTheirSectionsAndCheckAddresses() {
        var sections = new HashMap<>(view(1).sections());
        var original = new HullView(ship, 14, 1, 1, 1, cell, sections);
        sections.clear();
        assertSame(fixed, original.sections().get(1));
        assertThrows(UnsupportedOperationException.class, () -> original.sections().clear());
        assertThrows(IllegalArgumentException.class, () -> new HullView(ship, 14, 1, 1, 1, cell, Map.of(0, fixed)));
        assertThrows(IllegalArgumentException.class, () -> new CellChange(0, (short) 4096, (byte) 1, 0,
                (byte) 0, (byte) 0));
        assertThrows(IllegalArgumentException.class, () -> new CellBox(0, 0, 0, 0, 0, 0));
    }

    @Test
    void changesRetainStepOrderAndDropUnchangedSections() {
        var history = new HullChanges(2);
        history.install(view(41));
        var edits = new ArrayList<>(List.of(edit(42)));
        history.publish(view(42), edits);
        edits.clear();
        history.publish(view(43), List.of(edit(43)));
        var result = history.since(ship, 41);
        assertEquals(HullChanges.Status.COMPLETE, result.status());
        assertEquals(43, result.toVersion());
        assertEquals(List.of(edit(42), edit(43)), result.cells());
        assertEquals(Map.of(2, section(2, 43)), result.sections());
        assertThrows(UnsupportedOperationException.class, () -> result.cells().clear());
        assertThrows(UnsupportedOperationException.class, () -> result.sections().clear());
        assertTrue(history.since(ship, 43).cells().isEmpty());
    }

    @Test
    void aMissNeverLooksLikeAPartialSuccess() {
        var history = new HullChanges(1);
        history.install(view(41));
        history.publish(view(42), List.of(edit(42)));
        history.publish(view(43), List.of(edit(43)));
        for (int version : List.of(0, 41, 44)) {
            var result = history.since(ship, version);
            assertEquals(HullChanges.Status.READ_AGAIN, result.status());
            assertTrue(result.cells().isEmpty());
            assertTrue(result.sections().isEmpty());
        }
        assertEquals(HullChanges.Status.READ_AGAIN, history.since(new ShipId(4, 1), 42).status());
        assertThrows(IllegalArgumentException.class, () -> history.publish(view(45), List.of(edit(45))));
        assertEquals(43, history.since(ship, 42).toVersion());
        history.remove(ship);
        history.install(view(45));
        assertEquals(HullChanges.Status.READ_AGAIN, history.since(ship, 43).status());
    }

    @Test
    void deletingAndReplacingASectionRebuildsTheLastVersion() {
        var history = new HullChanges(2);
        history.install(view(1));
        history.publish(new HullView(ship, 14, 1, 2, 2, cell, Map.of(1, fixed)),
                List.of(new CellChange(2, (short) 9, (byte) 2, 0, (byte) 255, (byte) 1)));
        assertTrue(history.since(ship, 1).removed().contains(2));
        history.publish(view(3), List.of(edit(3)));
        var result = history.since(ship, 1);
        assertTrue(result.removed().isEmpty());
        assertEquals(view(3).sections().get(2), result.sections().get(2));
    }

    @Test
    void twoReadersSeeCoherentVersionsDuringTenThousandEdits() {
        var history = new HullChanges(4);
        history.install(view(1));
        Runnable read = () -> {
            int from = 1;
            while (from < 10001) {
                var result = history.since(ship, from);
                if (result.status() == HullChanges.Status.READ_AGAIN) {
                    from = history.current(ship).orElseThrow().hullVersion();
                } else if (result.toVersion() != from) {
                    assertEquals(result.toVersion() - from, result.cells().size());
                    assertEquals(result.toVersion(), result.sections().get(2).stateId(9));
                    assertEquals(result.toVersion(), result.cells().get(result.cells().size() - 1).stateId());
                    from = result.toVersion();
                } else {
                    Thread.yield();
                }
            }
        };
        var one = CompletableFuture.runAsync(read);
        var two = CompletableFuture.runAsync(read);
        for (int i = 2; i <= 10001; i++) {
            history.publish(view(i), List.of(edit(i)));
        }
        CompletableFuture.allOf(one, two).join();
    }
}
