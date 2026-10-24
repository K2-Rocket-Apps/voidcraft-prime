package dev.voidcraft.client.lumen.secret;

import dev.voidcraft.client.lumen.ProcessRunner;
import dev.voidcraft.client.lumen.runtime.Platform;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

/**
 * Chooses the credential store for this machine (ADR-0136 D10): the operating system's own when its tool is there, and
 * the session-only store otherwise. Choosing starts no process and touches no keyring, so it cannot raise an unlock
 * prompt before the player has asked to save a key; a store that turns out not to work answers {@code false} to its
 * first write, and the settings screen then offers {@link #sessionOnly()}.
 */
public final class CredentialStores {

    private CredentialStores() {
    }

    /** What the chooser asks of the file system, for tests to answer. */
    interface FileProbe {

        FileProbe SYSTEM = new FileProbe() {
            @Override
            public boolean executable(Path path) {
                return Files.isRegularFile(path) && Files.isExecutable(path);
            }

            @Override
            public boolean exists(Path path) {
                return Files.exists(path);
            }
        };

        boolean executable(Path path);

        boolean exists(Path path);
    }

    /**
     * @param runner starts the store's tool
     * @param dataDir the Lumen data directory (Windows keeps its protected blobs there)
     * @return the store for this machine
     */
    public static CredentialStore forThisMachine(ProcessRunner runner, Path dataDir) {
        return select(Platform.parseOs(System.getProperty("os.name", "")), runner, dataDir, System.getenv(),
                FileProbe.SYSTEM);
    }

    /** @return a store that keeps keys in memory until the game closes */
    public static CredentialStore sessionOnly() {
        return new SessionCredentialStore();
    }

    static CredentialStore select(Optional<Platform.Os> os, ProcessRunner runner, Path dataDir,
            Map<String, String> environment, FileProbe files) {
        if (os.isEmpty()) {
            return sessionOnly();
        }
        switch (os.get()) {
            case MACOS -> {
                if (files.executable(MacKeychainStore.SECURITY)) {
                    return new MacKeychainStore(runner);
                }
            }
            case LINUX -> {
                Optional<Path> tool = onPath("secret-tool", environment, files);
                if (tool.isPresent() && sessionBus(environment, files)) {
                    return new SecretToolStore(runner, tool.get());
                }
            }
            case WINDOWS -> {
                Optional<Path> powershell = WindowsDpapiStore.systemPowerShell(environment);
                if (powershell.isPresent() && files.executable(powershell.get())) {
                    return new WindowsDpapiStore(runner, powershell.get(), dataDir);
                }
            }
        }
        return sessionOnly();
    }

    /**
     * The Secret Service is reached over the user's D-Bus session bus; without one {@code secret-tool} can only fail.
     * The bus is named by {@code DBUS_SESSION_BUS_ADDRESS}, or is systemd's default socket in the runtime directory.
     */
    private static boolean sessionBus(Map<String, String> environment, FileProbe files) {
        String address = environment.get("DBUS_SESSION_BUS_ADDRESS");
        if (address != null && !address.isBlank()) {
            return true;
        }
        String runtime = environment.get("XDG_RUNTIME_DIR");
        if (runtime == null || runtime.isBlank()) {
            return false;
        }
        try {
            return files.exists(Path.of(runtime, "bus"));
        } catch (InvalidPathException malformed) {
            return false;
        }
    }

    /**
     * @param program a program's name
     * @param environment the process environment
     * @param files the file system
     * @return the first executable of that name on {@code PATH}
     */
    static Optional<Path> onPath(String program, Map<String, String> environment, FileProbe files) {
        String path = environment.get("PATH");
        if (path == null || path.isBlank()) {
            return Optional.empty();
        }
        for (String directory : path.split(File.pathSeparator)) {
            if (directory.isBlank()) {
                continue;
            }
            try {
                Path candidate = Path.of(directory, program);
                // A relative PATH entry would resolve against whatever directory the game was started from.
                if (candidate.isAbsolute() && files.executable(candidate)) {
                    return Optional.of(candidate);
                }
            } catch (InvalidPathException malformed) {
                // A malformed entry names nothing.
            }
        }
        return Optional.empty();
    }
}
