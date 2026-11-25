package dev.voidcraft.adapter.fabric.client.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.adapter.fabric.atmosphere.DecompressionStatePacket;
import dev.voidcraft.contract.atmosphere.BulkheadProjection;
import dev.voidcraft.contract.atmosphere.DamageControlTaskProjection;
import dev.voidcraft.contract.atmosphere.DecompressionShipProjection;
import dev.voidcraft.contract.atmosphere.DecompressionSourceProjection;
import dev.voidcraft.contract.atmosphere.DecompressionWireBudget;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

class DecompressionStatePacketTest {

    @Test
    void richTasksAndMultibyteTextFitTheRealWireWithoutDiscardingTheirContext() {
        for (String text : List.of("x".repeat(32), String.valueOf((char) 0x754c).repeat(32),
                new String(Character.toChars(0x1f680)).repeat(16))) {
            DecompressionShipProjection original = richProjection(text);
            assertTrue(DecompressionWireBudget.encodedBytes(original)
                    > DecompressionStatePacket.MAX_ENCODED_BYTES, "this is the old crash input");
            DecompressionStatePacket.Payload payload = DecompressionStatePacket.Payload.state(30L, original);
            DecompressionShipProjection bounded = payload.projection().orElseThrow();
            assertTrue(bounded.tasks().size() < original.tasks().size());
            assertTrue(!bounded.tasks().isEmpty(), "retain useful actionable task context");
            assertEquals(original.sources(), bounded.sources());
            assertEquals(original.bulkheads(), bounded.bulkheads());
            assertEquals(original.tasks().subList(0, bounded.tasks().size()), bounded.tasks());
            assertEquals(original.tasks().size() + original.omittedTaskCount(),
                    bounded.tasks().size() + bounded.omittedTaskCount());
            assertEquals(bounded, DecompressionWireBudget.fit(bounded), "budgeting is idempotent");
            assertEquals(64, original.tasks().size(), "server task state must not be truncated");

            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            try {
                buf.writeInt(1234); // Accounting is relative to the packet, not an existing buffer prefix.
                int start = buf.writerIndex();
                DecompressionStatePacket.write(buf, payload);
                int bytes = buf.writerIndex() - start;
                assertEquals(DecompressionWireBudget.encodedBytes(bounded), bytes);
                assertTrue(bytes <= DecompressionStatePacket.MAX_ENCODED_BYTES);
                buf.readerIndex(start);
                assertEquals(payload, DecompressionStatePacket.read(buf));
                assertEquals(0, buf.readableBytes());
                System.out.println("issue-797 rich-wire textBytes="
                        + text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length
                        + " retained=" + bounded.tasks().size() + " bytes=" + bytes);
            } finally {
                buf.release();
            }
        }
    }

    @Test
    void malformedSurrogateTextIsChargedConservativelyWithoutExceedingTheWireLimit() {
        DecompressionStatePacket.Payload payload = DecompressionStatePacket.Payload.state(
                30L, richProjection(new String(new char[] {(char) 0xd83d, (char) 0x4e2d}).repeat(16)));
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            DecompressionStatePacket.write(buf, payload);
            assertTrue(buf.readableBytes()
                    <= DecompressionWireBudget.encodedBytes(payload.projection().orElseThrow()));
            assertTrue(buf.readableBytes() <= DecompressionStatePacket.MAX_ENCODED_BYTES);
            assertTrue(DecompressionStatePacket.read(buf).projection().isPresent());
            assertEquals(0, buf.readableBytes());
        } finally {
            buf.release();
        }
    }

    @Test
    void anAlreadyMaximalOmissionCounterDoesNotOverflowWhenBudgeting() {
        DecompressionShipProjection original = richProjection("x".repeat(32));
        DecompressionShipProjection saturated = new DecompressionShipProjection(
                true, original.stateVersion(), original.topologyVersion(), false, "",
                original.sources(), original.bulkheads(), original.tasks(), 0,
                0, 0, Integer.MAX_VALUE, false);
        assertEquals(Integer.MAX_VALUE, DecompressionWireBudget.fit(saturated).omittedTaskCount());
    }

    @Test
    void malformedIncomingPacketsStillFailClosed() {
        FriendlyByteBuf oversized = new FriendlyByteBuf(Unpooled.buffer());
        FriendlyByteBuf rowOverflow = new FriendlyByteBuf(Unpooled.buffer());
        FriendlyByteBuf truncated = new FriendlyByteBuf(Unpooled.buffer());
        try {
            oversized.writeZero(DecompressionStatePacket.MAX_ENCODED_BYTES + 1);
            assertThrows(IllegalArgumentException.class, () -> DecompressionStatePacket.read(oversized));
            rowOverflow.writeLong(30L).writeBoolean(true).writeLong(1L).writeLong(1L)
                    .writeBoolean(false).writeByte(0).writeByte(DecompressionShipProjection.MAX_SOURCES + 1);
            assertThrows(IllegalArgumentException.class, () -> DecompressionStatePacket.read(rowOverflow));
            truncated.writeLong(30L).writeBoolean(true);
            assertThrows(IndexOutOfBoundsException.class, () -> DecompressionStatePacket.read(truncated));
        } finally {
            oversized.release();
            rowOverflow.release();
            truncated.release();
        }
    }

    @Test
    void maximumProjectionRoundTripsInsideTheSmallestPerTickCeiling() {
        DecompressionStatePacket.Payload sent =
                DecompressionStatePacket.Payload.state(981_733L, maximumProjection());
        FriendlyByteBuf first = new FriendlyByteBuf(Unpooled.buffer());
        FriendlyByteBuf second = new FriendlyByteBuf(Unpooled.buffer());

        DecompressionStatePacket.write(first, sent);
        DecompressionStatePacket.write(second, sent);

        int encodedBytes = first.readableBytes();
        assertEquals(encodedBytes, second.readableBytes());
        byte[] firstWire = new byte[encodedBytes];
        byte[] secondWire = new byte[encodedBytes];
        first.getBytes(first.readerIndex(), firstWire);
        second.getBytes(second.readerIndex(), secondWire);
        assertArrayEquals(firstWire, secondWire,
                "two entitled clients must be queued the same authoritative bytes");
        assertTrue(encodedBytes <= DecompressionStatePacket.MAX_ENCODED_BYTES);
        assertTrue(encodedBytes < 16 * 1024,
                "one maximum change must fit the smallest ADR-0003 tick ceiling");
        assertEquals(sent, DecompressionStatePacket.read(first));
        assertEquals(0, first.readableBytes());
        System.out.println("issue-30 network-wire maximumBytes=" + encodedBytes);
    }

    @Test
    void theInterlockOutcomeSurvivesTheWire() {
        // BulkheadOutcome crosses this wire by ordinal, so a value inserted anywhere but the end
        // would silently re-label every other one. Issue #129 appended PRESSURE_INTERLOCK; this
        // carries it across and back, and `bulkheadOutcomeOrderIsAppendOnly` pins the order it
        // relies on.
        DecompressionShipProjection projection = new DecompressionShipProjection(
                true, 11L, 9L, false, "",
                List.of(),
                List.of(new BulkheadProjection(
                        7, 1, 2, 3, "MANUAL_CLOSED", false, "PRESSURE_INTERLOCK", 0, 0)),
                List.of(), 0, 0, 0, 0, false);
        DecompressionStatePacket.Payload sent =
                DecompressionStatePacket.Payload.state(31L, projection);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());

        DecompressionStatePacket.write(buf, sent);

        assertEquals(sent, DecompressionStatePacket.read(buf));
        assertEquals(0, buf.readableBytes());
    }

    @Test
    void bulkheadOutcomeOrderIsAppendOnly() {
        assertEquals(
                List.of(
                        "MANUAL_OPEN",
                        "MANUAL_CLOSED",
                        "AUTOMATIC_ARMED",
                        "AUTOMATIC_CLOSED",
                        "OBSTRUCTED",
                        "UNPOWERED",
                        "DAMAGED",
                        "COMMIT_CONFLICT",
                        "NOT_BULKHEAD",
                        "PRESSURE_INTERLOCK",
                        "PRESENCE_OPENED",
                        "PRESENCE_CLOSED"),
                java.util.Arrays.stream(
                                dev.voidcraft.model.atmosphere.BulkheadOutcome.values())
                        .map(Enum::name)
                        .toList(),
                "this enum is written by ordinal; a value inserted rather than appended re-labels "
                        + "every already-encoded outcome on a version-skewed client");
    }

    @Test
    void entitlementRemovalRoundTripsWithoutAnyShipState() {
        DecompressionStatePacket.Payload clear = DecompressionStatePacket.Payload.clear(30L);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        DecompressionStatePacket.write(buf, clear);
        assertEquals(clear, DecompressionStatePacket.read(buf));
        assertEquals(9, buf.readerIndex());
    }

    private static DecompressionShipProjection maximumProjection() {
        List<DecompressionSourceProjection> sources = new ArrayList<>();
        for (int index = 1; index <= DecompressionShipProjection.MAX_SOURCES; index++) {
            sources.add(new DecompressionSourceProjection(
                    index, "BREACH", index, 2, 3, true, 2, 90_000.0, 1.0));
        }
        List<BulkheadProjection> bulkheads = new ArrayList<>();
        for (int index = 1; index <= DecompressionShipProjection.MAX_BULKHEADS; index++) {
            bulkheads.add(new BulkheadProjection(
                    index, index, 2, 3, "AUTOMATIC", false,
                    "AUTOMATIC_CLOSED", 12, 12));
        }
        List<DamageControlTaskProjection> tasks = new ArrayList<>();
        for (int index = 1; index <= DecompressionShipProjection.MAX_TASKS; index++) {
            tasks.add(new DamageControlTaskProjection("SEAL_BREACH", index, 2, 3, 1.0));
        }
        return new DecompressionShipProjection(
                true,
                10L,
                9L,
                false,
                "",
                sources,
                bulkheads,
                tasks,
                128,
                48,
                16,
                16,
                true);
    }

    private static DecompressionShipProjection richProjection(String text) {
        DecompressionShipProjection base = maximumProjection();
        List<DamageControlTaskProjection> tasks = new ArrayList<>();
        for (int index = 0; index < DecompressionShipProjection.MAX_TASKS; index++) {
            tasks.add(new DamageControlTaskProjection(
                    "SEAL_BREACH", index, 2, 3, 1.0, text,
                    List.of(text), List.of(text), List.of(text), text, text));
        }
        return new DecompressionShipProjection(
                true, base.stateVersion(), base.topologyVersion(), base.degraded(), base.degradeReason(),
                base.sources(), base.bulkheads(), tasks, base.affectedEntityCount(),
                base.omittedSourceCount(), base.omittedBulkheadCount(), base.omittedTaskCount(),
                base.workBudgetExhausted());
    }
}
