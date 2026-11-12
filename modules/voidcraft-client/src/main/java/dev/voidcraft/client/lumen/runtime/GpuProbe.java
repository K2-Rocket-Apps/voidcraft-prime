package dev.voidcraft.client.lumen.runtime;

import dev.voidcraft.client.lumen.ProcessRunner;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds every graphics adapter on the player's machine and what each can do for inference (ADR-0136 D10): its vendor
 * and name, whether it is discrete or integrated, its own memory as a 64-bit figure, its driver, and whether Vulkan
 * (and so llama.cpp's Vulkan build) can reach it.
 *
 * <p>Each source is the operating system's or the driver's own tool, run as a bounded helper process through
 * {@link ProcessRunner} (no shell, a fixed command line, {@value #TOOL_TIMEOUT_SECONDS} s each, then stopped), so
 * nothing native is loaded into the game and a hung tool cannot hold the game:
 * <ul>
 *   <li>Windows: Windows PowerShell, given a fixed script on standard input, reads the display adapters from CIM
 *       ({@code Win32_VideoController}) and each one's driver registry entry for
 *       {@code HardwareInformation.qwMemorySize}, the driver's own 64-bit memory figure. WMI's {@code AdapterRAM} is
 *       32 bits and stops at 4 GiB (an 8 GiB RTX 4070 Laptop GPU reads 4,293,918,720), so it is used only below
 *       that.</li>
 *   <li>Linux: the cheap probe's {@code /sys/class/drm} reading.</li>
 *   <li>Both: {@code nvidia-smi} for NVIDIA memory (total and free) and driver, and {@code vulkaninfo --summary} for
 *       which devices Vulkan exposes and whether each is a discrete or an integrated GPU, which is what the Vulkan
 *       build will see.</li>
 * </ul>
 * Every tool is found by its absolute path (the system directory, the driver's own directory, then {@code PATH}), and
 * a missing or failing tool only leaves its readings unknown; the scan never throws.
 */
public final class GpuProbe {

    /** How long one helper may run before it is stopped. */
    public static final long TOOL_TIMEOUT_SECONDS = 20;

    /** The most adapters read from any one source. */
    static final int MAX_ADAPTERS = 16;

    /** WMI's {@code AdapterRAM} is a 32-bit field; at or above this it has been capped and says nothing. */
    static final long ADAPTER_RAM_CAP = 4_293_918_720L;

    private static final long MIB = 1L << 20;

    /**
     * The fixed PowerShell script: one {@code [adapter]} block per display adapter, one {@code key=value} line per
     * reading. It goes to {@code powershell -Command -} on standard input, so Windows' command-line quoting cannot
     * change it and no encoded command (which security tools flag) is on the command line; the blank line that
     * {@link #powershellInput} ends it with is what makes PowerShell run the {@code foreach} block it reads.
     */
    static final String WINDOWS_ADAPTERS = String.join("\n",
            "$ErrorActionPreference = 'SilentlyContinue'",
            "[Console]::OutputEncoding = [Text.Encoding]::UTF8",
            "foreach ($c in @(Get-CimInstance -ClassName Win32_VideoController | Select-Object -First "
                    + MAX_ADAPTERS + ")) {",
            "  '[adapter]'",
            "  'name=' + $c.Name",
            "  'company=' + $c.AdapterCompatibility",
            "  'pnp=' + $c.PNPDeviceID",
            "  'driver=' + $c.DriverVersion",
            "  'error=' + $c.ConfigManagerErrorCode",
            "  'ram=' + $c.AdapterRAM",
            "  $key = (Get-ItemProperty -LiteralPath ('HKLM:\\SYSTEM\\CurrentControlSet\\Enum\\' + $c.PNPDeviceID)"
                    + " -Name Driver).Driver",
            "  if ($key) {",
            "    $class = Get-ItemProperty -LiteralPath ('HKLM:\\SYSTEM\\CurrentControlSet\\Control\\Class\\' + $key)",
            "    'qw=' + $class.'HardwareInformation.qwMemorySize'",
            "  }",
            "}");

    /** The {@code nvidia-smi} query: one CSV line per GPU, memory in MiB. */
    static final List<String> NVIDIA_QUERY = List.of(
            "--query-gpu=index,name,memory.total,memory.free,driver_version,pci.bus_id",
            "--format=csv,noheader,nounits");

    private static final Pattern PCI_PNP = Pattern.compile("VEN_([0-9A-Fa-f]{4})&DEV_([0-9A-Fa-f]{4})");
    private static final Pattern VULKAN_DEVICE = Pattern.compile("^GPU(\\d+):\\s*$");
    private static final Pattern VULKAN_FIELD = Pattern.compile("^\\s+(\\w+)\\s*=\\s*(.*?)\\s*$");
    /**
     * Intel's discrete Arc GPUs: the A-series (A310 to A770, the mobile A370M and the Pro A40 to A60), the B500 and
     * B700 series, and the Pro B50 and B60. The integrated Arc parts are named otherwise ("Arc Graphics", "Arc 140V",
     * and the three-digit "Arc B390").
     */
    private static final Pattern INTEL_ARC_DISCRETE = Pattern.compile(
            "(?i)\\barc\\b.*\\b(a\\d{2,3}m?|b[5-9]\\d{1,2})\\b");
    private static final Pattern AMD_DISCRETE = Pattern.compile(
            "(?i)\\brx\\s*\\d{3,4}|radeon\\s+pro\\s+w|firepro|radeon\\s+vii|instinct");
    private static final Pattern AMD_INTEGRATED = Pattern.compile(
            "(?i)radeon(\\(tm\\))?\\s+(graphics|\\d{3}m\\b|(rx\\s+)?vega\\s*\\d+\\s+graphics)");

    private GpuProbe() {
    }

    /**
     * Where each helper is, by absolute path.
     *
     * @param powershell Windows PowerShell 5.1, on Windows
     * @param nvidiaSmi {@code nvidia-smi}, where the NVIDIA driver installed it
     * @param vulkaninfo {@code vulkaninfo}, where the Vulkan runtime installed it
     */
    public record Tools(Optional<Path> powershell, Optional<Path> nvidiaSmi, Optional<Path> vulkaninfo) {

        /** No helper: the cheap probe's readings stand. */
        public static final Tools NONE = new Tools(Optional.empty(), Optional.empty(), Optional.empty());

        public Tools {
            Objects.requireNonNull(powershell, "powershell");
            Objects.requireNonNull(nvidiaSmi, "nvidiaSmi");
            Objects.requireNonNull(vulkaninfo, "vulkaninfo");
        }

        /**
         * Finds the helpers that exist on this machine. Windows' are looked for under {@code SystemRoot} first, where
         * Windows and the GPU drivers install them, so nothing earlier on {@code PATH} stands in for them.
         *
         * @param platform the platform
         * @param environment the process environment
         * @return the helpers found
         */
        public static Tools find(Platform platform, Map<String, String> environment) {
            List<Path> path = searchPath(environment, platform.os() == Platform.Os.WINDOWS ? ";" : ":");
            if (platform.os() == Platform.Os.WINDOWS) {
                Optional<Path> system = env(environment, "SystemRoot").flatMap(root -> safePath(root, "System32"));
                Optional<Path> programFiles = env(environment, "ProgramFiles").flatMap(root -> safePath(root));
                Optional<Path> powershell = system.map(s -> s.resolve("WindowsPowerShell").resolve("v1.0")
                        .resolve("powershell.exe")).filter(Files::isRegularFile);
                Optional<Path> smi = first(system.map(s -> s.resolve("nvidia-smi.exe")),
                        programFiles.map(p -> p.resolve("NVIDIA Corporation").resolve("NVSMI")
                                .resolve("nvidia-smi.exe")), () -> onPath(path, "nvidia-smi.exe"));
                Optional<Path> vulkan = first(system.map(s -> s.resolve("vulkaninfo.exe")), Optional.empty(),
                        () -> onPath(path, "vulkaninfo.exe"));
                return new Tools(powershell, smi, vulkan);
            }
            if (platform.os() == Platform.Os.LINUX) {
                return new Tools(Optional.empty(), first(Optional.of(Path.of("/usr/bin/nvidia-smi")), Optional.empty(),
                        () -> onPath(path, "nvidia-smi")), first(Optional.of(Path.of("/usr/bin/vulkaninfo")),
                                Optional.empty(), () -> onPath(path, "vulkaninfo")));
            }
            return NONE;
        }

        private static Optional<String> env(Map<String, String> environment, String name) {
            for (Map.Entry<String, String> entry : environment.entrySet()) {
                if (entry.getKey().equalsIgnoreCase(name) && entry.getValue() != null && !entry.getValue().isBlank()) {
                    return Optional.of(entry.getValue());
                }
            }
            return Optional.empty();
        }

        private static List<Path> searchPath(Map<String, String> environment, String separator) {
            List<Path> directories = new ArrayList<>();
            for (String entry : env(environment, "PATH").orElse("").split(Pattern.quote(separator))) {
                safePath(entry.trim()).filter(Path::isAbsolute).ifPresent(directories::add);
                if (directories.size() >= 64) {
                    break;
                }
            }
            return directories;
        }

        private static Optional<Path> onPath(List<Path> directories, String name) {
            return directories.stream().map(directory -> directory.resolve(name)).filter(Files::isRegularFile)
                    .findFirst();
        }

        /** The first of the fixed places that holds the tool, and only then {@code PATH}, which is searched lazily. */
        private static Optional<Path> first(Optional<Path> a, Optional<Path> b,
                java.util.function.Supplier<Optional<Path>> onPath) {
            for (Optional<Path> candidate : List.of(a, b)) {
                if (candidate.isPresent() && Files.isRegularFile(candidate.get())) {
                    return candidate;
                }
            }
            return onPath.get();
        }

        private static Optional<Path> safePath(String first, String... more) {
            if (first.isEmpty()) {
                return Optional.empty();
            }
            try {
                return Optional.of(Path.of(first, more));
            } catch (InvalidPathException malformed) {
                return Optional.empty();
            }
        }
    }

    /**
     * One GPU as {@code nvidia-smi} reports it.
     *
     * @param index its index
     * @param name its name
     * @param totalBytes its memory
     * @param freeBytes its memory not in use
     * @param driverVersion the driver's version, such as {@code 617.14}
     * @param busId its PCI bus id
     */
    public record NvidiaGpu(int index, String name, long totalBytes, OptionalLong freeBytes, String driverVersion,
            String busId) {
    }

    /**
     * One device as {@code vulkaninfo --summary} reports it.
     *
     * @param index its index in that listing
     * @param name its {@code deviceName}
     * @param pciId its vendor and device ids as {@code 10de:2820}
     * @param type its {@code deviceType} without the {@code PHYSICAL_DEVICE_TYPE_} prefix, such as
     *     {@code DISCRETE_GPU}
     * @param driverInfo its {@code driverInfo}, or {@code driverName} when that is empty
     */
    public record VulkanDevice(int index, String name, String pciId, String type, String driverInfo) {

        /** @return whether it is a CPU implementation (llvmpipe, SwiftShader) rather than a GPU */
        public boolean software() {
            return type.equals("CPU");
        }

        /** @return the kind its type names */
        public HardwareProfile.GpuKind kind() {
            return switch (type) {
                case "DISCRETE_GPU" -> HardwareProfile.GpuKind.DISCRETE;
                case "INTEGRATED_GPU" -> HardwareProfile.GpuKind.INTEGRATED;
                default -> HardwareProfile.GpuKind.UNKNOWN;
            };
        }
    }

    /** What one helper did. */
    record ToolRun(Optional<Integer> exit, String stdout, String stderr, String failure) {

        static ToolRun failed(String why) {
            return new ToolRun(Optional.empty(), "", "", why);
        }

        boolean ok() {
            return exit.isPresent() && exit.get() == 0;
        }

        String describe() {
            if (!failure.isEmpty()) {
                return failure;
            }
            String first = (stderr.isBlank() ? stdout : stderr).strip().lines().findFirst().orElse("");
            return "exit code " + exit.map(String::valueOf).orElse("?")
                    + (first.isEmpty() ? "" : ": " + first.substring(0, Math.min(first.length(), 160)));
        }
    }

    /**
     * Reads every graphics adapter. Each helper runs at most {@value #TOOL_TIMEOUT_SECONDS} s; run this off the game's
     * threads.
     *
     * @param base the cheap probe's profile, whose adapters (Linux sysfs, Apple silicon) are the starting point
     * @param runner starts the helpers
     * @param tools where they are
     * @return the profile with every adapter found, and what each source said
     */
    public static HardwareProfile scan(HardwareProfile base, ProcessRunner runner, Tools tools) {
        Duration timeout = Duration.ofSeconds(TOOL_TIMEOUT_SECONDS);
        List<String> notes = new ArrayList<>();
        List<HardwareProfile.Gpu> adapters = new ArrayList<>(base.gpus());
        Optional<Platform> platform = base.platform();
        if (platform.isPresent() && platform.get().os() == Platform.Os.MACOS) {
            notes.add(platform.get().arch() == Platform.Arch.ARM64
                    ? "Apple silicon: the GPU computes from unified memory through Metal."
                    : "macOS on Intel: Lumen's catalog has only a processor build of llama.cpp "
                            + ModelCatalog.LLAMA_RELEASE + " for it, so no GPU is read or used.");
            return base.withGpus(adapters, new HardwareProfile.GpuScan(true, notes));
        }
        if (platform.isPresent() && platform.get().os() == Platform.Os.WINDOWS) {
            if (tools.powershell().isPresent()) {
                ToolRun windows = run(runner, powershellCommand(tools.powershell().get()),
                        Optional.of(powershellInput(WINDOWS_ADAPTERS)), tools.powershell().get(), timeout);
                if (windows.ok()) {
                    adapters = new ArrayList<>(parseWindowsAdapters(windows.stdout(), notes));
                    notes.add("Windows lists " + adapters.size() + " display "
                            + (adapters.size() == 1 ? "adapter." : "adapters."));
                } else {
                    notes.add("Windows' adapter list could not be read: " + windows.describe());
                }
            } else {
                notes.add("Windows PowerShell was not found, so Windows' adapter list was not read.");
            }
        }
        Optional<List<NvidiaGpu>> nvidia = Optional.empty();
        if (tools.nvidiaSmi().isPresent()) {
            List<String> command = new ArrayList<>(List.of(tools.nvidiaSmi().get().toString()));
            command.addAll(NVIDIA_QUERY);
            ToolRun smi = run(runner, command, Optional.empty(), tools.nvidiaSmi().get(), timeout);
            if (smi.ok()) {
                nvidia = Optional.of(parseNvidiaSmi(smi.stdout()));
                notes.add("nvidia-smi reports " + nvidia.get().size() + " NVIDIA "
                        + (nvidia.get().size() == 1 ? "GPU." : "GPUs."));
            } else {
                notes.add("nvidia-smi failed: " + smi.describe());
            }
        }
        Optional<List<VulkanDevice>> vulkan = Optional.empty();
        if (tools.vulkaninfo().isPresent()) {
            ToolRun info = run(runner, List.of(tools.vulkaninfo().get().toString(), "--summary"), Optional.empty(),
                    tools.vulkaninfo().get(), timeout);
            if (info.ok()) {
                vulkan = Optional.of(parseVulkanSummary(info.stdout()));
                long gpus = vulkan.get().stream().filter(device -> !device.software()).count();
                notes.add("vulkaninfo lists " + gpus + " Vulkan " + (gpus == 1 ? "GPU." : "GPUs."));
            } else {
                notes.add("vulkaninfo failed, so which GPUs Vulkan exposes is unknown: " + info.describe());
            }
        } else {
            notes.add("vulkaninfo was not found, so which GPUs Vulkan exposes is unknown until llama-server lists"
                    + " them.");
        }
        List<HardwareProfile.Gpu> merged = classify(merge(adapters, nvidia, vulkan));
        return base.withGpus(merged, new HardwareProfile.GpuScan(true, notes));
    }

    /**
     * @param powershell Windows PowerShell
     * @return the command line that runs the script it is given on standard input
     */
    static List<String> powershellCommand(Path powershell) {
        return List.of(powershell.toString(), "-NoLogo", "-NoProfile", "-NonInteractive", "-Command", "-");
    }

    /**
     * @param script a fixed script
     * @return its bytes for standard input, ended by the blank line after which PowerShell runs a block it has read
     */
    static byte[] powershellInput(String script) {
        return (script.strip() + "\n\n").getBytes(StandardCharsets.UTF_8);
    }

    static ToolRun run(ProcessRunner runner, List<String> command, Optional<byte[]> stdin, Path tool,
            Duration timeout) {
        Path directory = tool.toAbsolutePath().getParent();
        ProcessRunner.Running running;
        try {
            running = runner.start(new ProcessRunner.Spec(command, directory == null ? Path.of(".") : directory,
                    Map.of(), stdin));
        } catch (IOException | RuntimeException unstartable) {
            return ToolRun.failed("could not be started (" + unstartable.getMessage() + ")");
        }
        try {
            Optional<Integer> exit = running.waitFor(timeout.toMillis());
            if (exit.isEmpty()) {
                running.stop();
                return ToolRun.failed("did not finish within " + timeout.toSeconds() + " s and was stopped");
            }
            return new ToolRun(exit, running.stdout(), running.stderr(), "");
        } catch (InterruptedException interrupted) {
            running.stop();
            Thread.currentThread().interrupt();
            return ToolRun.failed("interrupted");
        }
    }

    /**
     * Reads the Windows script's output. Virtual adapters (Microsoft's basic and remote display adapters, and any
     * adapter not on the PCI bus, such as a streaming tool's virtual display) and adapters whose driver reports an
     * error are left out, with a note.
     *
     * @param text the script's standard output
     * @param notes told of each adapter left out
     * @return the adapters, in Windows' order
     */
    static List<HardwareProfile.Gpu> parseWindowsAdapters(String text, List<String> notes) {
        List<Map<String, String>> blocks = new ArrayList<>();
        Map<String, String> current = null;
        for (String raw : text.split("\\R")) {
            String line = clean(raw);
            if (line.equals("[adapter]")) {
                if (blocks.size() >= MAX_ADAPTERS) {
                    break;
                }
                current = new java.util.LinkedHashMap<>();
                blocks.add(current);
                continue;
            }
            int equals = line.indexOf('=');
            if (current != null && equals > 0) {
                current.put(line.substring(0, equals), line.substring(equals + 1).strip());
            }
        }
        List<HardwareProfile.Gpu> adapters = new ArrayList<>();
        for (Map<String, String> block : blocks) {
            String name = block.getOrDefault("name", "");
            String pnp = block.getOrDefault("pnp", "");
            if (name.isEmpty()) {
                continue;
            }
            Matcher pci = PCI_PNP.matcher(pnp);
            String pciId = pci.find() ? HardwareProfile.pciId(pci.group(1), pci.group(2)) : "";
            HardwareProfile.GpuVendor vendor = pciId.isEmpty() ? vendorFromCompany(block.getOrDefault("company", ""))
                    : HardwareProfile.vendorOf(pciId.substring(0, 4));
            if (vendor == null || pciId.isEmpty() && !pnp.toUpperCase(Locale.ROOT).startsWith("ACPI\\")) {
                notes.add("Left out " + name + ": a virtual display adapter.");
                continue;
            }
            String error = block.getOrDefault("error", "0");
            if (!error.isEmpty() && !error.equals("0")) {
                notes.add("Left out " + name + ": Windows reports device error " + error + " (disabled, or its driver"
                        + " failed to start).");
                continue;
            }
            OptionalLong memory = positive(block.getOrDefault("qw", ""));
            if (memory.isEmpty()) {
                OptionalLong ram = positive(block.getOrDefault("ram", ""));
                if (ram.isPresent() && ram.getAsLong() < ADAPTER_RAM_CAP) {
                    memory = ram;
                }
            }
            adapters.add(new HardwareProfile.Gpu(vendor, name, HardwareProfile.GpuKind.UNKNOWN, memory,
                    OptionalLong.empty(), false, block.getOrDefault("driver", ""),
                    HardwareProfile.VulkanSupport.UNKNOWN, pciId));
        }
        return List.copyOf(adapters);
    }

    private static HardwareProfile.GpuVendor vendorFromCompany(String company) {
        String text = company.toLowerCase(Locale.ROOT);
        if (text.contains("nvidia")) {
            return HardwareProfile.GpuVendor.NVIDIA;
        }
        if (text.contains("advanced micro devices") || text.contains("amd") || text.contains("ati technologies")) {
            return HardwareProfile.GpuVendor.AMD;
        }
        if (text.contains("intel")) {
            return HardwareProfile.GpuVendor.INTEL;
        }
        return HardwareProfile.GpuVendor.OTHER;
    }

    /**
     * Reads {@code nvidia-smi}'s CSV. The name is everything between the index and the last four fields, so a comma
     * in a name cannot shift the figures.
     *
     * @param text its standard output
     * @return one entry per well-formed line
     */
    static List<NvidiaGpu> parseNvidiaSmi(String text) {
        List<NvidiaGpu> gpus = new ArrayList<>();
        for (String raw : text.split("\\R")) {
            String line = clean(raw);
            String[] fields = line.split("\\s*,\\s*");
            if (fields.length < 6 || gpus.size() >= MAX_ADAPTERS) {
                continue;
            }
            int n = fields.length;
            try {
                int index = Integer.parseInt(fields[0]);
                String name = String.join(", ", List.of(fields).subList(1, n - 4));
                long total = Long.parseLong(fields[n - 4]) * MIB;
                OptionalLong free = positive(fields[n - 3]).isPresent() || fields[n - 3].equals("0")
                        ? OptionalLong.of(Long.parseLong(fields[n - 3]) * MIB) : OptionalLong.empty();
                if (total <= 0 || name.isEmpty()) {
                    continue;
                }
                gpus.add(new NvidiaGpu(index, name, total, free, fields[n - 2], fields[n - 1]));
            } catch (NumberFormatException malformed) {
                // "[N/A]" or a header: not a GPU line.
            }
        }
        return List.copyOf(gpus);
    }

    /**
     * Reads {@code vulkaninfo --summary}'s {@code Devices} section.
     *
     * @param text its standard output
     * @return the devices, CPU implementations included (callers skip them by {@link VulkanDevice#software()})
     */
    static List<VulkanDevice> parseVulkanSummary(String text) {
        List<VulkanDevice> devices = new ArrayList<>();
        boolean inDevices = false;
        Integer index = null;
        Map<String, String> fields = new java.util.HashMap<>();
        for (String raw : text.split("\\R")) {
            String line = raw.replaceAll("[\\p{Cntrl}&&[^\\t]]", "");
            if (line.strip().equals("Devices:")) {
                inDevices = true;
                continue;
            }
            if (!inDevices) {
                continue;
            }
            Matcher device = VULKAN_DEVICE.matcher(line);
            if (device.matches()) {
                addVulkan(devices, index, fields);
                index = Integer.parseInt(device.group(1));
                fields = new java.util.HashMap<>();
                continue;
            }
            Matcher field = VULKAN_FIELD.matcher(line);
            if (index != null && field.matches()) {
                fields.put(field.group(1), field.group(2));
            }
        }
        addVulkan(devices, index, fields);
        return List.copyOf(devices);
    }

    private static void addVulkan(List<VulkanDevice> devices, Integer index, Map<String, String> fields) {
        if (index == null || devices.size() >= MAX_ADAPTERS) {
            return;
        }
        String name = fields.getOrDefault("deviceName", "");
        if (name.isEmpty()) {
            return;
        }
        String type = fields.getOrDefault("deviceType", "").replace("PHYSICAL_DEVICE_TYPE_", "");
        String pci = HardwareProfile.pciId(fields.getOrDefault("vendorID", ""), fields.getOrDefault("deviceID", ""));
        String driver = fields.getOrDefault("driverInfo", "");
        devices.add(new VulkanDevice(index, name, pci, type, driver.isEmpty() ? fields.getOrDefault("driverName", "")
                : driver));
    }

    /**
     * Joins the sources. Vulkan devices are matched to adapters by PCI id, and NVIDIA GPUs by name, one to one in
     * order. A Vulkan listing is authoritative: an adapter it does not list is one the Vulkan build cannot use. A
     * device only one source reports is still listed.
     *
     * @param adapters the operating system's adapters
     * @param nvidia {@code nvidia-smi}'s GPUs, when it ran
     * @param vulkan {@code vulkaninfo}'s devices, when it ran
     * @return the adapters with every reading
     */
    static List<HardwareProfile.Gpu> merge(List<HardwareProfile.Gpu> adapters, Optional<List<NvidiaGpu>> nvidia,
            Optional<List<VulkanDevice>> vulkan) {
        List<HardwareProfile.Gpu> merged = new ArrayList<>(adapters);
        int listed = merged.size();
        boolean[] seenByVulkan = new boolean[listed + MAX_ADAPTERS];
        if (vulkan.isPresent()) {
            for (VulkanDevice device : vulkan.get()) {
                if (device.software()) {
                    continue;
                }
                int match = -1;
                boolean sameDevice = false;
                for (int i = 0; i < merged.size() && match < 0; i++) {
                    boolean samePci = !device.pciId().isEmpty() && device.pciId().equals(merged.get(i).pciId());
                    boolean sameName = device.pciId().isEmpty() && normalise(device.name())
                            .equals(normalise(merged.get(i).name()));
                    if (samePci || sameName) {
                        sameDevice = true;
                        if (!seenByVulkan[i]) {
                            match = i;
                        }
                    }
                }
                if (match >= 0) {
                    HardwareProfile.Gpu gpu = merged.get(match).withVulkan(HardwareProfile.VulkanSupport.EXPOSED);
                    if (device.kind() != HardwareProfile.GpuKind.UNKNOWN) {
                        gpu = gpu.withKind(device.kind());
                    }
                    if (gpu.name().equals(HardwareProfile.vendorName(gpu.vendor()))) {
                        gpu = gpu.withName(device.name());
                    }
                    if (gpu.driverVersion().isEmpty()) {
                        gpu = gpu.withDriverVersion(device.driverInfo());
                    }
                    merged.set(match, gpu);
                    seenByVulkan[match] = true;
                } else if (!sameDevice && merged.size() < listed + MAX_ADAPTERS) {
                    // A GPU only Vulkan reports, such as on a machine whose adapter list could not be read.
                    HardwareProfile.GpuVendor vendor = device.pciId().isEmpty() ? HardwareProfile.GpuVendor.OTHER
                            : HardwareProfile.vendorOf(device.pciId().substring(0, 4));
                    if (vendor != null) {
                        merged.add(new HardwareProfile.Gpu(vendor, device.name(), device.kind(), OptionalLong.empty(),
                                OptionalLong.empty(), false, device.driverInfo(),
                                HardwareProfile.VulkanSupport.EXPOSED, device.pciId()));
                        seenByVulkan[merged.size() - 1] = true;
                    }
                }
                // Otherwise the same GPU through a second Vulkan driver: it is already counted.
            }
            for (int i = 0; i < listed; i++) {
                if (!seenByVulkan[i]) {
                    merged.set(i, merged.get(i).withVulkan(HardwareProfile.VulkanSupport.NOT_EXPOSED));
                }
            }
        }
        if (nvidia.isPresent()) {
            boolean[] used = new boolean[merged.size() + nvidia.get().size()];
            for (NvidiaGpu reported : nvidia.get()) {
                int match = nvidiaMatch(merged, used, reported.name());
                if (match >= 0) {
                    HardwareProfile.Gpu gpu = merged.get(match);
                    OptionalLong total = gpu.memoryBytes().isPresent() ? gpu.memoryBytes()
                            : OptionalLong.of(reported.totalBytes());
                    gpu = gpu.withMemory(total, reported.freeBytes()).withDriverVersion(reported.driverVersion());
                    if (gpu.name().equals("NVIDIA GPU")) {
                        gpu = gpu.withName(reported.name());
                    }
                    merged.set(match, gpu);
                    used[match] = true;
                } else if (merged.size() < used.length) {
                    merged.add(new HardwareProfile.Gpu(HardwareProfile.GpuVendor.NVIDIA, reported.name(),
                            HardwareProfile.GpuKind.UNKNOWN, OptionalLong.of(reported.totalBytes()),
                            reported.freeBytes(), false, reported.driverVersion(),
                            vulkan.isPresent() ? HardwareProfile.VulkanSupport.NOT_EXPOSED
                                    : HardwareProfile.VulkanSupport.UNKNOWN, ""));
                    used[merged.size() - 1] = true;
                }
            }
        }
        return List.copyOf(merged);
    }

    /**
     * Finds the adapter an {@code nvidia-smi} GPU is: the unmatched NVIDIA adapter of the same name, else one with only
     * the vendor's name, else one whose name contains the other's (Windows says "NVIDIA Quadro P2000" where older
     * {@code nvidia-smi} says "Quadro P2000"), else the one unmatched NVIDIA adapter there is.
     *
     * @param merged the adapters so far
     * @param used which are matched already
     * @param name {@code nvidia-smi}'s name for it
     * @return its index, or -1 for a GPU no adapter is
     */
    private static int nvidiaMatch(List<HardwareProfile.Gpu> merged, boolean[] used, String name) {
        String wanted = normalise(name);
        List<Integer> open = new ArrayList<>();
        for (int i = 0; i < merged.size(); i++) {
            if (!used[i] && merged.get(i).vendor() == HardwareProfile.GpuVendor.NVIDIA) {
                open.add(i);
            }
        }
        for (int i : open) {
            if (normalise(merged.get(i).name()).equals(wanted)) {
                return i;
            }
        }
        for (int i : open) {
            if (merged.get(i).name().equals("NVIDIA GPU")) {
                return i;
            }
        }
        for (int i : open) {
            String other = normalise(merged.get(i).name());
            if (!wanted.isEmpty() && (other.contains(wanted) || wanted.contains(other))) {
                return i;
            }
        }
        return open.size() == 1 ? open.get(0) : -1;
    }

    /**
     * Settles the kind of every adapter Vulkan did not describe, from what the vendors' product lines make certain:
     * NVIDIA has no integrated GPU on the platforms with a Vulkan build; Intel's discrete GPUs are the Arc A- and
     * B-series; AMD's discrete GPUs are the Radeon RX, Pro W, FirePro, VII and Instinct lines, and its integrated ones
     * are named "Radeon Graphics", "Radeon 780M Graphics" and the like. Anything else stays unknown.
     *
     * @param gpus the adapters
     * @return them with every kind that can be settled
     */
    static List<HardwareProfile.Gpu> classify(List<HardwareProfile.Gpu> gpus) {
        List<HardwareProfile.Gpu> classified = new ArrayList<>();
        for (HardwareProfile.Gpu gpu : gpus) {
            if (gpu.kind() != HardwareProfile.GpuKind.UNKNOWN) {
                classified.add(gpu);
                continue;
            }
            HardwareProfile.GpuKind kind = switch (gpu.vendor()) {
                case NVIDIA -> HardwareProfile.GpuKind.DISCRETE;
                case APPLE -> HardwareProfile.GpuKind.INTEGRATED;
                case INTEL -> INTEL_ARC_DISCRETE.matcher(gpu.name()).find() ? HardwareProfile.GpuKind.DISCRETE
                        : gpu.name().equals("Intel GPU") ? HardwareProfile.GpuKind.UNKNOWN
                                : HardwareProfile.GpuKind.INTEGRATED;
                case AMD -> AMD_DISCRETE.matcher(gpu.name()).find() ? HardwareProfile.GpuKind.DISCRETE
                        : AMD_INTEGRATED.matcher(gpu.name()).find() ? HardwareProfile.GpuKind.INTEGRATED
                                : HardwareProfile.GpuKind.UNKNOWN;
                case OTHER -> HardwareProfile.GpuKind.UNKNOWN;
            };
            classified.add(gpu.withKind(kind));
        }
        return List.copyOf(classified);
    }

    /**
     * @param name an adapter's name
     * @return it lower-cased with trademark marks and everything but letters and digits removed, so "AMD Radeon(TM)
     *     Graphics" and "AMD Radeon Graphics" compare equal
     */
    static String normalise(String name) {
        return name.toLowerCase(Locale.ROOT).replace("(tm)", "").replace("(r)", "").replace("™", "")
                .replace("®", "").replaceAll("[^a-z0-9]", "");
    }

    private static OptionalLong positive(String text) {
        try {
            long value = Long.parseLong(text.strip());
            return value > 0 ? OptionalLong.of(value) : OptionalLong.empty();
        } catch (NumberFormatException notANumber) {
            return OptionalLong.empty();
        }
    }

    /** A line without control characters or the byte-order mark a UTF-8 console may start its output with. */
    private static String clean(String line) {
        return line.replace("\uFEFF", "").replaceAll("\\p{Cntrl}", "").strip();
    }
}
