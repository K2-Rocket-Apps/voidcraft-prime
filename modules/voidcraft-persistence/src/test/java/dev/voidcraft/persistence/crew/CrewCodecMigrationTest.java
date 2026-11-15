package dev.voidcraft.persistence.crew;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.crew.CrewShipSnapshot;
import dev.voidcraft.model.crew.CrewWork;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.station.CommandPayload;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;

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
        assertEquals(3, ByteBuffer.wrap(rewritten).getInt(Long.BYTES));
        assertEquals(migrated, codec.decode(rewritten));
        assertEquals(1, CrewCodec.IDENTITIES_VERSION, "roster migration must not change the identity-file schema");
    }

    @Test
    void refusesTruncatedFrozenV1EvenWhenItsChecksumIsValid() throws Exception {
        byte[] legacy = frozenV1();
        byte[] truncated = java.util.Arrays.copyOf(legacy, legacy.length - 1);
        java.util.zip.CRC32 checksum = new java.util.zip.CRC32();
        checksum.update(truncated, Long.BYTES, truncated.length - Long.BYTES);
        ByteBuffer.wrap(truncated).putLong(checksum.getValue());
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
            assertEquals(3, ByteBuffer.wrap(bytes).getInt(Long.BYTES));
            assertEquals(expected, codec.decode(bytes), "all seven flags survive: mask=" + mask);
        }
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
