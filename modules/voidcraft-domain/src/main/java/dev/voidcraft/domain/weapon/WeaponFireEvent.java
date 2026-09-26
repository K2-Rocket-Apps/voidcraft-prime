package dev.voidcraft.domain.weapon;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponKind;
import java.util.Objects;

/**
 * One resolved Issue #25 fire attempt, for presentation hooks.
 *
 * <p>Emitted from {@link WeaponSystem#resolveFire} for every queued shot it resolves, hit or miss,
 * independent of whatever the resulting {@code DamageRequest} submission does — a beam's own
 * tracer is drawn from where it started and how far it actually travelled, not from whether it
 * happened to connect. Impact severity, quadrant, and absorption/penetration are not carried here:
 * a hit that reaches shield resolution already produces the existing {@code ShieldImpactEvent}
 * through the unmodified Issue #22/#23 chain, and this event only ever describes the shot's own
 * geometry.
 *
 * @param ship the firing ship
 * @param weapon the mount that fired
 * @param kind the mount's weapon kind, for presentation (tracer thickness/colour)
 * @param originModel the mount's ship-local firing point
 * @param endpointModel the ray's terminus in the firing ship's own space: the struck cell's surface
 *     on a hit, on this ship or (Issue #226) another, or the point at the shot's maximum range on a
 *     miss
 * @param hit whether the ray found a solid cell
 * @param tick the resolving tick
 * @param sequence the originating command's sequence, positive
 */
public record WeaponFireEvent(
        ShipKey ship,
        ComponentKey weapon,
        WeaponKind kind,
        ModelPoint originModel,
        ModelPoint endpointModel,
        boolean hit,
        TickStamp tick,
        long sequence) {

    public WeaponFireEvent {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(weapon, "weapon");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(originModel, "originModel");
        Objects.requireNonNull(endpointModel, "endpointModel");
        Objects.requireNonNull(tick, "tick");
        if (sequence <= 0L) {
            throw new IllegalArgumentException(
                    "weapon fire sequence must be positive, got " + sequence);
        }
    }
}
