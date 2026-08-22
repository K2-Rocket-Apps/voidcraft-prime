package dev.voidcraft.model.launcher;

import java.util.Objects;
import java.util.Optional;

/** Either a value or a named {@link LauncherFault}. */
public sealed interface LauncherResult<T> permits LauncherResult.Available, LauncherResult.Unavailable {

    boolean isAvailable();

    T orElseThrow();

    Optional<LauncherFault> fault();

    static <T> LauncherResult<T> available(T value) {
        return new Available<>(value);
    }

    static <T> LauncherResult<T> unavailable(LauncherFault fault) {
        return new Unavailable<>(fault);
    }

    record Available<T>(T value) implements LauncherResult<T> {
        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public T orElseThrow() {
            return value;
        }

        @Override
        public Optional<LauncherFault> fault() {
            return Optional.empty();
        }
    }

    record Unavailable<T>(LauncherFault faultValue) implements LauncherResult<T> {
        public Unavailable {
            Objects.requireNonNull(faultValue, "faultValue");
        }

        @Override
        public boolean isAvailable() {
            return false;
        }

        @Override
        public T orElseThrow() {
            throw new IllegalStateException("launcher result unavailable: " + faultValue);
        }

        @Override
        public Optional<LauncherFault> fault() {
            return Optional.of(faultValue);
        }
    }
}
