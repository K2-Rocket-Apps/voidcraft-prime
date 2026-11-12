package dev.voidcraft.client.lumen.secret;

import dev.voidcraft.client.lumen.ProcessRunner;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Keys protected by Windows DPAPI for the current user, through Windows PowerShell (ADR-0136 D10). DPAPI encrypts with
 * a key derived from the user's logon, so the blob on disk is useless to another user or another machine. The blob is
 * stored, base64, at {@code <dataDir>/secrets/<account>.dpapi}.
 *
 * <p>The scripts are fixed and contain no secret; they are passed with {@code -EncodedCommand} (UTF-16LE base64), which
 * survives Windows' command-line quoting untouched. The secret goes to the protecting script on standard input and
 * the blob comes back on standard output; to read, the blob goes in on standard input and the secret comes back.
 * {@code [Console]::In.ReadToEnd()} reads standard input to its end, which the runner closes after writing. A fixed
 * entropy value ties each blob to this purpose, so another program's DPAPI call cannot unprotect it by accident.
 */
public final class WindowsDpapiStore implements CredentialStore {

    private static final Pattern BASE64 = Pattern.compile("[A-Za-z0-9+/]+={0,2}");

    private static final String PROTECT = String.join("\n",
            "$ErrorActionPreference = 'Stop'",
            "Add-Type -AssemblyName System.Security",
            "$secret = [Console]::In.ReadToEnd()",
            "$entropy = [Text.Encoding]::UTF8.GetBytes('voidcraft-lumen')",
            "$bytes = [Text.Encoding]::UTF8.GetBytes($secret)",
            "$blob = [Security.Cryptography.ProtectedData]::Protect($bytes, $entropy,"
                    + " [Security.Cryptography.DataProtectionScope]::CurrentUser)",
            "[Console]::Out.Write([Convert]::ToBase64String($blob))");

    private static final String UNPROTECT = String.join("\n",
            "$ErrorActionPreference = 'Stop'",
            "Add-Type -AssemblyName System.Security",
            "$blob = [Convert]::FromBase64String([Console]::In.ReadToEnd().Trim())",
            "$entropy = [Text.Encoding]::UTF8.GetBytes('voidcraft-lumen')",
            "$bytes = [Security.Cryptography.ProtectedData]::Unprotect($blob, $entropy,"
                    + " [Security.Cryptography.DataProtectionScope]::CurrentUser)",
            "[Console]::Out.Write([Text.Encoding]::UTF8.GetString($bytes))");

    private final ProcessRunner runner;
    private final Path powershell;
    private final Path secrets;

    /**
     * @param runner starts PowerShell
     * @param powershell Windows PowerShell, from {@link #systemPowerShell}
     * @param dataDir the Lumen data directory
     */
    public WindowsDpapiStore(ProcessRunner runner, Path powershell, Path dataDir) {
        this.runner = Objects.requireNonNull(runner, "runner");
        this.powershell = Objects.requireNonNull(powershell, "powershell");
        this.secrets = Objects.requireNonNull(dataDir, "dataDir").resolve("secrets");
    }

    /**
     * Windows PowerShell 5.1, which every supported Windows has, by its absolute path under the system root so nothing
     * on {@code PATH} can stand in for it.
     *
     * @param environment the process environment
     * @return its path, when {@code SystemRoot} is set
     */
    public static Optional<Path> systemPowerShell(Map<String, String> environment) {
        String root = environment.getOrDefault("SystemRoot", environment.get("SYSTEMROOT"));
        if (root == null || root.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(Path.of(root, "System32", "WindowsPowerShell", "v1.0", "powershell.exe"));
    }

    @Override
    public Optional<String> read(String account) {
        Path file = file(account);
        String blob;
        try {
            if (!Files.isRegularFile(file)) {
                return Optional.empty();
            }
            blob = Files.readString(file, StandardCharsets.US_ASCII).trim();
        } catch (IOException | RuntimeException unreadable) {
            return Optional.empty();
        }
        if (!BASE64.matcher(blob).matches()) {
            return Optional.empty();
        }
        Optional<Secrets.Outcome> outcome = Secrets.run(runner, command(UNPROTECT),
                Optional.of(blob.getBytes(StandardCharsets.US_ASCII)));
        if (outcome.isEmpty() || outcome.get().exitCode() != 0) {
            return Optional.empty();
        }
        String secret = Secrets.chompLine(outcome.get().stdout());
        return secret.isEmpty() ? Optional.empty() : Optional.of(secret);
    }

    @Override
    public boolean write(String account, String secret) {
        Path file = file(account);
        Secrets.secret(secret);
        Optional<Secrets.Outcome> outcome = Secrets.run(runner, command(PROTECT), Optional.of(Secrets.bytes(secret)));
        if (outcome.isEmpty() || outcome.get().exitCode() != 0) {
            return false;
        }
        String blob = outcome.get().stdout().trim();
        if (!BASE64.matcher(blob).matches()) {
            return false;
        }
        try {
            Files.createDirectories(secrets);
            Path temporary = secrets.resolve(account + ".dpapi.tmp");
            Files.writeString(temporary, blob + "\n", StandardCharsets.US_ASCII);
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException notAtomic) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException | RuntimeException unwritable) {
            return false;
        }
    }

    @Override
    public boolean delete(String account) {
        try {
            Files.deleteIfExists(file(account));
            return true;
        } catch (IOException | RuntimeException undeletable) {
            return false;
        }
    }

    @Override
    public String describe() {
        return "Windows data protection for the current user, in " + secrets;
    }

    private Path file(String account) {
        return secrets.resolve(Secrets.account(account) + ".dpapi");
    }

    private List<String> command(String script) {
        String encoded = Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE));
        return List.of(powershell.toString(), "-NoLogo", "-NoProfile", "-NonInteractive", "-EncodedCommand", encoded);
    }

    /** @return the protecting script, for tests to check it names no secret */
    static String protectScript() {
        return PROTECT;
    }

    /** @return the unprotecting script */
    static String unprotectScript() {
        return UNPROTECT;
    }
}
