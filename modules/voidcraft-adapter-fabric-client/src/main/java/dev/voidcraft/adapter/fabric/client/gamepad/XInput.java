package dev.voidcraft.adapter.fabric.client.gamepad;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.windows.WindowsLibrary;

final class XInput {
    private XInput() {
    }

    static Motors open() throws Exception {
        Path path = Path.of(System.getenv("SystemRoot"), "System32", "xinput1_4.dll");
        NativeCall get;
        NativeCall set;
        if (Runtime.version().feature() >= 22) {
            get = NativeCall.link(path, "XInputGetState", "iip");
            set = NativeCall.link(path, "XInputSetState", "iip");
        } else {
            // Minecraft 1.20.1 runs on Java 17. Use the bundled LWJGL call bridge for the identical ABI.
            get = Legacy.call("XInputGetState");
            set = Legacy.call("XInputSetState");
        }
        int slot = -1;
        ByteBuffer state = Motors.buffer(16);
        for (int i = 0; i < 4; ++i) {
            if (get.invoke(i, state) == 0) {
                if (slot >= 0) {
                    return Motors.SILENT;
                }
                slot = i;
            }
        }
        if (slot < 0) {
            return Motors.SILENT;
        }
        int index = slot;
        ByteBuffer speed = Motors.buffer(4);
        return (low, high, rgb) -> {
            speed.putShort(0, (short) (low * 257)).putShort(2, (short) (high * 257));
            if (set.invoke(index, speed) != 0) {
                throw new java.io.IOException("XInput device removed");
            }
        };
    }

    private static final class Legacy {
        private static final WindowsLibrary DLL = new WindowsLibrary(
                Path.of(System.getenv("SystemRoot"), "System32", "xinput1_4.dll").toString());

        private static NativeCall call(String name) {
            long address = DLL.getFunctionAddress(name);
            if (address == 0) {
                throw new UnsatisfiedLinkError(name);
            }
            return args -> JNI.callPI((int) args[0], MemoryUtil.memAddress((ByteBuffer) args[1]), address);
        }
    }
}
