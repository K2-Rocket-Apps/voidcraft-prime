package dev.voidcraft.domain.projectile;

import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * The outcome of a projectile-registry call: a value, or the named reason there is not one.
 *
 * <p>Mirrors {@code dev.voidcraft.model.component.ComponentResult} exactly.
 *
 * @param <T> the value type
 */
public sealed interface ProjectileRegistryResult<T> {

    /**
     * A successful call.
     *
     * @param payload the value
     * @param <T> the value type
     */
    record Available<T>(T payload) implements ProjectileRegistryResult<T> {

        public Available {
            Objects.requireNonNull(payload, "payload");
        }

        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public Optional<T> value() {
            return Optional.of(payload);
        }

        @Override
        public Optional<ProjectileFault> fault() {
            return Optional.empty();
        }

        @Override
        public T orElseThrow() {
            return payload;
        }

        @Override
        public <R> ProjectileRegistryResult<R> map(Function<? super T, ? extends R> mapper) {
            Objects.requireNonNull(mapper, "mapper");
            return new Available<>(mapper.apply(payload));
        }
    }

    /**
     * A call that could not be completed, with the reason.
     *
     * @param cause the fault
     * @param <T> the value type the caller asked for
     */
    record Unavailable<T>(ProjectileFault cause) implements ProjectileRegistryResult<T> {

        public Unavailable {
            Objects.requireNonNull(cause, "cause");
        }

        @Override
        public boolean isAvailable() {
            return false;
        }

        @Override
        public Optional<T> value() {
            return Optional.empty();
        }

        @Override
        public Optional<ProjectileFault> fault() {
            return Optional.of(cause);
        }

        @Override
        public T orElseThrow() {
            throw new NoSuchElementException("projectile registry call unavailable: " + cause.code());
        }

        @Override
        public <R> ProjectileRegistryResult<R> map(Function<? super T, ? extends R> mapper) {
            Objects.requireNonNull(mapper, "mapper");
            return new Unavailable<>(cause);
        }
    }

    /**
     * Wrap a value.
     *
     * @param value the value, never null
     * @param <T> the value type
     * @return an available result
     */
    static <T> ProjectileRegistryResult<T> of(T value) {
        return new Available<>(value);
    }

    /**
     * Wrap a fault.
     *
     * @param fault the reason there is no value
     * @param <T> the value type the caller asked for
     * @return an unavailable result
     */
    static <T> ProjectileRegistryResult<T> unavailable(ProjectileFault fault) {
        return new Unavailable<>(fault);
    }

    /**
     * Wrap a fault code about a call that named no identity.
     *
     * @param code the reason there is no value
     * @param <T> the value type the caller asked for
     * @return an unavailable result
     */
    static <T> ProjectileRegistryResult<T> unavailable(ProjectileFaultCode code) {
        return new Unavailable<>(ProjectileFault.of(code));
    }

    /**
     * Whether this result carries a value.
     *
     * @return true when a value is present
     */
    boolean isAvailable();

    /**
     * The value, if there is one.
     *
     * @return the value or empty
     */
    Optional<T> value();

    /**
     * The fault, if there is one.
     *
     * @return the fault or empty
     */
    Optional<ProjectileFault> fault();

    /**
     * The value, or a thrown {@link NoSuchElementException}.
     *
     * @return the value
     */
    T orElseThrow();

    /**
     * Transform the value, preserving a fault untouched.
     *
     * @param mapper the transformation
     * @param <R> the transformed type
     * @return the transformed result
     */
    <R> ProjectileRegistryResult<R> map(Function<? super T, ? extends R> mapper);
}
