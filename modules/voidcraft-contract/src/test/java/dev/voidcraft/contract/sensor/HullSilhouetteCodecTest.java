package dev.voidcraft.contract.sensor;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.sensor.ContactToken;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** ADR-0134: the silhouette payload is strict, bounded, and the same shell both ways. */
class HullSilhouetteCodecTest {

    private final HullSilhouetteCodec codec = new HullSilhouetteCodec();

    private static HullSilhouetteProjection box(int x, int y, int z) {
        BitSet shell = new BitSet();
        for (int i = 0; i < x; i++) {
            for (int j = 0; j < y; j++) {
                for (int k = 0; k < z; k++) {
                    if (i == 0 || j == 0 || k == 0 || i == x - 1 || j == y - 1 || k == z - 1) {
                        shell.set((i * y + j) * z + k);
                    }
                }
            }
        }
        return new HullSilhouetteProjection(new ContactToken(7), x, y, z, shell);
    }

    @Test
    void designatedExteriorIsStillOneBoundedPacket() {
        var strake = box(41, 15, 100);
        assertTrue(codec.fits(strake));
        byte[] good = codec.encode(strake);
        assertTrue(good.length <= 2048);
        assertEquals(strake, codec.decode(good));
        assertThrows(MalformedContactPayloadException.class, () -> codec.decode(Arrays.copyOf(good, good.length - 1)));
        assertThrows(MalformedContactPayloadException.class, () -> codec.decode(Arrays.copyOf(good, good.length + 1)));
        byte[] altered = good.clone();
        altered[12] = 1;
        assertThrows(MalformedContactPayloadException.class, () -> codec.decode(altered));
        assertThrows(IllegalArgumentException.class, () -> box(100, 100, 100));
        byte[] noise = new byte[10000];
        new Random(12).nextBytes(noise);
        var dense = new HullSilhouetteProjection(new ContactToken(8), 40, 20, 100, BitSet.valueOf(noise));
        assertFalse(codec.fits(dense));
        assertThrows(IllegalArgumentException.class, () -> codec.encode(dense));
    }

    @Test
    void aShellRoundTrips() {
        for (int[] size : new int[][] {{1, 1, 1}, {16, 4, 6}, {12, 9, 32}, {32, 8, 32}}) {
            HullSilhouetteProjection shell = box(size[0], size[1], size[2]);
            HullSilhouetteProjection back = codec.decode(codec.encode(shell));
            assertEquals(shell.contact(), back.contact());
            assertEquals(shell.sizeX(), back.sizeX());
            assertEquals(shell.sizeY(), back.sizeY());
            assertEquals(shell.sizeZ(), back.sizeZ());
            assertEquals(shell.shell(), back.shell());
        }
    }

    @Test
    void aTypicalHullIsSmallAndFitsSaysWhatEncodeWillDo() {
        assertTrue(codec.encode(box(12, 9, 32)).length < 400, "a hull-shaped shell is a few hundred bytes");
        HullSilhouetteProjection cube = box(32, 32, 32);
        boolean encodes;
        try {
            encodes = codec.encode(cube).length <= HullSilhouetteCodec.MAXIMUM_BYTES;
        } catch (IllegalArgumentException tooLong) {
            encodes = false;
        }
        assertEquals(encodes, codec.fits(cube));
    }

    @Test
    void aLatticeTooBigForTheWireIsRefusedAndASixteenCellGridNeverIs() {
        BitSet lattice = new BitSet();
        for (int bit = 0; bit < 32 * 32 * 32; bit += 2) {
            lattice.set(bit);
        }
        HullSilhouetteProjection fine = new HullSilhouetteProjection(new ContactToken(1), 32, 32, 32, lattice);
        assertFalse(codec.fits(fine));
        assertThrows(IllegalArgumentException.class, () -> codec.encode(fine));
        BitSet coarse = new BitSet();
        for (int bit = 0; bit < 16 * 16 * 16; bit += 2) {
            coarse.set(bit);
        }
        HullSilhouetteProjection sixteen = new HullSilhouetteProjection(new ContactToken(1), 16, 16, 16, coarse);
        assertTrue(codec.fits(sixteen));
        assertEquals(sixteen.shell(), codec.decode(codec.encode(sixteen)).shell());
    }

    @Test
    void markersAreBoundedCanonicalAndStrictlyDecoded() {
        HullSilhouetteProjection.Marker p = new HullSilhouetteProjection.Marker(10, 3, -23, .25f, -.2f, .5f);
        HullSilhouetteProjection marked = new HullSilhouetteProjection(
                new ContactToken(2), 16, 16, 16, bitsOf(0), List.of(p));
        byte[] bytes = codec.encode(marked);
        assertEquals(marked, codec.decode(bytes));
        assertEquals(2, bytes[3]);
        assertTrue(codec.fits(marked));
        assertThrows(IllegalArgumentException.class, () -> new HullSilhouetteProjection(
                marked.contact(), 16, 16, 16, bitsOf(0), List.of(p, p)));
        assertThrows(IllegalArgumentException.class, () -> new HullSilhouetteProjection.Marker(
                0, 1, 2, Float.NaN, 0, 0));
        assertThrows(MalformedContactPayloadException.class,
                () -> codec.decode(Arrays.copyOf(bytes, bytes.length - 1)));
        byte[] badCount = bytes.clone();
        badCount[16] = 100;
        assertThrows(MalformedContactPayloadException.class, () -> codec.decode(badCount));
    }

    @Test
    void malformedBytesAreRefused() {
        byte[] good = codec.encode(box(8, 4, 12));
        assertThrows(MalformedContactPayloadException.class, () -> codec.decode(Arrays.copyOf(good, good.length - 1)));
        byte[] trailing = Arrays.copyOf(good, good.length + 1);
        assertThrows(MalformedContactPayloadException.class, () -> codec.decode(trailing));
        byte[] version = good.clone();
        version[3] = 9;
        assertThrows(MalformedContactPayloadException.class, () -> codec.decode(version));
        byte[] size = good.clone();
        size[12] = 33;
        assertThrows(MalformedContactPayloadException.class, () -> codec.decode(size));
        byte[] format = good.clone();
        format[15] = 7;
        assertThrows(MalformedContactPayloadException.class, () -> codec.decode(format));
        byte[] token = good.clone();
        Arrays.fill(token, 4, 12, (byte) 0);
        assertThrows(MalformedContactPayloadException.class, () -> codec.decode(token));
        assertThrows(MalformedContactPayloadException.class,
                () -> codec.decode(new byte[HullSilhouetteCodec.MAXIMUM_BYTES + 1]));
    }

    @Test
    void theEncodingIsCanonical() {
        // Re-encoding a decoded shell gives the same bytes, so a resent unchanged shell is byte for byte the first.
        // The decoder accepts only this encoding (see anEncodingThatIsNotTheCanonicalOneIsRefused).
        HullSilhouetteProjection shell = box(10, 6, 20);
        byte[] once = codec.encode(shell);
        assertArrayEquals(once, codec.encode(codec.decode(once)));
    }

    @Test
    void anEncodingThatIsNotTheCanonicalOneIsRefused() {
        // A one-cell shell, as raw bits: one byte, 0x01. Its canonical form is raw (runs would be "0, 1", two bytes,
        // which is longer), so the same shell sent as runs is refused...
        HullSilhouetteProjection one = new HullSilhouetteProjection(new ContactToken(5), 1, 1, 1, bitsOf(0));
        byte[] canonical = codec.encode(one);
        assertEquals(HullSilhouetteCodec.RAW, canonical[15]);
        byte[] asRuns = Arrays.copyOf(canonical, 18);
        asRuns[15] = HullSilhouetteCodec.RUNS;
        asRuns[16] = 0;
        asRuns[17] = 1;
        assertThrows(MalformedContactPayloadException.class, () -> codec.decode(asRuns));
        // ...and so is a run written as a longer varint than it needs.
        byte[] good = codec.encode(box(8, 4, 12));
        assertEquals(HullSilhouetteCodec.RUNS, good[15]);
        byte[] padded = new byte[good.length + 1];
        System.arraycopy(good, 0, padded, 0, 16);
        // The first run (empty cells before the first shell cell) is 0 for a box: written as 0x80 0x00.
        padded[16] = (byte) 0x80;
        padded[17] = 0x00;
        System.arraycopy(good, 17, padded, 18, good.length - 17);
        assertThrows(MalformedContactPayloadException.class, () -> codec.decode(padded));
    }

    private static BitSet bitsOf(int... bits) {
        BitSet set = new BitSet();
        for (int bit : bits) {
            set.set(bit);
        }
        return set;
    }

    @Test
    void randomBytesNeverEscapeAsAnythingButMalformed() {
        Random random = new Random(130);
        byte[] seed = codec.encode(box(9, 5, 17));
        for (int round = 0; round < 20_000; round++) {
            byte[] data = round % 2 == 0 ? seed.clone() : new byte[random.nextInt(64)];
            if (round % 2 == 0) {
                data[random.nextInt(data.length)] = (byte) random.nextInt(256);
            } else {
                random.nextBytes(data);
            }
            try {
                codec.decode(data);
            } catch (MalformedContactPayloadException expected) {
                // The only failure a decode may have.
            }
        }
    }
}
