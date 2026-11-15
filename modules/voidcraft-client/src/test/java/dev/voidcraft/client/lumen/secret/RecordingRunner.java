package dev.voidcraft.client.lumen.secret;

import static org.junit.jupiter.api.Assertions.assertFalse;

import dev.voidcraft.client.lumen.ProcessRunner;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;

/** Records every process a credential store starts, and answers each from a script. */
final class RecordingRunner implements ProcessRunner {

    /** One scripted answer. */
    record Answer(int exitCode, String stdout, String stderr) {
    }

    final List<Spec> started = new ArrayList<>();
    private final Deque<Answer> answers = new ArrayDeque<>();

    RecordingRunner answer(int exitCode, String stdout, String stderr) {
        answers.add(new Answer(exitCode, stdout, stderr));
        return this;
    }

    @Override
    public Running start(Spec spec) {
        started.add(spec);
        Answer answer = answers.isEmpty() ? new Answer(0, "", "") : answers.poll();
        return new Running() {
            @Override
            public boolean alive() {
                return false;
            }

            @Override
            public Optional<Integer> waitFor(long timeoutMillis) {
                return Optional.of(answer.exitCode());
            }

            @Override
            public String stdout() {
                return answer.stdout();
            }

            @Override
            public String stderr() {
                return answer.stderr();
            }

            @Override
            public void stop() {
            }
        };
    }

    /** @return what the last process was given on standard input, as text */
    String lastStdin() {
        return started.get(started.size() - 1).stdin().map(bytes -> new String(bytes, StandardCharsets.UTF_8))
                .orElse("");
    }

    /**
     * The rule every store keeps: no command line it ever ran contains the secret, nor does any variable it set.
     *
     * @param secret the secret
     */
    void assertNeverOnACommandLine(String secret) {
        for (Spec spec : started) {
            for (String argument : spec.command()) {
                assertFalse(argument.contains(secret), "a secret reached argv: " + spec.command().get(0));
            }
            spec.environment().values().forEach(value -> assertFalse(value.contains(secret), "secret in environment"));
        }
    }
}
