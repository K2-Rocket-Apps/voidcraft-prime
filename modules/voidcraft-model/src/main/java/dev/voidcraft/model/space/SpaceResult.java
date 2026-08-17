package dev.voidcraft.model.space;

import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;

/**
 * The outcome of a space-topology call: a value, or the named reason there is not one.
 *
 * <p>Shaped like {@code ShieldResult} and {@code PowerResult} but without their {@code map}: a
 * review noted that nothing in this subsystem maps a result, and a convenience method with no
 * caller is surface to maintain rather than symmetry worth having. It comes back with its first
 * consumer.
 *
 * @param <T> the value type
 */
public sealed interface SpaceResult<T> {

    /**
     * A successful call.
     *
     * @param payload the value
     * @param <T> the value type
     */
    record Available<T>(T payload) implements SpaceResult<T> {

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
        public Optional<SpaceFault> fault() {
            return Optional.empty();
        }

        @Override
        public T orElseThrow() {
            return payload;
        }
    }

    /**
     * A call that could not be completed.
     *
     * @param cause the fault
     * @param <T> the value type the caller asked for
     */
    record Unavailable<T>(SpaceFault cause) implements SpaceResult<T> {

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
        public Optional<SpaceFault> fault() {
            return Optional.of(cause);
        }

        @Override
        public T orElseThrow() {
            throw new NoSuchElementException("space call unavailable: " + cause.code());
        }
    }

    /**
     * Wrap a value.
     *
     * @param value the value, never null
     * @param <T> the value type
     * @return an available result
     */
    static <T> SpaceResult<T> of(T value) {
        return new Available<>(value);
    }

    /**
     * Wrap a fault.
     *
     * @param fault the reason there is no value
     * @param <T> the value type the caller asked for
     * @return an unavailable result
     */
    static <T> SpaceResult<T> unavailable(SpaceFault fault) {
        return new Unavailable<>(fault);
    }

    /**
     * Wrap a fault code about a call that named no subject.
     *
     * @param code the reason there is no value
     * @param <T> the value type the caller asked for
     * @return an unavailable result
     */
    static <T> SpaceResult<T> unavailable(SpaceFaultCode code) {
        return new Unavailable<>(SpaceFault.of(code));
    }

    /**
     * Wrap a fault code about a named subject.
     *
     * @param code the reason there is no value
     * @param detail the subject, rendered for a log line
     * @param <T> the value type the caller asked for
     * @return an unavailable result
     */
    static <T> SpaceResult<T> unavailable(SpaceFaultCode code, String detail) {
        return new Unavailable<>(SpaceFault.of(code, detail));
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
    Optional<SpaceFault> fault();

    /**
     * The value, or a thrown {@link NoSuchElementException} naming the fault code.
     *
     * @return the value
     */
    T orElseThrow();
}
