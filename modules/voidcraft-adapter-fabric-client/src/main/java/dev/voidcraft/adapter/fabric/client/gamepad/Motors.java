package dev.voidcraft.adapter.fabric.client.gamepad;

import dev.voidcraft.client.gamepad.Pad.Layout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Locale;

/** Native boundary. Never send a report to an unrecognised product or an ambiguous group of devices. */
interface Motors {
    Motors SILENT = (low, high, rgb) -> { };

    void set(int low, int high, int rgb) throws Exception;

    default void close() {
        try {
            set(0, 0, 0);
        } catch (Exception | LinkageError unplugged) {
            // Removal can happen between polling and output.
        }
    }

    static Motors open(Layout layout) throws Exception {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.startsWith("windows") && layout == Layout.XBOX) {
            return XInput.open();
        }
        if (os.startsWith("linux")) {
            return LinuxOutput.open(layout);
        }
        return os.startsWith("windows") ? WindowsHid.open(layout) : SILENT;
    }

    static ByteBuffer buffer(int size) {
        return ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder());
    }
}
