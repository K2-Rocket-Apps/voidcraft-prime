package dev.voidcraft.client.lumen.runtime;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.regex.Pattern;

/**
 * What the player's machine has (ADR-0136 D10): enough to recommend a model tier, a {@code llama-server} build and the
 * GPU it runs on before anything is downloaded. Every reading is optional and the probe never fails: a missing value
 * makes the recommendation more cautious, never the game crash.
 *
 * <p>{@link #probe} is cheap and starts no process: memory, cores, disk, and graphics hardware only where the
 * operating system publishes it as files (Linux's {@code /sys/class/drm} and the NVIDIA driver's {@code /proc}
 * entries) or the platform implies it (Apple silicon has a Metal GPU sharing main memory). Every graphics adapter with
 * its kind, its own memory, its driver and whether Vulkan exposes it comes from {@link GpuProbe#scan}, which asks the
 * operating system's own tools in bounded helper processes and is run off the game's threads.
 *
 * @param platform the platform, empty when no official runtime build exists for it
 * @param logicalCores the logical processors the JVM may use
 * @param totalMemoryBytes physical memory (a container's limit inside a container)
 * @param availableMemoryBytes memory that could be given to a new process now without swapping
 * @param freeDiskBytes usable space on the volume that holds the Lumen data directory
 * @param gameMaxHeapBytes the game's own maximum heap, which the model must not be planned into
 * @param gpus every graphics adapter found, in the order the operating system lists them; virtual adapters are left
 *     out
 * @param scan how the adapters were read, and what each source said
 */
public record HardwareProfile(Optional<Platform> platform, int logicalCores, OptionalLong totalMemoryBytes,
        OptionalLong availableMemoryBytes, OptionalLong freeDiskBytes, long gameMaxHeapBytes, List<Gpu> gpus,
        GpuScan scan) {

    /** Who made a graphics adapter. */
    public enum GpuVendor {
        NVIDIA,
        AMD,
        INTEL,
        APPLE,
        OTHER
    }

    /** Whether a graphics adapter has memory of its own. */
    public enum GpuKind {
        /** A card or chip with its own memory. */
        DISCRETE,
        /** Part of the processor, sharing main memory (an APU, Intel's graphics, Apple silicon). */
        INTEGRATED,
        /** Neither the driver nor Vulkan said, and its name does not settle it. */
        UNKNOWN
    }

    /** Whether llama.cpp's Vulkan build can reach an adapter. */
    public enum VulkanSupport {
        /** {@code vulkaninfo} listed it. */
        EXPOSED,
        /** {@code vulkaninfo} ran and did not list it, or found no Vulkan driver at all. */
        NOT_EXPOSED,
        /** Nothing said: {@code vulkaninfo} is not installed, failed, or was not run. */
        UNKNOWN
    }

    /**
     * A graphics adapter.
     *
     * @param vendor who made it
     * @param name what the driver calls it, or the vendor's name when it does not say
     * @param kind whether it has memory of its own
     * @param memoryBytes its own memory: the 64-bit figure from the driver's registry entry or {@code nvidia-smi},
     *     never WMI's 32-bit {@code AdapterRAM}, which stops at 4 GiB; for an integrated adapter, the share of main
     *     memory reserved for it
     * @param freeMemoryBytes its memory not in use when it was read, where a tool says ({@code nvidia-smi})
     * @param unifiedMemory whether it computes from main memory with no copy (Apple silicon)
     * @param driverVersion its driver's version, {@code ""} when unknown
     * @param vulkan whether llama.cpp's Vulkan build can reach it
     * @param pciId its PCI vendor and device ids as {@code 10de:2820}, {@code ""} when unknown
     */
    public record Gpu(GpuVendor vendor, String name, GpuKind kind, OptionalLong memoryBytes,
            OptionalLong freeMemoryBytes, boolean unifiedMemory, String driverVersion, VulkanSupport vulkan,
            String pciId) {

        public Gpu {
            Objects.requireNonNull(vendor, "vendor");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(memoryBytes, "memoryBytes");
            Objects.requireNonNull(freeMemoryBytes, "freeMemoryBytes");
            Objects.requireNonNull(driverVersion, "driverVersion");
            Objects.requireNonNull(vulkan, "vulkan");
            Objects.requireNonNull(pciId, "pciId");
        }

        /**
         * An adapter as the cheap probe sees it: no free memory, driver, Vulkan or PCI reading.
         *
         * @param vendor who made it
         * @param name what it is called
         * @param memoryBytes its own memory, when known
         * @param unifiedMemory whether it shares main memory (Apple silicon), which makes it integrated
         */
        public Gpu(GpuVendor vendor, String name, OptionalLong memoryBytes, boolean unifiedMemory) {
            this(vendor, name, unifiedMemory ? GpuKind.INTEGRATED : GpuKind.UNKNOWN, memoryBytes, OptionalLong.empty(),
                    unifiedMemory, "", VulkanSupport.UNKNOWN, "");
        }

        /**
         * @return whether {@code llama-server} could list this adapter by its name: not when the name is only its
         *     vendor's ("AMD GPU", when Linux's sysfs named it and nothing else did), nor for Apple silicon, whose one
         *     GPU Metal names after the chip
         */
        public boolean deviceNamed() {
            return !unifiedMemory && !name.equals(vendorName(vendor));
        }

        /** @return this adapter with another kind */
        public Gpu withKind(GpuKind next) {
            return new Gpu(vendor, name, next, memoryBytes, freeMemoryBytes, unifiedMemory, driverVersion, vulkan,
                    pciId);
        }

        /** @return this adapter with another name */
        public Gpu withName(String next) {
            return new Gpu(vendor, next, kind, memoryBytes, freeMemoryBytes, unifiedMemory, driverVersion, vulkan,
                    pciId);
        }

        /** @return this adapter with its memory figures */
        public Gpu withMemory(OptionalLong total, OptionalLong free) {
            return new Gpu(vendor, name, kind, total, free, unifiedMemory, driverVersion, vulkan, pciId);
        }

        /** @return this adapter with another driver version */
        public Gpu withDriverVersion(String next) {
            return new Gpu(vendor, name, kind, memoryBytes, freeMemoryBytes, unifiedMemory, next, vulkan, pciId);
        }

        /** @return this adapter with what Vulkan said of it */
        public Gpu withVulkan(VulkanSupport next) {
            return new Gpu(vendor, name, kind, memoryBytes, freeMemoryBytes, unifiedMemory, driverVersion, next,
                    pciId);
        }

        /**
         * @return one line for the settings screen, such as {@code NVIDIA GeForce RTX 4070 Laptop GPU (discrete, 8.0
         *     GiB, 5.8 GiB free, driver 617.14)}
         */
        public String label() {
            StringBuilder line = new StringBuilder(name).append(" (");
            line.append(switch (kind) {
                case DISCRETE -> "discrete";
                case INTEGRATED -> unifiedMemory ? "integrated, unified memory" : "integrated";
                case UNKNOWN -> "kind unknown";
            });
            if (memoryBytes.isPresent() && !unifiedMemory) {
                line.append(", ").append(gib(memoryBytes.getAsLong()))
                        .append(kind == GpuKind.INTEGRATED ? " reserved from main memory" : "");
            }
            if (freeMemoryBytes.isPresent()) {
                line.append(", ").append(gib(freeMemoryBytes.getAsLong())).append(" free");
            }
            if (!driverVersion.isEmpty()) {
                line.append(", driver ").append(driverVersion);
            }
            if (vulkan == VulkanSupport.NOT_EXPOSED) {
                line.append(", not seen by Vulkan");
            }
            return line.append(')').toString();
        }
    }

    /**
     * How the graphics adapters were read.
     *
     * @param complete whether {@link GpuProbe#scan} ran; the cheap probe alone leaves it false
     * @param notes what each source said, one short line each, in the order they were asked
     */
    public record GpuScan(boolean complete, List<String> notes) {

        /** The cheap probe's reading: no helper was asked. */
        public static final GpuScan NOT_RUN = new GpuScan(false, List.of());

        public GpuScan {
            notes = List.copyOf(notes);
        }
    }

    private static final Pattern DRM_CARD = Pattern.compile("card[0-9]+");

    public HardwareProfile {
        Objects.requireNonNull(platform, "platform");
        Objects.requireNonNull(totalMemoryBytes, "totalMemoryBytes");
        Objects.requireNonNull(availableMemoryBytes, "availableMemoryBytes");
        Objects.requireNonNull(freeDiskBytes, "freeDiskBytes");
        gpus = List.copyOf(gpus);
        Objects.requireNonNull(scan, "scan");
        if (logicalCores < 1) {
            throw new IllegalArgumentException("a machine has at least one core");
        }
    }

    /**
     * A profile with at most one adapter, as the cheap probe and older callers describe a machine.
     *
     * @param platform the platform
     * @param logicalCores the logical processors
     * @param totalMemoryBytes physical memory
     * @param availableMemoryBytes memory free now
     * @param freeDiskBytes free disk
     * @param gameMaxHeapBytes the game's maximum heap
     * @param gpu its one adapter, when it has one
     */
    public HardwareProfile(Optional<Platform> platform, int logicalCores, OptionalLong totalMemoryBytes,
            OptionalLong availableMemoryBytes, OptionalLong freeDiskBytes, long gameMaxHeapBytes, Optional<Gpu> gpu) {
        this(platform, logicalCores, totalMemoryBytes, availableMemoryBytes, freeDiskBytes, gameMaxHeapBytes,
                gpu.map(List::of).orElse(List.of()), GpuScan.NOT_RUN);
    }

    /**
     * Reads this machine cheaply: no process is started.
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
        List<Gpu> gpus = List.of();
        if (platform.isPresent()) {
            Platform p = platform.get();
            if (p.os() == Platform.Os.MACOS && p.arch() == Platform.Arch.ARM64) {
                gpus = List.of(new Gpu(GpuVendor.APPLE, "Apple silicon (Metal)", total, true));
            } else if (p.os() == Platform.Os.LINUX) {
                gpus = GpuProbe.classify(linuxGpus(Path.of("/sys/class/drm"), Path.of("/proc/driver/nvidia/gpus")));
            }
        }
        return new HardwareProfile(platform, cores, total, available, freeDisk(dataDir),
                Runtime.getRuntime().maxMemory(), gpus, GpuScan.NOT_RUN);
    }

    /**
     * @param next the adapters a scan found
     * @param how how they were read
     * @return this profile with them
     */
    public HardwareProfile withGpus(List<Gpu> next, GpuScan how) {
        return new HardwareProfile(platform, logicalCores, totalMemoryBytes, availableMemoryBytes, freeDiskBytes,
                gameMaxHeapBytes, next, how);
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
                .append(" free disk, ");
        if (gpus.isEmpty()) {
            line.append(scan.complete() ? "no GPU could be read" : "graphics not scanned yet");
        } else {
            line.append(gpus.size() == 1 ? "GPU: " : "GPUs: ");
            for (int i = 0; i < gpus.size(); i++) {
                line.append(i == 0 ? "" : "; ").append(gpus.get(i).label());
            }
        }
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
     * Lists the graphics adapters Linux publishes, in card order. Virtual adapters (QEMU, virtio, VMware) are skipped:
     * no inference runs faster on them than on the processor. Only the amdgpu driver publishes its memory here, and
     * only the proprietary NVIDIA driver its model name; {@link GpuProbe#scan} fills in the rest from
     * {@code nvidia-smi} and {@code vulkaninfo}.
     *
     * @param drmRoot {@code /sys/class/drm}
     * @param nvidiaRoot {@code /proc/driver/nvidia/gpus}
     * @return the adapters, empty when there is none worth naming
     */
    static List<Gpu> linuxGpus(Path drmRoot, Path nvidiaRoot) {
        List<Path> cards = new ArrayList<>();
        try (DirectoryStream<Path> listed = Files.newDirectoryStream(drmRoot)) {
            for (Path card : listed) {
                if (DRM_CARD.matcher(card.getFileName().toString()).matches()) {
                    cards.add(card);
                }
            }
        } catch (IOException | RuntimeException unreadable) {
            // No DRM directory (a headless kernel) or no permission: no GPU is named.
            return List.of();
        }
        cards.sort((a, b) -> Integer.compare(cardNumber(a), cardNumber(b)));
        List<Gpu> found = new ArrayList<>();
        for (Path card : cards) {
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
            String pci = firstLine(card.resolve("device").resolve("device"))
                    .map(device -> pciId(vendorId.get(), device)).orElse("");
            String name = vendor == GpuVendor.NVIDIA ? nvidiaModel(nvidiaRoot, pciAddress(card)).orElse("NVIDIA GPU")
                    : vendorName(vendor);
            found.add(new Gpu(vendor, name, GpuKind.UNKNOWN, vram, OptionalLong.empty(), false, "",
                    VulkanSupport.UNKNOWN, pci));
        }
        return List.copyOf(found);
    }

    private static int cardNumber(Path card) {
        try {
            return Integer.parseInt(card.getFileName().toString().substring("card".length()));
        } catch (NumberFormatException | IndexOutOfBoundsException notNumbered) {
            return Integer.MAX_VALUE;
        }
    }

    /**
     * @param vendor a PCI vendor id, with or without {@code 0x}
     * @param device a PCI device id, with or without {@code 0x}
     * @return them as {@code 10de:2820}, or {@code ""} when either is not hexadecimal
     */
    static String pciId(String vendor, String device) {
        String v = hex4(vendor);
        String d = hex4(device);
        return v.isEmpty() || d.isEmpty() ? "" : v + ":" + d;
    }

    private static String hex4(String id) {
        String text = id.trim().toLowerCase(Locale.ROOT);
        if (text.startsWith("0x")) {
            text = text.substring(2);
        }
        if (!text.matches("[0-9a-f]{1,8}")) {
            return "";
        }
        String padded = "0000" + text;
        return padded.substring(padded.length() - Math.max(4, text.length()));
    }

    /**
     * @param pciVendorId a PCI vendor id as sysfs writes it, for example {@code 0x10de}
     * @return the vendor, or {@code null} for a virtual adapter not worth naming
     */
    static GpuVendor vendorOf(String pciVendorId) {
        String id = pciVendorId.trim().toLowerCase(Locale.ROOT);
        if (!id.startsWith("0x")) {
            id = "0x" + id;
        }
        return switch (id) {
            case "0x10de" -> GpuVendor.NVIDIA;
            case "0x1002" -> GpuVendor.AMD;
            case "0x8086" -> GpuVendor.INTEL;
            case "0x106b" -> GpuVendor.APPLE;
            // Virtual adapters: virtio, QEMU, VMware, Red Hat, Cirrus (emulated), VirtualBox, Microsoft (Hyper-V and
            // the basic display and remote display adapters).
            case "0x1af4", "0x1234", "0x15ad", "0x1b36", "0x1013", "0x80ee", "0x1414" -> null;
            default -> GpuVendor.OTHER;
        };
    }

    static String vendorName(GpuVendor vendor) {
        return switch (vendor) {
            case NVIDIA -> "NVIDIA GPU";
            case AMD -> "AMD GPU";
            case INTEL -> "Intel GPU";
            case APPLE -> "Apple GPU";
            case OTHER -> "GPU";
        };
    }

    /**
     * @param card a {@code /sys/class/drm/cardN} directory
     * @return the PCI address its {@code device} link resolves to, such as {@code 0000:01:00.0}, when it resolves
     */
    private static Optional<String> pciAddress(Path card) {
        try {
            Path device = card.resolve("device").toRealPath();
            return Optional.ofNullable(device.getFileName()).map(Path::toString);
        } catch (IOException | RuntimeException unresolved) {
            return Optional.empty();
        }
    }

    /**
     * Names an NVIDIA card from the proprietary driver's {@code /proc/driver/nvidia/gpus/<PCI address>/information}:
     * the entry for the card's own PCI address, or the only entry there is. With several cards and no address to match,
     * each card is left "NVIDIA GPU" rather than given another card's name; the scan names it from {@code vulkaninfo}
     * or {@code nvidia-smi}.
     *
     * @param nvidiaRoot {@code /proc/driver/nvidia/gpus}
     * @param address the card's PCI address, when its {@code device} link resolved
     * @return its model
     */
    static Optional<String> nvidiaModel(Path nvidiaRoot, Optional<String> address) {
        List<Path> entries = new ArrayList<>();
        try (DirectoryStream<Path> gpus = Files.newDirectoryStream(nvidiaRoot)) {
            for (Path gpu : gpus) {
                if (Files.isRegularFile(gpu.resolve("information"))) {
                    entries.add(gpu);
                }
            }
        } catch (IOException | RuntimeException unreadable) {
            // The proprietary driver is not loaded, or its directory is not readable.
            return Optional.empty();
        }
        Optional<Path> entry = address.flatMap(a -> entries.stream()
                .filter(gpu -> gpu.getFileName().toString().equalsIgnoreCase(a)).findFirst());
        if (entry.isEmpty() && entries.size() == 1) {
            entry = Optional.of(entries.get(0));
        }
        if (entry.isEmpty()) {
            return Optional.empty();
        }
        try {
            for (String line : Files.readAllLines(entry.get().resolve("information"), StandardCharsets.UTF_8)) {
                if (line.startsWith("Model:")) {
                    String model = line.substring("Model:".length()).trim();
                    if (!model.isEmpty()) {
                        return Optional.of(model);
                    }
                }
            }
        } catch (IOException | RuntimeException unreadable) {
            // Unreadable: the card stays unnamed.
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
