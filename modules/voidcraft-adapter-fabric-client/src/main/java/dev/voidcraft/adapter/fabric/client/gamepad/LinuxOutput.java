package dev.voidcraft.adapter.fabric.client.gamepad;

import dev.voidcraft.client.gamepad.Pad.Layout;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.linux.LinuxLibrary;

final class LinuxOutput {
    private LinuxOutput() {
    }

    static Motors open(Layout layout) throws Exception {
        if (layout == Layout.XBOX) {
            return xbox();
        }
        return hid(layout, Path.of("/sys/class/hidraw"), Path.of("/dev"));
    }

    static Motors hid(Layout layout, Path sys, Path dev) throws IOException {
        if (!Files.isDirectory(sys)) {
            return Motors.SILENT;
        }
        Path selected = null;
        Hid kind = null;
        boolean bluetooth = false;
        try (var nodes = Files.newDirectoryStream(sys, "hidraw*")) {
            for (Path node : nodes) {
                List<String> props = Files.readAllLines(node.resolve("device/uevent"));
                for (String line : props) {
                    if (line.startsWith("HID_ID=")) {
                        String[] id = line.substring(7).split(":");
                        Hid product = Hid.identify(Integer.parseUnsignedInt(id[1], 16),
                                Integer.parseUnsignedInt(id[2], 16));
                        if (product != null && product.matches(layout)) {
                            if (selected != null) {
                                return Motors.SILENT;
                            }
                            kind = product;
                            selected = dev.resolve(node.getFileName());
                            bluetooth = id[0].equals("0005");
                        }
                    }
                }
            }
        }
        return kind == null ? Motors.SILENT
                : kind.connect(bluetooth, Files.newOutputStream(selected, StandardOpenOption.WRITE));
    }

    private static Motors xbox() throws Exception {
        // input_event and ff_effect below are the 64-bit Linux UAPI layouts.
        if (!List.of("amd64", "x86_64", "aarch64").contains(System.getProperty("os.arch"))) {
            return Motors.SILENT;
        }
        Path selected = null;
        try (var nodes = Files.newDirectoryStream(Path.of("/sys/class/input"), "event*")) {
            for (Path node : nodes) {
                Path device = node.resolve("device");
                if (Files.readString(device.resolve("id/vendor")).trim().equalsIgnoreCase("045e")
                        && Files.readString(device.resolve("name")).toLowerCase(java.util.Locale.ROOT).contains("xbox")
                        && !Files.readString(device.resolve("capabilities/ff")).trim().equals("0")) {
                    if (selected != null) {
                        return Motors.SILENT;
                    }
                    selected = Path.of("/dev/input").resolve(node.getFileName());
                }
            }
        }
        if (selected == null) {
            return Motors.SILENT;
        }
        NativeCall open = call("open", "ipi");
        NativeCall close = call("close", "ii");
        NativeCall ioctl = call("ioctl", "iilp");
        NativeCall write = call("write", "lipl");
        ByteBuffer name = Motors.buffer(128);
        name.put(selected.toString().getBytes(StandardCharsets.US_ASCII)).put((byte) 0).flip();
        int fd = (int) open.invoke(name, 0x80802); // O_CLOEXEC | O_NONBLOCK | O_RDWR
        if (fd < 0) {
            return Motors.SILENT;
        }
        return effects(fd, close, ioctl, write);
    }

    static Motors effects(int fd, NativeCall close, NativeCall ioctl, NativeCall write) {
        return new Motors() {
            private final ByteBuffer effect = Motors.buffer(48).putShort(0, (short) 0x50)
                    .putShort(2, (short) -1).putShort(10, (short) 250);
            private final ByteBuffer event = Motors.buffer(24).putShort(16, (short) 0x15);

            @Override
            public void set(int low, int high, int rgb) throws Exception {
                effect.putShort(16, (short) (low * 257)).putShort(18, (short) (high * 257));
                if (ioctl.invoke(fd, 0x40304580L, effect) < 0) {
                    throw new IOException("EVIOCSFF");
                }
                event.putShort(18, effect.getShort(2)).putInt(20, low + high > 0 ? 1 : 0);
                if (write.invoke(fd, event, 24L) != 24) {
                    throw new IOException("EV_FF");
                }
            }

            @Override
            public void close() {
                Motors.super.close();
                try {
                    close.invoke(fd); // the kernel removes the effects owned by this file
                } catch (Exception ignored) {
                    // Already disconnected.
                }
            }
        };
    }

    private static NativeCall call(String name, String signature) throws Exception {
        if (Runtime.version().feature() >= 22) {
            return NativeCall.link(null, name, signature);
        }
        return Legacy.call(name);
    }

    private static final class Legacy {
        private static final LinuxLibrary LIB = new LinuxLibrary("libc.so.6");

        static NativeCall call(String name) {
            long p = LIB.getFunctionAddress(name);
            if (p == 0) {
                throw new UnsatisfiedLinkError(name);
            }
            return switch (name) {
                case "open" -> a -> JNI.invokePI(MemoryUtil.memAddress((ByteBuffer) a[0]), (int) a[1], p);
                case "close" -> a -> JNI.invokeI((int) a[0], p);
                case "ioctl" -> a -> JNI.invokePPI((int) a[0], (long) a[1],
                        MemoryUtil.memAddress((ByteBuffer) a[2]), p);
                case "write" -> a -> JNI.invokePPP((int) a[0],
                        MemoryUtil.memAddress((ByteBuffer) a[1]), (long) a[2], p);
                default -> throw new IllegalArgumentException(name);
            };
        }
    }
}
