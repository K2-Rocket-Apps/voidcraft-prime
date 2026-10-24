package dev.voidcraft.client.lumen.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
    @DisplayName("the most capable adapter in sysfs is named; connectors and virtual adapters are not")
    void readsLinuxGpus() throws IOException {
        Path drm = temp.resolve("drm");
        card(drm, "card0", "0x8086", null);
        card(drm, "card1", "0x10de", null);
        Files.createDirectories(drm.resolve("card1-DP-1"));
        Files.writeString(Files.createDirectories(drm.resolve("card1-DP-1")).resolve("status"), "connected\n");
        Path nvidia = temp.resolve("nvidia");
        Files.createDirectories(nvidia.resolve("0000:01:00.0"));
        Files.writeString(nvidia.resolve("0000:01:00.0").resolve("information"),
                "Model: \t\t NVIDIA GeForce RTX 4070\nIRQ:   \t\t 140\n");
        Optional<HardwareProfile.Gpu> gpu = HardwareProfile.linuxGpu(drm, nvidia);
        assertEquals(HardwareProfile.GpuVendor.NVIDIA, gpu.orElseThrow().vendor());
        assertEquals("NVIDIA GeForce RTX 4070", gpu.get().name());
        assertEquals(OptionalLong.empty(), gpu.get().memoryBytes(), "NVIDIA publishes no memory size in sysfs");

        Path amd = temp.resolve("amd");
        card(amd, "card0", "0x1002", "17163091968");
        card(amd, "card1", "0x1af4", null);
        HardwareProfile.Gpu radeon = HardwareProfile.linuxGpu(amd, temp.resolve("absent")).orElseThrow();
        assertEquals(HardwareProfile.GpuVendor.AMD, radeon.vendor());
        assertEquals(OptionalLong.of(17_163_091_968L), radeon.memoryBytes());

        Path virtualOnly = temp.resolve("vm");
        card(virtualOnly, "card0", "0x1af4", null);
        card(virtualOnly, "card1", "0x1234", null);
        assertFalse(HardwareProfile.linuxGpu(virtualOnly, temp.resolve("absent")).isPresent(),
                "a virtual adapter speeds nothing up");
        assertFalse(HardwareProfile.linuxGpu(temp.resolve("no-drm"), temp.resolve("absent")).isPresent());
    }

    @Test
    @DisplayName("free disk is read from the nearest directory that exists")
    void freeDiskWalksUp() {
        assertTrue(HardwareProfile.freeDisk(temp.resolve("a").resolve("b")).isPresent());
        assertFalse(Files.exists(temp.resolve("a")), "reading the volume makes no directory");
    }

    private static void card(Path drm, String name, String vendor, String vram) throws IOException {
        Path device = Files.createDirectories(drm.resolve(name).resolve("device"));
        Files.writeString(device.resolve("vendor"), vendor + "\n");
        if (vram != null) {
            Files.writeString(device.resolve("mem_info_vram_total"), vram + "\n");
        }
    }
}
