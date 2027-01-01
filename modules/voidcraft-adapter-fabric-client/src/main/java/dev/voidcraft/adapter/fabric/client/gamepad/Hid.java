package dev.voidcraft.adapter.fabric.client.gamepad;

import dev.voidcraft.client.gamepad.Pad.Layout;
import java.io.IOException;
import java.io.OutputStream;

enum Hid {
    PS4, PS5, PRO;

    static Hid identify(int vendor, int product) {
        if (vendor == 0x054c) {
            return switch (product) {
                case 0x05c4, 0x09cc -> PS4;
                case 0x0ce6, 0x0df2 -> PS5;
                default -> null;
            };
        }
        return vendor == 0x057e && product == 0x2009 ? PRO : null;
    }

    boolean matches(Layout layout) {
        return layout == (this == PRO ? Layout.SWITCH : Layout.PS);
    }

    Motors connect(boolean bluetooth, OutputStream output) throws IOException {
        if (this == PRO) {
            byte[] enable = Reports.pro(0, 0, 0);
            enable[0] = 1;
            enable[10] = 0x48;
            enable[11] = 1;
            try {
                output.write(enable);
            } catch (IOException failed) {
                output.close();
                throw failed;
            }
        }
        return new Motors() {
            private int sequence = 1;

            @Override
            public void set(int low, int high, int rgb) throws IOException {
                output.write(Hid.this == PRO ? Reports.pro(low, high, sequence++)
                        : Reports.sony(Hid.this == PS5, bluetooth, low, high, rgb, sequence++));
            }

            @Override
            public void close() {
                Motors.super.close();
                try {
                    output.close();
                } catch (IOException disconnected) {
                    // No device remains to stop.
                }
            }
        };
    }
}
