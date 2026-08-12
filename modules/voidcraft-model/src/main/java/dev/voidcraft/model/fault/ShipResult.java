package dev.voidcraft.model.fault;

import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * The outcome of a Ship API query: a value, or the named reason there is not one.
 *
 * <p>Every port that can fail recoverably returns one of these rather than a nullable value. The
 * architecture plan is explicit that "returning a nullable live Valkyrien Skies object and hoping
 * it remains valid is not an acceptable contract"; a null return is the same contract with the
 * object removed. Absence, unload, stale version, split, merge, and cross-dimension failures are
 * all first-class here, which is what ADR-0002 requires of this issue.
 *
 * @param <T> the value type
 */
public sealed interface ShipResult<T> {

    /**
     * A successful query.
     *
     * @param payload the value
     * @param <T> the value type
     */
    record Available<T>(T payload) implements ShipResult<T> {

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
        public Optional<ShipFault> fault() {
            return Optional.empty();
        }

        @Override
        public T orElseThrow() {
            return payload;
        }

        @Override
        public <R> ShipResult<R> map(Function<? super T, ? extends R> mapper) {
            Objects.requireNonNull(mapper, "mapper");
            return new Available<>(mapper.apply(payload));
        }
    }

    /**
     * A query that could not be answered, with the reason.
     *
     * @param cause the fault
     * @param <T> the value type the caller asked for
     */
    record Unavailable<T>(ShipFault cause) implements ShipResult<T> {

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
        public Optional<ShipFault> fault() {
            return Optional.of(cause);
        }

        @Override
        public T orElseThrow() {
            throw new NoSuchElementException("ship query unavailable: " + cause.code());
        }

        @Override
        public <R> ShipResult<R> map(Function<? super T, ? extends R> mapper) {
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
    static <T> ShipResult<T> of(T value) {
        return new Available<>(value);
    }

    /**
     * Wrap a fault.
     *
     * @param fault the reason there is no value
     * @param <T> the value type the caller asked for
     * @return an unavailable result
     */
    static <T> ShipResult<T> unavailable(ShipFault fault) {
        return new Unavailable<>(fault);
    }

    /**
     * Wrap a fault code about a ship-independent failure.
     *
     * @param code the reason there is no value
     * @param <T> the value type the caller asked for
     * @return an unavailable result
     */
    static <T> ShipResult<T> unavailable(FaultCode code) {
        return new Unavailable<>(ShipFault.of(code));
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
    Optional<ShipFault> fault();

    /**
     * The value, or a thrown {@link NoSuchElementException}.
     *
     * <p>For callers that have already established availability. A caller that has not should
     * handle the fault, because every fault code here is something a running server does routinely.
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
    <R> ShipResult<R> map(Function<? super T, ? extends R> mapper);
}
