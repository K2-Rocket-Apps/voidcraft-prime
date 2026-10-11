package dev.voidcraft.domain.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.content.ObjectState;
import dev.voidcraft.model.content.SpaceObject;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ObjectStateTableTest {

    private static final CelestialKey TYPE = new CelestialKey("voidcraft", "rock");

    private static CelestialKey key(String path) {
        return new CelestialKey("voidcraft", path);
    }

    private static SpaceObject object(String path, double x, double y, double z, long radius, long seed) {
        return new SpaceObject(key(path), TYPE, ContentClass.ASTEROID, new WorldPoint(x, y, z), radius, seed, 1);
    }

    @Test
    @DisplayName("beginning an object records the geometry it is begun with, unrealized and untouched")
    void begin() {
        ObjectStateTable table = new ObjectStateTable(new RecordCap(10));
        long before = table.version();
        ObjectState state = table.begin(object("rocks/g1/1.2.0", 100.5, 64.5, -300.5, 24, 77L));
        assertEquals(new ObjectState(key("rocks/g1/1.2.0"), false, false, 24, 77L, 100, 64, -301), state);
        assertEquals(Optional.of(state), table.get(key("rocks/g1/1.2.0")));
        assertEquals(1, table.size());
        assertEquals(before + 1, table.version());
    }

    @Test
    @DisplayName("a second begin for a key, and a begin at the cap, are refused")
    void beginRefusals() {
        ObjectStateTable table = new ObjectStateTable(new RecordCap(1));
        assertTrue(table.canCreate());
        table.begin(object("a/g1/0.0.0", 0.5, 0.5, 0.5, 5, 1L));
        assertFalse(table.canCreate());
        assertThrows(IllegalStateException.class, () -> table.begin(object("a/g1/0.0.0", 0.5, 0.5, 0.5, 5, 1L)));
        assertThrows(IllegalStateException.class, () -> table.begin(object("b/g1/0.0.0", 0.5, 0.5, 0.5, 5, 1L)));
    }

    @Test
    @DisplayName("completing and touching move the version once each, and doing either again moves nothing")
    void versions() {
        ObjectStateTable table = new ObjectStateTable(new RecordCap(10));
        CelestialKey key = key("a/g1/0.0.0");
        table.begin(object("a/g1/0.0.0", 0.5, 0.5, 0.5, 5, 1L));
        long v = table.version();
        assertTrue(table.complete(key));
        assertEquals(v + 1, table.version());
        assertFalse(table.complete(key));
        assertEquals(v + 1, table.version());
        assertTrue(table.touch(key));
        assertEquals(v + 2, table.version());
        assertFalse(table.touch(key));
        assertEquals(v + 2, table.version());
        assertTrue(table.get(key).orElseThrow().realized() && table.get(key).orElseThrow().modified());
        assertFalse(table.touch(key("absent")));
        assertThrows(IllegalStateException.class, () -> table.complete(key("absent")));
    }

    @Test
    @DisplayName("a restore keeps every record, even past the capacity and of a generation this build lacks")
    void restoreKeepsEverything() {
        ObjectStateTable table = new ObjectStateTable(new RecordCap(2));
        List<ObjectState> saved = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            saved.add(new ObjectState(key("rocks/g1/" + i + ".0.0"), true, false, 10, i, 0, 0, 0));
        }
        saved.add(new ObjectState(key("old/g99/1.1.0"), true, true, 10, 9L, 0, 0, 0));
        saved.add(new ObjectState(key("first_rock"), true, false, 24, 9L, 0, 0, 0));
        table.restore(saved);
        assertEquals(7, table.size());
        assertFalse(table.canCreate(), "past the cap, so a new realization defers");
        assertEquals(7, table.realized());
        assertEquals(1, table.unappliedGenerations(), "only the g99 record is for a generation this build lacks");
        assertEquals(7, table.snapshot().size());
        assertTrue(table.get(key("old/g99/1.1.0")).isPresent());
    }

    @Test
    @DisplayName("effective geometry is the record's when there is one, whatever the planner now says")
    void effective() {
        ObjectStateTable table = new ObjectStateTable(new RecordCap(10));
        SpaceObject planned = object("a/g1/0.0.0", 100.5, 200.5, 300.5, 30, 5L);
        assertSame(planned, table.effective(planned));
        table.begin(planned);
        SpaceObject edited = object("a/g1/0.0.0", 100.5, 90.5, 300.5, 12, 6L);
        SpaceObject effective = table.effective(edited);
        assertEquals(30, effective.radiusMetres());
        assertEquals(5L, effective.seed());
        assertEquals(new WorldPoint(100.5, 200.5, 300.5), effective.position());
        assertEquals(edited.key(), effective.key());
        assertEquals(edited.type(), effective.type());
        assertEquals(edited.generation(), effective.generation());
    }

    @Test
    @DisplayName("the snapshot is sorted by key, is not a live view, and cannot be changed")
    void snapshot() {
        ObjectStateTable table = new ObjectStateTable(new RecordCap(10));
        table.begin(object("b/g1/0.0.0", 0.5, 0.5, 0.5, 5, 1L));
        table.begin(object("a/g1/0.0.0", 0.5, 0.5, 0.5, 5, 1L));
        List<ObjectState> snapshot = table.snapshot();
        assertEquals(List.of("a/g1/0.0.0", "b/g1/0.0.0"), snapshot.stream().map(s -> s.key().path()).toList());
        table.complete(key("a/g1/0.0.0"));
        assertFalse(snapshot.get(0).realized(), "an earlier snapshot does not change");
        assertThrows(UnsupportedOperationException.class, () -> snapshot.add(snapshot.get(0)));
    }

    @Test
    @DisplayName("the snapshot is in the order of the keys' text however records were begun or restored, and "
            + "restoring two records for one key is refused (review I3)")
    void snapshotOrderAndDuplicates() {
        ObjectStateTable table = new ObjectStateTable(new RecordCap(100));
        for (String path : List.of("rocks/g1/10.0.0", "rocks/g1/9.0.0", "rocks/g1/-1.0.0", "a", "rocks-b/x")) {
            table.begin(object(path, 0.5, 0.5, 0.5, 5, 1L));
        }
        List<String> paths = table.snapshot().stream().map(s -> s.key().toString()).toList();
        List<String> sorted = new ArrayList<>(paths);
        sorted.sort(String::compareTo);
        assertEquals(sorted, paths);
        ObjectStateTable restored = new ObjectStateTable(new RecordCap(100));
        List<ObjectState> shuffled = new ArrayList<>(table.snapshot());
        java.util.Collections.reverse(shuffled);
        restored.restore(shuffled);
        assertEquals(table.snapshot(), restored.snapshot());
        ObjectState one = table.snapshot().get(0);
        assertThrows(IllegalArgumentException.class,
                () -> new ObjectStateTable(new RecordCap(10)).restore(List.of(one, one)));
    }

    @Test
    @DisplayName("the snapshot of 65,536 records costs the server thread a few milliseconds, not the tens a sort "
            + "by key text did (review I3: 54 ms before, best of 12; the bound has ten times the headroom)")
    void snapshotIsCheap() {
        ObjectStateTable table = new ObjectStateTable(new RecordCap(65_536));
        List<ObjectState> saved = new ArrayList<>();
        for (int i = 0; i < 65_536; i++) {
            saved.add(new ObjectState(key("cradle_rocks/g1/" + (i % 500) + "." + (i / 500) + "." + (i % 2)), true,
                    false, 20, i, i, 100, i));
        }
        table.restore(saved);
        double best = Double.MAX_VALUE;
        for (int round = 0; round < 9; round++) {
            long started = System.nanoTime();
            List<ObjectState> snapshot = table.snapshot();
            best = Math.min(best, (System.nanoTime() - started) / 1e6);
            assertEquals(65_536, snapshot.size());
        }
        assertTrue(best < 25.0, "best of 9 took " + best + " ms");
    }

    @Test
    @DisplayName("the capacity can change, as a reload may change it, and a lower one never drops a record")
    void capacityChanges() {
        ObjectStateTable table = new ObjectStateTable(new RecordCap(5));
        for (int i = 0; i < 4; i++) {
            table.begin(object("r/g1/" + i + ".0.0", 0.5, 0.5, 0.5, 5, 1L));
        }
        table.setCapacity(2);
        assertEquals(4, table.size());
        assertFalse(table.canCreate());
        assertEquals(2, table.capacity());
        table.setCapacity(10);
        assertTrue(table.canCreate());
        assertThrows(IllegalArgumentException.class, () -> table.setCapacity(0));
    }

    @Test
    @DisplayName("a table sharing a cap with other records admits only what room is left, and the plain constructor "
            + "is unchanged")
    void sharedCap() {
        RecordCap cap = new RecordCap(3);
        cap.add(() -> 2);
        ObjectStateTable table = new ObjectStateTable(cap);
        assertTrue(table.canCreate(), "one slot is left");
        table.begin(object("a/g1/0.0.0", 0.5, 0.5, 0.5, 5, 1L));
        assertFalse(table.canCreate(), "the other holder's two records and this one fill the cap");
        assertThrows(IllegalStateException.class, () -> table.begin(object("b/g1/0.0.0", 0.5, 0.5, 0.5, 5, 1L)));
        assertEquals(3, table.capacity());
        table.setCapacity(5);
        assertEquals(5, cap.capacity(), "the table's capacity is the shared cap's");
        assertTrue(table.canCreate());
        ObjectStateTable alone = new ObjectStateTable(new RecordCap(2));
        alone.begin(object("a/g1/0.0.0", 0.5, 0.5, 0.5, 5, 1L));
        assertTrue(alone.canCreate());
        alone.begin(object("b/g1/0.0.0", 0.5, 0.5, 0.5, 5, 1L));
        assertFalse(alone.canCreate());
    }

    @Test
    @DisplayName("at the default cap of 65,536 records a snapshot, which runs on the server thread, stays a linear "
            + "copy: under a tenth of a second where slice 4 measured about two milliseconds")
    void snapshotAtTheCapStaysLinear() {
        int cap = 65_536;
        ObjectStateTable table = new ObjectStateTable(new RecordCap(cap));
        List<ObjectState> records = new ArrayList<>(cap);
        for (int i = 0; i < cap; i++) {
            records.add(new ObjectState(key("rocks/g1/" + (i / 4_096) + "." + (i % 4_096) + ".0"), true, false, 8,
                    i, i, 100, i));
        }
        table.restore(records);
        long best = Long.MAX_VALUE;
        for (int run = 0; run < 8; run++) {
            long start = System.nanoTime();
            int copied = table.snapshot().size();
            long took = System.nanoTime() - start;
            assertEquals(cap, copied);
            if (run >= 3) {
                best = Math.min(best, took);
            }
        }
        // A bound that catches the regression it names, not a micro-timing: the linear copy takes 0.5 to 2 ms for
        // 65,536 records and a sort by key text took 54 ms, so 25 ms (the best of five runs) sits between them.
        assertTrue(best < 25_000_000L, "the best snapshot of " + cap + " records took " + best / 1_000_000 + " ms");
    }
}
