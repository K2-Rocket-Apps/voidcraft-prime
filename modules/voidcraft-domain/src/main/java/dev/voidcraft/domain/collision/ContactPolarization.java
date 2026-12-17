package dev.voidcraft.domain.collision;

import dev.voidcraft.domain.collision.CollisionMaterialPort.Sample;
import dev.voidcraft.domain.hullfield.HullFieldSystem;
import dev.voidcraft.domain.hullfield.PlannedFieldImpact;
import dev.voidcraft.model.collision.CollisionCalibration;
import dev.voidcraft.model.collision.MechanicalToGameEnergy;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;

/** One P7 slice's tentative draws on the six local section reserves. No live field state changes in preview. */
public final class ContactPolarization {
    /** The exact surface, projector capacity and work that must still be available when committing. */
    public record Debit(BlockCell cell, Sample expected, PlannedFieldImpact capacity, int eu, long joules) { }

    private final Optional<HullFieldSystem> fields;
    private final Optional<CollisionCalibration> calibration;
    private final EnumMap<ShieldRegion, Integer> reserved = new EnumMap<>(ShieldRegion.class);
    private final List<Debit> debits = new ArrayList<>();

    ContactPolarization(Optional<HullFieldSystem> fields, Optional<CollisionCalibration> calibration) {
        this.fields = fields;
        this.calibration = calibration;
    }

    Optional<Debit> preview(ShipHandle ship, BlockCell cell, Sample sample, long offer, TickStamp tick) {
        if (fields.isEmpty() || calibration.isEmpty() || offer == 0) {
            return Optional.empty();
        }
        var quote = fields.get().collisionCapacity(ship, cell, tick);
        if (quote.isEmpty()) {
            return Optional.empty();
        }
        var capacity = quote.get();
        var region = capacity.section().orElseThrow();
        int available = capacity.absorbed() - reserved.getOrDefault(region, 0);
        if (available <= 0) {
            return Optional.empty();
        }
        var rate = calibration.get();
        long eu = Math.min(available, MechanicalToGameEnergy.euFor(rate, offer));
        long joules = MechanicalToGameEnergy.joulesFor(rate, eu);
        // A rate above one EU per joule can skip an integer grant. Leave that last joule with the plate.
        if (MechanicalToGameEnergy.euFor(rate, joules) > eu) {
            eu = MechanicalToGameEnergy.euFor(rate, joules - 1);
            joules = MechanicalToGameEnergy.joulesFor(rate, eu);
        }
        return eu == 0 ? Optional.empty() : Optional.of(new Debit(cell, sample, capacity, (int) eu, joules));
    }

    void accept(Debit debit) {
        reserved.merge(debit.capacity().section().orElseThrow(), debit.eu(), Math::addExact);
        debits.add(debit);
    }

    List<Debit> debits() {
        return debits;
    }

    /** One reversible transaction and one ripple per struck section, anchored at its first covered contact. */
    public static List<PlannedFieldImpact> impacts(List<Debit> debits) {
        var bySection = new EnumMap<ShieldRegion, PlannedFieldImpact>(ShieldRegion.class);
        for (Debit debit : debits) {
            var cap = debit.capacity();
            var region = cap.section().orElseThrow();
            var previous = bySection.get(region);
            bySection.put(region, new PlannedFieldImpact(cap.ship(), previous == null ? cap.point() : previous.point(),
                    cap.section(), Optional.empty(), cap.before(),
                    debit.eu() + (previous == null ? 0 : previous.absorbed()), cap.stealthed()));
        }
        return List.copyOf(bySection.values());
    }
}
