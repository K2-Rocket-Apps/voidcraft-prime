package dev.voidcraft.bootstrap.planet;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.planet.PlanetTransfer.JournalState;
import dev.voidcraft.model.planet.PlanetTransfer.Outcome;
import dev.voidcraft.model.planet.PlanetTransfer.Receipt;
import dev.voidcraft.model.planet.PlanetTransfer.Record;
import dev.voidcraft.model.planet.PlanetTransfer.Stage;
import dev.voidcraft.model.planet.PlanetTransfer.Manifest;
import dev.voidcraft.model.planet.PlanetTransfer.Request;
import dev.voidcraft.model.planet.PlanetTransfer.Direction;
import dev.voidcraft.model.planet.PlanetBinding;
import dev.voidcraft.model.planet.PlanetAddress;
import dev.voidcraft.model.planet.CubeFace;
import dev.voidcraft.model.planet.PlanetFrames.Motion;
import dev.voidcraft.model.planet.PlanetFrames.SurfaceMotion;
import dev.voidcraft.model.planet.PlanetFrames.VelocityPolicy;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.persistence.planet.PlanetJournalCodec;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlanetRecoveryGuardTest {
    private static final UUID JOURNAL = new UUID(39, 1);

    @Test
    void anUnresolvedTransferOpensForLiveRecoveryButAQuarantineKeepsTheSaveClosed(@TempDir Path root)
            throws Exception {
        assertDoesNotThrow(() -> PlanetRecoveryGuard.requireSafeStartup(root));
        var state = new JournalState(JOURNAL, 1, 1, 0, 1,
                Optional.of(new Record(manifest(), Stage.INTENT_DURABLE, true, 1)), List.of());
        byte[] bytes = new PlanetJournalCodec().encode(state).copy();
        Path file = journal(root, bytes);
        assertDoesNotThrow(() -> PlanetRecoveryGuard.requireSafeStartup(root));
        assertArrayEquals(bytes, Files.readAllBytes(file));
        var quarantined = new JournalState(JOURNAL, 2, 1, 0, 1,
                Optional.of(new Record(manifest(), Stage.QUARANTINED, true, 1)), List.of());
        byte[] held = new PlanetJournalCodec().encode(quarantined).copy();
        journal(root, held);
        var refusal = assertThrows(IllegalStateException.class, () -> PlanetRecoveryGuard.requireSafeStartup(root));
        assertTrue(refusal.getMessage().contains("VOIDCRAFT_PLANET_STARTUP_REFUSED"));
        assertArrayEquals(held, Files.readAllBytes(file));
        assertFalse(Files.exists(root.resolve("session.lock")));
    }

    @Test
    void unfinishedOrForeignEngineSavesAreRefusedEvenWithoutAPlanetJournal(@TempDir Path root) throws Exception {
        Path marker = root.resolve("voidcraft/engine.properties");
        Files.createDirectories(marker.getParent());
        String fields = "version=1\nworld=" + "5".repeat(32) + "\nblock=3\ntime=0\n";
        for (String word : List.of("own", "converting", "unknown")) {
            String original = fields + "engine=" + word + "\n";
            Files.writeString(marker, original);
            var result = PlanetRecoveryGuard.inspectSelectedWorld(root);
            assertEquals(PlanetRecoveryGuard.Startup.REFUSED, result.startup());
            assertFalse(result.diagnostic().isBlank());
            assertEquals(original, Files.readString(marker));
            assertFalse(Files.exists(root.resolve("session.lock")));
        }
        Files.writeString(marker, fields + "engine=old\n");
        assertEquals(PlanetRecoveryGuard.Startup.NORMAL, PlanetRecoveryGuard.inspectSelectedWorld(root).startup());
    }

    @Test
    void absentJournalAllowsTheSelectedWorldWithoutCreatingAnyFiles(@TempDir Path root) throws Exception {
        Path selected = root.resolve("a-world-not-created-yet");
        var result = PlanetRecoveryGuard.inspectSelectedWorld(selected);
        assertEquals(PlanetRecoveryGuard.Startup.NORMAL, result.startup());
        assertTrue(result.state().isEmpty());
        assertFalse(Files.exists(selected));
    }

    @Test
    void aResolvedJournalRemainsByteForByteAndDoesNotAcquireAWriterLock(@TempDir Path root) throws Exception {
        byte[] bytes = new PlanetJournalCodec().encode(JournalState.empty(JOURNAL).allocate()).copy();
        Path file = journal(root, bytes);
        var result = PlanetRecoveryGuard.inspectSelectedWorld(root);
        assertEquals(PlanetRecoveryGuard.Startup.NORMAL, result.startup());
        assertEquals(1, result.state().orElseThrow().allocatedThrough());
        assertArrayEquals(bytes, Files.readAllBytes(file));
        try (var paths = Files.list(file.getParent())) { assertEquals(List.of(file), paths.toList()); }
    }

    @Test
    void corruptAndNewerSchemaJournalsAreRefusedWithoutRewritingThem(@TempDir Path root) throws Exception {
        byte[] corrupt = {1, 2, 3};
        Path file = journal(root, corrupt);
        var result = PlanetRecoveryGuard.inspectSelectedWorld(root);
        assertEquals(PlanetRecoveryGuard.Startup.REFUSED, result.startup());
        assertEquals(Fault.UNREADABLE, result.fault());
        assertTrue(result.state().isEmpty());
        assertArrayEquals(corrupt, Files.readAllBytes(file));
        byte[] newer = new PlanetJournalCodec().encode(JournalState.empty(JOURNAL)).copy();
        ByteBuffer.wrap(newer).putInt(4, 2);
        Files.write(file, newer);
        result = PlanetRecoveryGuard.inspectSelectedWorld(root);
        assertEquals(PlanetRecoveryGuard.Startup.REFUSED, result.startup());
        assertEquals(Fault.UNSUPPORTED_SCHEMA, result.fault());
        assertArrayEquals(newer, Files.readAllBytes(file));
    }

    @Test
    void aNonFileJournalIsUnreadableRatherThanAbsent(@TempDir Path root) throws Exception {
        Path directory = root.resolve("voidcraft/planets/journal.dat");
        Files.createDirectories(directory);
        var result = PlanetRecoveryGuard.inspectSelectedWorld(root);
        assertEquals(PlanetRecoveryGuard.Startup.REFUSED, result.startup());
        assertEquals(Fault.UNREADABLE, result.fault());
        assertTrue(Files.isDirectory(directory));
    }

    @Test
    void anotherWorldsJournalCannotBlockTheSelectedWorld(@TempDir Path root) throws Exception {
        journal(root.resolve("other"), new byte[] {1, 2, 3});
        assertEquals(PlanetRecoveryGuard.Startup.NORMAL,
                PlanetRecoveryGuard.inspectSelectedWorld(root.resolve("selected")).startup());
    }

    @Test
    void aQuarantineReceiptWithAnAbsentActiveRecordStillCannotSilentlyUnquarantine(@TempDir Path root)
            throws Exception {
        var receipt = new Receipt(new Id(JOURNAL, 1), "a".repeat(64), Outcome.QUARANTINED, 1);
        var state = new JournalState(JOURNAL, 1, 1, 0, 1, Optional.empty(), List.of(receipt));
        byte[] bytes = new PlanetJournalCodec().encode(state).copy();
        Path file = journal(root, bytes);
        var result = PlanetRecoveryGuard.inspectSelectedWorld(root);
        assertEquals(PlanetRecoveryGuard.Startup.REFUSED, result.startup());
        assertEquals(Fault.UNRESOLVED, result.fault());
        assertArrayEquals(bytes, Files.readAllBytes(file));
    }

    private static Path journal(Path world, byte[] bytes) throws Exception {
        Path file = world.resolve("voidcraft/planets/journal.dat");
        Files.createDirectories(file.getParent());
        Files.write(file, bytes);
        return file;
    }

    @Test
    void noActiveStageOrPendingFlagAuthorizesStartupByItself(@TempDir Path root) throws Exception {
        Manifest manifest = manifest();
        for (Stage stage : Stage.values()) {
            for (boolean storagePending : List.of(false, true)) {
                var state = new JournalState(JOURNAL, 1, 1, 0, 1,
                        Optional.of(new Record(manifest, stage, storagePending, 1)), List.of());
                byte[] bytes = new PlanetJournalCodec().encode(state).copy();
                Path file = journal(root, bytes);
                var result = PlanetRecoveryGuard.inspectSelectedWorld(root);
                assertEquals(stage == Stage.QUARANTINED ? PlanetRecoveryGuard.Startup.REFUSED
                        : PlanetRecoveryGuard.Startup.RECOVERY_REQUIRED, result.startup());
                assertEquals(state, result.state().orElseThrow());
                assertArrayEquals(bytes, Files.readAllBytes(file));
            }
        }
    }

    private static Manifest manifest() {
        var earth = new CelestialKey("voidcraft", "sol/earth");
        var overworld = new DimensionKey("minecraft", "overworld");
        var binding = PlanetBinding.atSpawn(earth, 1, overworld, 145_000, 5_800, 0, 0);
        var anchor = new ModelPoint(20_000_000, 64, -20_000_000);
        var source = new Motion(new ShipFrame(new DimensionKey("voidcraft", "space"), anchor,
                new WorldPoint(0, 146_000, 0), Rotation.IDENTITY, 1), WorldVector.ZERO, WorldVector.ZERO);
        var destination = new Motion(new ShipFrame(overworld, anchor, new WorldPoint(0, 1_064, 0),
                Rotation.IDENTITY, 1), WorldVector.ZERO, WorldVector.ZERO);
        var relative = new SurfaceMotion(new PlanetAddress(earth, 1, CubeFace.POS_Y, 0, 0), 1_000, anchor,
                Rotation.IDENTITY, WorldVector.ZERO, WorldVector.ZERO, VelocityPolicy.ASSISTED_PILOT);
        var handle = new ShipHandle(new ShipKey(39), ShipEpoch.INITIAL);
        var request = new Request(new Id(JOURNAL, 1), handle, "vs-2.4.11/39", binding, Direction.DESCEND,
                source, destination, relative, 1);
        return new Manifest(request, new PlanetJournalCodec().fingerprint(request),
                new ShipHandle(handle.ship(), handle.epoch().next()), 1, 1, "a".repeat(64), List.of(), List.of());
    }
}
