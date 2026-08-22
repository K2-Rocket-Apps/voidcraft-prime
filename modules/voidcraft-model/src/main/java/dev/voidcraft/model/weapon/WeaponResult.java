package dev.voidcraft.model.weapon;

import java.util.Objects;
import java.util.Optional;

/** Either a value or a named {@link WeaponFault}. */
public sealed interface WeaponResult<T> permits WeaponResult.Available, WeaponResult.Unavailable {

    boolean isAvailable();

    T orElseThrow();

    Optional<WeaponFault> fault();

    static <T> WeaponResult<T> available(T value) {
        return new Available<>(value);
    }

    static <T> WeaponResult<T> unavailable(WeaponFault fault) {
        return new Unavailable<>(fault);
    }

    record Available<T>(T value) implements WeaponResult<T> {
        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public T orElseThrow() {
            return value;
        }

        @Override
        public Optional<WeaponFault> fault() {
            return Optional.empty();
        }
    }

    record Unavailable<T>(WeaponFault faultValue) implements WeaponResult<T> {
        public Unavailable {
            Objects.requireNonNull(faultValue, "faultValue");
        }

        @Override
        public boolean isAvailable() {
            return false;
        }

        @Override
        public T orElseThrow() {
            throw new IllegalStateException("weapon result unavailable: " + faultValue);
        }

        @Override
        public Optional<WeaponFault> fault() {
            return Optional.of(faultValue);
        }
    }
}
