package dev.voidcraft.client.lumen.runtime;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.regex.Pattern;

/**
 * What the player's machine has, as far as the game can tell cheaply (ADR-0136 D10): enough to recommend a model tier
 * and a thread count before anything is downloaded. Every reading is optional and the probe never fails: a missing
 * value makes the recommendation more cautious, never the game crash.
 *
 * <p>Nothing here starts a process. Graphics hardware is read where the operating system publishes it as files
 * (Linux's {@code /sys/class/drm} and the NVIDIA driver's {@code /proc} entries) or is implied by the platform (Apple
 * silicon has a Metal GPU sharing main memory); on Windows, where only WMI or a helper program would say, the GPU is
 * reported as unknown.
 *
 * @param platform the platform, empty when no official runtime build exists for it
 * @param logicalCores the logical processors the JVM may use
 * @param totalMemoryBytes physical memory (a container's limit inside a container)
 * @param availableMemoryBytes memory that could be given to a new process now without swapping
 * @param freeDiskBytes usable space on the volume that holds the Lumen data directory
 * @param gameMaxHeapBytes the game's own maximum heap, which the model must not be planned into
 * @param gpu the most capable graphics adapter found, when one was
 */
public record HardwareProfile(Optional<Platform> platform, int logicalCores, OptionalLong totalMemoryBytes,
        OptionalLong availableMemoryBytes, OptionalLong freeDiskBytes, long gameMaxHeapBytes, Optional<Gpu> gpu) {

    /** Who made a graphics adapter. */
    public enum GpuVendor {
        NVIDIA,
        AMD,
        INTEL,
        APPLE,
        OTHER
    }

    /**
     * A graphics adapter.
     *
     * @param vendor who made it
     * @param name what the driver calls it, or the vendor's name when it does not say
     * @param memoryBytes its dedicated memory, when the driver publishes it cheaply
     * @param unifiedMemory whether it shares main memory with the processor (Apple silicon)
     */
    public record Gpu(GpuVendor vendor, String name, OptionalLong memoryBytes, boolean unifiedMemory) {

        public Gpu {
            Objects.requireNonNull(vendor, "vendor");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(memoryBytes, "memoryBytes");
        }
    }

    private static final Pattern DRM_CARD = Pattern.compile("card[0-9]+");

    public HardwareProfile {
        Objects.requireNonNull(platform, "platform");
        Objects.requireNonNull(totalMemoryBytes, "totalMemoryBytes");
        Objects.requireNonNull(availableMemoryBytes, "availableMemoryBytes");
        Objects.requireNonNull(freeDiskBytes, "freeDiskBytes");
        Objects.requireNonNull(gpu, "gpu");
        if (logicalCores < 1) {
            throw new IllegalArgumentException("a machine has at least one core");
        }
    }

    /**
     * Reads this machine.
     *
     * @param dataDir the Lumen data directory (it need not exist yet; the nearest existing parent's volume is read)
     * @return what could be read
     */
    public static HardwareProfile probe(Path dataDir) {
        Optional<Platform> platform = Platform.current();
        int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
        OptionalLong beanTotal = OptionalLong.empty();
        OptionalLong beanFree = OptionalLong.empty();
        try {
            long[] bean = SunBean.read();
            if (bean[0] > 0) {
                beanTotal = OptionalLong.of(bean[0]);
            }
            if (bean[1] >= 0) {
                beanFree = OptionalLong.of(bean[1]);
            }
        } catch (RuntimeException | LinkageError unavailable) {
            // A runtime without the jdk.management module: fall back to what the operating system publishes.
        }
        MemInfo meminfo = MemInfo.NONE;
        if (platform.map(p -> p.os() == Platform.Os.LINUX).orElse(false)) {
            meminfo = readMeminfo(Path.of("/proc/meminfo"));
        }
        OptionalLong total = smallest(beanTotal, meminfo.total());
        // Linux's MemAvailable counts reclaimable page cache, which the bean's "free" does not, so it is the honest
        // figure on a desktop; a container's limit still caps it.
        OptionalLong available = meminfo.available().isPresent() ? smallest(meminfo.available(), total) : beanFree;
        Optional<Gpu> gpu = Optional.empty();
        if (platform.isPresent()) {
            Platform p = platform.get();
            if (p.os() == Platform.Os.MACOS && p.arch() == Platform.Arch.ARM64) {
                gpu = Optional.of(new Gpu(GpuVendor.APPLE, "Apple silicon (Metal)", total, true));
            } else if (p.os() == Platform.Os.LINUX) {
                gpu = linuxGpu(Path.of("/sys/class/drm"), Path.of("/proc/driver/nvidia/gpus"));
            }
        }
        return new HardwareProfile(platform, cores, total, available, freeDisk(dataDir),
                Runtime.getRuntime().maxMemory(), gpu);
    }

    /** @return one line for the settings screen */
    public String summary() {
        StringBuilder line = new StringBuilder();
        line.append(platform.map(Platform::id).orElse("unsupported platform"));
        line.append(", ").append(logicalCores).append(logicalCores == 1 ? " core" : " cores");
        line.append(", ").append(totalMemoryBytes.isPresent() ? gib(totalMemoryBytes.getAsLong()) : "unknown")
                .append(" RAM");
        if (availableMemoryBytes.isPresent()) {
            line.append(" (").append(gib(availableMemoryBytes.getAsLong())).append(" available)");
        }
        line.append(", ").append(freeDiskBytes.isPresent() ? gib(freeDiskBytes.getAsLong()) : "unknown")
                .append(" free disk");
        line.append(", ").append(gpu.map(g -> g.name() + (g.memoryBytes().isPresent() && !g.unifiedMemory()
                ? " " + gib(g.memoryBytes().getAsLong()) : "")).orElse("no GPU detected"));
        return line.toString();
    }

    /**
     * @param bytes a size
     * @return it in GiB with one decimal
     */
    static String gib(long bytes) {
        return String.format(Locale.ROOT, "%.1f GiB", bytes / (double) (1L << 30));
    }

    private static OptionalLong smallest(OptionalLong a, OptionalLong b) {
        if (a.isPresent() && b.isPresent()) {
            return OptionalLong.of(Math.min(a.getAsLong(), b.getAsLong()));
        }
        return a.isPresent() ? a : b;
    }

    /**
     * Usable space on the volume that holds a directory, or would once it is made.
     *
     * @param dir the directory
     * @return the space, empty when no parent of it exists or its volume cannot be read
     */
    static OptionalLong freeDisk(Path dir) {
        try {
            Path existing = dir.toAbsolutePath();
            while (existing != null && !Files.exists(existing)) {
                existing = existing.getParent();
            }
            if (existing == null) {
                return OptionalLong.empty();
            }
            return OptionalLong.of(Files.getFileStore(existing).getUsableSpace());
        } catch (IOException | RuntimeException unreadable) {
            return OptionalLong.empty();
        }
    }

    /**
     * Linux's memory figures, in bytes.
     *
     * @param total {@code MemTotal}
     * @param available {@code MemAvailable}
     */
    record MemInfo(OptionalLong total, OptionalLong available) {

        static final MemInfo NONE = new MemInfo(OptionalLong.empty(), OptionalLong.empty());
    }

    static MemInfo readMeminfo(Path file) {
        try {
            return parseMeminfo(Files.readAllLines(file, StandardCharsets.US_ASCII));
        } catch (IOException | RuntimeException unreadable) {
            return MemInfo.NONE;
        }
    }

    /**
     * Reads {@code /proc/meminfo}'s lines, whose values are in kibibytes.
     *
     * @param lines the file's lines
     * @return the two figures the recommendation needs
     */
    static MemInfo parseMeminfo(List<String> lines) {
        OptionalLong total = OptionalLong.empty();
        OptionalLong available = OptionalLong.empty();
        for (String line : lines) {
            if (line.startsWith("MemTotal:")) {
                total = kibibytes(line);
            } else if (line.startsWith("MemAvailable:")) {
                available = kibibytes(line);
            }
        }
        return new MemInfo(total, available);
    }

    private static OptionalLong kibibytes(String line) {
        String[] parts = line.trim().split("\\s+");
        if (parts.length < 2) {
            return OptionalLong.empty();
        }
        try {
            long value = Long.parseLong(parts[1]);
            return value < 0 ? OptionalLong.empty() : OptionalLong.of(value * 1024L);
        } catch (NumberFormatException malformed) {
            return OptionalLong.empty();
        }
    }

    /**
     * Finds the most capable graphics adapter Linux publishes. Virtual adapters (QEMU, virtio, VMware) are skipped:
     * no inference runs faster on them than on the processor.
     *
     * @param drmRoot {@code /sys/class/drm}
     * @param nvidiaRoot {@code /proc/driver/nvidia/gpus}
     * @return the adapter, empty when there is none worth naming
     */
    static Optional<Gpu> linuxGpu(Path drmRoot, Path nvidiaRoot) {
        List<Gpu> found = new ArrayList<>();
        try (DirectoryStream<Path> cards = Files.newDirectoryStream(drmRoot)) {
            for (Path card : cards) {
                if (!DRM_CARD.matcher(card.getFileName().toString()).matches()) {
                    continue;
                }
                Optional<String> vendorId = firstLine(card.resolve("device").resolve("vendor"));
                if (vendorId.isEmpty()) {
                    continue;
                }
                GpuVendor vendor = vendorOf(vendorId.get());
                if (vendor == null) {
                    continue;
                }
                OptionalLong vram = OptionalLong.empty();
                Optional<String> vramText = firstLine(card.resolve("device").resolve("mem_info_vram_total"));
                if (vramText.isPresent()) {
                    try {
                        vram = OptionalLong.of(Long.parseLong(vramText.get().trim()));
                    } catch (NumberFormatException ignored) {
                        // The amdgpu driver writes a plain byte count; anything else is left unknown.
                    }
                }
                String name = vendor == GpuVendor.NVIDIA ? nvidiaModel(nvidiaRoot).orElse("NVIDIA GPU")
                        : vendorName(vendor);
                found.add(new Gpu(vendor, name, vram, false));
            }
        } catch (IOException | RuntimeException unreadable) {
            // No DRM directory (a headless kernel) or no permission: no GPU is named.
        }
        return found.stream().max(Comparator.comparingInt(HardwareProfile::rank)
                .thenComparingLong(g -> g.memoryBytes().orElse(0L)));
    }

    private static int rank(Gpu gpu) {
        return switch (gpu.vendor()) {
            case NVIDIA -> 4;
            case AMD -> 3;
            case APPLE -> 3;
            case INTEL -> 2;
            case OTHER -> 1;
        };
    }

    /**
     * @param pciVendorId a PCI vendor id as sysfs writes it, for example {@code 0x10de}
     * @return the vendor, or {@code null} for a virtual adapter not worth naming
     */
    static GpuVendor vendorOf(String pciVendorId) {
        String id = pciVendorId.trim().toLowerCase(Locale.ROOT);
        return switch (id) {
            case "0x10de" -> GpuVendor.NVIDIA;
            case "0x1002" -> GpuVendor.AMD;
            case "0x8086" -> GpuVendor.INTEL;
            case "0x1af4", "0x1234", "0x15ad", "0x1b36", "0x1013", "0x80ee" -> null;
            default -> GpuVendor.OTHER;
        };
    }

    private static String vendorName(GpuVendor vendor) {
        return switch (vendor) {
            case NVIDIA -> "NVIDIA GPU";
            case AMD -> "AMD GPU";
            case INTEL -> "Intel GPU";
            case APPLE -> "Apple GPU";
            case OTHER -> "GPU";
        };
    }

    private static Optional<String> nvidiaModel(Path nvidiaRoot) {
        try (DirectoryStream<Path> gpus = Files.newDirectoryStream(nvidiaRoot)) {
            for (Path gpu : gpus) {
                Path information = gpu.resolve("information");
                if (!Files.isRegularFile(information)) {
                    continue;
                }
                for (String line : Files.readAllLines(information, StandardCharsets.UTF_8)) {
                    if (line.startsWith("Model:")) {
                        String model = line.substring("Model:".length()).trim();
                        if (!model.isEmpty()) {
                            return Optional.of(model);
                        }
                    }
                }
            }
        } catch (IOException | RuntimeException unreadable) {
            // The proprietary driver is not loaded, or its directory is not readable.
        }
        return Optional.empty();
    }

    private static Optional<String> firstLine(Path file) {
        try {
            if (!Files.isRegularFile(file)) {
                return Optional.empty();
            }
            List<String> lines = Files.readAllLines(file, StandardCharsets.US_ASCII);
            return lines.isEmpty() ? Optional.empty() : Optional.of(lines.get(0));
        } catch (IOException | RuntimeException unreadable) {
            return Optional.empty();
        }
    }

    /**
     * Kept in its own class so a runtime without {@code com.sun.management} fails here, where the probe catches it,
     * rather than when the whole profile class is linked.
     */
    private static final class SunBean {

        private SunBean() {
        }

        /** @return total and free physical memory in bytes, -1 where unknown */
        static long[] read() {
            java.lang.management.OperatingSystemMXBean bean = ManagementFactory.getOperatingSystemMXBean();
            if (bean instanceof com.sun.management.OperatingSystemMXBean sun) {
                return new long[] {sun.getTotalMemorySize(), sun.getFreeMemorySize()};
            }
            return new long[] {-1, -1};
        }
    }
}
