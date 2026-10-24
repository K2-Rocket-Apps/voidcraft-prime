package dev.voidcraft.client.lumen.secret;

import dev.voidcraft.client.lumen.ProcessRunner;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Keys in the freedesktop Secret Service (GNOME Keyring, KWallet), through libsecret's {@code secret-tool}
 * (ADR-0136 D10).
 *
 * <p>{@code secret-tool store} reads the secret from standard input when that is not a terminal, to its end and
 * without adding or removing anything (libsecret's {@code tool/secret-tool.c}, {@code read_password_stdin}), so the
 * secret is written alone with no newline. {@code lookup} writes the value to standard output with a newline only when
 * that is a terminal, which it is not here. {@code clear} exits 1 both when nothing matched and on an error; only the
 * error prints a message, so an exit of 1 with nothing on standard error means there was nothing to delete.
 */
public final class SecretToolStore implements CredentialStore {

    private final ProcessRunner runner;
    private final Path secretTool;

    /**
     * @param runner starts {@code secret-tool}
     * @param secretTool where {@code secret-tool} is, as found on {@code PATH}
     */
    public SecretToolStore(ProcessRunner runner, Path secretTool) {
        this.runner = Objects.requireNonNull(runner, "runner");
        this.secretTool = Objects.requireNonNull(secretTool, "secretTool");
    }

    @Override
    public Optional<String> read(String account) {
        Secrets.account(account);
        Optional<Secrets.Outcome> outcome = Secrets.run(runner, List.of(secretTool.toString(), "lookup",
                "service", SERVICE, "account", account), Optional.empty());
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
        Optional<Secrets.Outcome> outcome = Secrets.run(runner, List.of(secretTool.toString(), "store",
                "--label", "Voidcraft Lumen (" + account + ")", "service", SERVICE, "account", account),
                Optional.of(Secrets.bytes(secret)));
        return outcome.isPresent() && outcome.get().exitCode() == 0;
    }

    @Override
    public boolean delete(String account) {
        Secrets.account(account);
        Optional<Secrets.Outcome> outcome = Secrets.run(runner, List.of(secretTool.toString(), "clear",
                "service", SERVICE, "account", account), Optional.empty());
        if (outcome.isEmpty()) {
            return false;
        }
        int exit = outcome.get().exitCode();
        return exit == 0 || (exit == 1 && outcome.get().stderr().isBlank());
    }

    @Override
    public String describe() {
        return "the desktop's Secret Service keyring (through secret-tool)";
    }
}
