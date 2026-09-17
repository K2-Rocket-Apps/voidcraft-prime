package dev.voidcraft.domain.lock;

import dev.voidcraft.domain.targeting.TargetSolution;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockCycle;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * One seat's lock on one target, as the server holds it.
 *
 * <p>A lock belongs to a seat rather than to a ship or a player, for the reason ADR-0039 Decision
 * D10 gives about knowledge: one person may hold two consoles, and a lock filed under the pair
 * would be evaluated against whichever seat happened to be iterated first. The observer is the
 * session, so standing up ends the lock rather than moving it.
 *
 * <p>It lives in {@code voidcraft-domain} and names the target's {@link ShipKey}, so ADR-0002's
 * module graph is what keeps it off the wire: the codec that writes bytes cannot name this type.
 * What Tactical is shown is a separate projection built from it.
 *
 * <p>The solution is the last one the lock was fed, and it is what carries the believed position
 * guidance steers by. It is optional because a lock can outlive the knowledge that opened it — a
 * broken lock waiting out its reacquisition window has no current solution and must not pretend to.
 *
 * @param observer the seat holding the lock
 * @param target the ship being locked, server-side only
 * @param contact the observer's own opaque handle on that ship
 * @param cycle where the lock sits and what its clocks say
 * @param interferencePermille how hard electronic warfare was working against it this tick
 * @param deliveredQualityPermille what guidance may actually steer by, 0 to 1000
 * @param solution the last solution fed to this lock, empty once its knowledge lapsed
 * @param lastCause why it last changed
 * @param openedAt the tick the seat designated this target
 * @param changedAt the tick its state last changed
 * @param version bumped on every state change, so a projector can send a delta
 */
public record LockRecord(
        ObserverId observer,
        ShipKey target,
        ContactToken contact,
        LockCycle cycle,
        int interferencePermille,
        int deliveredQualityPermille,
        Optional<TargetSolution> solution,
        LockCause lastCause,
        TickStamp openedAt,
        TickStamp changedAt,
        long version) {

    public LockRecord {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(contact, "contact");
        Objects.requireNonNull(cycle, "cycle");
        Objects.requireNonNull(solution, "solution");
        Objects.requireNonNull(lastCause, "lastCause");
        Objects.requireNonNull(openedAt, "openedAt");
        Objects.requireNonNull(changedAt, "changedAt");
        requirePermille(interferencePermille, "interferencePermille");
        requirePermille(deliveredQualityPermille, "deliveredQualityPermille");
        if (version < 0L) {
            throw new IllegalArgumentException("version must not be negative, got " + version);
        }
        if (!cycle.guiding() && deliveredQualityPermille != 0) {
            throw new IllegalArgumentException(
                    "a lock that is not guiding delivers nothing, got " + deliveredQualityPermille);
        }
    }

    /**
     * Whether this lock may steer a weapon this tick.
     *
     * @return true when the cycle guides
     */
    public boolean guiding() {
        return cycle.guiding();
    }

    private static void requirePermille(int value, String name) {
        if (value < 0 || value > 1000) {
            throw new IllegalArgumentException(name + " must be 0..1000, got " + value);
        }
    }
}
