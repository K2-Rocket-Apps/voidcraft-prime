package dev.voidcraft.domain.gravity;

import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;

/** Answers whether the authoritative power solve served one gravity generator. */
@FunctionalInterface
public interface GravityPowerPort {

    /** For fixtures that compose no power simulation. */
    GravityPowerPort ALWAYS_POWERED = (ship, generator) -> true;

    /**
     * @param ship the generator's ship
     * @param generator the generator component
     * @return true only when its attached load received watts in the last allocation
     */
    boolean powered(ShipKey ship, ComponentKey generator);

    /**
     * @param ship a ship
     * @return whether her power has been worked out since she was last loaded or moved; until then
     *     {@link #powered} answers false of every generator, and means nothing by it
     */
    default boolean known(ShipKey ship) {
        return true;
    }

    /**
     * How much of its demand the generator was served (Issue #682): its damper scales with it.
     *
     * @param ship the generator's ship
     * @param generator the generator component
     * @return 0 to 1; a port that knows only on or off answers 1 or 0
     */
    default double servedFraction(ShipKey ship, ComponentKey generator) {
        return powered(ship, generator) ? 1.0 : 0.0;
    }

    /**
     * A read-only port over the latest authoritative allocation.
     *
     * @param allocation the power allocator whose P5 result is the source of truth
     * @return the port
     */
    static GravityPowerPort ofAllocation(PowerAllocationSystem allocation) {
        Objects.requireNonNull(allocation, "allocation");
        return new GravityPowerPort() {
            @Override
            public boolean powered(ShipKey ship, ComponentKey generator) {
                Optional<PowerConsumerShare> share = share(ship, generator);
                return share.isPresent() && share.get().served() > 0;
            }

            @Override
            public boolean known(ShipKey ship) {
                return allocation.last(ship).isPresent();
            }

            @Override
            public double servedFraction(ShipKey ship, ComponentKey generator) {
                return share(ship, generator).map(PowerConsumerShare::fraction).orElse(0.0);
            }

            private Optional<PowerConsumerShare> share(ShipKey ship, ComponentKey generator) {
                Optional<PowerAllocationView> view = allocation.last(ship);
                return view.isEmpty() ? Optional.empty()
                        : Optional.ofNullable(view.get().attached().get(generator));
            }
        };
    }
}
