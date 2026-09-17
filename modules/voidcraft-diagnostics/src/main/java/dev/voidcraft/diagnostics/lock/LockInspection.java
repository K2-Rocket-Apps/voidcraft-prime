package dev.voidcraft.diagnostics.lock;

import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Objects;

/**
 * What a permitted operator sees when they inspect the locks one ship's crew holds.
 *
 * <p>Unlike {@code LockProjection}, this names the {@link ShipKey} every lock is on. That is the
 * whole reason the inspector is separately permissioned: it is the one view that can answer "why
 * is that torpedo not steering", and it answers it by disclosing exactly what a player must never
 * see — which hull each seat aboard this one has a solution on.
 *
 * <p><b>Bounded by cap and report, not by refusal.</b> {@code PermissionedCompartmentInspector}
 * refuses an over-sized {@code visualize} region rather than serving part of it, and that is right
 * there because the caller chose the region: a refusal is actionable, the caller asks for less.
 * Here the caller names one ship and nothing else. How many locks its crew holds is the answer,
 * not the request, so a refusal would be unactionable — and it would blank the diagnostic exactly
 * when a hull is busiest, which is when it is worth reading. So the list is capped and both
 * {@link #cap()} and the true {@link #heldLocks()} are reported, which leaves the operator able to
 * tell "these are all of them" from "these are the first two of nine" without a second call. The
 * one thing never done is truncating silently.
 *
 * @param ship the hull whose crew's locks these are
 * @param locks one row per disclosed lock, at most {@code cap} of them
 * @param heldLocks how many locks that crew actually holds, which may exceed {@code locks.size()}
 * @param cap the per-read limit that produced this list, positive
 */
public record LockInspection(ShipKey ship, List<LockRow> locks, int heldLocks, int cap) {

    /**
     * One lock, as the server holds it.
     *
     * <p>{@code interferencePermille} is the exact figure, and this is the only place it is
     * reported. Everywhere else a number about jamming reaches a reader — the Science projection,
     * the Tactical lock line, the HUD — it is an {@link InterferenceBand}, because interference
     * falls off with range and a metre-accurate strength is therefore a range-finder on the
     * emitter. An operator holding this capability is already being told which ship each lock is
     * on, so withholding the strength from them would buy nothing. {@link #interferenceBand()} is
     * derived rather than stored so the coarse and exact views can never disagree.
     *
     * @param observer the seat holding the lock
     * @param target the ship it is on, which no projection ever carries
     * @param contact that seat's own opaque handle on the target, for correlating with a knowledge
     *     inspection
     * @param state where the lock sits in its cycle
     * @param lastCause why it last changed
     * @param deliveredQualityPermille what guidance may actually steer by, 0 to 1000
     * @param progressPermille how far an acquisition has got, 0 to 1000
     * @param graceTicksRemaining how long a degraded lock has before it breaks
     * @param retentionTicksRemaining how long a broken lock has before it is released
     * @param interferencePermille how hard electronic warfare was working against it, exactly
     * @param openTicks how long the seat has held this designation
     */
    public record LockRow(
            ObserverId observer,
            ShipKey target,
            ContactToken contact,
            LockState state,
            LockCause lastCause,
            int deliveredQualityPermille,
            int progressPermille,
            int graceTicksRemaining,
            int retentionTicksRemaining,
            int interferencePermille,
            int openTicks) {

        public LockRow {
            Objects.requireNonNull(observer, "observer");
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(contact, "contact");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(lastCause, "lastCause");
            requirePermille(deliveredQualityPermille, "deliveredQualityPermille");
            requirePermille(progressPermille, "progressPermille");
            requirePermille(interferencePermille, "interferencePermille");
            if (graceTicksRemaining < 0 || retentionTicksRemaining < 0 || openTicks < 0) {
                throw new IllegalArgumentException("lock inspection clocks must not be negative");
            }
        }

        /**
         * The coarse band every other reader is given for this lock's interference.
         *
         * @return the band {@code interferencePermille} falls in
         */
        public InterferenceBand interferenceBand() {
            return InterferenceBand.of(interferencePermille);
        }

        /**
         * Whether this lock may steer a weapon.
         *
         * @return true when the state guides
         */
        public boolean guiding() {
            return state.guiding();
        }

        private static void requirePermille(int value, String name) {
            if (value < 0 || value > 1000) {
                throw new IllegalArgumentException(name + " must be 0..1000, got " + value);
            }
        }
    }

    public LockInspection {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(locks, "locks");
        locks = List.copyOf(locks);
        if (cap < 1) {
            throw new IllegalArgumentException("the per-read lock cap must be positive, got " + cap);
        }
        if (locks.size() > cap) {
            throw new IllegalArgumentException(
                    "an inspection must not exceed its own cap, got " + locks.size());
        }
        if (heldLocks < locks.size()) {
            throw new IllegalArgumentException(
                    "an inspection must not disclose more locks than are held, got " + heldLocks);
        }
    }

    /**
     * Whether the cap kept rows out of this answer.
     *
     * @return true when the crew holds more locks than were disclosed
     */
    public boolean truncated() {
        return heldLocks > locks.size();
    }
}
