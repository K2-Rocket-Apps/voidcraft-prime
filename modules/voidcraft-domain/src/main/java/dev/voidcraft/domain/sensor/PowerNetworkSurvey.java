package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.sensor.PowerNetworkReading;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Network labels belong to one observer's analysis. Only the already resolved inventory is joined with
 * published connectivity. Graph ids, unrelated loads, undiscovered nodes and topology counters stay private.
 */
record PowerNetworkSurvey(int version, List<ComponentKey> slots, List<Integer> partition,
        List<PowerNetworkReading> lastPublished, boolean current, Map<ComponentKey, Integer> additional,
        long graph, Map<PowerNetworkId, Integer> routes) {

    private PowerNetworkSurvey(int version, List<ComponentKey> slots, List<Integer> partition,
            List<PowerNetworkReading> readings, boolean current) {
        this(version, slots, partition, readings, current, Map.of(), -1, Map.of());
    }

    // Extend only an existing label, from this seat's own fresh passes. Connectivity may change
    // without changing the first sixteen entries, so a change here also invalidates the old aim.
    static PowerNetworkSurvey analyse(List<SubsystemIdentity> inventory, Optional<PowerPublishedView> published,
            PowerNetworkSurvey previous, SurveyDetail detail) {
        var base = analyse(inventory, published, previous);
        if (base.readings().isEmpty()) {
            return base;
        }
        var view = published.orElseThrow();
        Map<PowerNetworkId, Integer> visible = new HashMap<>();
        for (var reading : base.readings()) {
            for (var part : inventory) {
                if (part.index() < 16 && (reading.members() & 1 << part.index()) != 0) {
                    view.networkOf(PowerNodeId.ofComponent(part.component()))
                            .ifPresent(net -> visible.put(net, reading.index()));
                }
            }
        }
        Map<ComponentKey, Integer> extra = new HashMap<>();
        for (var cell : detail.cells()) {
            var part = cell.identity();
            PowerNodeId node = PowerNodeId.ofComponent(part.component());
            var contribution = view.contributions().get(node);
            if (part.index() < 16 || contribution == null || contribution.role() == PowerNodeRole.CONSUMER
                    || !contribution.cell().equals(part.cell())) {
                continue;
            }
            view.networkOf(node).map(visible::get).ifPresent(label -> extra.put(part.component(), label));
        }
        if (base == previous && previous.additional().equals(extra)) {
            if (base.graph() != view.topologyVersion() || !visible.equals(base.routes())) {
                return new PowerNetworkSurvey(base.version(), base.slots(), base.partition(), base.readings(),
                        true, base.additional(), view.topologyVersion(), Map.copyOf(visible));
            }
            return previous;
        }
        if (base == previous && base.version() == PowerNetworkReading.MAX_VERSION) {
            return new PowerNetworkSurvey(base.version(), base.slots(), base.partition(), List.of(), true);
        }
        int revision = base.version() + (base == previous ? 1 : 0);
        var rows = base.readings().stream()
                .map(r -> new PowerNetworkReading(r.index(), revision, r.members())).toList();
        return new PowerNetworkSurvey(revision, base.slots(), base.partition(), rows, true, Map.copyOf(extra),
                view.topologyVersion(), Map.copyOf(visible));
    }

    static final PowerNetworkSurvey NONE = new PowerNetworkSurvey(0, List.of(), List.of(), List.of(), false);

    /** A pending graph retains label history only. No member of it authorizes a shot. */
    List<PowerNetworkReading> readings() {
        return current ? lastPublished : List.of();
    }

    static PowerNetworkSurvey analyse(List<SubsystemIdentity> inventory, Optional<PowerPublishedView> published,
            PowerNetworkSurvey previous) {
        if (published.isEmpty() || !published.get().ownershipValid() || published.get().dirty()) {
            return previous.current() ? new PowerNetworkSurvey(previous.version(), previous.slots(),
                    previous.partition(), previous.lastPublished(), false) : previous;
        }
        Map<PowerNetworkId, Integer> pieces = new LinkedHashMap<>();
        PowerPublishedView view = published.get();
        for (SubsystemIdentity part : inventory) {
            PowerNodeId node = PowerNodeId.ofComponent(part.component());
            var contribution = view.contributions().get(node);
            if (part.index() >= 16 || contribution == null || contribution.role() == PowerNodeRole.CONSUMER
                    || !contribution.cell().equals(part.cell())) {
                continue;
            }
            view.networkOf(node).ifPresent(id -> pieces.merge(id, 1 << part.index(), (a, b) -> a | b));
        }
        List<Integer> partition = List.copyOf(pieces.values());
        List<ComponentKey> slots = inventory.stream().map(SubsystemIdentity::component).toList();
        if (previous.current() && previous.slots().equals(slots) && previous.partition().equals(partition)) {
            return previous;
        }
        if (previous.version() == PowerNetworkReading.MAX_VERSION) {
            return new PowerNetworkSurvey(previous.version(), slots, partition, List.of(), true);
        }
        // Retain a label by overlapping the observed members, even if the graph has renumbered them
        // or a cable cut left two separate pieces. A merge takes the first surviving label.
        Map<ComponentKey, Integer> old = new HashMap<>();
        for (PowerNetworkReading reading : previous.lastPublished()) {
            for (int i = 0; i < previous.slots().size(); i++) {
                if ((reading.members() & (1 << i)) != 0) {
                    old.put(previous.slots().get(i), reading.index());
                }
            }
        }
        Map<Integer, Integer> labels = new TreeMap<>();
        List<Integer> newPieces = new ArrayList<>();
        for (int piece : partition) {
            int label = Integer.MAX_VALUE;
            for (int i = 0; i < slots.size(); i++) {
                if ((piece & (1 << i)) != 0) {
                    label = Math.min(label, old.getOrDefault(slots.get(i), Integer.MAX_VALUE));
                }
            }
            if (label == Integer.MAX_VALUE) {
                newPieces.add(piece);
            } else {
                labels.merge(label, piece, (a, b) -> a | b);
            }
        }
        int index = 1;
        for (int piece : newPieces) {
            while (labels.containsKey(index)) {
                index++;
            }
            if (index > PowerNetworkReading.MAX_INDEX) {
                break;
            }
            labels.put(index++, piece);
        }
        int version = previous.version() + 1;
        List<PowerNetworkReading> readings = labels.entrySet().stream()
                .map(entry -> new PowerNetworkReading(entry.getKey(), version, entry.getValue())).toList();
        return new PowerNetworkSurvey(version, slots, partition, readings, true);
    }
}
