package dev.voidcraft.replication.sensor;

import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.TacticalWirePage;
import dev.voidcraft.contract.sensor.TacticalWirePage.Run;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.sensor.DiscoveredSubsystems;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.sensor.SurveyDetail;
import dev.voidcraft.domain.sensor.TacticalConductors;
import dev.voidcraft.domain.sensor.silhouette.HullSilhouetteService;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.PowerNetworkReading;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/** The ship and published graph version are server-side cache keys only. No absolute cells go on the wire. */
public final class TacticalWireReplicator {
    private final DiscoveredSubsystems scans;
    private final PowerNetworkSystem power;
    private record Key(ContactToken token, ShipKey ship, BlockRegion extent, int resolution,
            long topology, int revision, int mask) { }
    private record Transfer(Key key, List<Run> runs, int next) { }
    private final Map<ObserverId, Transfer> transfers = new HashMap<>();

    public TacticalWireReplicator(DiscoveredSubsystems scans, PowerNetworkSystem power) {
        this.scans = scans;
        this.power = power;
    }

    public void retain(Set<ObserverId> observers) {
        transfers.keySet().retainAll(observers);
    }

    /** Called on report delivery even when there is no bandwidth for a map this tick. */
    public void reported(ObserverId observer, ScienceProjection report) {
        var transfer = transfers.get(observer);
        if (transfer != null) {
            var key = transfer.key;
            int allowed = TacticalWirePage.authorizedLabels(report, key.token, key.revision);
            if ((key.mask & ~allowed) != 0) {
                transfers.remove(observer);
            }
        }
    }

    public Optional<TacticalWirePage> due(ObserverKnowledge knowledge, ScienceProjection report,
            HullSilhouetteService hulls, Function<ShipKey, Optional<ShipKey>> shapeOf) {
        var id = knowledge.context().id();
        var solution = report.solution().filter(s -> SurveyDetail.admits(s.tier(), knowledge.context().grants()));
        var contact = solution.flatMap(s -> report.knowledge().contacts().stream()
                .filter(c -> c.token().equals(s.contact()) && c.tier() == ScanTier.DEEP
                        && c.carries(KnowledgeField.POWER_TOPOLOGY) && c.carries(KnowledgeField.HULL_SILHOUETTE)
                        && c.carries(KnowledgeField.SUBSYSTEM_CELLS) && c.carries(KnowledgeField.SUBSYSTEM_INVENTORY))
                .findFirst());
        var held = contact.flatMap(c -> knowledge.byToken(c.token())).filter(r -> !r.spoofed());
        if (held.isEmpty()) {
            transfers.remove(id);
            return Optional.empty();
        }
        var record = held.orElseThrow();
        var ship = record.target();
        if (!power.computed(ship) || power.dirty(ship)
                || shapeOf.apply(ship).filter(ship::equals).isEmpty()) {
            return Optional.empty();
        }
        var view = power.published(ship).orElse(null);
        var known = scans.networkReadings(id, ship);
        if (view == null || view.dirty() || !view.ownershipValid() || known.isEmpty()
                || !TacticalConductors.ready(scans, id, ship, record.lastObserved(), view)) {
            return Optional.empty();
        }
        var labels = new HashSet<Integer>();
        int mask = 0;
        for (var field : contact.orElseThrow().entriesOf(KnowledgeField.POWER_TOPOLOGY)) {
            var reading = PowerNetworkReading.decode(field.value()).filter(known::contains);
            if (reading.isPresent()) {
                int label = reading.get().index();
                labels.add(label);
                mask |= 1 << label;
            }
        }
        if (labels.isEmpty()) {
            return Optional.empty();
        }
        var snapshot = hulls.shells(ship, 0, record.lastObserved().tick()).orElse(null);
        if (snapshot == null || snapshot.detail().isEmpty()) {
            return Optional.empty();
        }
        // Armour damage regenerates the shell. A cable only moves in the drawing if the
        // normalisation grid changes, or the disclosed topology itself has changed.
        var key = new Key(record.token(), ship, snapshot.extent(), snapshot.detail().orElseThrow().resolution(),
                view.topologyVersion(), known.get(0).version(), mask);
        Transfer transfer = transfers.get(id);
        if (transfer == null || !transfer.key.equals(key)) {
            var spans = TacticalConductors.spans(scans, id, ship, record.lastObserved(),
                    key.revision, labels, view);
            transfer = new Transfer(key, encode(snapshot, spans), 0);
        }
        if (transfer.next < 0) {
            return Optional.empty();
        }
        int size = transfer.runs.size(), part = transfer.next;
        int count = Math.max(1, (size + TacticalWirePage.LIMIT - 1) / TacticalWirePage.LIMIT);
        int start = part * TacticalWirePage.LIMIT;
        var page = new TacticalWirePage(key.token, key.revision, part, count,
                transfer.runs.subList(start, Math.min(size, start + TacticalWirePage.LIMIT)));
        transfers.put(id, part + 1 == count ? new Transfer(key, List.of(), -1)
                : new Transfer(key, transfer.runs, part + 1));
        return Optional.of(page);
    }

    private static short coord(int cell, int min, int count, double step, int res) {
        return (short) Math.round(HullSilhouetteReplicator.axis(cell, min, count, step, res) * 32767);
    }

    private static List<Run> encode(HullSilhouetteService.Shells snapshot, List<TacticalConductors.Span> spans) {
        if (spans.size() > TacticalWirePage.LIMIT * TacticalWirePage.MAX_PAGES) {
            return List.of();
        }
        var grid = snapshot.detail().orElseThrow();
        int res = grid.resolution();
        double step = snapshot.cellSize(res);
        var m = snapshot.extent().min();
        var rows = new ArrayList<Run>();
        for (var span : spans) {
            var a = span.start();
            var b = span.end();
            if (!snapshot.extent().contains(a) || !snapshot.extent().contains(b)) {
                continue;
            }
            int length = Math.abs(a.x() - b.x()) + Math.abs(a.y() - b.y()) + Math.abs(a.z() - b.z());
            if (length > 65535 || span.distance() >= 65535) {
                continue;
            }
            short x = coord(a.x(), m.x(), grid.sizeX(), step, res);
            short y = coord(a.y(), m.y(), grid.sizeY(), step, res);
            short z = coord(a.z(), m.z(), grid.sizeZ(), step, res);
            short u = coord(b.x(), m.x(), grid.sizeX(), step, res);
            short v = coord(b.y(), m.y(), grid.sizeY(), step, res);
            short w = coord(b.z(), m.z(), grid.sizeZ(), step, res);
            if (x != u || y != v || z != w) {
                rows.add(new Run(span.label(), x, y, z, u, v, w, span.distance(), length));
            }
        }
        return List.copyOf(rows);
    }
}
