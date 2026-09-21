package dev.voidcraft.domain.shield;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * One committed shield failure consequence, for presentation hooks.
 *
 * <p>Fires and sparks are later issues; this event is the hook they subscribe through. It is
 * emitted only after the consequence committed, so effects derive from authoritative outcomes.
 *
 * @param ship the ship
 * @param region the region that failed
 * @param kind what happened
 * @param component the damaged component, when the kind names one
 * @param cell the ship-local cell of the damaged component or console, when known
 * @param tick the committing tick
 */
public record ShieldFailureEvent(
        ShipKey ship,
        ShieldRegion region,
        Kind kind,
        Optional<ComponentKey> component,
        Optional<BlockCell> cell,
        TickStamp tick) {

    /** What a shield failure event reports. */
    public enum Kind {
        /** Protection tripped the region. */
        TRIP,
        /** The region collapsed. */
        COLLAPSE,
        /** A collapsed region recovered. */
        RECOVERY,
        /** An emitter took thermal damage. */
        EMITTER_DAMAGE,
        /** The conducting relay node feeding an emitter took collapse damage. */
        RELAY_DAMAGE,
        /** A component at the commanding console's cell took collapse damage. */
        CONSOLE_DAMAGE,
        /**
         * The region's committed alarm level entered sustained load (heat or overcharge stress)
         * without collapsing. Issue #151: the presentation signal for a region under strain, kept
         * independent of the per-hit {@code OVERLOAD} severity classification so intensity reads
         * from real emitter state rather than from how many hits landed.
         */
        OVERLOAD_ENGAGED,
        /** The region's committed alarm level left sustained load, other than by collapsing. */
        OVERLOAD_CLEARED
    }

    public ShieldFailureEvent {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(component, "component");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(tick, "tick");
    }
}
