package dev.voidcraft.bootstrap.ewar;

import dev.voidcraft.domain.ewar.EwarField;
import dev.voidcraft.domain.ewar.InterferenceIndex;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * The one electronic-warfare field every consumer reads, swapped once a tick.
 *
 * <p>{@code EwarSystem.buildField} returns a fresh immutable field each tick, and four different
 * systems need to read the current one: the lock system, the guidance provider, point defense, and
 * the Science report's interference band. Handing each of them a field at construction time would
 * hand them the empty one forever, and handing each of them the system would let any of them
 * rebuild it — which is both wasted work and a way for two consumers in one tick to disagree about
 * how hard they are being jammed.
 *
 * <p>So the composition root gives everybody this, and replaces what it points at once per tick,
 * after the electronic-warfare solve and before anything reads it. Every consumer therefore sees
 * exactly one field per tick, and sees the same one.
 *
 * <p>Plain mutable state rather than an atomic, deliberately. Every read and the one write happen
 * on the game thread inside a single tick, which is the same confinement {@code ComponentRegistry}
 * and every other system in this composition root already relies on; an atomic here would suggest
 * a concurrency guarantee that nothing else in the tick provides.
 */
public final class LiveInterferenceIndex implements InterferenceIndex {

    private EwarField field = EwarField.EMPTY;

    /**
     * Replaces the field every consumer will read for the rest of this tick.
     *
     * @param next the field just built
     */
    public void publish(EwarField next) {
        this.field = Objects.requireNonNull(next, "next");
    }

    /**
     * The field currently published, for a caller that needs more than the two questions this
     * index answers.
     *
     * @return the live field
     */
    public EwarField field() {
        return field;
    }

    @Override
    public int againstLock(ObserverId observer, ShipKey target, TickStamp now) {
        return field.againstLock(observer, target, now);
    }

    @Override
    public int againstSuite(ShipKey observerShip, TickStamp now) {
        return field.againstSuite(observerShip, now);
    }
}
