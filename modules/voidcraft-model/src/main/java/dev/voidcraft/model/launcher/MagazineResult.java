package dev.voidcraft.model.launcher;

import java.util.Objects;
import java.util.Optional;

/**
 * Either a value or a named {@link MagazineFaultCode}.
 *
 * <p><b>Design choice:</b> {@link LauncherResult}/{@code WeaponResult} wrap their fault code in a
 * {@code code}+{@code detail} record ({@link LauncherFault}, {@code WeaponFault}) because those
 * enums carry several distinct refusal reasons worth a human-readable detail string.
 * {@link MagazineFaultCode} has exactly one member ({@code EMPTY}) with nothing more to say than
 * its name, and the task's file list deliberately does not include a {@code MagazineFault}
 * wrapper type — so this sealed interface carries the {@link MagazineFaultCode} itself as the
 * refusal payload, one layer thinner than its sibling result types, rather than introducing an
 * unused detail string.
 */
public sealed interface MagazineResult<T> permits MagazineResult.Available, MagazineResult.Unavailable {

    boolean isAvailable();

    T orElseThrow();

    Optional<MagazineFaultCode> fault();

    static <T> MagazineResult<T> available(T value) {
        return new Available<>(value);
    }

    static <T> MagazineResult<T> unavailable(MagazineFaultCode code) {
        return new Unavailable<>(code);
    }

    record Available<T>(T value) implements MagazineResult<T> {
        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public T orElseThrow() {
            return value;
        }

        @Override
        public Optional<MagazineFaultCode> fault() {
            return Optional.empty();
        }
    }

    record Unavailable<T>(MagazineFaultCode code) implements MagazineResult<T> {
        public Unavailable {
            Objects.requireNonNull(code, "code");
        }

        @Override
        public boolean isAvailable() {
            return false;
        }

        @Override
        public T orElseThrow() {
            throw new IllegalStateException("magazine result unavailable: " + code);
        }

        @Override
        public Optional<MagazineFaultCode> fault() {
            return Optional.of(code);
        }
    }
}
