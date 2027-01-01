package dev.voidcraft.adapter.fabric.client.gamepad;

import dev.voidcraft.client.gamepad.Pad.Layout;
import java.io.IOException;
import java.io.OutputStream;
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
    private static final Path KERNEL = CFG.resolveSibling("kernel32.dll");
    private static final Path HID = CFG.resolveSibling("hid.dll");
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
        return product.connect(target.contains("vid&"), output(target, 0));
    }

    /** Open an existing interface with sharing. A zero length asks Windows for the collection's report size. */
    static OutputStream output(String path, int length) throws Exception {
        NativeCall open = link(KERNEL, "CreateFile2", "ppiiip");
        NativeCall close = link(KERNEL, "CloseHandle", "ip");
        NativeCall write = link(KERNEL, "WriteFile", "ippipp");
        byte[] encoded = (path + '\0').getBytes(StandardCharsets.UTF_16LE);
        ByteBuffer name = Motors.buffer(encoded.length).put(encoded).flip();
        long handle = open.invoke(name, 0x40000000, 3, 3, 0L); // GENERIC_WRITE, SHARE_READ | WRITE, OPEN_EXISTING
        if (handle == -1L || handle == 0L) {
            throw new IOException("Cannot open HID device");
        }
        try {
            int size = length == 0 ? reportSize(handle) : length;
            if (size <= 0 || size > 1024) {
                throw new IOException("Unsupported HID report length");
            }
            return new OutputStream() {
                private final ByteBuffer data = Motors.buffer(size);
                private final ByteBuffer count = Motors.buffer(4);
                private boolean closed;

                @Override
                public void write(int value) throws IOException {
                    write(new byte[] {(byte) value});
                }

                @Override
                public void write(byte[] payload, int start, int n) throws IOException {
                    if (closed || n > size) {
                        throw new IOException("Invalid HID report");
                    }
                    data.clear().put(payload, start, n);
                    while (data.hasRemaining()) {
                        data.put((byte) 0);
                    }
                    data.flip();
                    try {
                        if (write.invoke(handle, data, size, count, 0L) == 0 || count.getInt(0) != size) {
                            throw new IOException("HID write failed");
                        }
                    } catch (Exception disconnected) {
                        throw new IOException(disconnected);
                    }
                }

                @Override
                public void close() throws IOException {
                    if (!closed) {
                        closed = true;
                        try {
                            close.invoke(handle);
                        } catch (Exception failed) {
                            throw new IOException(failed);
                        }
                    }
                }
            };
        } catch (Exception | LinkageError failed) {
            close.invoke(handle);
            throw failed;
        }
    }

    private static int reportSize(long handle) throws Exception {
        NativeCall get = link(HID, "HidD_GetPreparsedData", "bpp");
        NativeCall free = link(HID, "HidD_FreePreparsedData", "bp");
        NativeCall caps = link(HID, "HidP_GetCaps", "ipp");
        ByteBuffer pointer = Motors.buffer(8);
        if ((get.invoke(handle, pointer) & 255) == 0) {
            return 0;
        }
        long table = pointer.getLong(0);
        try {
            ByteBuffer info = Motors.buffer(64);
            // HIDP_CAPS, USAGE_PAGE_GENERIC, joystick or gamepad only.
            if (caps.invoke(table, info) < 0 || info.getShort(2) != 1
                    || (info.getShort(0) != 4 && info.getShort(0) != 5)) {
                return 0;
            }
            return Short.toUnsignedInt(info.getShort(6));
        } finally {
            free.invoke(table);
        }
    }

    private static NativeCall link(Path dll, String name, String signature) throws Exception {
        return Runtime.version().feature() >= 22 ? NativeCall.link(dll, name, signature) : Legacy.device(dll, name);
    }

    private static NativeCall call(String name, String signature) throws Exception {
        if (Runtime.version().feature() >= 22) {
            return NativeCall.link(CFG, name, signature);
        }
        return Legacy.call(name);
    }

    private static final class Legacy {
        private static final WindowsLibrary LIB = new WindowsLibrary(CFG.toString());

        private static final WindowsLibrary IO = new WindowsLibrary(KERNEL.toString());
        private static final WindowsLibrary PARSER = new WindowsLibrary(HID.toString());

        static NativeCall device(Path library, String name) {
            long fn = (library.equals(KERNEL) ? IO : PARSER).getFunctionAddress(name);
            if (fn == 0) {
                throw new UnsatisfiedLinkError(name);
            }
            return switch (name) {
                case "CreateFile2" -> a -> JNI.callPPP(MemoryUtil.memAddress((ByteBuffer) a[0]),
                        (int) a[1], (int) a[2], (int) a[3], 0L, fn);
                case "WriteFile" -> a -> JNI.callPPPPI((long) a[0], MemoryUtil.memAddress((ByteBuffer) a[1]),
                        (int) a[2], MemoryUtil.memAddress((ByteBuffer) a[3]), 0L, fn);
                case "CloseHandle", "HidD_FreePreparsedData" -> a -> JNI.callPI((long) a[0], fn);
                case "HidD_GetPreparsedData", "HidP_GetCaps" ->
                        a -> JNI.callPPI((long) a[0], MemoryUtil.memAddress((ByteBuffer) a[1]), fn);
                default -> throw new IllegalArgumentException(name);
            };
        }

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
