package dev.voidcraft.domain.collision;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.collision.CrushProgress;
import dev.voidcraft.model.collision.EpisodeRecord;
import dev.voidcraft.model.collision.MechanicalMaterialProfile;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;

/**
 * A transmitted load is distinct from intruder overlap. Only a committed removal can load its
 * backing and lateral neighbours. Air, denied cells and intact barriers have no successors.
 * The queue and the force direction stay on the original hull through rebound and revision changes.
 */
final class StructuralFront {
    private static final int READS = 64;
    private static final int PAGE = 16;
    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
    private final ContactPatch origin;
    private final double force;
    private final long allowance;
    private boolean initial = true;
    private final ArrayDeque<BlockCell> waiting = new ArrayDeque<>();
    private final ArrayDeque<BlockCell> ready = new ArrayDeque<>();
    private final HashMap<BlockCell, Integer> queued = new HashMap<>();
    private final List<BlockCell> page = new ArrayList<>();
    private ContactCrushView.Revision publication;
    private boolean opening;
    private final HashMap<BlockCell, ContactPatch.Column> direct = new HashMap<>();
    private double surveyedArea;
    private double pressure;

    StructuralFront(ContactPatch patch, double force, long allowance) {
        this(patch, force, allowance, List.of());
    }

    /** Keep first-contact columns ahead of every successor, including neighbours of the first page. */
    StructuralFront(ContactPatch patch, double force, long allowance, List<ContactPatch.Column> deferred) {
        if (!deferred.isEmpty()) {
            opening = true;
            pressure = patch.pressurePa();
            for (var column : deferred) {
                var cell = column.exterior();
                if (queued.putIfAbsent(cell, 0) == null) {
                    ready.addLast(cell);
                    direct.put(cell, column);
                }
            }
        }
        this.allowance = allowance;
        origin = patch;
        this.force = force;
    }

    static StructuralFront restore(EpisodeRecord episode, boolean sideA, CrushProgress.Side saved) {
        var front = new StructuralFront(new ContactPatch(episode, sideA, saved), saved.force(),
                episode.progress().orElseThrow().allowance());
        front.initial = false;
        front.opening = saved.opening();
        front.pressure = saved.pressure();
        for (var candidate : saved.waiting()) {
            front.queued.put(candidate.cell(), candidate.faces());
            if (front.ready.size() < saved.layer()) { front.ready.add(candidate.cell()); }
            else { front.waiting.add(candidate.cell()); }
        }
        return front;
    }

    long allowance() { return allowance; }

    boolean bound(EpisodeRecord record, boolean sideA) {
        return origin.target().equals(sideA ? record.a() : record.b().orElseThrow())
                && origin.source().otherShip().equals(sideA ? record.b() : Optional.of(record.a()));
    }

    /** This page did not yield. Other branches of the same wave may still be crushable. */
    boolean stopPage() {
        initial = false;
        page.forEach(queued::remove);
        page.clear();
        return pending();
    }

    static Optional<CrushProgress.Side> save(StructuralFront front) {
        if (front == null || !front.pending()) { return Optional.empty(); }
        var p = front.origin;
        var cells = new ArrayList<>(front.page);
        if (front.initial) {
            for (var col : p.columns()) { cells.add(col.exterior()); }
        }
        cells.addAll(front.ready);
        int current = cells.size();
        cells.addAll(front.waiting);
        var pending = cells.stream().map(c -> new CrushProgress.Candidate(c, front.queued.getOrDefault(c, 0)))
                .toList();
        return Optional.of(new CrushProgress.Side(p.ordinal(), p.frame().rotation(), p.frameVersion(),
                p.source().responsibility(), p.localCentroid(), p.areaSquareMetres(), p.closingSpeed(),
                front.force, current, front.initial ? p.pressurePa() : front.pressure,
                front.initial || front.opening && current > 0, pending));
    }

    boolean pending() { return initial || !waiting.isEmpty() || !ready.isEmpty() || !page.isEmpty(); }

    private void enqueue(BlockCell cell, int mask) {
        Integer previous = queued.putIfAbsent(cell, mask);
        if (previous == null) { waiting.addLast(cell); }
        else if (previous != 0) { queued.put(cell, previous | mask); }
    }

    /** Reserve enough checkpoint space before changing a hull. One removal can enqueue six neighbours. */
    boolean fits(ContactDamagePlan plan) {
        return plan == null || queued.size() + plan.patch().columns().size()
                + FACES.length * plan.changes().size() <= CrushProgress.Side.MAX_WAITING;
    }

    /** Called after, and only after, the coordinator confirms this side's receipt. */
    void committed(ContactDamagePlan plan) {
        initial = false;
        page.forEach(queued::remove);
        var changed = new HashSet<BlockCell>();
        for (var change : plan.changes()) { changed.add(change.integrity().cell()); }
        // A split can buy only part of a page. Do not forget cells which have not been paid for.
        if (plan.truncated() || plan.stop() == ContactDamagePlan.Stop.WORK_EXHAUSTED
                || plan.stop() == ContactDamagePlan.Stop.LAYER_BOUNDARY) {
            for (var column : plan.patch().columns()) {
                if (!changed.contains(column.exterior())) {
                    enqueue(column.exterior(), 0);
                }
            }
        }
        page.clear();
        for (var change : plan.changes()) {
            var cell = change.integrity().cell();
            if (change.block().isPresent()) { publication = plan.revision(); }
            if (change.block().orElse(null) instanceof BlockMutation.RemoveBlock) {
                int outgoing = faces(change.expected().shape());
                for (int i = 0; i < FACES.length; i++) {
                    if ((outgoing & (1 << i)) == 0) { continue; }
                    var face = FACES[i];
                    var next = cell.offset(face[0], face[1], face[2]);
                    if (connected(cell, next) && !changed.contains(next)) { enqueue(next, 1 << (i ^ 1)); }
                }
            } else {
                // Surviving integrity or a remnant must be paid before the load travels through it.
                enqueue(cell, 0);
            }
        }
    }

    private boolean connected(BlockCell cell, BlockCell next) {
        ModelVector step = next.cornerInModel().minus(cell.cornerInModel());
        ModelVector inward = origin.inwardNormal();
        if (step.dot(inward) < -0.5) { return false; }
        var offset = next.cornerInModel().plus(new ModelVector(.5, .5, .5)).minus(origin.localCentroid());
        double depth = offset.dot(inward);
        // A 1:1 load spread through connected backing. A protrusion cannot tear an entire flat
        // surface sideways at depth zero. The first footprint supplies the initial radius.
        double radius = Math.sqrt(origin.areaSquareMetres() / Math.PI) + Math.max(0, depth);
        return depth >= -0.5 && depth <= ContactPatch.MAX_DEPTH_METRES
                && offset.dot(offset) - depth * depth <= radius * radius;
    }

    record Ready(ContactPatch patch, ContactCrushView.Revision revision) { }

    /** Null with pending work is a pause, not a physical exit. Retain the page through rollbacks. */
    Ready read(ContactCrushView view, TickStamp tick, int cap, double residualFraction) {
        var current = view.revision(origin.target());
        if (!current.isAvailable()) { return null; }
        var revision = current.orElseThrow();
        if (initial) { return new Ready(origin, revision); }
        if (publication != null) {
            if (revision.lifetime() == publication.lifetime() && revision.structure() <= publication.structure()) {
                return null;
            }
            publication = null;
        }
        // Survey the complete logical layer in bounded batches. Pressure must not increase just
        // because a candidate was on the last page or because the previous candidates were air.
        int reads = 0;
        if (ready.isEmpty() && page.isEmpty()) {
            opening = false;
            direct.clear();
            pressure = 0;
        }
        if (pressure == 0) {
            while (!waiting.isEmpty() && reads++ < READS - PAGE) {
                var cell = waiting.getFirst();
                var read = view.sample(origin.target(), revision, cell, tick);
                if (!read.isAvailable()) { return null; }
                var column = column(read.orElseThrow(), cell);
                waiting.removeFirst();
                if (column == null) {
                    queued.remove(cell);
                } else {
                    ready.addLast(cell);
                    surveyedArea += column.areaSquareMetres();
                }
            }
            if (!waiting.isEmpty() || ready.isEmpty()) { return null; }
            pressure = Math.min(2.0 * MechanicalMaterialProfile.MAX_YIELD_PA,
                    force * Math.sqrt(residualFraction) / surveyedArea);
            surveyedArea = 0;
        }
        List<ContactPatch.Column> columns = new ArrayList<>();
        for (int i = 0; i < Math.min(cap, PAGE) && reads++ < READS;) {
            if (i == page.size()) {
                if (ready.isEmpty()) { break; }
                page.add(ready.removeFirst());
            }
            BlockCell cell = page.get(i);
            var read = view.sample(origin.target(), revision, cell, tick);
            if (!read.isAvailable()) { return null; }
            var column = column(read.orElseThrow(), cell);
            if (column == null) {
                queued.remove(page.remove(i));
            } else {
                columns.add(column);
                i++;
            }
        }
        if (columns.isEmpty()) { return null; }
        return new Ready(new ContactPatch(origin, columns, pressure, opening), revision);
    }

    private static int faces(List<BlockCollisionBox> shape) {
        int mask = 0;
        for (var b : shape) { mask |= faces(b); }
        return mask;
    }

    private static int faces(BlockCollisionBox box) {
        return (box.maxX() == 1 ? 1 : 0) | (box.minX() == 0 ? 2 : 0)
                | (box.maxY() == 1 ? 4 : 0) | (box.minY() == 0 ? 8 : 0)
                | (box.maxZ() == 1 ? 16 : 0) | (box.minZ() == 0 ? 32 : 0);
    }

    private ContactPatch.Column column(ContactCrushView.Cell data, BlockCell cell) {
        var shape = data.material().shape();
        if (data.protectedCell() || !data.surface().occupied() || !data.material().contact() || shape.isEmpty()) {
            return null;
        }
        if (opening) {
            if (data.surface() != dev.voidcraft.domain.surface.SurfaceCellState.EXTERIOR) { return null; }
            var measured = direct.get(cell);
            if (measured != null) { return measured; }
        }
        int mask = queued.getOrDefault(cell, 0);
        // Use the largest contiguous bearing face. Break ties geometrically, never by shape enumeration.
        BlockCollisionBox box = null;
        double area = 0;
        var n = origin.inwardNormal();
        for (var b : shape) {
            if (mask != 0 && (faces(b) & mask) == 0) { continue; }
            double x = b.maxX() - b.minX();
            double y = b.maxY() - b.minY();
            double z = b.maxZ() - b.minZ();
            double projected = Math.abs(n.x()) * y * z + Math.abs(n.y()) * x * z + Math.abs(n.z()) * x * y;
            if (projected > area || projected == area && box != null && ORDER.compare(b, box) < 0) {
                area = projected;
                box = b;
            }
        }
        if (box == null) { return null; }
        var middle = cell.cornerInModel().plus(new ModelVector((box.minX() + box.maxX()) / 2,
                (box.minY() + box.maxY()) / 2, (box.minZ() + box.maxZ()) / 2));
        return new ContactPatch.Column(cell, origin.frame().toWorld(middle), area, 1, origin.firstFraction());
    }

    private static final java.util.Comparator<BlockCollisionBox> ORDER = java.util.Comparator
            .comparingDouble(BlockCollisionBox::minX).thenComparingDouble(BlockCollisionBox::minY)
            .thenComparingDouble(BlockCollisionBox::minZ).thenComparingDouble(BlockCollisionBox::maxX)
            .thenComparingDouble(BlockCollisionBox::maxY).thenComparingDouble(BlockCollisionBox::maxZ);
}
