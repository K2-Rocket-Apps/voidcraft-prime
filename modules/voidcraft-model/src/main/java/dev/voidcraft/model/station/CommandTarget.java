package dev.voidcraft.model.station;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;

/**
 * What a command is aimed at, when it is aimed at anything.
 *
 * <p>Stage 9 resolves this, and it resolves existence and entitlement together: a target that is
 * not there and a target the actor has not earned knowledge of both return
 * {@link StationFaultCode#TARGET_UNAVAILABLE}. Two distinguishable reasons would be a sensor
 * oracle, so the type deliberately offers the pipeline no way to report which one happened.
 */
public sealed interface CommandTarget {

    /** A command that names nothing beyond its own ship and station. */
    record None() implements CommandTarget {
    }

    /**
     * A component on the commanding ship: a breaker, a consumer, an emitter.
     *
     * @param component the component
     */
    record OnComponent(ComponentKey component) implements CommandTarget {
        public OnComponent {
            Objects.requireNonNull(component, "component");
        }
    }

    /**
     * A ship: a contact, an ally, a formation leader — or the commanding ship itself, for a command
     * addressed to its whole armament rather than to one component of it (a bank fire, every
     * point-defense mount's mode; ADR-0071). A handler states which it accepts, and resolves any other
     * ship as unavailable.
     *
     * @param ship the ship
     */
    record OnShip(ShipKey ship) implements CommandTarget {
        public OnShip {
            Objects.requireNonNull(ship, "ship");
        }
    }

    /**
     * One shield region of the commanding ship. The region is part of the target, not the
     * payload, so two regions' desired states coalesce independently on {@code (kind, target)}.
     *
     * @param region the face
     */
    record OnRegion(dev.voidcraft.model.shield.ShieldRegion region) implements CommandTarget {
        public OnRegion {
            Objects.requireNonNull(region, "region");
        }
    }

    /** The shared no-target value. */
    CommandTarget NONE = new None();
}
