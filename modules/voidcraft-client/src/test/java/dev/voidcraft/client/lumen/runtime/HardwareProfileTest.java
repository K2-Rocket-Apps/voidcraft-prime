package dev.voidcraft.client.lumen.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** ADR-0136 D10: the machine is read cheaply, and a reading that fails makes the answer cautious, never an error. */
class HardwareProfileTest {

    @TempDir
    Path temp;

    @Test
    @DisplayName("probing this machine succeeds and reads plausible figures")
    void probesThisMachine() {
        HardwareProfile profile = HardwareProfile.probe(temp.resolve("not").resolve("made").resolve("yet"));
        assertTrue(profile.logicalCores() >= 1);
        assertEquals(Runtime.getRuntime().availableProcessors(), profile.logicalCores());
        assertTrue(profile.totalMemoryBytes().isPresent(), "a JDK with jdk.management reads total memory");
        assertTrue(profile.totalMemoryBytes().getAsLong() > 256L << 20);
        profile.availableMemoryBytes().ifPresent(available ->
                assertTrue(available <= profile.totalMemoryBytes().getAsLong(), "available never exceeds total"));
        assertTrue(profile.freeDiskBytes().isPresent(), "the nearest existing parent's volume is read");
        assertEquals(Runtime.getRuntime().maxMemory(), profile.gameMaxHeapBytes());
        assertTrue(profile.summary().contains(profile.logicalCores() + " core"), profile.summary());
    }

    @Test
    @DisplayName("Linux's meminfo is read in kibibytes, and a malformed line is left unknown")
    void parsesMeminfo() {
        HardwareProfile.MemInfo info = HardwareProfile.parseMeminfo(List.of("MemTotal:       16477348 kB",
                "MemFree:        14518044 kB", "MemAvailable:   15819068 kB", "Buffers:            4 kB"));
        assertEquals(OptionalLong.of(16_477_348L * 1024), info.total());
        assertEquals(OptionalLong.of(15_819_068L * 1024), info.available());
        HardwareProfile.MemInfo broken = HardwareProfile.parseMeminfo(List.of("MemTotal: lots", "MemAvailable:"));
        assertEquals(OptionalLong.empty(), broken.total());
        assertEquals(OptionalLong.empty(), broken.available());
    }

    @Test
    @DisplayName("every adapter in sysfs is listed in card order; connectors and virtual adapters are not")
    void readsLinuxGpus() throws IOException {
        Path drm = temp.resolve("drm");
        card(drm, "card0", "0x8086", "0x46a6", null);
        card(drm, "card1", "0x10de", "0x2820", null);
        Files.createDirectories(drm.resolve("card1-DP-1"));
        Files.writeString(Files.createDirectories(drm.resolve("card1-DP-1")).resolve("status"), "connected\n");
        Path nvidia = temp.resolve("nvidia");
        // The driver names each directory by PCI address ("0000:01:00.0"); a colon is not a legal file name on
        // Windows, and the probe reads whatever directories are there, so the test names it without one.
        Files.createDirectories(nvidia.resolve("0000-01-00.0"));
        Files.writeString(nvidia.resolve("0000-01-00.0").resolve("information"),
                "Model: \t\t NVIDIA GeForce RTX 4070\nIRQ:   \t\t 140\n");
        List<HardwareProfile.Gpu> gpus = HardwareProfile.linuxGpus(drm, nvidia);
        assertEquals(2, gpus.size(), gpus.toString());
        assertEquals(HardwareProfile.GpuVendor.INTEL, gpus.get(0).vendor());
        assertEquals("8086:46a6", gpus.get(0).pciId());
        HardwareProfile.Gpu geforce = gpus.get(1);
        assertEquals(HardwareProfile.GpuVendor.NVIDIA, geforce.vendor());
        assertEquals("NVIDIA GeForce RTX 4070", geforce.name());
        assertEquals("10de:2820", geforce.pciId());
        assertEquals(OptionalLong.empty(), geforce.memoryBytes(), "NVIDIA publishes no memory size in sysfs");
        assertEquals(HardwareProfile.GpuKind.UNKNOWN, geforce.kind(), "sysfs does not say; the scan settles it");

        Path amd = temp.resolve("amd");
        card(amd, "card0", "0x1002", "0x744c", "17163091968");
        card(amd, "card1", "0x1af4", "0x1050", null);
        List<HardwareProfile.Gpu> radeon = HardwareProfile.linuxGpus(amd, temp.resolve("absent"));
        assertEquals(1, radeon.size(), "the virtio adapter is left out");
        assertEquals(HardwareProfile.GpuVendor.AMD, radeon.get(0).vendor());
        assertEquals(OptionalLong.of(17_163_091_968L), radeon.get(0).memoryBytes());

        Path virtualOnly = temp.resolve("vm");
        card(virtualOnly, "card0", "0x1af4", "0x1050", null);
        card(virtualOnly, "card1", "0x1234", "0x1111", null);
        assertTrue(HardwareProfile.linuxGpus(virtualOnly, temp.resolve("absent")).isEmpty(),
                "a virtual adapter speeds nothing up");
        assertTrue(HardwareProfile.linuxGpus(temp.resolve("no-drm"), temp.resolve("absent")).isEmpty());
    }

    @Test
    @DisplayName("with two NVIDIA cards each is named from its own /proc entry, or left unnamed, never another's")
    void twoNvidiaCards() throws IOException {
        Path nvidia = temp.resolve("two-nvidia");
        // The driver names the directories by PCI address; colons are not legal on Windows, so these use dashes.
        for (String[] gpu : new String[][] {{"0000-01-00.0", "NVIDIA GeForce RTX 4090"},
                {"0000-02-00.0", "NVIDIA GeForce RTX 3060"}}) {
            Files.createDirectories(nvidia.resolve(gpu[0]));
            Files.writeString(nvidia.resolve(gpu[0]).resolve("information"), "Model: \t\t " + gpu[1] + "\n");
        }
        assertEquals(Optional.of("NVIDIA GeForce RTX 3060"), HardwareProfile.nvidiaModel(nvidia,
                Optional.of("0000-02-00.0")));
        assertEquals(Optional.empty(), HardwareProfile.nvidiaModel(nvidia, Optional.empty()),
                "no address to match two entries by: unnamed, for the scan to name");
        assertEquals(Optional.empty(), HardwareProfile.nvidiaModel(nvidia, Optional.of("0000-03-00.0")));
        Path one = temp.resolve("one-nvidia");
        Files.createDirectories(one.resolve("0000-01-00.0"));
        Files.writeString(one.resolve("0000-01-00.0").resolve("information"), "Model: \t\t NVIDIA GeForce RTX 4070\n");
        assertEquals(Optional.of("NVIDIA GeForce RTX 4070"), HardwareProfile.nvidiaModel(one, Optional.empty()),
                "the only entry there is names the only card");
        assertTrue(new HardwareProfile.Gpu(HardwareProfile.GpuVendor.NVIDIA, "NVIDIA GeForce RTX 4070",
                OptionalLong.empty(), false).deviceNamed());
        assertFalse(new HardwareProfile.Gpu(HardwareProfile.GpuVendor.AMD, "AMD GPU", OptionalLong.empty(), false)
                .deviceNamed(), "a vendor's placeholder is no device name");
        assertFalse(new HardwareProfile.Gpu(HardwareProfile.GpuVendor.APPLE, "Apple silicon (Metal)",
                OptionalLong.empty(), true).deviceNamed(), "Metal names the chip, not this");
    }

    @Test
    @DisplayName("PCI ids are read with or without 0x, and anything else is left unknown")
    void pciIds() {
        assertEquals("10de:2820", HardwareProfile.pciId("0x10de", "0x2820"));
        assertEquals("10de:2820", HardwareProfile.pciId("10DE", "2820"));
        assertEquals("1002:1900", HardwareProfile.pciId("0x1002", "0x1900"));
        assertEquals("", HardwareProfile.pciId("0x10de", "nope"));
        assertEquals(HardwareProfile.GpuVendor.NVIDIA, HardwareProfile.vendorOf("10de"));
        assertNull(HardwareProfile.vendorOf("0x1414"), "Microsoft's basic display adapter is virtual");
    }

    @Test
    @DisplayName("the summary names every adapter with its kind and memory, or says the scan has not run")
    void summaryNamesEveryAdapter() {
        HardwareProfile.Gpu geforce = new HardwareProfile.Gpu(HardwareProfile.GpuVendor.NVIDIA,
                "NVIDIA GeForce RTX 4070 Laptop GPU", HardwareProfile.GpuKind.DISCRETE, OptionalLong.of(8_585_740_288L),
                OptionalLong.of(5_947L << 20), false, "617.14", HardwareProfile.VulkanSupport.EXPOSED, "10de:2820");
        HardwareProfile.Gpu radeon = new HardwareProfile.Gpu(HardwareProfile.GpuVendor.AMD, "AMD Radeon(TM) Graphics",
                HardwareProfile.GpuKind.INTEGRATED, OptionalLong.of(2_147_483_648L), OptionalLong.empty(), false,
                "32.0.32015.7029", HardwareProfile.VulkanSupport.EXPOSED, "1002:1900");
        HardwareProfile machine = new HardwareProfile(Optional.of(new Platform(Platform.Os.WINDOWS,
                Platform.Arch.X64)), 16, OptionalLong.of(64L << 30), OptionalLong.empty(), OptionalLong.empty(),
                4L << 30, List.of(geforce, radeon), new HardwareProfile.GpuScan(true, List.of()));
        String summary = machine.summary();
        assertTrue(summary.contains("NVIDIA GeForce RTX 4070 Laptop GPU (discrete, 8.0 GiB, 5.8 GiB free, driver"
                + " 617.14)"), summary);
        assertTrue(summary.contains("AMD Radeon(TM) Graphics (integrated, 2.0 GiB reserved from main memory, driver"
                + " 32.0.32015.7029)"), summary);
        HardwareProfile unscanned = machine.withGpus(List.of(), HardwareProfile.GpuScan.NOT_RUN);
        assertTrue(unscanned.summary().endsWith("graphics not scanned yet"), unscanned.summary());
        assertTrue(machine.withGpus(List.of(), new HardwareProfile.GpuScan(true, List.of())).summary()
                .endsWith("no GPU could be read"));
    }

    @Test
    @DisplayName("free disk is read from the nearest directory that exists")
    void freeDiskWalksUp() {
        assertTrue(HardwareProfile.freeDisk(temp.resolve("a").resolve("b")).isPresent());
        assertFalse(Files.exists(temp.resolve("a")), "reading the volume makes no directory");
    }

    private static void card(Path drm, String name, String vendor, String deviceId, String vram) throws IOException {
        Path device = Files.createDirectories(drm.resolve(name).resolve("device"));
        Files.writeString(device.resolve("vendor"), vendor + "\n");
        Files.writeString(device.resolve("device"), deviceId + "\n");
        if (vram != null) {
            Files.writeString(device.resolve("mem_info_vram_total"), vram + "\n");
        }
    }
}
