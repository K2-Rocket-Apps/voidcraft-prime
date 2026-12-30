package dev.voidcraft.domain.targeting;

import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.targeting.AimSpec;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.function.Function;

/** Aim.victim for a focused salvo. Only candidates from this seat's current analysis can win. */
final class TacticalFocus {
    record Pick(TargetDesignation designation, ShipKey target, ComponentKey component, BlockCell cell) { }

    // The ledger owns each knowledge lifetime. No saved pick keeps a departed station alive.
    private final Map<ObserverKnowledge, Pick> held = new WeakHashMap<>();
    private final Function<ShipKey, Optional<ShipFrame>> frames;

    TacticalFocus(Function<ShipKey, Optional<ShipFrame>> frames) {
        this.frames = frames;
    }

    SubsystemAimPoint choose(ObserverKnowledge seat, TargetDesignation designation, ContactRecord record,
            List<SubsystemAimPoint> candidates) {
        if (!(designation.aim() instanceof AimSpec.Salvo order) || order.spread() || record.spoofed()) {
            return candidates.get(0);
        }
        var previous = held.get(seat);
        ModelPoint origin;
        if (previous != null && previous.designation.equals(designation) && previous.target.equals(record.target())) {
            for (var part : candidates) {
                if (part.component().equals(previous.component)) {
                    return part;
                }
            }
            origin = centre(previous.cell);
        } else {
            var own = frames.apply(seat.context().ship());
            var hull = frames.apply(record.target());
            if (own.isEmpty() || hull.isEmpty() || !own.get().dimension().equals(hull.get().dimension())) {
                return candidates.get(0);
            }
            // Use the reported position. Only the rotation and local anchor come from the firing transform.
            var bearing = own.get().worldAnchor().minus(record.estimate().position());
            var local = hull.get().toModel(bearing);
            var anchor = hull.get().modelAnchor();
            origin = new ModelPoint(anchor.x() + local.x(), anchor.y() + local.y(), anchor.z() + local.z());
        }
        var chosen = nearest(candidates, order, origin);
        held.put(seat, new Pick(designation, record.target(), chosen.component(), chosen.cell()));
        return chosen;
    }

    static SubsystemAimPoint nearest(List<SubsystemAimPoint> entries, AimSpec.Salvo order, ModelPoint origin) {
        SubsystemAimPoint best = entries.get(0);
        double distance = Double.POSITIVE_INFINITY;
        for (var entry : entries) {
            if ((order.whole() || order.networkIndex() != 0)
                    && order.shipPriority(entry.subsystemClass()) != order.shipPriority(best.subsystemClass())) {
                continue;
            }
            var p = centre(entry.cell());
            double dx = p.x() - origin.x(), dy = p.y() - origin.y(), dz = p.z() - origin.z();
            double d = dx * dx + dy * dy + dz * dz;
            if (d < distance) {
                best = entry;
                distance = d;
            }
        }
        return best;
    }

    private static ModelPoint centre(BlockCell cell) {
        return new ModelPoint(cell.x() + .5, cell.y() + .5, cell.z() + .5);
    }
}
