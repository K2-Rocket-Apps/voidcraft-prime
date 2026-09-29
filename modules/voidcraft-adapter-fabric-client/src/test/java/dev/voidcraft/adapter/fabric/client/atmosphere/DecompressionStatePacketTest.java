package dev.voidcraft.adapter.fabric.client.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.atmosphere.DecompressionStatePacket;
import dev.voidcraft.contract.atmosphere.BulkheadProjection;
import dev.voidcraft.contract.atmosphere.DamageControlTaskProjection;
import dev.voidcraft.contract.atmosphere.DecompressionShipProjection;
import dev.voidcraft.contract.atmosphere.DecompressionSourceProjection;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

class DecompressionStatePacketTest {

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
}
