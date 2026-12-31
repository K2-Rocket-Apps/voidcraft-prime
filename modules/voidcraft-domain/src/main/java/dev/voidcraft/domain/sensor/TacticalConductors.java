package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Reduce a published network to straight, conducting spans. Branches share the same travel distance. */
public final class TacticalConductors {
    private TacticalConductors() { }

    public record Span(int label, BlockCell start, BlockCell end, int distance) { }

    private static BlockCell step(BlockCell p, int axis, int direction) {
        return p.offset(axis == 0 ? direction : 0, axis == 1 ? direction : 0, axis == 2 ? direction : 0);
    }

    public static boolean ready(DiscoveredSubsystems scans, ObserverId seat, ShipKey ship,
            TickStamp observed, PowerPublishedView view) {
        var survey = scans.networksOf(seat, ship);
        return survey.current() && survey.graph() == view.topologyVersion()
                && scans.observedAt(seat, ship, observed);
    }

    /** No graph identifiers, isolated nodes, undiscovered devices or consumer positions leave the domain. */
    public static List<Span> spans(DiscoveredSubsystems scans, ObserverId seat, ShipKey ship,
            TickStamp observed, int revision, Set<Integer> labels, PowerPublishedView view) {
        var survey = scans.networksOf(seat, ship);
        if (view.dirty() || !view.ownershipValid() || !view.ship().equals(ship)
                || !survey.current() || survey.version() != revision || survey.graph() != view.topologyVersion()
                || !scans.observedAt(seat, ship, observed)) {
            return List.of();
        }
        Set<PowerNodeId> disclosed = new HashSet<>();
        survey.slots().forEach(key -> disclosed.add(PowerNodeId.ofComponent(key)));
        survey.additional().keySet().forEach(key -> disclosed.add(PowerNodeId.ofComponent(key)));
        var spans = new ArrayList<Span>();
        int remaining = 65536;
        for (var route : survey.routes().entrySet()) {
            if (!labels.contains(route.getValue())) {
                continue;
            }
            var nodes = view.members().getOrDefault(route.getKey(), List.of());
            remaining -= nodes.size();
            if (remaining < 0) {
                return List.of();
            }
            var cells = new HashSet<BlockCell>();
            var sources = new HashSet<BlockCell>();
            for (var id : nodes) {
                var node = view.contributions().get(id);
                if (node == null || node.role() == PowerNodeRole.CONSUMER
                        || node.role() != PowerNodeRole.CONDUIT && !disclosed.contains(id)) {
                    continue;
                }
                cells.add(node.cell());
                if (node.role() == PowerNodeRole.GENERATOR || node.role() == PowerNodeRole.STORAGE) {
                    sources.add(node.cell());
                }
            }
            collect(route.getValue(), cells, sources, spans);
        }
        return List.copyOf(spans);
    }

    static void collect(int label, Set<BlockCell> cells, Set<BlockCell> sources, List<Span> result) {
        var distance = new HashMap<BlockCell, Integer>();
        var queue = new ArrayDeque<>(sources);
        sources.forEach(p -> distance.put(p, 0));
        while (!queue.isEmpty()) {
            var cell = queue.remove();
            int next = distance.get(cell) + 1;
            for (int axis = 0; axis < 3; axis++) {
                for (int sign = -1; sign <= 1; sign += 2) {
                    var neighbour = step(cell, axis, sign);
                    if (cells.contains(neighbour) && distance.putIfAbsent(neighbour, next) == null) {
                        queue.add(neighbour);
                    }
                }
            }
        }
        for (var cell : cells) {
            for (int axis = 0; axis < 3; axis++) {
                var end = step(cell, axis, 1);
                if (!cells.contains(end)) {
                    continue;
                }
                int at = distance.getOrDefault(cell, -1);
                int delta = distance.getOrDefault(end, -1) - at;
                var prev = step(cell, axis, -1);
                if (cells.contains(prev) && at - distance.getOrDefault(prev, -1) == delta) {
                    continue;
                }
                while (true) {
                    var next = step(end, axis, 1);
                    if (!cells.contains(next)
                            || distance.getOrDefault(next, -1) - distance.getOrDefault(end, -1) != delta) {
                        break;
                    }
                    end = next;
                }
                result.add(delta < 0 ? new Span(label, end, cell, distance.get(end))
                        : new Span(label, cell, end, at));
            }
        }
    }
}
