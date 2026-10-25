package dev.voidcraft.client.lumen.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.ProcessRunner;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * ADR-0136 D10: every adapter is found with its real kind, 64-bit memory and Vulkan support. The fixtures are the
 * verbatim output of the scan's own commands on an HP Victus 16 (Ryzen 7 8845HS with its integrated Radeon, and an RTX
 * 4070 Laptop GPU; Windows 11, NVIDIA driver 617.14), captured on 2026-10-24.
 */
class GpuProbeTest {

    /** {@link GpuProbe#WINDOWS_ADAPTERS}'s output. WMI's {@code ram} for the RTX is the 32-bit field's cap. */
    static final String WINDOWS = """
            [adapter]
            name=NVIDIA GeForce RTX 4070 Laptop GPU
            company=NVIDIA
            pnp=PCI\\VEN_10DE&DEV_2820&SUBSYS_8C9C103C&REV_A1\\4&24464C64&0&0009
            driver=32.0.16.1714
            error=0
            ram=4293918720
            qw=8585740288
            [adapter]
            name=AMD Radeon(TM) Graphics
            company=Advanced Micro Devices, Inc.
            pnp=PCI\\VEN_1002&DEV_1900&SUBSYS_8C9C103C&REV_C5\\4&389AF711&0&0041
            driver=32.0.32015.7029
            error=0
            ram=2147483648
            qw=2147483648
            """;

    /** {@code nvidia-smi} with {@link GpuProbe#NVIDIA_QUERY}. */
    static final String NVIDIA_SMI = "0, NVIDIA GeForce RTX 4070 Laptop GPU, 8188, 6091, 617.14, 00000000:01:00.0\n";

    /** {@code vulkaninfo --summary}'s standard output, from its {@code Devices} section (the extension lists cut). */
    static final String VULKANINFO = """
            ==========
            VULKANINFO
            ==========

            Vulkan Instance Version: 1.4.357

            Instance Layers: count = 6
            --------------------------
            VK_LAYER_AMD_switchable_graphics AMD switchable graphics layer                 1.4.359  version 1
            VK_LAYER_NV_optimus              NVIDIA Optimus layer                          1.4.351  version 1

            Devices:
            ========
            GPU0:
            \tapiVersion         = 1.4.351
            \tdriverVersion      = 617.14.0.0
            \tvendorID           = 0x10de
            \tdeviceID           = 0x2820
            \tdeviceType         = PHYSICAL_DEVICE_TYPE_DISCRETE_GPU
            \tdeviceName         = NVIDIA GeForce RTX 4070 Laptop GPU
            \tdriverID           = DRIVER_ID_NVIDIA_PROPRIETARY
            \tdriverName         = NVIDIA
            \tdriverInfo         = 617.14
            \tconformanceVersion = 1.4.3.3
            \tdeviceUUID         = 759aa61b-48ce-24c5-11d4-c29ca641236b
            \tdriverUUID         = 7bae5eb3-92a1-5292-90f2-5ac28b6be181
            GPU1:
            \tapiVersion         = 1.4.359
            \tdriverVersion      = 2.0.416
            \tvendorID           = 0x1002
            \tdeviceID           = 0x1900
            \tdeviceType         = PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU
            \tdeviceName         = AMD Radeon(TM) Graphics
            \tdriverID           = DRIVER_ID_AMD_PROPRIETARY
            \tdriverName         = AMD proprietary driver
            \tdriverInfo         = 26.10.1 (LLPC)
            \tconformanceVersion = 1.4.3.3
            \tdeviceUUID         = 00000000-0500-0000-0000-000000000000
            \tdriverUUID         = 414d442d-5749-4e2d-4452-560000000000
            """;

    private static final Platform WINDOWS_X64 = new Platform(Platform.Os.WINDOWS, Platform.Arch.X64);

    @TempDir
    Path temp;

    @Test
    @DisplayName("Windows' adapters are read with the driver's 64-bit memory, not WMI's capped AdapterRAM")
    void readsWindowsAdapters() {
        List<String> notes = new ArrayList<>();
        List<HardwareProfile.Gpu> adapters = GpuProbe.parseWindowsAdapters(WINDOWS, notes);
        assertEquals(2, adapters.size(), adapters.toString());
        HardwareProfile.Gpu geforce = adapters.get(0);
        assertEquals(HardwareProfile.GpuVendor.NVIDIA, geforce.vendor());
        assertEquals("NVIDIA GeForce RTX 4070 Laptop GPU", geforce.name());
        assertEquals(OptionalLong.of(8_585_740_288L), geforce.memoryBytes(), "8188 MiB, not 4 GiB");
        assertEquals("10de:2820", geforce.pciId());
        assertEquals("32.0.16.1714", geforce.driverVersion());
        HardwareProfile.Gpu radeon = adapters.get(1);
        assertEquals(HardwareProfile.GpuVendor.AMD, radeon.vendor());
        assertEquals("1002:1900", radeon.pciId());
        assertEquals(OptionalLong.of(2_147_483_648L), radeon.memoryBytes());
        assertTrue(notes.isEmpty(), notes.toString());
    }

    @Test
    @DisplayName("without the registry figure, AdapterRAM counts only below its 32-bit cap")
    void adapterRamOnlyBelowItsCap() {
        String noRegistry = WINDOWS.replace("qw=8585740288\n", "").replace("qw=2147483648\n", "");
        List<HardwareProfile.Gpu> adapters = GpuProbe.parseWindowsAdapters(noRegistry, new ArrayList<>());
        assertEquals(OptionalLong.empty(), adapters.get(0).memoryBytes(), "4,293,918,720 is the cap, not a size");
        assertEquals(OptionalLong.of(2_147_483_648L), adapters.get(1).memoryBytes());
    }

    @Test
    @DisplayName("virtual display adapters and adapters whose driver failed are left out, with a note")
    void virtualAndBrokenAdaptersAreLeftOut() {
        String more = WINDOWS + """
                [adapter]
                name=Microsoft Basic Display Adapter
                company=(Standard display types)
                pnp=PCI\\VEN_1414&DEV_008C&SUBSYS_00000000&REV_00\\3&267A616A&0&08
                driver=10.0.26100.1
                error=0
                ram=
                [adapter]
                name=Parsec Virtual Display Adapter
                company=Parsec Cloud, Inc.
                pnp=ROOT\\DISPLAY\\0000
                driver=0.45.0.0
                error=0
                ram=
                [adapter]
                name=NVIDIA GeForce GTX 1060 6GB
                company=NVIDIA
                pnp=PCI\\VEN_10DE&DEV_1C03&SUBSYS_85AE1043&REV_A1\\4&1234&0&0008
                driver=31.0.15.3699
                error=43
                ram=4293918720
                qw=6442450944
                """;
        List<String> notes = new ArrayList<>();
        List<HardwareProfile.Gpu> adapters = GpuProbe.parseWindowsAdapters(more, notes);
        assertEquals(2, adapters.size(), adapters.toString());
        assertEquals(3, notes.size(), notes.toString());
        assertTrue(notes.get(2).contains("device error 43"), notes.toString());
    }

    @Test
    @DisplayName("a byte-order mark before the first block does not lose the first adapter")
    void byteOrderMark() {
        assertEquals(2, GpuProbe.parseWindowsAdapters("﻿" + WINDOWS, new ArrayList<>()).size());
    }

    @Test
    @DisplayName("nvidia-smi's GPU is matched to Windows' adapter when the names differ by a prefix, never duplicated")
    void nvidiaNamesThatDiffer() {
        // Constructed, not captured: older drivers' nvidia-smi drops the "NVIDIA " Windows puts in front.
        String quadro = WINDOWS.substring(0, WINDOWS.indexOf("[adapter]", 1)).replace(
                "NVIDIA GeForce RTX 4070 Laptop GPU", "NVIDIA Quadro P2000");
        List<HardwareProfile.Gpu> adapters = GpuProbe.parseWindowsAdapters(quadro, new ArrayList<>());
        List<HardwareProfile.Gpu> merged = GpuProbe.merge(adapters, Optional.of(GpuProbe.parseNvidiaSmi(
                "0, Quadro P2000, 5120, 4000, 552.22, 00000000:01:00.0\n")), Optional.empty());
        assertEquals(1, merged.size(), merged.toString());
        assertEquals(OptionalLong.of(4_000L << 20), merged.get(0).freeMemoryBytes());
        assertEquals("552.22", merged.get(0).driverVersion());
        List<HardwareProfile.Gpu> other = GpuProbe.merge(adapters, Optional.of(GpuProbe.parseNvidiaSmi(
                "0, Tesla T4, 15360, 15000, 552.22, 00000000:01:00.0\n")), Optional.empty());
        assertEquals(1, other.size(), "the one NVIDIA adapter there is is the one nvidia-smi reports");
    }

    @Test
    @DisplayName("nvidia-smi's CSV gives the total and free memory in MiB and the user-facing driver version")
    void readsNvidiaSmi() {
        List<GpuProbe.NvidiaGpu> gpus = GpuProbe.parseNvidiaSmi(NVIDIA_SMI);
        assertEquals(1, gpus.size());
        GpuProbe.NvidiaGpu gpu = gpus.get(0);
        assertEquals("NVIDIA GeForce RTX 4070 Laptop GPU", gpu.name());
        assertEquals(8_188L << 20, gpu.totalBytes());
        assertEquals(OptionalLong.of(6_091L << 20), gpu.freeBytes());
        assertEquals("617.14", gpu.driverVersion());
        assertEquals("00000000:01:00.0", gpu.busId());
        assertTrue(GpuProbe.parseNvidiaSmi("0, Odd, Name, 4096, [N/A], 550.1, 00000000:02:00.0\n").get(0).name()
                .equals("Odd, Name"), "a comma in a name does not shift the figures");
        assertTrue(GpuProbe.parseNvidiaSmi("NVIDIA-SMI has failed because it couldn't communicate with the NVIDIA"
                + " driver.\n").isEmpty());
    }

    @Test
    @DisplayName("vulkaninfo's summary gives each device's name, PCI id and whether it is discrete or integrated")
    void readsVulkanSummary() {
        List<GpuProbe.VulkanDevice> devices = GpuProbe.parseVulkanSummary(VULKANINFO);
        assertEquals(2, devices.size(), devices.toString());
        assertEquals(new GpuProbe.VulkanDevice(0, "NVIDIA GeForce RTX 4070 Laptop GPU", "10de:2820", "DISCRETE_GPU",
                "617.14"), devices.get(0));
        assertEquals(HardwareProfile.GpuKind.INTEGRATED, devices.get(1).kind());
        assertEquals("1002:1900", devices.get(1).pciId());
        String llvmpipe = "Devices:\n========\nGPU0:\n\tvendorID = 0x10005\n\tdeviceID = 0x0000\n"
                + "\tdeviceType = PHYSICAL_DEVICE_TYPE_CPU\n\tdeviceName = llvmpipe (LLVM 15.0.7, 256 bits)\n";
        assertTrue(GpuProbe.parseVulkanSummary(llvmpipe).get(0).software(), "a CPU implementation is not a GPU");
    }

    @Test
    @DisplayName("on this laptop the sources join to a discrete RTX 4070 with 8 GiB and an integrated Radeon")
    void mergesThisLaptop() {
        List<HardwareProfile.Gpu> gpus = GpuProbe.classify(GpuProbe.merge(
                GpuProbe.parseWindowsAdapters(WINDOWS, new ArrayList<>()),
                Optional.of(GpuProbe.parseNvidiaSmi(NVIDIA_SMI)),
                Optional.of(GpuProbe.parseVulkanSummary(VULKANINFO))));
        assertEquals(2, gpus.size(), gpus.toString());
        HardwareProfile.Gpu geforce = gpus.get(0);
        assertEquals(HardwareProfile.GpuKind.DISCRETE, geforce.kind());
        assertEquals(OptionalLong.of(8_585_740_288L), geforce.memoryBytes());
        assertEquals(OptionalLong.of(6_091L << 20), geforce.freeMemoryBytes());
        assertEquals("617.14", geforce.driverVersion(), "nvidia-smi's driver version, the one NVIDIA publishes");
        assertEquals(HardwareProfile.VulkanSupport.EXPOSED, geforce.vulkan());
        HardwareProfile.Gpu radeon = gpus.get(1);
        assertEquals(HardwareProfile.GpuKind.INTEGRATED, radeon.kind());
        assertEquals(HardwareProfile.VulkanSupport.EXPOSED, radeon.vulkan());
        assertEquals("AMD Radeon(TM) Graphics (integrated, 2.0 GiB reserved from main memory, driver"
                + " 32.0.32015.7029)", radeon.label());
    }

    @Test
    @DisplayName("an adapter Vulkan does not list is marked unreachable; a device only one source names is kept")
    void vulkanIsAuthoritative() {
        List<HardwareProfile.Gpu> adapters = GpuProbe.parseWindowsAdapters(WINDOWS, new ArrayList<>());
        String onlyNvidia = VULKANINFO.substring(0, VULKANINFO.indexOf("GPU1:"));
        List<HardwareProfile.Gpu> gpus = GpuProbe.merge(adapters, Optional.empty(),
                Optional.of(GpuProbe.parseVulkanSummary(onlyNvidia)));
        assertEquals(HardwareProfile.VulkanSupport.NOT_EXPOSED, gpus.get(1).vulkan());
        List<HardwareProfile.Gpu> unknown = GpuProbe.merge(adapters, Optional.empty(), Optional.empty());
        assertEquals(HardwareProfile.VulkanSupport.UNKNOWN, unknown.get(1).vulkan(), "no vulkaninfo, no verdict");
        List<HardwareProfile.Gpu> vulkanOnly = GpuProbe.merge(List.of(), Optional.empty(),
                Optional.of(GpuProbe.parseVulkanSummary(VULKANINFO)));
        assertEquals(2, vulkanOnly.size(), "Windows' list failed, Vulkan's did not");
        assertEquals(HardwareProfile.GpuKind.DISCRETE, vulkanOnly.get(0).kind());
        String twice = VULKANINFO + VULKANINFO.substring(VULKANINFO.indexOf("GPU1:")).replace("GPU1:", "GPU2:");
        assertEquals(2, GpuProbe.merge(adapters, Optional.empty(), Optional.of(GpuProbe.parseVulkanSummary(twice)))
                .size(), "the same GPU through a second Vulkan driver is one adapter");
    }

    @Test
    @DisplayName("an adapter's kind is settled from its vendor's product lines when Vulkan does not say")
    void classifiesByProductLine() {
        assertEquals(HardwareProfile.GpuKind.DISCRETE, kindOf(HardwareProfile.GpuVendor.NVIDIA, "NVIDIA GPU"));
        assertEquals(HardwareProfile.GpuKind.DISCRETE, kindOf(HardwareProfile.GpuVendor.INTEL,
                "Intel(R) Arc(TM) A770 Graphics"));
        assertEquals(HardwareProfile.GpuKind.DISCRETE, kindOf(HardwareProfile.GpuVendor.INTEL,
                "Intel(R) Arc(TM) B580 Graphics"));
        assertEquals(HardwareProfile.GpuKind.INTEGRATED, kindOf(HardwareProfile.GpuVendor.INTEL,
                "Intel(R) Arc(TM) 140V GPU (16GB)"));
        assertEquals(HardwareProfile.GpuKind.INTEGRATED, kindOf(HardwareProfile.GpuVendor.INTEL,
                "Intel(R) Arc(TM) B390 GPU"), "Panther Lake's integrated B300 parts are not the discrete B500s");
        assertEquals(HardwareProfile.GpuKind.DISCRETE, kindOf(HardwareProfile.GpuVendor.INTEL,
                "Intel(R) Arc(TM) A370M Graphics"));
        assertEquals(HardwareProfile.GpuKind.DISCRETE, kindOf(HardwareProfile.GpuVendor.INTEL,
                "Intel(R) Arc(TM) Pro A60 Graphics"));
        assertEquals(HardwareProfile.GpuKind.DISCRETE, kindOf(HardwareProfile.GpuVendor.INTEL,
                "Intel(R) Arc(TM) Pro B50 Graphics"), "the two-digit Pro B-series are discrete cards");
        assertEquals(HardwareProfile.GpuKind.DISCRETE, kindOf(HardwareProfile.GpuVendor.INTEL,
                "Intel(R) Arc(TM) Pro B60 Graphics"));
        assertEquals(HardwareProfile.GpuKind.INTEGRATED, kindOf(HardwareProfile.GpuVendor.INTEL,
                "Intel(R) UHD Graphics 620"));
        assertEquals(HardwareProfile.GpuKind.DISCRETE, kindOf(HardwareProfile.GpuVendor.AMD,
                "AMD Radeon RX 7600"));
        assertEquals(HardwareProfile.GpuKind.INTEGRATED, kindOf(HardwareProfile.GpuVendor.AMD,
                "AMD Radeon(TM) Graphics"));
        assertEquals(HardwareProfile.GpuKind.INTEGRATED, kindOf(HardwareProfile.GpuVendor.AMD,
                "AMD Radeon 780M Graphics"));
        assertEquals(HardwareProfile.GpuKind.INTEGRATED, kindOf(HardwareProfile.GpuVendor.AMD,
                "AMD Radeon(TM) RX Vega 10 Graphics"));
        assertEquals(HardwareProfile.GpuKind.UNKNOWN, kindOf(HardwareProfile.GpuVendor.AMD, "AMD GPU"));
    }

    private static HardwareProfile.GpuKind kindOf(HardwareProfile.GpuVendor vendor, String name) {
        return GpuProbe.classify(List.of(new HardwareProfile.Gpu(vendor, name, OptionalLong.empty(), false))).get(0)
                .kind();
    }

    @Test
    @DisplayName("the scan runs the three helpers with fixed arguments and joins what they say")
    void scansThroughTheHelpers() throws IOException {
        Tooling tooling = new Tooling(temp);
        Fake runner = new Fake(command -> {
            String program = Path.of(command.get(0)).getFileName().toString();
            return switch (program) {
                case "powershell.exe" -> {
                    assertEquals(List.of("-NoLogo", "-NoProfile", "-NonInteractive", "-Command", "-"),
                            command.subList(1, command.size()), "the script goes on standard input, not argv");
                    yield Fake.done(WINDOWS);
                }
                case "nvidia-smi.exe" -> {
                    assertEquals(GpuProbe.NVIDIA_QUERY, command.subList(1, command.size()));
                    yield Fake.done(NVIDIA_SMI);
                }
                case "vulkaninfo.exe" -> {
                    assertEquals(List.of("--summary"), command.subList(1, command.size()));
                    yield Fake.done(VULKANINFO);
                }
                default -> throw new AssertionError("unexpected program " + command);
            };
        });
        HardwareProfile scanned = GpuProbe.scan(machine(WINDOWS_X64), runner, tooling.tools());
        assertTrue(scanned.scan().complete());
        assertEquals(3, runner.started.size());
        assertEquals(GpuProbe.WINDOWS_ADAPTERS.strip() + "\n\n", new String(runner.inputs.get(0),
                StandardCharsets.UTF_8), "ended by the blank line after which PowerShell runs the block");
        assertEquals(2, scanned.gpus().size());
        assertEquals(HardwareProfile.GpuKind.DISCRETE, scanned.gpus().get(0).kind());
        assertEquals(List.of("Windows lists 2 display adapters.", "nvidia-smi reports 1 NVIDIA GPU.",
                "vulkaninfo lists 2 Vulkan GPUs."), scanned.scan().notes());
    }

    @Test
    @DisplayName("a helper that hangs is stopped at its timeout, and one that fails leaves its readings unknown")
    void hungAndFailedHelpers() throws IOException {
        Tooling tooling = new Tooling(temp);
        AtomicBoolean stopped = new AtomicBoolean();
        Fake runner = new Fake(command -> {
            String program = Path.of(command.get(0)).getFileName().toString();
            return switch (program) {
                case "powershell.exe" -> Fake.done(WINDOWS);
                case "nvidia-smi.exe" -> Fake.hung(stopped);
                default -> new Fake.Result(Optional.of(1), "", "ERROR: vkCreateInstance failed");
            };
        });
        HardwareProfile scanned = GpuProbe.scan(machine(WINDOWS_X64), runner, tooling.tools());
        assertTrue(stopped.get(), "the hung nvidia-smi was stopped");
        assertTrue(scanned.scan().notes().get(1).contains("did not finish within"), scanned.scan().notes().toString());
        assertTrue(scanned.scan().notes().get(2).startsWith("vulkaninfo failed"), scanned.scan().notes().toString());
        assertEquals(HardwareProfile.VulkanSupport.UNKNOWN, scanned.gpus().get(0).vulkan());
        assertEquals(OptionalLong.empty(), scanned.gpus().get(0).freeMemoryBytes());
        assertEquals(HardwareProfile.GpuKind.DISCRETE, scanned.gpus().get(0).kind(), "an NVIDIA GPU is discrete");
        assertEquals(HardwareProfile.GpuKind.INTEGRATED, scanned.gpus().get(1).kind(), "by its product name");
    }

    @Test
    @DisplayName("with no helper at all the scan still completes, and macOS needs none")
    void noHelpers() {
        Fake runner = new Fake(command -> {
            throw new AssertionError("no helper may run: " + command);
        });
        HardwareProfile windows = GpuProbe.scan(machine(WINDOWS_X64), runner, GpuProbe.Tools.NONE);
        assertTrue(windows.scan().complete());
        assertTrue(windows.gpus().isEmpty());
        assertTrue(windows.summary().endsWith("no GPU could be read"), windows.summary());
        HardwareProfile mac = GpuProbe.scan(machine(new Platform(Platform.Os.MACOS, Platform.Arch.X64)), runner,
                GpuProbe.Tools.NONE);
        assertTrue(mac.scan().notes().get(0).contains("only a processor build"), mac.scan().notes().toString());
    }

    @Test
    @DisplayName("helpers are found by absolute path under SystemRoot, never by a bare name")
    void findsHelpersBySystemRoot() throws IOException {
        Tooling tooling = new Tooling(temp);
        GpuProbe.Tools found = GpuProbe.Tools.find(WINDOWS_X64, Map.of("SystemRoot", tooling.root.toString(),
                "PATH", ""));
        assertEquals(tooling.tools(), found);
        GpuProbe.Tools nothing = GpuProbe.Tools.find(WINDOWS_X64, Map.of("SystemRoot", temp.resolve("none")
                .toString()));
        assertEquals(GpuProbe.Tools.NONE, nothing);
        // The Vulkan SDK puts its vulkaninfo on PATH rather than in System32; PowerShell is never taken from PATH.
        Path bin = Files.createDirectories(temp.resolve("bin"));
        Files.writeString(bin.resolve("vulkaninfo.exe"), "");
        Files.writeString(bin.resolve("powershell.exe"), "");
        GpuProbe.Tools sdk = GpuProbe.Tools.find(WINDOWS_X64, Map.of("SystemRoot", temp.resolve("none").toString(),
                "Path", bin.toString()));
        assertFalse(sdk.powershell().isPresent());
        assertEquals(Optional.of(bin.resolve("vulkaninfo.exe")), sdk.vulkaninfo());
        assertEquals(GpuProbe.Tools.NONE, GpuProbe.Tools.find(new Platform(Platform.Os.MACOS, Platform.Arch.ARM64),
                Map.of("PATH", bin.toString())), "macOS needs no helper");
    }

    private static HardwareProfile machine(Platform platform) {
        return new HardwareProfile(Optional.of(platform), 16, OptionalLong.of(64L << 30), OptionalLong.empty(),
                OptionalLong.empty(), 4L << 30, List.of(), HardwareProfile.GpuScan.NOT_RUN);
    }

    /** The three helpers as files under a fake {@code SystemRoot}. */
    private static final class Tooling {

        final Path root;
        final Path system;

        Tooling(Path temp) throws IOException {
            root = temp.resolve("Windows");
            system = Files.createDirectories(root.resolve("System32"));
            Files.createDirectories(system.resolve("WindowsPowerShell").resolve("v1.0"));
            Files.writeString(system.resolve("WindowsPowerShell").resolve("v1.0").resolve("powershell.exe"), "");
            Files.writeString(system.resolve("nvidia-smi.exe"), "");
            Files.writeString(system.resolve("vulkaninfo.exe"), "");
        }

        GpuProbe.Tools tools() {
            return new GpuProbe.Tools(Optional.of(system.resolve("WindowsPowerShell").resolve("v1.0")
                    .resolve("powershell.exe")), Optional.of(system.resolve("nvidia-smi.exe")),
                    Optional.of(system.resolve("vulkaninfo.exe")));
        }
    }

    /** A runner that answers each command from a table, finishing at once or never. */
    private static final class Fake implements ProcessRunner {

        /** What a command does: its exit (empty while it runs), its output, and a flag set when it is stopped. */
        record Result(Optional<Integer> exit, String stdout, String stderr, AtomicBoolean stopped) {

            Result(Optional<Integer> exit, String stdout, String stderr) {
                this(exit, stdout, stderr, new AtomicBoolean());
            }
        }

        static Result done(String stdout) {
            return new Result(Optional.of(0), stdout, "");
        }

        static Result hung(AtomicBoolean stopped) {
            return new Result(Optional.empty(), "", "", stopped);
        }

        interface Answer {
            Result answer(List<String> command);
        }

        final Answer answers;
        final List<List<String>> started = new ArrayList<>();
        final List<byte[]> inputs = new ArrayList<>();

        Fake(Answer answers) {
            this.answers = answers;
        }

        @Override
        public Running start(Spec spec) {
            started.add(spec.command());
            spec.stdin().ifPresent(inputs::add);
            Result result = answers.answer(spec.command());
            return new Running() {
                @Override
                public boolean alive() {
                    return result.exit().isEmpty();
                }

                @Override
                public Optional<Integer> waitFor(long timeoutMillis) {
                    return result.exit();
                }

                @Override
                public String stdout() {
                    return result.stdout();
                }

                @Override
                public String stderr() {
                    return result.stderr();
                }

                @Override
                public void stop() {
                    result.stopped().set(true);
                }
            };
        }
    }
}
