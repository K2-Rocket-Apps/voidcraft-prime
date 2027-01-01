package dev.voidcraft.adapter.fabric.client.gamepad;

import static org.junit.jupiter.api.Assertions.*;

import java.util.zip.CRC32;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Test;

class FeedbackTest {
    @Test
    void onlyKnownGamepadsAreEligibleForRawReports() {
        assertEquals(Hid.PS5, Hid.identify(0x054c, 0x0ce6));
        assertEquals(Hid.PS4, Hid.identify(0x054c, 0x09cc));
        assertEquals(Hid.PRO, Hid.identify(0x057e, 0x2009));
        assertNull(Hid.identify(0x057e, 0x0ce6));
        assertNull(Hid.identify(0x054c, 0x1234));
        assertNull(Hid.identify(0x1234, 0x2009));
    }

    @Test
    void reportsHaveTransportHeadersMotorsLightsAndBluetoothChecksum() {
        byte[] ds = Reports.sony(true, false, 255, 77, 0xff0000, 2);
        assertEquals(48, ds.length);
        assertEquals(2, ds[0]);
        assertEquals(77, ds[3]);
        assertEquals(-1, ds[4]);
        assertEquals(-1, ds[45]);
        byte[] bt = Reports.sony(false, true, 0, 0, 0, 0);
        assertEquals(78, bt.length);
        assertEquals(0x11, bt[0]);
        CRC32 crc = new CRC32();
        crc.update(0xa2);
        crc.update(bt, 0, 74);
        assertEquals((int) crc.getValue(), ByteBuffer.wrap(bt).order(ByteOrder.LITTLE_ENDIAN).getInt(74));
        byte[] stop = Reports.pro(0, 0, 19);
        assertEquals(3, stop[1]);
        assertArrayEquals(new byte[] {0, 1, 64, 64}, java.util.Arrays.copyOfRange(stop, 2, 6));
        assertFalse(java.util.Arrays.equals(stop, Reports.pro(255, 0, 19)));
    }
}
