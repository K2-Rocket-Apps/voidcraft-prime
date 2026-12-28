package dev.voidcraft.persistence.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.warp.WarpJournal;
import dev.voidcraft.domain.warp.WarpLeg;
import dev.voidcraft.domain.warp.WarpRecord;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Issue #43, ADR-0171 D5: warp.dat round-trips, refuses what it cannot read, and acknowledges what is on disk. */
class WarpStoreTest {

    private static final ShipKey SHIP = new ShipKey(11);
    private static final WarpLeg LEG = new WarpLeg(new CelestialKey("voidcraft", "lane/sol-centauri"),
            new CelestialKey("voidcraft", "sol"), new CelestialKey("voidcraft", "centauri"), 77L, 4.13e16, 120, "Sol",
            "Alpha Centauri");

    static WarpSaveCodec.Saved sample() {
        WarpRecord transit = new WarpRecord(SHIP, State.TRANSIT, 3, 900, Optional.of(LEG), 0, 160_000, 152_800,
                412_000, true, 900, 2_622, 360, DropCause.NONE, Refusal.NONE, 4, Optional.of(LEG.resumedAt(500)));
        WarpJournal journal = new WarpJournal(SHIP, 3, WarpJournal.Stage.IN_CORRIDOR, 17,
                Optional.of(new WorldPoint(6_000_000.5, 128, 6_020_000.5)), 5);
        WarpRecord idle = WarpRecord.idle(new ShipKey(12));
        return new WarpSaveCodec.Saved(1_234_567L, List.of(new WarpSaveCodec.ShipEntry(transit, journal),
                new WarpSaveCodec.ShipEntry(idle, WarpJournal.none(new ShipKey(12)))),
                List.of(new WarpJournal.CrewRecord(new UUID(1, 2), SHIP, 1.5, 2, -3.25, 5)));
    }

    @Test
    void everyFieldRoundTrips() {
        WarpSaveCodec.Saved saved = sample();
        byte[] bytes = WarpSaveCodec.encode(saved);
        assertEquals(saved, WarpSaveCodec.decode(bytes));
        assertArrayEquals(bytes, WarpSaveCodec.encode(WarpSaveCodec.decode(bytes)), "encoding is deterministic");
    }

    /** ADR-0171 Amendment 5: an emergency warp charging when the server stopped is still one after the restart. */
    @Test
    void anAuthorisedEmergencyRoundTrips() {
        WarpRecord charging = new WarpRecord(SHIP, State.CHARGING, 3, 900, Optional.of(LEG), 4_000, 4_000, 0,
                12_000, false, 0, 0, 0, DropCause.NONE, Refusal.NONE, 0, Optional.empty(), true,
                dev.voidcraft.model.warp.Warp.Kind.TRANSWARP);
        WarpSaveCodec.Saved saved = new WarpSaveCodec.Saved(9L, List.of(new WarpSaveCodec.ShipEntry(charging,
                WarpJournal.none(SHIP))), List.of());
        WarpSaveCodec.Saved read = WarpSaveCodec.decode(WarpSaveCodec.encode(saved));
        assertEquals(saved, read);
        assertTrue(read.ships().get(0).record().emergency());
        assertEquals(dev.voidcraft.model.warp.Warp.Kind.TRANSWARP, read.ships().get(0).record().kind());
        assertEquals(dev.voidcraft.model.warp.Warp.Kind.NORMAL, read.ships().get(0).record().way(),
                "an emergency warp is an ordinary one, whatever was chosen");
        assertTrue(!sample().ships().get(0).record().emergency(), "the compatibility constructor is ordinary");
    }

    /** Files written before the override (schema 1) and before the ways of going (schema 2) read as ordinary warps. */
    @Test
    void olderFilesReadAsOrdinaryWarps() throws Exception {
        older(1, 9);
        older(2, 8);
    }

    private void older(int schema, int missing) throws Exception {
        WarpSaveCodec.Saved saved = sample();
        byte[] v2 = WarpSaveCodec.encode(saved);
        // Each older schema lacks the end of each ship's record: the way's name (8 bytes), and before it the flag.
        java.lang.reflect.Method write = WarpSaveCodec.class.getDeclaredMethod("writeRecord",
                java.io.DataOutputStream.class, WarpRecord.class);
        write.setAccessible(true);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        java.io.ByteArrayOutputStream journals = new java.io.ByteArrayOutputStream();
        java.lang.reflect.Method writeJournal = WarpSaveCodec.class.getDeclaredMethod("writeJournal",
                java.io.DataOutputStream.class, WarpJournal.class);
        writeJournal.setAccessible(true);
        out.write(v2, 0, 20);
        int at = 20;
        for (WarpSaveCodec.ShipEntry entry : saved.ships()) {
            java.io.ByteArrayOutputStream record = new java.io.ByteArrayOutputStream();
            write.invoke(null, new java.io.DataOutputStream(record), entry.record());
            record.flush();
            byte[] r = record.toByteArray();
            out.write(r, 0, r.length - missing);
            journals.reset();
            java.io.DataOutputStream j = new java.io.DataOutputStream(journals);
            writeJournal.invoke(null, j, entry.journal());
            j.flush();
            byte[] jb = journals.toByteArray();
            out.write(jb);
            at += r.length + jb.length;
        }
        out.write(v2, at, v2.length - at);
        byte[] v1 = out.toByteArray();
        ByteBuffer.wrap(v1).putInt(4, schema);
        assertEquals(v2.length - (long) missing * saved.ships().size(), v1.length);
        assertEquals(saved, WarpSaveCodec.decode(v1));
    }

    @Test
    void aNewerSchemaIsRefusedAndAnythingElseUnreadableIsCorrupt() {
        byte[] bytes = WarpSaveCodec.encode(sample());
        ByteBuffer.wrap(bytes).putInt(4, WarpSaveCodec.SCHEMA + 1);
        assertThrows(WarpSaveCodec.NewerSchemaException.class, () -> WarpSaveCodec.decode(bytes));
        byte[] good = WarpSaveCodec.encode(sample());
        assertThrows(IllegalArgumentException.class,
                () -> WarpSaveCodec.decode(java.util.Arrays.copyOf(good, good.length - 3)));
        byte[] magic = WarpSaveCodec.encode(sample());
        magic[0] = 0;
        assertThrows(IllegalArgumentException.class, () -> WarpSaveCodec.decode(magic));
    }

    @Test
    void theStoreAcknowledgesAGenerationOnlyOnceItIsOnDisk(@TempDir Path dir) throws Exception {
        FileWarpStore store = new FileWarpStore(dir);
        assertEquals(FileWarpStore.Outcome.ABSENT, store.load().outcome());
        assertEquals(0, store.acknowledged());
        store.save(WarpSaveCodec.encode(sample()), 7);
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (store.acknowledged() < 7 && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertEquals(7, store.acknowledged());
        assertEquals(sample(), WarpSaveCodec.decode(Files.readAllBytes(dir.resolve(FileWarpStore.FILE))));
        store.close();
        FileWarpStore reopened = new FileWarpStore(dir);
        assertEquals(sample(), reopened.load().saved().orElseThrow());
        reopened.close();
    }

    @Test
    void aNewerFileIsLeftByteForByteAndNothingIsSaved(@TempDir Path dir) throws Exception {
        byte[] newer = WarpSaveCodec.encode(sample());
        ByteBuffer.wrap(newer).putInt(4, 99);
        Files.write(dir.resolve(FileWarpStore.FILE), newer);
        FileWarpStore store = new FileWarpStore(dir);
        assertEquals(FileWarpStore.Outcome.NEWER_SCHEMA_KEPT, store.load().outcome());
        assertTrue(store.savesRefused());
        store.save(WarpSaveCodec.encode(sample()), 1);
        store.close();
        assertArrayEquals(newer, Files.readAllBytes(dir.resolve(FileWarpStore.FILE)));
    }

    @Test
    void anUnreadableFileIsSetAside(@TempDir Path dir) throws Exception {
        Files.write(dir.resolve(FileWarpStore.FILE), new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9});
        FileWarpStore store = new FileWarpStore(dir);
        assertEquals(FileWarpStore.Outcome.SET_ASIDE, store.load().outcome());
        assertTrue(Files.exists(dir.resolve(FileWarpStore.FILE + ".unreadable")));
        store.close();
    }
}
