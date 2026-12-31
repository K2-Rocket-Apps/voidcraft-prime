package dev.voidcraft.model.hull;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FrozenSectionTest {

    private final int[] states = new int[4096];
    private final byte[] lights = new byte[4096];

    @Test
    void theBuilderCannotChangeAPublishedSectionOrItsHash() {
        states[4095] = 110000;
        lights[31] = (byte) 0xf7;
        Map<Integer, Byte> looks = new HashMap<>(Map.of(17, (byte) 49));
        var snap = new FrozenSection(0x1fffff, 6, states, lights, looks);
        int hash = snap.hashCode();
        looks.clear();
        assertNotEquals(hash, new FrozenSection(0x1fffff, 6, states, lights, looks).hashCode());
        Arrays.fill(states, 0);
        Arrays.fill(lights, (byte) 0);
        assertEquals(0x1fffff, snap.number());
        assertEquals(6, snap.version());
        assertEquals(110000, snap.stateId(4095));
        assertEquals(247, snap.light(31));
        assertEquals(49, snap.look(17));
        assertEquals(0, snap.look(18));
        assertEquals(hash, snap.hashCode());
    }

    @Test
    void oneByteAndTwoBytePalettesAndSparseLooksRoundTripExactly() throws IOException {
        for (int count : new int[] {1, 256, 257, 4096}) {
            for (int i = 0; i < 4096; i++) {
                states[i] = 65536 + i % count;
                lights[i] = (byte) (i * 31);
            }
            var src = new FrozenSection(81, 20, states, lights, Map.of(4094, (byte) 8, 4, (byte) -1));
            byte[] bytes = encode(src);
            FrozenSection copy = decode(bytes);
            assertEquals(src, copy);
            assertEquals(src.hashCode(), copy.hashCode());
            assertArrayEquals(bytes, encode(copy));
            assertThrows(IOException.class, () -> decode(Arrays.copyOf(bytes, bytes.length - 1)));
        }
    }

    @Test
    void theSectionAndItsDeltasAcceptExactlyTheSameLooks() throws IOException {
        for (int value : new int[] {0, 21, 255}) {
            byte look = (byte) value;
            var delta = new CellChange(0, (short) 1, (byte) 0, 0, look, (byte) 0);
            var section = new FrozenSection(0, 0, states, lights, Map.of(1, look));
            assertEquals(delta.look(), decode(encode(section)).look(1));
        }
        for (int value : new int[] {22, 49, 254}) {
            byte look = (byte) value;
            assertThrows(IllegalArgumentException.class, () ->
                    new CellChange(0, (short) 1, (byte) 0, 0, look, (byte) 0));
            assertThrows(IllegalArgumentException.class, () ->
                    new FrozenSection(0, 0, states, lights, Map.of(1, look)));
        }
    }

    @Test
    void reservedLooksAreRefusedOnTheWire() throws IOException {
        byte[] data = encode(new FrozenSection(0, 0, states, lights, Map.of(7, (byte) 21)));
        for (int value : new int[] {0, 22, 49, 254}) {
            data[data.length - 1] = (byte) value;
            assertThrows(IOException.class, () -> decode(data));
        }
    }

    @Test
    void aCorruptIndexCannotReadAnotherStateOrLeaveTheSection() throws IOException {
        byte[] bytes = encode(new FrozenSection(5, 2, states, lights, Map.of()));
        bytes[0] = 64;
        assertThrows(IOException.class, () -> decode(bytes));
        bytes[0] = 0;
        bytes[8] = 127;
        assertThrows(IOException.class, () -> decode(bytes));
    }

    @Test
    void invalidAddressesAndNegativeStateIdsFailAtTheWriter() {
        assertThrows(IllegalArgumentException.class, () -> new FrozenSection(1 << 21, 0, states, lights, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new FrozenSection(0, 0, states, new byte[3], Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new FrozenSection(0, 0, states, lights,
                Map.of(4096, (byte) 3)));
        var good = new FrozenSection(0, 0, states, lights, Map.of());
        assertThrows(IndexOutOfBoundsException.class, () -> good.look(-1));
        states[17] = -1;
        assertThrows(IllegalArgumentException.class, () -> new FrozenSection(0, 0, states, lights, Map.of()));
    }

    private static byte[] encode(FrozenSection value) throws IOException {
        var out = new ByteArrayOutputStream();
        SectionCodec.write(new DataOutputStream(out), value);
        return out.toByteArray();
    }

    private static FrozenSection decode(byte[] bytes) throws IOException {
        var in = new DataInputStream(new ByteArrayInputStream(bytes));
        var section = SectionCodec.read(in);
        assertEquals(0, in.available());
        return section;
    }
}
