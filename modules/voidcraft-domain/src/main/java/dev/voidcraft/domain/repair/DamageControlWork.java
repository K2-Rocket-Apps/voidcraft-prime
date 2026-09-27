package dev.voidcraft.domain.repair;

import dev.voidcraft.model.atmosphere.DamageControlTask;
import dev.voidcraft.model.atmosphere.DecompressionShipView;
import dev.voidcraft.model.hazard.HazardShipView;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The one merge of a ship's open damage-control work (ADR-0068).
 *
 * <p>Three systems own damage-control tasks: decompression (seal a breach, isolate a pressure path,
 * clear or repower or repair a bulkhead), hazards (suppress a fire) and repair (rebuild a block,
 * repair a component or a coolant line, keep an emergency cable up). The bridge readout's Damage
 * Control list and the decompression channel used to merge different subsets of them — the readout
 * never carried a seal task — so the two lists a Damage Control seat was shown disagreed. Both now
 * call this.
 *
 * <p>Ordered worst first: severity descending, then task kind, then cell, so the same work always
 * reads in the same order and a cap drops the least urgent.
 */
public final class DamageControlWork {

    /** The order every merged list is in. */
    public static final Comparator<DamageControlTask> ORDER = Comparator
            .comparingDouble(DamageControlTask::severity)
            .reversed()
            .thenComparing(task -> task.kind().name())
            .thenComparingInt(task -> task.cell().x())
            .thenComparingInt(task -> task.cell().y())
            .thenComparingInt(task -> task.cell().z());

    private DamageControlWork() {
    }

    /**
     * Every open task a ship has.
     *
     * @param decompression the decompression system's last view, if any
     * @param hazards the hazard system's last view, if any
     * @param repairs the repair system's open work orders
     * @return one list, worst first
     */
    public static List<DamageControlTask> merge(
            Optional<DecompressionShipView> decompression,
            Optional<HazardShipView> hazards,
            List<DamageControlTask> repairs) {
        Objects.requireNonNull(decompression, "decompression");
        Objects.requireNonNull(hazards, "hazards");
        Objects.requireNonNull(repairs, "repairs");
        List<DamageControlTask> tasks = new ArrayList<>();
        decompression.ifPresent(view -> tasks.addAll(view.tasks()));
        hazards.ifPresent(view -> tasks.addAll(view.tasks()));
        tasks.addAll(repairs);
        tasks.sort(ORDER);
        return List.copyOf(tasks);
    }
}
