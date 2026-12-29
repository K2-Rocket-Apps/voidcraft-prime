package dev.voidcraft.persistence.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.warp.BubbleSlots;
import dev.voidcraft.domain.warp.WarpJournal;
import dev.voidcraft.domain.warp.WarpLeg;
import dev.voidcraft.domain.warp.WarpRecord;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Kind;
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

    /**
     * Files written before the override (schema 1) and before the ways of going (schema 2) read as ordinary warps, and
     * every file before ADR-0185 (schema 3) at her top factor with no core captured.
     */
    @Test
    void olderFilesReadAsOrdinaryWarps() throws Exception {
        older(sample(), 1, 11 + 1);
        older(sample(), 2, 10 + 1);
        older(sample(), 3, 2 + 1);
    }

    /** ADR-0187: every file before the chase (schema 4) reads as no ship a guest, and no join in hand. */
    @Test
    void schemaFourReadsAsNoSharedBubble() throws Exception {
        WarpSaveCodec.Saved read = older(sample(), 4, 1);
        for (WarpSaveCodec.ShipEntry entry : read.ships()) {
            assertEquals(Optional.empty(), entry.record().bubble());
            assertEquals(Optional.empty(), entry.journal().joining());
        }
    }

    /** ADR-0187: a guest in her host's bubble, and one whose join is journalled, survive a restart exactly. */
    @Test
    void schemaFiveRoundTripsAGuest() {
        WarpRecord.Bubble bubble = new WarpRecord.Bubble(new ShipKey(40), 6, BubbleSlots.Side.BELOW, 2, -135.5, -455,
                12.25);
        WarpRecord guest = new WarpRecord(SHIP, State.TRANSIT, 3, 900, Optional.of(LEG), 0, 160_000, 152_800,
                412_000, true, 900, 2_622, 360, DropCause.NONE, Refusal.NONE, 4, Optional.empty(), false,
                Kind.NORMAL, 7, Optional.empty(), Optional.of(bubble));
        WarpJournal inBubble = new WarpJournal(SHIP, 3, WarpJournal.Stage.IN_CORRIDOR, 17,
                Optional.of(new WorldPoint(6_000_000.5, 128, 6_020_000.5)), 5);
        WarpJournal joining = new WarpJournal(new ShipKey(13), 2, WarpJournal.Stage.JOIN_INTENT, 4,
                Optional.of(new WorldPoint(5_620_135.5, -326.5, 5_600_000.5)), 9, Optional.of(bubble));
        WarpRecord chaser = new WarpRecord(new ShipKey(13), State.TRANSIT, 2, 950, Optional.of(LEG), 0, 1, 1, 0,
                true, 950, 1_000, 200, DropCause.NONE, Refusal.NONE, 0, Optional.empty());
        WarpSaveCodec.Saved saved = new WarpSaveCodec.Saved(77L, List.of(new WarpSaveCodec.ShipEntry(guest, inBubble),
                new WarpSaveCodec.ShipEntry(chaser, joining)), List.of());
        byte[] bytes = WarpSaveCodec.encode(saved);
        assertEquals(saved, WarpSaveCodec.decode(bytes));
        assertArrayEquals(bytes, WarpSaveCodec.encode(WarpSaveCodec.decode(bytes)), "encoding is deterministic");
        assertEquals(5, WarpSaveCodec.SCHEMA);
    }

    /** ADR-0185: a #1067 file holding a transwarp in transit reads at her top factor, with no core to lose. */
    @Test
    void schemaThreeFileLoadsAsTopFactorAndNoCore() throws Exception {
        WarpRecord transwarp = new WarpRecord(SHIP, State.TRANSIT, 3, 900, Optional.of(LEG), 0, 160_000, 152_800,
                412_000, true, 900, 2_622, 360, DropCause.NONE, Refusal.NONE, 4, Optional.empty(), false,
                Kind.TRANSWARP);
        WarpSaveCodec.Saved saved = new WarpSaveCodec.Saved(5L, List.of(new WarpSaveCodec.ShipEntry(transwarp,
                WarpJournal.none(SHIP))), List.of());
        WarpRecord read = older(saved, 3, 2 + 1).ships().get(0).record();
        assertEquals(Kind.TRANSWARP, read.kind());
        assertEquals(0, read.factor(), "her top");
        assertEquals(Optional.empty(), read.coreAtArm(), "no core, so none to lose in transit");
    }

    /** ADR-0185: schema 4 keeps the factor and the core this attempt was armed with. */
    @Test
    void theFactorAndTheCoreAtArmRoundTrip() {
        for (ComponentGrade grade : ComponentGrade.values()) {
            WarpRecord armed = new WarpRecord(SHIP, State.CHARGING, 3, 900, Optional.of(LEG), 4_000,
                    4_000, 0, 12_000, false, 0, 0, 0, DropCause.NONE, Refusal.NONE, 0, Optional.empty(), false,
                    Kind.RIPTIDE, 1 + grade.ordinal(), Optional.of(grade));
            WarpSaveCodec.Saved saved = new WarpSaveCodec.Saved(9L, List.of(new WarpSaveCodec.ShipEntry(armed,
                    WarpJournal.none(SHIP))), List.of());
            assertEquals(saved, WarpSaveCodec.decode(WarpSaveCodec.encode(saved)), grade.name());
        }
    }

    /** A name this build does not know (a drive from a later build, or an edited file) is unreadable, not a crash. */
    @Test
    void unknownKindNameIsRefusedNotThrown(@TempDir Path dir) throws Exception {
        WarpRecord riptide = new WarpRecord(SHIP, State.IDLE, 3, 0, Optional.empty(), 0, 0, 0, 0, false, 0, 0, 0,
                DropCause.NONE, Refusal.NONE, 0, Optional.empty(), false, Kind.RIPTIDE);
        byte[] bytes = WarpSaveCodec.encode(new WarpSaveCodec.Saved(1L, List.of(new WarpSaveCodec.ShipEntry(riptide,
                WarpJournal.none(SHIP))), List.of()));
        // "RIPTIDE" and "SLIPWAY" are the same length, so only the name changes.
        byte[] renamed = new String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1)
                .replace("RIPTIDE", "SLIPWAY").getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        assertEquals(bytes.length, renamed.length);
        assertThrows(IllegalArgumentException.class, () -> WarpSaveCodec.decode(renamed));
        Files.write(dir.resolve(FileWarpStore.FILE), renamed);
        FileWarpStore store = new FileWarpStore(dir);
        assertEquals(FileWarpStore.Outcome.SET_ASIDE, store.load().outcome());
        assertArrayEquals(renamed, Files.readAllBytes(dir.resolve(FileWarpStore.FILE + ".unreadable")),
                "set aside byte for byte");
        store.close();
    }

    /** A file from the next schema is kept as it is and never written over. */
    @Test
    void aNewerSchemaFileIsKeptByteForByte(@TempDir Path dir) throws Exception {
        byte[] newer = WarpSaveCodec.encode(sample());
        ByteBuffer.wrap(newer).putInt(4, WarpSaveCodec.SCHEMA + 1);
        Files.write(dir.resolve(FileWarpStore.FILE), newer);
        FileWarpStore store = new FileWarpStore(dir);
        assertEquals(FileWarpStore.Outcome.NEWER_SCHEMA_KEPT, store.load().outcome());
        store.save(WarpSaveCodec.encode(sample()), 1);
        store.close();
        assertArrayEquals(newer, Files.readAllBytes(dir.resolve(FileWarpStore.FILE)));
    }

    private WarpSaveCodec.Saved older(WarpSaveCodec.Saved saved, int schema, int missing) throws Exception {
        byte[] v2 = WarpSaveCodec.encode(saved);
        // Each older schema lacks the end of each ship's record: the factor and the core (2 bytes), before them the
        // way's name (8 bytes for NORMAL), and before it the emergency flag.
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
            // Before the chase (schema 5) a journal ended at its move generation, without the join's flag.
            int journalMissing = schema < 5 ? 1 : 0;
            out.write(jb, 0, jb.length - journalMissing);
            at += r.length + jb.length;
        }
        out.write(v2, at, v2.length - at);
        byte[] v1 = out.toByteArray();
        ByteBuffer.wrap(v1).putInt(4, schema);
        assertEquals(v2.length - (long) (missing + (schema < 5 ? 1 : 0)) * saved.ships().size(), v1.length);
        WarpSaveCodec.Saved read = WarpSaveCodec.decode(v1);
        assertEquals(saved, read);
        return read;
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
