package dev.voidcraft.domain.ewar;

import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;

/**
 * How many watts the power network is currently delivering to one electronic-warfare emitter.
 *
 * <p>Watts rather than the boolean {@code SensorPowerPort} answers, because an emitter's tuning
 * names the draw it needs and {@code EwarMath.radiatedStrengthPermille} compares the two. A shed
 * emitter and a half-served one are different states of the same reactor, and collapsing them to
 * "off" here would throw away the distinction before the arithmetic that exists to use it.
 *
 * <p>Served rather than demanded, which is the distinction that makes a brown-out visible. An
 * emitter that asked for watts and did not get them radiates nothing, and Issue #16's allocator is
 * the only thing that knows which of those happened.
 */
@FunctionalInterface
public interface EwarPowerPort {

    /** A ship with no power simulation: every emitter is served whatever it asks for. */
    EwarPowerPort UNMETERED = (ship, emitter) -> Integer.MAX_VALUE;

    /** A ship whose reactor is down: nothing radiates. */
    EwarPowerPort SHED = (ship, emitter) -> 0;

    /**
     * The watts this emitter is actually being served this tick.
     *
     * @param ship the emitter's ship
     * @param emitter the emitter
     * @return the served watts, non-negative
     */
    int servedWatts(ShipKey ship, ComponentKey emitter);

    /**
     * The production binding: an emitter is served whatever the last allocation actually gave it.
     *
     * <p>A ship with no published allocation yet — one that has just become active, or one whose
     * solve was degraded — serves every emitter nothing. That direction is deliberate: an emitter
     * radiating on unknown power would be electronic warfare a ship could not afford, and a jammer
     * that quietly fails to run is a safer failure than one that runs for free.
     *
     * @param allocation the authoritative power allocation system
     * @return a port backed by it
     */
    static EwarPowerPort ofAllocation(PowerAllocationSystem allocation) {
        Objects.requireNonNull(allocation, "allocation");
        return (ship, emitter) -> {
            Optional<PowerAllocationView> view = allocation.last(ship);
            if (view.isEmpty()) {
                return 0;
            }
            PowerConsumerShare share = view.get().attached().get(emitter);
            return share == null ? 0 : Math.max(0, share.served());
        };
    }
}
