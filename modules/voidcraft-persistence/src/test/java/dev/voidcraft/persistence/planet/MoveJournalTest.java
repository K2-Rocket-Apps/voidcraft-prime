package dev.voidcraft.persistence.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.hull.HullPose;
import dev.voidcraft.model.hull.RegionId;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.persistence.planet.MoveJournal.Chunk;
import dev.voidcraft.persistence.planet.MoveJournal.Move;
import dev.voidcraft.persistence.planet.MoveJournal.Stage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MoveJournalTest {

    private static final EngineWorld.Identity WORLD = new EngineWorld.Identity("a".repeat(32), 42, 0);
    private static final RegionId REGION = new RegionId("local", "home", "star", new SectorIndex(-2, 5, 8),
            new DimensionKey("voidcraft", "space"));
    private static final HullPose POSE = new HullPose(REGION, 0, -1, 7, 0, 0, 0, 1, 2, 4, 6, -0.5, 1, 3);
    private static final String HASH = "a4".repeat(32);

    private static Move move(long number, Stage stage) {
        return new Move(number, stage, Map.of(new ShipId(number, 2), POSE, new ShipId(number, 3), POSE),
                Map.of(new UUID(number, 7), POSE, new UUID(number, 8), POSE),
                List.of(new Chunk(REGION, 1, -2), new Chunk(REGION, 4, 8)),
                stage == Stage.INTENT ? Map.of() : Map.of("engine/hulls/first.dat", HASH, "region/r.1.0.mca", HASH));
    }

    @Test
    void severalTransfersCanBeOpenAndThePrototypeWillNotIgnoreThem() throws IOException {
        var moves = List.of(move(45, Stage.INTENT), move(49, Stage.ALL_SAFE), move(51, Stage.DONE));
        Bytes bytes = MoveJournal.encode(WORLD, moves);
        assertEquals(moves, MoveJournal.decode(bytes, WORLD));
        assertEquals(bytes, MoveJournal.encode(WORLD, MoveJournal.decode(bytes, WORLD)));
        assertThrows(IOException.class, () -> MoveJournal.requireEmpty(bytes, WORLD));
        assertThrows(PlanetJournalCodec.UnsupportedSchema.class, () -> new PlanetJournalCodec().decode(bytes));
        assertThrows(IllegalArgumentException.class,
                () -> MoveJournal.encode(WORLD, List.of(moves.get(0), moves.get(0))));
    }

    @Test
    void safeStagesNeedAHashForEachNamedFileAndCannotEscapeTheWorld() {
        Move intent = move(1, Stage.INTENT);
        for (var files : List.of(Map.<String, String>of(), Map.of("ship.dat", "?"), Map.of("../save", HASH),
                Map.of("a/../b", HASH), Map.of("C:/world", HASH), Map.of("\\\\server\\save", HASH))) {
            assertThrows(IllegalArgumentException.class, () -> new Move(1, Stage.ALL_SAFE, intent.ships(),
                    intent.people(), intent.chunks(), files));
        }
    }

    @Test
    void aliasesAndDeviceNamesCannotEnterAFileManifest() {
        Move one = move(1, Stage.INTENT);
        for (String name : List.of("CON.txt", "prn", "AUX.backup", "com1.sav", "lpT9.dat", "NUL .txt",
                "u?x", "a*b", "a|b", "a<b", "a>b", "x\\y", "a\tb", "a\"b")) {
            assertThrows(IllegalArgumentException.class, () -> new Move(1, Stage.ALL_SAFE, one.ships(),
                    one.people(), one.chunks(), Map.of("engine/" + name, HASH)), name);
        }
        assertThrows(IllegalArgumentException.class, () -> new Move(1, Stage.DONE, one.ships(), one.people(),
                one.chunks(), Map.of("region/r.1.0.mca", HASH, "REGION/R.1.0.MCA", "0".repeat(64))));
    }

    @Test
    void validChecksumCannotHideTwoNamesForTheSameFile() throws IOException {
        Move one = move(1, Stage.INTENT);
        var first = new Move(1, Stage.ALL_SAFE, one.ships(), one.people(), one.chunks(),
                Map.of("region/r.1.0.mca", HASH, "REGION/R.2.0.MCA", "0".repeat(64)));
        var file = MoveJournal.encode(WORLD, List.of(first));
        var payload = PlanetJournalCodec.unframe(PlanetJournalCodec.MAGIC, 2, file,
                PlanetJournalCodec.MAX_FILE_BYTES);
        var raw = payload.copy();
        int offset = new String(raw, java.nio.charset.StandardCharsets.ISO_8859_1).indexOf("R.2.0.MCA");
        raw[offset + 2] = '1';
        var changed = PlanetJournalCodec.frame(PlanetJournalCodec.MAGIC, 2, new Bytes(raw));
        var invalid = assertThrows(IllegalArgumentException.class, () -> MoveJournal.decode(changed, WORLD));
        assertEquals("invalid or repeated move file", invalid.getMessage());
    }

    @Test
    void recordsOwnTheirMapsAndChunks() {
        Move one = move(1, Stage.INTENT);
        var people = new HashMap<>(one.people());
        var chunks = new ArrayList<>(one.chunks());
        var copy = new Move(1, Stage.INTENT, one.ships(), people, chunks, Map.of());
        people.clear();
        chunks.clear();
        assertEquals(one, copy);
        assertThrows(UnsupportedOperationException.class, copy.people()::clear);
    }

    @Test
    void aValidChecksumCannotHideBadCountsOrAForeignIdentity() {
        var foreign = new EngineWorld.Identity("b".repeat(32), 42, 0);
        assertThrows(IOException.class, () -> MoveJournal.decode(MoveJournal.empty(WORLD), foreign));
        var bad = PlanetJournalCodec.frame(PlanetJournalCodec.MAGIC, 2, PlanetJournalCodec.write(out -> {
            PlanetJournalCodec.string(out, WORLD.world());
            out.writeInt(WORLD.block());
            out.writeInt(Integer.MAX_VALUE);
        }));
        assertThrows(IllegalArgumentException.class, () -> MoveJournal.decode(bad, WORLD));
    }

    @Test
    void aPersonOrShipCannotBeInTwoUnfinishedTransfers() throws IOException {
        var one = move(1, Stage.INTENT);
        var two = move(2, Stage.ALL_SAFE);
        var duplicateShip = new Move(2, Stage.ALL_SAFE, one.ships(), two.people(), two.chunks(), two.files());
        var duplicatePerson = new Move(2, Stage.ALL_SAFE, two.ships(), one.people(), two.chunks(), two.files());
        for (var conflict : List.of(duplicateShip, duplicatePerson)) {
            assertThrows(IllegalArgumentException.class, () -> MoveJournal.encode(WORLD, List.of(one, conflict)));
            var done = new Move(1, Stage.DONE, one.ships(), one.people(), one.chunks(), two.files());
            var bytes = MoveJournal.encode(WORLD, List.of(done, conflict));
            assertEquals(List.of(done, conflict), MoveJournal.decode(bytes, WORLD));
            var payload = PlanetJournalCodec.unframe(PlanetJournalCodec.MAGIC, 2, bytes,
                    PlanetJournalCodec.MAX_FILE_BYTES);
            // Keep the valid file list and checksum, but turn the completed transfer back into an open one.
            var changed = payload.copy();
            int stage = PlanetJournalCodec.write(out -> {
                PlanetJournalCodec.string(out, WORLD.world());
                out.writeInt(WORLD.block());
                out.writeInt(2);
                out.writeLong(1);
            }).size();
            changed[stage] = (byte) Stage.ALL_SAFE.ordinal();
            var overlapping = PlanetJournalCodec.frame(PlanetJournalCodec.MAGIC, 2, new Bytes(changed));
            assertThrows(IllegalArgumentException.class, () -> MoveJournal.decode(overlapping, WORLD));
        }
    }
}
