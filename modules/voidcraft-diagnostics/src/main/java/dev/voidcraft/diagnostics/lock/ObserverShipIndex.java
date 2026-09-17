package dev.voidcraft.diagnostics.lock;

import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Optional;

/**
 * Which hull a seat is aboard.
 *
 * <p>A {@code LockRecord} names the seat holding the lock and the ship the lock is on, and never
 * the ship the seat is sitting in — a lock belongs to a session, not to a hull, for the reason
 * ADR-0039 Decision D10 gives. So "every lock this ship's crew holds" needs one lookup the lock
 * registry cannot answer by itself, and this is that lookup, kept as a one-method port rather than
 * a dependency on the knowledge ledger. The inspector then needs no sensor state at all, and a
 * test can seat a crew in two lines instead of building a ledger.
 *
 * <p>An empty answer means the seat is not registered — a lock whose seat has already retired, for
 * one tick, before the retirement hook runs. Such a lock is reported to nobody rather than to
 * everybody, which is the safe direction for a view that names targets.
 */
@FunctionalInterface
public interface ObserverShipIndex {

    /**
     * The ship a seat is crewing.
     *
     * @param observer the seat
     * @return the hull it is aboard, empty when that seat is not registered
     */
    Optional<ShipKey> shipOf(ObserverId observer);
}
