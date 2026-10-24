package dev.voidcraft.client.lumen.secret;

import dev.voidcraft.client.lumen.ProcessRunner;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/** The checks and the process call every credential store shares. */
final class Secrets {

    /** The longest secret accepted. */
    static final int MAX_SECRET_CHARS = 2_048;

    /** How long a credential tool may take, including an unlock prompt the player answers. */
    static final long TOOL_TIMEOUT_MILLIS = 120_000;

    private static final Pattern ACCOUNT = Pattern.compile("[a-z0-9][a-z0-9_-]{0,31}");

    private Secrets() {
    }

    /**
     * @param account a provider id
     * @return it, when valid
     * @throws IllegalArgumentException when it is not a short lower-case id
     */
    static String account(String account) {
        if (account == null || !ACCOUNT.matcher(account).matches()) {
            throw new IllegalArgumentException("an account is a short lower-case id such as \"gemini\"");
        }
        return account;
    }

    /**
     * Checks a secret without ever putting it in the message.
     *
     * @param secret a secret
     * @return it, when valid
     * @throws IllegalArgumentException when it is empty, too long or not printable ASCII
     */
    static String secret(String secret) {
        if (secret == null || secret.isEmpty() || secret.length() > MAX_SECRET_CHARS) {
            throw new IllegalArgumentException("a secret is 1 to " + MAX_SECRET_CHARS + " characters");
        }
        for (int i = 0; i < secret.length(); i++) {
            char c = secret.charAt(i);
            if (c < 0x20 || c > 0x7e) {
                throw new IllegalArgumentException("a secret is printable ASCII; character " + (i + 1) + " is not");
            }
        }
        return secret;
    }

    /**
     * What a credential tool answered.
     *
     * @param exitCode its exit code
     * @param stdout its standard output
     * @param stderr its standard error
     */
    record Outcome(int exitCode, String stdout, String stderr) {
    }

    /**
     * Runs a credential tool to its end. Its output is returned to the store only: it is never logged, and a store
     * never puts it in a message, because the output of a read is the secret.
     *
     * @param runner the process runner
     * @param command the tool and its arguments, which never include a secret
     * @param stdin what to give it on standard input
     * @return its outcome, empty when it could not be started or did not finish in time
     */
    static Optional<Outcome> run(ProcessRunner runner, List<String> command, Optional<byte[]> stdin) {
        ProcessRunner.Running running;
        try {
            running = runner.start(new ProcessRunner.Spec(command, Path.of(System.getProperty("user.home", ".")),
                    Map.of(), stdin));
        } catch (IOException | RuntimeException unstartable) {
            return Optional.empty();
        }
        try {
            Optional<Integer> exit = running.waitFor(TOOL_TIMEOUT_MILLIS);
            if (exit.isEmpty()) {
                running.stop();
                return Optional.empty();
            }
            return Optional.of(new Outcome(exit.get(), running.stdout(), running.stderr()));
        } catch (InterruptedException interrupted) {
            running.stop();
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    /**
     * @param text a secret
     * @return its bytes for standard input
     */
    static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Removes the one line ending a tool adds after a value.
     *
     * @param text a tool's output
     * @return it without a final line break
     */
    static String chompLine(String text) {
        if (text.endsWith("\r\n")) {
            return text.substring(0, text.length() - 2);
        }
        if (text.endsWith("\n")) {
            return text.substring(0, text.length() - 1);
        }
        return text;
    }
}
