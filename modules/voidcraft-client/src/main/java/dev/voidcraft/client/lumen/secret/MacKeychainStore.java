package dev.voidcraft.client.lumen.secret;

import dev.voidcraft.client.lumen.ProcessRunner;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Keys in the macOS Keychain, through Apple's {@code /usr/bin/security} (ADR-0136 D10).
 *
 * <p>{@code security add-generic-password} takes the password only as an argument, so it is never run that way: the
 * command is sent on standard input to {@code security -i}, its interactive mode, which reads one command per line.
 * Its parser (Apple's {@code SecurityTool/macOS/security.c}, {@code split_line}) ends a double-quoted argument at the
 * next unescaped {@code "} and takes the character after any backslash literally, so the secret is quoted with
 * {@code \} and {@code "} escaped. Its line reader ({@code readline.c}) ends a line at {@code \n}, drops a last line
 * that has none, and reads at most 4,095 bytes before starting a new line, so the command ends with a newline and a
 * line longer than {@value #MAX_LINE_BYTES} bytes is refused rather than split into two commands.
 *
 * <p>Reading uses {@code find-generic-password -w}, which prints the password alone on standard output; it prints it
 * literally when every byte is printable, which every secret {@link Secrets#secret} admits is. Exit status 44 is
 * {@code errSecItemNotFound}.
 */
public final class MacKeychainStore implements CredentialStore {

    /** Apple's tool, by absolute path so nothing on {@code PATH} can stand in for it. */
    public static final Path SECURITY = Path.of("/usr/bin/security");

    /** {@code security}'s exit status when no item matched ({@code errSecItemNotFound}). */
    static final int NOT_FOUND = 44;

    /** The longest command line sent, well inside {@code security}'s 4,095-byte line buffer. */
    static final int MAX_LINE_BYTES = 4_000;

    private final ProcessRunner runner;
    private final Path security;

    /** @param runner starts {@code security} */
    public MacKeychainStore(ProcessRunner runner) {
        this(runner, SECURITY);
    }

    MacKeychainStore(ProcessRunner runner, Path security) {
        this.runner = Objects.requireNonNull(runner, "runner");
        this.security = Objects.requireNonNull(security, "security");
    }

    @Override
    public Optional<String> read(String account) {
        Secrets.account(account);
        Optional<Secrets.Outcome> outcome = Secrets.run(runner, List.of(security.toString(), "find-generic-password",
                "-s", SERVICE, "-a", account, "-w"), Optional.empty());
        if (outcome.isEmpty() || outcome.get().exitCode() != 0) {
            return Optional.empty();
        }
        String secret = Secrets.chompLine(outcome.get().stdout());
        return secret.isEmpty() ? Optional.empty() : Optional.of(secret);
    }

    @Override
    public boolean write(String account, String secret) {
        Secrets.account(account);
        Secrets.secret(secret);
        String line = addCommand(account, secret);
        if (line.getBytes(StandardCharsets.UTF_8).length > MAX_LINE_BYTES) {
            return false;
        }
        Optional<Secrets.Outcome> outcome = Secrets.run(runner, List.of(security.toString(), "-i"),
                Optional.of(Secrets.bytes(line)));
        // In interactive mode the exit status is the last command's, and a failed command is also reported as
        // "<command>: returned <status>" on standard error.
        return outcome.isPresent() && outcome.get().exitCode() == 0 && !outcome.get().stderr().contains("returned");
    }

    @Override
    public boolean delete(String account) {
        Secrets.account(account);
        Optional<Secrets.Outcome> outcome = Secrets.run(runner, List.of(security.toString(),
                "delete-generic-password", "-s", SERVICE, "-a", account), Optional.empty());
        return outcome.isPresent() && (outcome.get().exitCode() == 0 || outcome.get().exitCode() == NOT_FOUND);
    }

    @Override
    public String describe() {
        return "the macOS Keychain (service " + SERVICE + ")";
    }

    /**
     * The one line {@code security -i} reads: an update-or-add of the account's password.
     *
     * @param account the provider id
     * @param secret the secret
     * @return the command line, ending with a newline
     */
    static String addCommand(String account, String secret) {
        return "add-generic-password -U -s " + quote(SERVICE) + " -a " + quote(account) + " -w " + quote(secret)
                + "\n";
    }

    /**
     * Quotes one argument for {@code security}'s interactive parser.
     *
     * @param argument the argument
     * @return it double-quoted, with backslashes and double quotes escaped
     */
    static String quote(String argument) {
        StringBuilder quoted = new StringBuilder(argument.length() + 2).append('"');
        for (int i = 0; i < argument.length(); i++) {
            char c = argument.charAt(i);
            if (c == '\\' || c == '"') {
                quoted.append('\\');
            }
            quoted.append(c);
        }
        return quoted.append('"').toString();
    }
}
