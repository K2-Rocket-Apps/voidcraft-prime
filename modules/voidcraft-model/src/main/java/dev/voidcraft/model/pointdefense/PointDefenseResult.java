package dev.voidcraft.model.pointdefense;

import java.util.Objects;
import java.util.Optional;

/**
 * Either a value or a named {@link PointDefenseFault}.
 *
 * <p>This plan's originating draft described {@code PointDefenseSystem.setMode}'s return type as
 * {@code LauncherResult<Void>}, a stray cross-reference to a different package's result type rather
 * than an intentional dependency (point defense has no reason to depend on the launcher plan's
 * result shape). This type exists so point-defense commands get their own result type in their own
 * package, mirroring {@code dev.voidcraft.model.launcher.LauncherResult} and {@code
 * dev.voidcraft.model.weapon.WeaponResult} exactly.
 */
public sealed interface PointDefenseResult<T>
        permits PointDefenseResult.Available, PointDefenseResult.Unavailable {

    boolean isAvailable();

    T orElseThrow();

    Optional<PointDefenseFault> fault();

    static <T> PointDefenseResult<T> available(T value) {
        return new Available<>(value);
    }

    static <T> PointDefenseResult<T> unavailable(PointDefenseFault fault) {
        return new Unavailable<>(fault);
    }

    record Available<T>(T value) implements PointDefenseResult<T> {
        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public T orElseThrow() {
            return value;
        }

        @Override
        public Optional<PointDefenseFault> fault() {
            return Optional.empty();
        }
    }

    record Unavailable<T>(PointDefenseFault faultValue) implements PointDefenseResult<T> {
        public Unavailable {
            Objects.requireNonNull(faultValue, "faultValue");
        }

        @Override
        public boolean isAvailable() {
            return false;
        }

        @Override
        public T orElseThrow() {
            throw new IllegalStateException("point-defense result unavailable: " + faultValue);
        }

        @Override
        public Optional<PointDefenseFault> fault() {
            return Optional.of(faultValue);
        }
    }
}
