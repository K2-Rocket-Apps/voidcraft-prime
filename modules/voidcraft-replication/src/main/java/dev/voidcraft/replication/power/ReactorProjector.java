package dev.voidcraft.replication.power;

import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.contract.power.ReactorShipProjection;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.model.power.NetworkLoadStatus;
import dev.voidcraft.model.power.ReactorProfile;
import dev.voidcraft.model.power.ReactorStatus;
import dev.voidcraft.model.power.ReactorThermalView;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;

/**
 * Builds per-observer reactor/thermal aggregates from the authoritative thermal view.
 *
 * <p>Unauthorized observers receive {@link ReactorShipProjection#omitted()}. Owners and allies
 * receive ship-level aggregates only — counts, summed watts, worst alarm, per-mille extremes —
 * never a node id, cell, member, or route, so an opposing client cannot learn where to cut
 * (ADR-0017 D9). The projector reads the last committed view only; it never steps the system.
 */
public final class ReactorProjector {

    /**
     * Projects one ship's reactor summary for an observer.
     *
     * @param system the authoritative reactor system
     * @param ship the ship
     * @param relation the observer's relationship
     * @return the projection
     */
    public ReactorShipProjection project(
            ReactorThermalSystem system, ShipKey ship, ObserverRelation relation) {
        Objects.requireNonNull(system, "system");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(relation, "relation");
        if (relation != ObserverRelation.OWNER && relation != ObserverRelation.ALLIED) {
            return ReactorShipProjection.omitted();
        }
        var lastView = system.last(ship);
        if (lastView.isEmpty()) {
            return ReactorShipProjection.omitted();
        }
        ReactorThermalView view = lastView.get();
        int output = 0;
        int declared = 0;
        int hottest = 0;
        int lowestCoolant = 1_000;
        for (ReactorStatus status : view.reactors().values()) {
            output = Math.addExact(output, status.state().ceilingWatts());
            declared = Math.addExact(declared, status.declaredCapacityWatts());
            ReactorProfile profile = system.tuning()
                    .profileFor(status.declaredCapacityWatts());
            if (profile.damageHeat() > 0) {
                hottest = (int) Math.max(
                        hottest, Math.min(1_000L,
                                (long) status.state().heat() * 1_000 / profile.damageHeat()));
            }
            if (profile.coolantMax() > 0) {
                lowestCoolant = (int) Math.min(
                        lowestCoolant,
                        (long) status.state().coolant() * 1_000 / profile.coolantMax());
            }
        }
        if (view.reactors().isEmpty()) {
            lowestCoolant = 0;
        }
        int overloaded = 0;
        for (NetworkLoadStatus network : view.networks().values()) {
            if (network.overloaded()) {
                overloaded++;
            }
        }
        return new ReactorShipProjection(
                true,
                view.reactors().size(),
                output,
                declared,
                view.worstAlarm().ordinal(),
                Math.min(hottest, 1_000),
                lowestCoolant,
                overloaded,
                view.queuedTripCount());
    }
}
