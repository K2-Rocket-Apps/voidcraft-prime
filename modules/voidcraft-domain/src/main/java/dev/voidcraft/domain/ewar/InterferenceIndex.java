package dev.voidcraft.domain.ewar;

import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;

/**
 * How hard electronic warfare is working against a crew, as the systems that suffer for it read it.
 *
 * <p>This is a read-only view over a field the electronic-warfare system rebuilds each tick, and it
 * is deliberately the only way the lock, guidance and point-defense systems learn that anything is
 * jamming them. None of them can see an emitter, its ship, its mode, its power or its position, so
 * none of them can leak one — the whole of what they can ask is "how much is landing on me", which
 * is the same thing the crew's own suite would measure.
 *
 * <p>Both answers are in permille and both are per tick. Nothing here caches: the field is rebuilt
 * on a bounded schedule and read from the tick that rebuilt it.
 */
public interface InterferenceIndex {

    /** A field with nothing in it, for a server with no electronic warfare installed anywhere. */
    InterferenceIndex NONE = new InterferenceIndex() {

        @Override
        public int againstLock(ObserverId observer, ShipKey target, TickStamp now) {
            return 0;
        }

        @Override
        public int againstSuite(ShipKey observerShip, TickStamp now) {
            return 0;
        }
    };

    /**
     * The interference landing on one seat's lock on one target.
     *
     * <p>Targeted jamming is emitted by, or on behalf of, the hull being locked, so this is the
     * number that makes a jammer protect the ship carrying it rather than the ship pointing at it.
     *
     * @param observer the seat holding the lock
     * @param target the ship the lock is on
     * @param now the current tick
     * @return the interference in permille, 0 to 1000
     */
    int againstLock(ObserverId observer, ShipKey target, TickStamp now);

    /**
     * The interference landing on one hull's sensor suite as a whole.
     *
     * <p>This is what barrage jamming produces: it is not about any one contact, which is why point
     * defense and the Science interference band both read it rather than a per-target value.
     *
     * @param observerShip the hull whose suite is being interfered with
     * @param now the current tick
     * @return the interference in permille, 0 to 1000
     */
    int againstSuite(ShipKey observerShip, TickStamp now);
}
