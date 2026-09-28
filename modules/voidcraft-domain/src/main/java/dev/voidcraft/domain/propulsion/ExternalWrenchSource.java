package dev.voidcraft.domain.propulsion;

import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * A wrench something other than the ship's own actuators puts on it this tick (ADR-0072 D1).
 *
 * <p><b>Why a seam and not a second publisher.</b> The physics thread reads exactly one
 * {@code ActuatorFrame} per ship, latest-wins, and {@link PropulsionSystem#publish} is its only
 * writer. A tractor beam that published its own frame would race that slot and one of the two
 * wrenches would silently vanish. So an external wrench is composed <em>into</em> the one frame:
 * {@code publish} asks this source for the ship's external wrench and publishes
 * {@code achieved + external}. No Valkyrien Skies call is added, and {@code voidcraft-adapter-vs} is
 * not touched: the adapter keeps applying one net wrench per ship exactly as ADR-0011 measured.
 *
 * <p><b>Freshness.</b> An answer is stamped with the tick it was computed for and the incarnation it
 * was computed against, and {@code publish} discards one whose stamp is not this tick's and this
 * incarnation's — the same test a stale propulsion solution fails. A tractor force computed for a
 * ship that has since been fenced, or left over from a tick whose solve never ran, is never
 * published.
 */
@FunctionalInterface
public interface ExternalWrenchSource {

    /** Nothing external acts on any ship. */
    ExternalWrenchSource NONE = (ship, tick) -> Optional.empty();

    /**
     * The external wrench on one ship this tick, if anything computed one.
     *
     * @param ship the incarnation being published
     * @param tick the publishing tick
     * @return the stamped wrench, or empty when nothing external acts on the ship
     */
    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    Optional<ExternalWrench> externalWrench(ShipHandle ship, TickStamp tick);

    /**
     * One external wrench, with the stamp {@code publish} checks.
     *
     * @param ship the incarnation it was computed against
     * @param tick the tick it was computed for
     * @param wrench the net force and torque on the ship's model axes, about its centre of mass
     */
    record ExternalWrench(ShipHandle ship, TickStamp tick, Wrench wrench) {
        public ExternalWrench {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(tick, "tick");
            Objects.requireNonNull(wrench, "wrench");
        }

        /**
         * Whether this answer was computed for exactly this publish.
         *
         * @param publishing the incarnation being published
         * @param now the publishing tick
         * @return true for the same tick and the same incarnation
         */
        public boolean freshFor(ShipHandle publishing, TickStamp now) {
            return tick.equals(now) && ship.equals(publishing);
        }
    }
}
