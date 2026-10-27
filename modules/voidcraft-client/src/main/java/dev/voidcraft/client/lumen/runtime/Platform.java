package dev.voidcraft.client.lumen.runtime;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The operating system and processor the local runtime is downloaded for (ADR-0136 D10). Only the six pairs that
 * llama.cpp b11840 and sherpa-onnx 2.0.0 publish official builds for are platforms here; anything else (a 32-bit JVM,
 * FreeBSD, RISC-V) has no build to download, and {@link #parse} says so by answering empty rather than guessing.
 *
 * @param os the operating system
 * @param arch the processor architecture
 */
public record Platform(Os os, Arch arch) {

    /** An operating system with official builds. */
    public enum Os {
        LINUX,
        WINDOWS,
        MACOS
    }

    /** A processor architecture with official builds. */
    public enum Arch {
        X64,
        ARM64
    }

    public Platform {
        Objects.requireNonNull(os, "os");
        Objects.requireNonNull(arch, "arch");
    }

    /** @return the platform this JVM runs on, empty when no official build exists for it */
    public static Optional<Platform> current() {
        return parse(System.getProperty("os.name", ""), System.getProperty("os.arch", ""));
    }

    /**
     * Reads the JVM's {@code os.name} and {@code os.arch}.
     *
     * @param osName the {@code os.name} property, for example {@code "Mac OS X"} or {@code "Windows 11"}
     * @param osArch the {@code os.arch} property, for example {@code "amd64"} or {@code "aarch64"}
     * @return the platform, empty when either is not one with official builds
     */
    public static Optional<Platform> parse(String osName, String osArch) {
        Optional<Os> os = parseOs(osName);
        Optional<Arch> arch = parseArch(osArch);
        if (os.isEmpty() || arch.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Platform(os.get(), arch.get()));
    }

    /**
     * @param osName the {@code os.name} property
     * @return the operating system, empty when it is not one with official builds
     */
    public static Optional<Os> parseOs(String osName) {
        String name = osName.trim().toLowerCase(Locale.ROOT);
        if (name.startsWith("windows")) {
            return Optional.of(Os.WINDOWS);
        }
        if (name.startsWith("mac") || name.startsWith("darwin")) {
            return Optional.of(Os.MACOS);
        }
        if (name.startsWith("linux")) {
            return Optional.of(Os.LINUX);
        }
        return Optional.empty();
    }

    /**
     * @param osArch the {@code os.arch} property
     * @return the architecture, empty when it is not one with official builds
     */
    public static Optional<Arch> parseArch(String osArch) {
        String arch = osArch.trim().toLowerCase(Locale.ROOT);
        if (arch.equals("amd64") || arch.equals("x86_64") || arch.equals("x64")) {
            return Optional.of(Arch.X64);
        }
        if (arch.equals("aarch64") || arch.equals("arm64")) {
            return Optional.of(Arch.ARM64);
        }
        return Optional.empty();
    }

    /** @return a short stable name, such as {@code linux-x64}, used in directory names and logs */
    public String id() {
        return os.name().toLowerCase(Locale.ROOT) + "-" + arch.name().toLowerCase(Locale.ROOT);
    }

    /**
     * @param baseName a program's name without extension
     * @return its file name on this platform: {@code .exe} on Windows
     */
    public String executable(String baseName) {
        return os == Os.WINDOWS ? baseName + ".exe" : baseName;
    }

    /**
     * The variable a dynamic loader searches for shared libraries: Linux's {@code LD_LIBRARY_PATH}, macOS's
     * {@code DYLD_LIBRARY_PATH}, and on Windows {@code PATH}, which is where DLLs not beside the program are found.
     *
     * @return the variable's name
     */
    public String libraryPathVariable() {
        return switch (os) {
            case LINUX -> "LD_LIBRARY_PATH";
            case MACOS -> "DYLD_LIBRARY_PATH";
            case WINDOWS -> "PATH";
        };
    }

    /**
     * The environment that puts one library directory first for a child process; {@code SystemProcessRunner} prepends
     * it to whatever the variable already holds.
     *
     * @param libraryDirectory the directory holding the runtime's shared libraries
     * @return the one-entry environment
     */
    public Map<String, String> libraryEnvironment(Path libraryDirectory) {
        return Map.of(libraryPathVariable(), libraryDirectory.toAbsolutePath().toString());
    }
}
