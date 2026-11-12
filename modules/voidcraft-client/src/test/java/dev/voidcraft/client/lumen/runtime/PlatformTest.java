package dev.voidcraft.client.lumen.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0136 D10: only the six platforms with official runtime builds are platforms. */
class PlatformTest {

    @Test
    @DisplayName("the JVM's own names for the six supported platforms are read")
    void parsesJvmNames() {
        assertEquals(Optional.of(new Platform(Platform.Os.LINUX, Platform.Arch.X64)), Platform.parse("Linux", "amd64"));
        assertEquals(Optional.of(new Platform(Platform.Os.LINUX, Platform.Arch.ARM64)),
                Platform.parse("Linux", "aarch64"));
        assertEquals(Optional.of(new Platform(Platform.Os.WINDOWS, Platform.Arch.X64)),
                Platform.parse("Windows 11", "amd64"));
        assertEquals(Optional.of(new Platform(Platform.Os.WINDOWS, Platform.Arch.ARM64)),
                Platform.parse("Windows 10", "aarch64"));
        assertEquals(Optional.of(new Platform(Platform.Os.MACOS, Platform.Arch.ARM64)),
                Platform.parse("Mac OS X", "aarch64"));
        assertEquals(Optional.of(new Platform(Platform.Os.MACOS, Platform.Arch.X64)),
                Platform.parse("Mac OS X", "x86_64"));
    }

    @Test
    @DisplayName("a platform with no official build is not guessed at")
    void unsupportedIsEmpty() {
        assertEquals(Optional.empty(), Platform.parse("Linux", "x86"));
        assertEquals(Optional.empty(), Platform.parse("Linux", "riscv64"));
        assertEquals(Optional.empty(), Platform.parse("FreeBSD", "amd64"));
        assertEquals(Optional.empty(), Platform.parse("", ""));
    }

    @Test
    @DisplayName("ids, executable names and library variables follow the operating system")
    void namesFollowTheOs() {
        Platform linux = new Platform(Platform.Os.LINUX, Platform.Arch.X64);
        Platform mac = new Platform(Platform.Os.MACOS, Platform.Arch.ARM64);
        Platform windows = new Platform(Platform.Os.WINDOWS, Platform.Arch.X64);
        assertEquals("linux-x64", linux.id());
        assertEquals("macos-arm64", mac.id());
        assertEquals("llama-server", linux.executable("llama-server"));
        assertEquals("llama-server.exe", windows.executable("llama-server"));
        assertEquals("LD_LIBRARY_PATH", linux.libraryPathVariable());
        assertEquals("DYLD_LIBRARY_PATH", mac.libraryPathVariable());
        assertEquals("PATH", windows.libraryPathVariable());
        Map<String, String> environment = linux.libraryEnvironment(Path.of("/opt/lumen/lib"));
        assertEquals(Map.of("LD_LIBRARY_PATH", Path.of("/opt/lumen/lib").toAbsolutePath().toString()), environment);
    }

    @Test
    @DisplayName("this test's own JVM runs on a supported platform")
    void currentIsSupportedHere() {
        assertTrue(Platform.current().isPresent(), System.getProperty("os.name") + " " + System.getProperty("os.arch"));
    }
}
