package dev.voidcraft.adapter.fabric.client.gamepad;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.zip.CRC32;

/** USB and Bluetooth output payloads. The first byte is always the report ID. */
final class Reports {
    private Reports() {
    }

    static byte[] sony(boolean sense, boolean bluetooth, int low, int high, int rgb, int sequence) {
        byte[] report = new byte[bluetooth ? 78 : sense ? 48 : 32];
        int base = bluetooth ? 3 : 1;
        if (sense) {
            report[0] = (byte) (bluetooth ? 0x31 : 0x02);
            if (bluetooth) {
                report[1] = (byte) (sequence << 4);
                report[2] = 0x10;
            }
            report[base] = 3;
            report[base + 1] = 4;
        } else {
            report[0] = (byte) (bluetooth ? 0x11 : 5);
            if (bluetooth) {
                report[1] = (byte) 0xc0;
                report[2] = 0x20;
            }
            report[base] = 3;
        }
        int motor = base + (sense ? 2 : 3);
        report[motor] = (byte) high;
        report[motor + 1] = (byte) low;
        int light = base + (sense ? 44 : 5);
        report[light] = (byte) (rgb >>> 16);
        report[light + 1] = (byte) (rgb >>> 8);
        report[light + 2] = (byte) rgb;
        if (bluetooth) {
            CRC32 crc = new CRC32();
            crc.update(0xa2);
            crc.update(report, 0, 74);
            ByteBuffer.wrap(report).order(ByteOrder.LITTLE_ENDIAN).putInt(74, (int) crc.getValue());
        }
        return report;
    }

    static byte[] pro(int low, int high, int sequence) {
        byte[] report = new byte[49];
        report[0] = 0x10;
        report[1] = (byte) (sequence & 15);
        // 320 Hz carrier / 160 Hz low band, amplitude capped at the safe 1.0 table entry.
        for (int i : new int[] {2, 6}) {
            int amplitude = (i == 2 ? low : high) * 100 / 255;
            report[i + 1] = (byte) (1 | amplitude << 1);
            report[i + 2] = (byte) (0x40 | (amplitude & 1) << 7);
            report[i + 3] = (byte) (0x40 + amplitude / 2);
        }
        return report;
    }
}
