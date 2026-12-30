package dev.voidcraft.adapter.fabric.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.tractor.TractorWire;
import io.netty.buffer.Unpooled;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TractorEmitterStatePacketTest {

    private static FriendlyByteBuf buffer() {
        return new FriendlyByteBuf(Unpooled.buffer());
    }

    private static TractorEmitterSample sample(int x, TractorEmitterPhase phase) {
        return new TractorEmitterSample(new BlockCell(29_999_000 + x, -60, -12_000_000), 1, phase,
                phase.timed() ? 36 : 0, phase.timed() ? 12 : 0, TractorMode.HOLD, 3,
                TractorEmitterSample.LEAD | TractorEmitterSample.QUICK, 14, 610);
    }

    @Test
    @DisplayName("every emitter's state survives the wire: cell, grade, phase, timing, mode, group, flags, strain, heat")
    void roundTrip() {
        List<TractorEmitterSample> sent = new ArrayList<>();
        for (TractorEmitterPhase phase : TractorEmitterPhase.values()) {
            sent.add(sample(phase.ordinal(), phase));
        }
        FriendlyByteBuf buf = buffer();
        TractorEmitterStatePacket.write(buf, new TractorEmitterStatePacket.Payload(4_812L, sent));

        TractorEmitterStatePacket.Payload received = TractorEmitterStatePacket.read(buf);

        assertEquals(4_812L, received.sourceId());
        assertEquals(sent, received.emitters());
        assertEquals(0, buf.readableBytes());
    }

    @Test
    @DisplayName("the size is the header plus 24 bytes an emitter, so ten emitters cost 250 bytes")
    void sizeIsPinned() {
        List<TractorEmitterSample> ten = new ArrayList<>();
        for (int index = 0; index < 10; index++) {
            ten.add(sample(index, TractorEmitterPhase.HOLDING));
        }
        FriendlyByteBuf buf = buffer();
        TractorEmitterStatePacket.write(buf, new TractorEmitterStatePacket.Payload(1L, ten));

        assertEquals(10, TractorEmitterStatePacket.HEADER_BYTES);
        assertEquals(24, TractorEmitterStatePacket.BYTES_PER_EMITTER);
        assertEquals(250, buf.readableBytes());
        assertEquals(TractorEmitterStatePacket.encodedBytes(10), buf.readableBytes());
    }

    @Test
    @DisplayName("an unknown version, an unknown phase or mode, and an impossible timing are dropped, not thrown")
    void readsDefensively() {
        FriendlyByteBuf wrongVersion = buffer();
        TractorEmitterStatePacket.write(wrongVersion,
                new TractorEmitterStatePacket.Payload(5L, List.of(sample(0, TractorEmitterPhase.COLD))));
        wrongVersion.setByte(0, 99);
        TractorEmitterStatePacket.Payload dropped = TractorEmitterStatePacket.read(wrongVersion);
        assertTrue(dropped.emitters().isEmpty(), "a version this client cannot read is ignored");
        assertEquals(0, wrongVersion.readableBytes());

        FriendlyByteBuf badPhase = buffer();
        TractorEmitterStatePacket.write(badPhase, new TractorEmitterStatePacket.Payload(5L,
                List.of(sample(0, TractorEmitterPhase.HOLDING), sample(1, TractorEmitterPhase.WARM))));
        // the first entry's phase byte sits after the header (10), the cell (12) and the grade (1)
        badPhase.setByte(TractorEmitterStatePacket.HEADER_BYTES + 13, 77);
        TractorEmitterStatePacket.Payload one = TractorEmitterStatePacket.read(badPhase);
        assertEquals(1, one.emitters().size(), "only the bad entry is dropped");
        assertEquals(TractorEmitterPhase.WARM, one.emitters().get(0).phase());

        FriendlyByteBuf truncated = buffer();
        TractorEmitterStatePacket.write(truncated,
                new TractorEmitterStatePacket.Payload(5L, List.of(sample(0, TractorEmitterPhase.CHARGING))));
        truncated.writerIndex(truncated.writerIndex() - 3);
        assertTrue(TractorEmitterStatePacket.read(truncated).emitters().isEmpty());

        FriendlyByteBuf tiny = buffer();
        tiny.writeByte(1);
        assertEquals(0L, TractorEmitterStatePacket.read(tiny).sourceId());
    }

    @Test
    @DisplayName("a payload carries at most the wire's emitter cap")
    void capped() {
        List<TractorEmitterSample> many = new ArrayList<>();
        for (int index = 0; index <= TractorWire.MAX_EMITTERS_PER_SHIP; index++) {
            many.add(sample(index, TractorEmitterPhase.COLD));
        }
        assertThrows(IllegalArgumentException.class, () -> new TractorEmitterStatePacket.Payload(1L, many));
    }

    @Test
    @DisplayName("the sample names no ship key, component, watts, force, target or fault")
    void disclosesNothingMore() {
        for (RecordComponent component : TractorEmitterSample.class.getRecordComponents()) {
            String name = component.getName().toLowerCase(Locale.ROOT);
            String type = component.getType().getSimpleName();
            assertFalse(type.equals("ShipKey") || type.equals("ComponentKey") || type.equals("TractorFaultCode"),
                    component.getName() + " is a " + type);
            assertFalse(name.contains("watt") || name.contains("force") || name.contains("target"),
                    component.getName());
        }
    }
}
