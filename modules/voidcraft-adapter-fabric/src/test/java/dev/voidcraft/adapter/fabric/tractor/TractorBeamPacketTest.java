package dev.voidcraft.adapter.fabric.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.tractor.TractorWire;
import dev.voidcraft.model.tractor.TractorBeamPhase;
import dev.voidcraft.model.tractor.TractorBeamSample;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import io.netty.buffer.Unpooled;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TractorBeamPacketTest {

    private static FriendlyByteBuf buffer() {
        return new FriendlyByteBuf(Unpooled.buffer());
    }

    private static TractorBeamSample beam(double x, TractorMode mode, int band, TractorBeamPhase phase) {
        return new TractorBeamSample(new ModelPoint(x, 1.5, 3.5), 9_001L + (long) x, new ModelPoint(0.5, 2.5, -40.5),
                mode, band, phase);
    }

    private static List<TractorBeamSample> full() {
        List<TractorBeamSample> beams = new ArrayList<>();
        for (int index = 0; index < TractorWire.MAX_BEAMS_PER_SHIP; index++) {
            beams.add(beam(index, TractorMode.PULL, index % 4, TractorBeamPhase.HELD));
        }
        return beams;
    }

    @Test
    @DisplayName("a full packet is exactly 717 bytes: 9 of header and 59 a beam for twelve beams (tractor v2)")
    void fullPacketIsTheIssuesBound() {
        FriendlyByteBuf buf = buffer();
        TractorBeamPacket.write(buf, new TractorBeamPacket.Payload(77L, full()));

        assertEquals(717, TractorBeamPacket.MAX_ENCODED_BYTES);
        assertEquals(TractorBeamPacket.MAX_ENCODED_BYTES, buf.readableBytes());
        assertEquals(TractorBeamPacket.encodedBytes(TractorWire.MAX_BEAMS_PER_SHIP), buf.readableBytes());
        FriendlyByteBuf empty = buffer();
        TractorBeamPacket.write(empty, new TractorBeamPacket.Payload(77L, List.of()));
        assertEquals(TractorBeamPacket.HEADER_BYTES, empty.readableBytes());
    }

    @Test
    @DisplayName("a set survives the wire: both points, the target id, mode, band and phase")
    void roundTrip() {
        List<TractorBeamSample> sent = List.of(
                beam(0.0, TractorMode.PULL, 3, TractorBeamPhase.HELD),
                beam(1.0, TractorMode.PUSH, 0, TractorBeamPhase.BROKEN),
                beam(2.0, TractorMode.HOLD, 1, TractorBeamPhase.RELEASED));
        FriendlyByteBuf buf = buffer();
        TractorBeamPacket.write(buf, new TractorBeamPacket.Payload(4_812L, sent));

        TractorBeamPacket.Payload received = TractorBeamPacket.read(buf);

        assertEquals(4_812L, received.sourceId());
        assertEquals(sent, received.beams());
        assertEquals(0, buf.readableBytes());
    }

    @Test
    @DisplayName("the payload cannot carry a ShipKey, a component key, a force, a wrench, power, heat or a fault")
    void disclosure() {
        Set<Class<?>> reachable = reachableTypes(TractorBeamPacket.Payload.class);
        for (Class<?> forbidden : List.of(ShipKey.class, ComponentKey.class, WorldVector.class, Wrench.class,
                TractorFaultCode.class)) {
            assertFalse(reachable.contains(forbidden), "the beam packet must not carry " + forbidden.getSimpleName());
        }
        for (Class<?> type : reachable) {
            if (!type.isRecord()) {
                continue;
            }
            for (RecordComponent component : type.getRecordComponents()) {
                String name = component.getName().toLowerCase(Locale.ROOT);
                for (String word : List.of("force", "torque", "watt", "power", "heat", "fault", "code", "key",
                        "limit", "strength")) {
                    assertFalse(name.contains(word), type.getSimpleName() + "." + component.getName());
                }
            }
        }
        assertTrue(reachable.contains(TractorBeamSample.class), "the walk must actually reach the samples");
    }

    @Test
    @DisplayName("a malformed packet drops what it cannot trust instead of throwing on the network thread")
    void defensiveRead() {
        FriendlyByteBuf truncated = buffer();
        truncated.writeLong(5L);
        assertEquals(List.of(), TractorBeamPacket.read(truncated).beams(), "a short header is an empty set");

        FriendlyByteBuf bad = buffer();
        bad.writeLong(6L);
        bad.writeByte(3);
        writeRaw(bad, Double.NaN, 1, 1, 0, 1);            // non-finite point
        writeRaw(bad, 1, 1, 1, TractorMode.RELEASE.ordinal(), 1); // release is never drawn
        writeRaw(bad, 1, 1, 1, TractorMode.PULL.ordinal(), 9);    // band past the top
        TractorBeamPacket.Payload read = TractorBeamPacket.read(bad);
        assertEquals(6L, read.sourceId());
        assertEquals(List.of(), read.beams());

        FriendlyByteBuf overCount = buffer();
        overCount.writeLong(7L);
        overCount.writeByte(200);
        for (int index = 0; index < TractorWire.MAX_BEAMS_PER_SHIP + 2; index++) {
            writeRaw(overCount, index, 1, 1, TractorMode.HOLD.ordinal(), 0);
        }
        TractorBeamPacket.Payload capped = TractorBeamPacket.read(overCount);
        assertEquals(TractorWire.MAX_BEAMS_PER_SHIP, capped.beams().size());
        assertEquals(0, overCount.readableBytes(), "trailing bytes are drained");
    }

    @Test
    @DisplayName("a payload over the per-ship cap is refused on the server side")
    void payloadCap() {
        List<TractorBeamSample> tooMany = new ArrayList<>(full());
        tooMany.add(beam(9.0, TractorMode.HOLD, 0, TractorBeamPhase.HELD));

        assertThrows(IllegalArgumentException.class, () -> new TractorBeamPacket.Payload(1L, tooMany));
    }

    private static void writeRaw(FriendlyByteBuf buf, double x, double y, double z, int mode, int band) {
        buf.writeDouble(x);
        buf.writeDouble(y);
        buf.writeDouble(z);
        buf.writeLong(12L);
        buf.writeDouble(0.5);
        buf.writeDouble(0.5);
        buf.writeDouble(0.5);
        buf.writeByte(mode);
        buf.writeByte(band);
        buf.writeByte(TractorBeamPhase.HELD.ordinal());
    }

    /** Every class a payload can hold, through record components and their type arguments. */
    private static Set<Class<?>> reachableTypes(Class<?> root) {
        Set<Class<?>> seen = new HashSet<>();
        Deque<Type> pending = new ArrayDeque<>(List.of(root));
        while (!pending.isEmpty()) {
            Type type = pending.pop();
            if (type instanceof ParameterizedType parameterized) {
                pending.push(parameterized.getRawType());
                for (Type argument : parameterized.getActualTypeArguments()) {
                    pending.push(argument);
                }
                continue;
            }
            if (!(type instanceof Class<?> type0) || !seen.add(type0)) {
                continue;
            }
            if (type0.isRecord()) {
                for (RecordComponent component : type0.getRecordComponents()) {
                    pending.push(component.getGenericType());
                }
            }
        }
        return seen;
    }
}
