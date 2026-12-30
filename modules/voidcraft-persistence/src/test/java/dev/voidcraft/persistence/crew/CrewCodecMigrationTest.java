package dev.voidcraft.persistence.crew;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.crew.CrewShipSnapshot;
import dev.voidcraft.model.crew.CrewWork;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.targeting.AimSpec;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Frozen old bytes must remain readable when the live record shape changes.
 *
 * <p>The fixture was encoded and round-trip verified with the v1 AssistFlags, HelmIntent, CrewCodec and
 * RecordCodec from the pre-fighter tree (byte-identical to develop 191e72d9), using
 * {@link CrewMigrationSamples}. It contains all
 * sixteen old assist combinations, optional targets, alternating emergency stops, non-default task tails,
 * an actor and three following non-Helm tasks. The v2 fixture was captured before the handling-field change
 * using the unchanged v2 writer from 69d65a97: 49,748 bytes, all 128 assist combinations, an actor and three
 * non-Helm tails; its original writer round-tripped it exactly. Do not regenerate either with the current writer.
 */
class CrewCodecMigrationTest {

    private final CrewCodec codec = new CrewCodec();

    /** Captured and round-trip checked with develop b675377b6's CommandPayload, CrewCodec and RecordCodec. */
    @Test
    void migratesBothLegacyTargetShapesWithoutMovingTheFollowingOrder() throws Exception {
        byte[] bytes = frozen("crew-v3-targets.hex");
        assertEquals(3, ByteBuffer.wrap(bytes).getInt(Long.BYTES));
        // Nothing in this fixture uses the assist or handling records that differ in versions 1 and 2.
        for (int version = 3; version >= 1; version--) {
            if (version < 3) {
                ByteBuffer.wrap(bytes).putInt(Long.BYTES, version);
                reframe(bytes);
            }
            CrewShipSnapshot migrated = codec.decode(bytes);
            assertEquals(CrewMigrationSamples.versionThreeTargets(), migrated);
            assertEquals(new AimSpec.Centre(), aim(migrated, 0));
            assertEquals(new AimSpec.Subsystem(37), aim(migrated, 1));
            byte[] rewritten = codec.encode(migrated);
            assertEquals(4, ByteBuffer.wrap(rewritten).getInt(Long.BYTES));
            assertEquals(migrated, codec.decode(rewritten));
        }
    }

    private static AimSpec aim(CrewShipSnapshot snapshot, int index) {
        var order = (CrewWork.StationOrder) snapshot.tasks().get(index).work();
        return ((CommandPayload.TargetSelectionPayload) order.payload()).aim();
    }

    @Test
    void invalidLegacyTargetIsReportedAsCorruptEvenWithAValidChecksum() throws Exception {
        byte[] bytes = frozen("crew-v3-targets.hex");
        ByteBuffer fields = ByteBuffer.wrap(bytes);
        assertEquals(37, fields.getInt(490));
        fields.putInt(490, -1);
        reframe(bytes);
        assertThrows(CorruptCrewDataException.class, () -> codec.decode(bytes));
    }

    @Test
    void unsupportedSnapshotSurvivesANewSaveByteForByte(@TempDir Path directory) throws Exception {
        var store = new FileCrewStore(directory, codec);
        var snapshot = CrewMigrationSamples.versionThreeTargets();
        byte[] unknown = codec.encode(snapshot);
        ByteBuffer.wrap(unknown).putInt(Long.BYTES, CrewCodec.VERSION + 1);
        reframe(unknown);
        Files.write(directory.resolve("ship-" + snapshot.ship().value() + ".dat"), unknown);
        var refused = store.loadAll().get(0);
        assertInstanceOf(UnsupportedCrewSchemaException.class, refused.failure().orElseThrow());
        store.save(snapshot);
        assertArrayEquals(unknown, Files.readAllBytes(directory.resolve(refused.file())));
        assertEquals(snapshot, store.loadAll().get(0).snapshot().orElseThrow());
    }

    @Test
    void currentSchemaRoundTripsEveryAimAndBothMarkActions() {
        CrewShipSnapshot sample = CrewMigrationSamples.versionThreeTargets();
        var task = sample.tasks().get(0);
        for (AimSpec aim : AimSpec.examples()) {
            var work = new CrewWork.StationOrder(StationCommandKinds.TARGETING_SELECT, CommandTarget.NONE,
                    new CommandPayload.TargetSelectionPayload(22L, aim));
            var changed = task.reported(work, task.priority(), task.location(), task.reachability(), 97L);
            var snapshot = new CrewShipSnapshot(sample.ship(), 1L, 60L, List.of(), List.of(changed));
            assertEquals(snapshot, codec.decode(codec.encode(snapshot)));
        }
        for (OptionalInt index : List.of(OptionalInt.empty(), OptionalInt.of(3))) {
            var work = new CrewWork.StationOrder(StationCommandKinds.SENSOR_MARK_SUBSYSTEM, CommandTarget.NONE,
                    new CommandPayload.SubsystemMarkPayload(22L, index));
            var changed = task.reported(work, task.priority(), task.location(), task.reachability(), 97L);
            var snapshot = new CrewShipSnapshot(sample.ship(), 1L, 60L, List.of(), List.of(changed));
            assertEquals(snapshot, codec.decode(codec.encode(snapshot)));
        }
    }

    @Test
    void readsFrozenV2WithEveryAssistCombinationWithoutConsumingTheFollowingTask() throws Exception {
        byte[] legacy = frozen("crew-v2-assists.hex");
        assertEquals(2, ByteBuffer.wrap(legacy).getInt(Long.BYTES));
        assertEquals(CrewMigrationSamples.versionTwoSnapshot(), codec.decode(legacy));
    }

    @Test
    void readsFrozenV1WithEveryLegacyAssistCombinationAndPreservesEveryOtherField() throws Exception {
        byte[] legacy = frozenV1();
        assertEquals(1, ByteBuffer.wrap(legacy).getInt(Long.BYTES));

        CrewShipSnapshot migrated = codec.decode(legacy);

        assertEquals(CrewMigrationSamples.snapshot(), migrated);
        for (var task : migrated.tasks().subList(0, 16)) {
            var order = (CrewWork.StationOrder) task.work();
            AssistFlags flags = ((CommandPayload.HelmIntentPayload) order.payload()).intent().assists();
            assertFalse(flags.angularDamping());
            assertFalse(flags.linearDamping());
            assertFalse(flags.weightSupport());
        }
        byte[] rewritten = codec.encode(migrated);
        assertEquals(4, ByteBuffer.wrap(rewritten).getInt(Long.BYTES));
        assertEquals(migrated, codec.decode(rewritten));
        assertEquals(1, CrewCodec.IDENTITIES_VERSION, "roster migration must not change the identity-file schema");
    }

    @Test
    void refusesTruncatedFrozenV1EvenWhenItsChecksumIsValid() throws Exception {
        byte[] legacy = frozenV1();
        byte[] truncated = java.util.Arrays.copyOf(legacy, legacy.length - 1);
        reframe(truncated);
        assertThrows(CorruptCrewDataException.class, () -> codec.decode(truncated));
    }

    @Test
    void currentSchemaPreservesAllSevenAssistFlagsAndBothHandlingProfilesIndependently() {
        CrewShipSnapshot sample = CrewMigrationSamples.snapshot();
        var task = sample.tasks().get(0);
        var order = (CrewWork.StationOrder) task.work();
        HelmIntent intent = ((CommandPayload.HelmIntentPayload) order.payload()).intent();
        for (int mask = 0; mask < 256; mask++) {
            AssistFlags flags = new AssistFlags((mask & 1) != 0, (mask & 2) != 0, (mask & 4) != 0,
                    (mask & 8) != 0, (mask & 16) != 0, (mask & 32) != 0, (mask & 64) != 0);
            HelmIntent changed = new HelmIntent(intent.translation(), intent.rotation(), intent.headingTarget(),
                    intent.velocityTarget(), intent.throttle(), flags, intent.emergencyStop(),
                    (mask & 128) == 0 ? HelmIntent.Handling.LEGACY : HelmIntent.Handling.FIGHTER);
            var changedTask = task.reported(new CrewWork.StationOrder(order.kind(), order.target(),
                    new CommandPayload.HelmIntentPayload(changed)), task.priority(), task.location(),
                    task.reachability(), task.sourceVersion());
            CrewShipSnapshot expected = new CrewShipSnapshot(sample.ship(), sample.revision(), sample.savedTick(),
                    sample.actors(), List.of(changedTask));
            byte[] bytes = codec.encode(expected);
            assertEquals(4, ByteBuffer.wrap(bytes).getInt(Long.BYTES));
            assertEquals(expected, codec.decode(bytes), "all seven flags survive: mask=" + mask);
        }
    }

    private static void reframe(byte[] bytes) {
        java.util.zip.CRC32 checksum = new java.util.zip.CRC32();
        checksum.update(bytes, Long.BYTES, bytes.length - Long.BYTES);
        ByteBuffer.wrap(bytes).putLong(checksum.getValue());
    }

    private static byte[] frozenV1() throws Exception {
        return frozen("crew-v1-assists.hex");
    }

    private static byte[] frozen(String name) throws Exception {
        try (InputStream input = CrewCodecMigrationTest.class.getResourceAsStream(name)) {
            assertNotNull(input, "the legacy frame is a committed fixture, never generated by the current writer");
            return HexFormat.of().parseHex(new String(input.readAllBytes(), StandardCharsets.US_ASCII)
                    .replaceAll("\\s", ""));
        }
    }
}
