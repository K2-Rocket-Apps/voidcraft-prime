package dev.voidcraft.replication.sensor;

import dev.voidcraft.contract.sensor.HullSilhouetteProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.SubsystemMapProjection;
import dev.voidcraft.domain.sensor.DiscoveredSubsystems;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.sensor.SurveyDetail;
import dev.voidcraft.domain.sensor.silhouette.HullSilhouetteService;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/** One changed page a second. A decoy never borrows the identities of its launcher. */
public final class SubsystemMapReplicator {
    private record Sent(long tick, SubsystemMapProjection page, TickStamp observed) {
    }

    private final Map<ObserverId, Long> last = new HashMap<>();
    private final Map<ObserverId, Sent> sent = new HashMap<>();
    private final DiscoveredSubsystems scans;

    public SubsystemMapReplicator(DiscoveredSubsystems scans) {
        this.scans = scans;
    }

    public void retain(Set<ObserverId> active) {
        last.keySet().retainAll(active);
        sent.keySet().retainAll(active);
    }

    /** Part changes have priority over cable slices. Together they spend one map slot each second. */
    public boolean available(ObserverId id, TickStamp now) {
        return now.tick() - last.getOrDefault(id, -20L) >= 20;
    }

    public void sentWires(ObserverId id, TickStamp now) {
        last.put(id, now.tick());
    }

    /** Match client eviction on a brief loss of disclosure without resetting the seat budget. */
    public void reported(ObserverId observer, ScienceProjection report) {
        var old = sent.get(observer);
        if (old != null && !old.page.visible(report)) {
            sent.remove(observer);
        }
    }

    public Optional<SubsystemMapProjection> due(ObserverKnowledge knowledge, ScienceProjection report,
            HullSilhouetteService hulls, Function<ShipKey, Optional<ShipKey>> shapeOf, TickStamp now) {
        var id = knowledge.context().id();
        var previous = sent.get(id);
        var solution = report.solution().filter(s -> SurveyDetail.admits(s.tier(), knowledge.context().grants()));
        var contact = solution.flatMap(s -> report.knowledge().contacts().stream()
                .filter(c -> c.token().equals(s.contact()) && c.tier() == ScanTier.DEEP
                        && c.carries(KnowledgeField.SUBSYSTEM_INVENTORY) && c.carries(KnowledgeField.SUBSYSTEM_HEALTH)
                        && c.carries(KnowledgeField.SUBSYSTEM_CELLS) && c.carries(KnowledgeField.HULL_SILHOUETTE))
                .findFirst());
        var held = contact.flatMap(c -> knowledge.byToken(c.token())).filter(r -> !r.spoofed());
        if (held.isEmpty()) {
            sent.remove(id);
            return Optional.empty();
        }
        var record = held.orElseThrow();
        var chosen = solution.orElseThrow().aim();
        long picks = chosen instanceof dev.voidcraft.model.targeting.AimSpec.Salvo order ? order.picks() : 0;
        long upper = chosen instanceof dev.voidcraft.model.targeting.AimSpec.Salvo order ? order.upper() : 0;
        long tail = chosen instanceof dev.voidcraft.model.targeting.AimSpec.Salvo order ? order.tail() : 0;
        if (!available(id, now) || previous != null
                && previous.page().picks() == picks && previous.page().upper() == upper
                && previous.page().tail() == tail
                && previous.page().token().equals(record.token())
                && previous.observed().equals(record.lastObserved())) {
            return Optional.empty();
        }
        var ship = record.target();
        if (shapeOf.apply(ship).filter(ship::equals).isEmpty()) {
            return Optional.empty();
        }
        var snapshot = hulls.shells(ship, 0, record.lastObserved().tick()).orElse(null);
        if (snapshot == null || snapshot.detail().isEmpty()) {
            return Optional.empty();
        }
        var detail = scans.detailOf(id, ship, record.lastObserved());
        var grid = snapshot.detail().orElseThrow();
        var min = snapshot.extent().min();
        double step = snapshot.cellSize(grid.resolution());
        var rows = new ArrayList<SubsystemMapProjection.Part>();
        var permitted = contact.orElseThrow().fields().stream()
                .filter(field -> field.field() == KnowledgeField.POWER_TOPOLOGY)
                .flatMap(field -> dev.voidcraft.model.sensor.PowerNetworkReading.decode(field.value()).stream())
                .filter(scans.networkReadings(id, ship)::contains).toList();
        for (var part : detail.cells()) {
            var p = part.identity().cell();
            if (!snapshot.extent().contains(p)) {
                rows.clear();
                break;
            }
            var point = new HullSilhouetteProjection.Marker(p.x(), p.y(), p.z(),
                    HullSilhouetteReplicator.axis(p.x(), min.x(), grid.sizeX(), step, grid.resolution()),
                    HullSilhouetteReplicator.axis(p.y(), min.y(), grid.sizeY(), step, grid.resolution()),
                    HullSilhouetteReplicator.axis(p.z(), min.z(), grid.sizeZ(), step, grid.resolution()));
            if (!rows.isEmpty()) {
                var origin = rows.get(0).marker();
                if (Math.abs((long) point.cellX() - origin.cellX()) > Short.MAX_VALUE
                        || Math.abs((long) point.cellY() - origin.cellY()) > Short.MAX_VALUE
                        || Math.abs((long) point.cellZ() - origin.cellZ()) > Short.MAX_VALUE) {
                    rows.clear();
                    break;
                }
            }
            int label = scans.networkOf(id, ship, record.lastObserved(), part);
            int revision = 0;
            for (var bus : permitted) {
                if (bus.index() == label) {
                    revision = bus.version();
                    break;
                }
            }
            rows.add(new SubsystemMapProjection.Part(point, part.identity().subsystemClass(),
                    part.percent(), part.function(), revision == 0 ? 0 : label, revision));
        }
        if (rows.isEmpty() || !(chosen instanceof dev.voidcraft.model.targeting.AimSpec.Salvo salvo)
                || salvo.mapVersion() != detail.version()) {
            picks = upper = tail = 0;
        }
        var page = new SubsystemMapProjection(record.token(), detail.version(), rows, picks, upper, tail);
        if (previous != null && page.equals(previous.page())) {
            sent.put(id, new Sent(previous.tick(), page, record.lastObserved()));
            return Optional.empty();
        }
        if (previous == null && rows.isEmpty()) {
            return Optional.empty();
        }
        last.put(id, now.tick());
        sent.put(id, new Sent(now.tick(), page, record.lastObserved()));
        return Optional.of(page);
    }
}
