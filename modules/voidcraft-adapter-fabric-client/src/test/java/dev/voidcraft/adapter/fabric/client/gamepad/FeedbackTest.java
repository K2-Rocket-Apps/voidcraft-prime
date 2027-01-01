package dev.voidcraft.adapter.fabric.client.gamepad;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class FeedbackTest {
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void windowsUsesAnExistingHandleAndWritesExactReports(@TempDir Path dir) throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(Runtime.version().feature() >= 22
                || getClass().getResource("/windows/x64/org/lwjgl/lwjgl.dll") != null,
                "The Java 17 bridge requires Minecraft's runtime native jar");
        Path target = dir.resolve("device.bin");
        assertThrows(IOException.class, () -> WindowsHid.output(target.toString(), 8));
        assertFalse(Files.exists(target));
        Files.createFile(target);
        try (var output = WindowsHid.output(target.toString(), 8)) {
            output.write(new byte[] {2, 3, 4});
            assertThrows(IOException.class, () -> output.write(new byte[9]));
            output.write(new byte[] {1});
        }
        assertArrayEquals(new byte[] {2, 3, 4, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0}, Files.readAllBytes(target));
    }

    @Test
    void shutdownZerosBothMotorsAndTheLight() throws Exception {
        var stream = new ByteArrayOutputStream();
        var output = Hid.PS5.connect(false, stream);
        output.set(255, 121, 0xff00ff);
        output.close();
        byte[] reports = stream.toByteArray();
        assertEquals(96, reports.length);
        assertEquals(121, reports[3]);
        assertEquals(-1, reports[4]);
        for (int i : new int[] {3, 4, 45, 46, 47}) {
            assertEquals(0, reports[48 + i]);
        }
    }

    @Test
    void linuxHidrawUsesOnlyAnUnambiguousMatchingInterface(@TempDir Path dir) throws Exception {
        Path sys = Files.createDirectories(dir.resolve("sys"));
        Path devices = Files.createDirectories(dir.resolve("dev"));
        String identity = "HID_ID=0005:0000054C:00000CE6";
        Path first = Files.createDirectories(sys.resolve("hidraw3/device"));
        Files.writeString(first.resolve("uevent"), identity);
        Path selected = Files.createFile(devices.resolve("hidraw3"));
        var ps = dev.voidcraft.client.gamepad.Pad.Layout.PS;
        var output = LinuxOutput.hid(ps, sys, devices);
        output.set(1, 2, 0xffffff);
        assertEquals(78, Files.size(selected));
        output.close();
        assertEquals(156, Files.size(selected));
        Files.writeString(Files.createDirectories(sys.resolve("hidraw4/device")).resolve("uevent"), identity);
        assertSame(Motors.SILENT, LinuxOutput.hid(ps, sys, devices));
    }

    @Test
    void linuxEvdevReusesEffectAndStopsBeforeClosing() throws Exception {
        var log = new java.util.ArrayList<Integer>();
        var motors = LinuxOutput.effects(42, a -> {
            assertEquals(42, a[0]);
            log.add(-1);
            return 0;
        }, a -> {
            assertEquals(0x40304580L, a[1]);
            ByteBuffer e = (ByteBuffer) a[2];
            assertEquals(0x50, e.getShort(0));
            assertEquals(log.isEmpty() ? -1 : 4, e.getShort(2));
            assertEquals(log.isEmpty() ? 2570 : 0, e.getShort(16));
            e.putShort(2, (short) 4);
            return 0;
        }, a -> {
            ByteBuffer event = (ByteBuffer) a[1];
            assertEquals(4, event.getShort(18));
            log.add(event.getInt(20));
            return 24;
        });
        motors.set(10, 20, 0);
        motors.close();
        assertEquals(java.util.List.of(1, 0, -1), log);
    }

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
