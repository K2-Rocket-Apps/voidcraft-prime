package dev.voidcraft.model.collision;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * One contact episode's mechanical work ledger, in whole joules (Issue #647, A4; master plan sections 5.2 and 15.3).
 *
 * <p>The identity {@code generated == pending + reserved + consumed + released} holds for every value of this type:
 * the constructor refuses anything else. Every amount is a non-negative {@code long}; every operation uses checked
 * arithmetic and answers {@link Optional#empty()} instead of overflowing, going negative or breaking the identity, so
 * a joule can neither be minted nor lost by an operation. Work only enters through {@link #admit}; nothing ever
 * recalculates an amount already admitted.
 *
 * <ul>
 * <li><b>generated</b>: every joule admitted (impact pulses, and later C9's slides), each once.</li>
 * <li><b>pending</b>: admitted and not yet reserved by a planner.</li>
 * <li><b>reserved</b>: held by P7 for a P8 commit that has not yet been acknowledged.</li>
 * <li><b>consumed</b>: acknowledged as committed by the damage side. It never goes back.</li>
 * <li><b>released</b>: explicitly given up, each joule under one named {@link ReleaseReason}.</li>
 * </ul>
 *
 * @param generated joules admitted
 * @param pending joules waiting for a planner
 * @param reserved joules reserved and not yet settled
 * @param consumed joules committed
 * @param released joules released, by reason (no zero entries)
 */
public record WorkLedger(long generated, long pending, long reserved, long consumed,
        Map<ReleaseReason, Long> released) {

    /** Why work left the ledger without being consumed. */
    public enum ReleaseReason {
        /** The collision gate for the target is off; nothing may consume it (A7 #660). */
        GATE_OFF,
        /** Above {@code caps.max_joules_per_episode}; the excess is never admitted as damage. */
        EPISODE_CAP,
        /** {@code caps.max_pending_per_ship} or {@code caps.max_pending_server} was full: refused, not queued. */
        BACKPRESSURE,
        /** A protection, claim or policy refused the commit (ADR-0161 D4). */
        REFUSED,
        /** A participant retired or its identity became invalid. */
        CANCELLED,
        /** Nobody planned it within the pending horizon. */
        EXPIRED,
        /** The ship stayed nonresident beyond the dormant horizon. */
        DORMANT_EXPIRED,
        /** Ideal work excluded by the measured response or recoverable load. */
        RESPONSE_LIMIT,
        /** No more connected material yielded under this load. */
        RESISTED
    }

    /** An empty ledger. */
    public static final WorkLedger EMPTY = new WorkLedger(0, 0, 0, 0, Map.of());

    public WorkLedger {
        Objects.requireNonNull(released, "released");
        EnumMap<ReleaseReason, Long> copy = new EnumMap<>(ReleaseReason.class);
        long releasedTotal = 0;
        for (Map.Entry<ReleaseReason, Long> entry : released.entrySet()) {
            long value = Objects.requireNonNull(entry.getValue(), "released amount");
            if (value < 0) {
                throw new IllegalArgumentException("negative release " + entry);
            }
            if (value > 0) {
                copy.put(Objects.requireNonNull(entry.getKey(), "release reason"), value);
                releasedTotal = Math.addExact(releasedTotal, value);
            }
        }
        if (generated < 0 || pending < 0 || reserved < 0 || consumed < 0) {
            throw new IllegalArgumentException("negative ledger balance");
        }
        long accounted = Math.addExact(Math.addExact(Math.addExact(pending, reserved), consumed), releasedTotal);
        if (accounted != generated) {
            throw new IllegalArgumentException("ledger does not balance: generated " + generated + ", accounted "
                    + accounted);
        }
        released = Collections.unmodifiableMap(copy);
    }

    /** @return every joule released, whatever the reason */
    public long releasedTotal() {
        long total = 0;
        for (long value : released.values()) {
            total += value;
        }
        return total;
    }

    /** @param reason a reason @return the joules released for it */
    public long released(ReleaseReason reason) {
        return released.getOrDefault(reason, 0L);
    }

    /** @return whether no work waits on a planner or a commit */
    public boolean settled() {
        return pending == 0 && reserved == 0;
    }

    /**
     * Admit new work. {@code joules} above {@code ceiling - generated} is admitted and immediately released as
     * {@link ReleaseReason#EPISODE_CAP}, so the ledger records how much the cap refused.
     *
     * @param joules the work, zero or more
     * @param ceiling the most this episode may ever generate as pending work
     * @return the new ledger, or empty when the arithmetic would overflow
     */
    public Optional<WorkLedger> admit(long joules, long ceiling) {
        if (joules < 0 || ceiling < 0) {
            return Optional.empty();
        }
        try {
            long room = Math.max(0, ceiling - Math.min(ceiling, generated));
            long kept = Math.min(joules, room);
            long capped = joules - kept;
            EnumMap<ReleaseReason, Long> next = copy();
            if (capped > 0) {
                next.merge(ReleaseReason.EPISODE_CAP, capped, Math::addExact);
            }
            return Optional.of(new WorkLedger(Math.addExact(generated, joules), Math.addExact(pending, kept),
                    reserved, consumed, next));
        } catch (ArithmeticException overflow) {
            return Optional.empty();
        }
    }

    /**
     * Release pending work.
     *
     * @param joules how much, at most {@link #pending}
     * @param reason why
     * @return the new ledger, or empty when more is asked than is pending
     */
    public Optional<WorkLedger> release(long joules, ReleaseReason reason) {
        Objects.requireNonNull(reason, "reason");
        if (joules < 0 || joules > pending) {
            return Optional.empty();
        }
        EnumMap<ReleaseReason, Long> next = copy();
        if (joules > 0) {
            next.merge(reason, joules, Math::addExact);
        }
        return Optional.of(new WorkLedger(generated, pending - joules, reserved, consumed, next));
    }

    /**
     * Reserve pending work for a commit.
     *
     * @param joules how much, at most {@link #pending}
     * @return the new ledger, or empty when more is asked than is pending
     */
    public Optional<WorkLedger> reserve(long joules) {
        if (joules < 0 || joules > pending) {
            return Optional.empty();
        }
        return Optional.of(new WorkLedger(generated, pending - joules, reserved + joules, consumed, released));
    }

    /**
     * Settle one reservation: {@code consumed} of it was committed, {@code refused} of it is released as
     * {@link ReleaseReason#REFUSED}, and the rest goes back to pending, never anywhere else.
     *
     * @param reservedJoules the reservation being settled, at most {@link #reserved}
     * @param consumedJoules the part committed
     * @param refusedJoules the part a protection refused
     * @return the new ledger, or empty when the parts exceed the reservation
     */
    public Optional<WorkLedger> settle(long reservedJoules, long consumedJoules, long refusedJoules) {
        if (reservedJoules < 0 || consumedJoules < 0 || refusedJoules < 0 || reservedJoules > reserved
                || consumedJoules > reservedJoules || refusedJoules > reservedJoules - consumedJoules) {
            return Optional.empty();
        }
        long back = reservedJoules - consumedJoules - refusedJoules;
        EnumMap<ReleaseReason, Long> next = copy();
        if (refusedJoules > 0) {
            next.merge(ReleaseReason.REFUSED, refusedJoules, Math::addExact);
        }
        return Optional.of(new WorkLedger(generated, pending + back, reserved - reservedJoules,
                consumed + consumedJoules, next));
    }

    private EnumMap<ReleaseReason, Long> copy() {
        EnumMap<ReleaseReason, Long> next = new EnumMap<>(ReleaseReason.class);
        next.putAll(released);
        return next;
    }
}
