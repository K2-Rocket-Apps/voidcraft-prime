package dev.voidcraft.domain.lock;

import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * One committed change to one lock: what it was, what it is, and why.
 *
 * <p>This is the causal event the issue asks for, and it is emitted from the system after the
 * change is committed rather than while it is being decided, on the same rule every other
 * presentation hook in this codebase follows: feedback derives from outcomes, never from
 * intentions.
 *
 * <p>It names the target's {@link ShipKey} because it is a server-side domain event. What reaches a
 * client is decided by a broadcast hook in the composition root, which is where "this is a lock the
 * observer already knows they hold" is separated from "this is who it is on". The band rather than
 * the permille is carried for the same reason {@link InterferenceBand} exists at all.
 *
 * @param observer the seat whose lock changed
 * @param target the ship it is on, server-side only
 * @param contact the observer's own opaque handle on that ship
 * @param from the state before
 * @param to the state after
 * @param cause why it changed
 * @param deliveredQualityPermille what the lock delivers to guidance after the change
 * @param interference how badly the seat's own returns are being interfered with
 * @param at the tick it changed
 */
public record LockChangeEvent(
        ObserverId observer,
        ShipKey target,
        ContactToken contact,
        LockState from,
        LockState to,
        LockCause cause,
        int deliveredQualityPermille,
        InterferenceBand interference,
        TickStamp at) {

    public LockChangeEvent {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(contact, "contact");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(cause, "cause");
        Objects.requireNonNull(interference, "interference");
        Objects.requireNonNull(at, "at");
        if (from == to) {
            throw new IllegalArgumentException("a change event reports a change, not a quiet tick");
        }
        if (deliveredQualityPermille < 0 || deliveredQualityPermille > 1000) {
            throw new IllegalArgumentException(
                    "deliveredQualityPermille must be 0..1000, got " + deliveredQualityPermille);
        }
    }
}
