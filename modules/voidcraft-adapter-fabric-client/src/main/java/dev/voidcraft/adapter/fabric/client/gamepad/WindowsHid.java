package dev.voidcraft.adapter.fabric.client.gamepad;

import dev.voidcraft.client.gamepad.Pad.Layout;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.Pattern;
import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.windows.WindowsLibrary;

/** Enumerate only GUID_DEVINTERFACE_HID interfaces present now. Never open arbitrary paths from a profile. */
final class WindowsHid {
    private static final Path CFG = Path.of(System.getenv("SystemRoot"), "System32", "cfgmgr32.dll");
    private static final Pattern IDS = Pattern.compile("vid&?(?:[0-9a-f]{4})?_?([0-9a-f]{4}).*?pid[_&]([0-9a-f]{4})");

    private WindowsHid() {
    }

    static Motors open(Layout layout) throws Exception {
        ByteBuffer guid = Motors.buffer(16);
        guid.putLong(0, 0x11cf_f16f_4d1e55b2L);
        // {4D1E55B2-F16F-11CF-88CB-001111000030}
        guid.putLong(8, 0x300000111100cb88L);
        ByteBuffer count = Motors.buffer(4);
        if (call("CM_Get_Device_Interface_List_SizeW", "ipppi").invoke(count, guid, 0L, 0) != 0) {
            return Motors.SILENT;
        }
        int size = count.getInt(0);
        if (size <= 1 || size > 1_048_576) {
            return Motors.SILENT;
        }
        ByteBuffer list = Motors.buffer(size * 2);
        if (call("CM_Get_Device_Interface_ListW", "ipppii").invoke(guid, 0L, list, size, 0) != 0) {
            return Motors.SILENT;
        }
        String target = null;
        Hid product = null;
        for (String name : StandardCharsets.UTF_16LE.decode(list).toString().split("\\x00")) {
            String path = name.toLowerCase(Locale.ROOT);
            if (!path.startsWith("\\\\?\\hid#")) {
                continue;
            }
            var match = IDS.matcher(path);
            if (!match.find()) {
                continue;
            }
            Hid kind = Hid.identify(Integer.parseInt(match.group(1), 16), Integer.parseInt(match.group(2), 16));
            if (kind != null && kind.matches(layout)) {
                if (target != null) {
                    return Motors.SILENT;
                }
                target = path;
                product = kind;
            }
        }
        if (product == null) {
            return Motors.SILENT;
        }
        // The OS opens the HID interface itself. Each unbuffered write is one output report.
        return product.connect(target.contains("vid&"), new FileOutputStream(target));
    }

    private static NativeCall call(String name, String signature) throws Exception {
        if (Runtime.version().feature() >= 22) {
            return NativeCall.link(CFG, name, signature);
        }
        return Legacy.call(name);
    }

    private static final class Legacy {
        private static final WindowsLibrary LIB = new WindowsLibrary(CFG.toString());

        static NativeCall call(String name) {
            long address = LIB.getFunctionAddress(name);
            if (address == 0) {
                throw new UnsatisfiedLinkError(name);
            }
            return args -> args.length == 4
                    ? JNI.callPPPI(MemoryUtil.memAddress((ByteBuffer) args[0]),
                            MemoryUtil.memAddress((ByteBuffer) args[1]), 0L, 0, address)
                    : JNI.callPPPI(MemoryUtil.memAddress((ByteBuffer) args[0]), 0L,
                            MemoryUtil.memAddress((ByteBuffer) args[2]), (int) args[3], 0, address);
        }
    }
}
