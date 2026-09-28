package dev.voidcraft.domain.tractor;

import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;

/**
 * How a tractor emitter asks for watts in P3 and learns in P6 what it was served (ADR-0072 D5).
 *
 * <p>The same same-tick transient idiom a weapon mount uses: an idle emitter reserves nothing and is
 * not a load, and an engaged one reserves {@code TractorPowerHeatMath.demandWatts} every tick it
 * wants to hold. Served rather than demanded is what makes a brown-out visible — an emitter the
 * reactor could not feed goes limp, and one fed below a quarter of its ask for the tuning's grace
 * lets go as {@code POWER_LOST}.
 */
public interface TractorPowerPort {

    /** A ship with no power simulation at all: nothing is ever served. Fails closed. */
    TractorPowerPort SHED = new TractorPowerPort() {
        @Override
        public boolean reserve(ShipHandle ship, ComponentKey emitter, int watts) {
            return false;
        }

        @Override
        public int servedWatts(ShipKey ship, ComponentKey emitter) {
            return 0;
        }
    };

    /**
     * Declares this tick's demand for one emitter.
     *
     * @param ship the incarnation
     * @param emitter the emitter
     * @param watts the demand, positive
     * @return whether the allocator took the reservation
     */
    boolean reserve(ShipHandle ship, ComponentKey emitter, int watts);

    /**
     * The watts the last allocation served one emitter.
     *
     * @param ship the ship
     * @param emitter the emitter
     * @return served watts, non-negative; zero when the ship has no allocation yet
     */
    int servedWatts(ShipKey ship, ComponentKey emitter);

    /**
     * The production binding: reservations are {@link PowerAllocationSystem#reserveTransient}, and
     * the served share is whatever the last P5 solve attached to the emitter.
     *
     * @param allocation the authoritative allocator
     * @return the port
     */
    static TractorPowerPort ofAllocation(PowerAllocationSystem allocation) {
        Objects.requireNonNull(allocation, "allocation");
        return new TractorPowerPort() {
            @Override
            public boolean reserve(ShipHandle ship, ComponentKey emitter, int watts) {
                return allocation.reserveTransient(ship, emitter, watts).isAvailable();
            }

            @Override
            public int servedWatts(ShipKey ship, ComponentKey emitter) {
                Optional<PowerAllocationView> view = allocation.last(ship);
                if (view.isEmpty()) {
                    return 0;
                }
                PowerConsumerShare share = view.get().attached().get(emitter);
                return share == null ? 0 : Math.max(0, share.served());
            }
        };
    }
}
