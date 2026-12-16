package dev.voidcraft.domain.collision;

import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.collision.CrushProgress;
import dev.voidcraft.model.collision.EpisodeRecord;
import dev.voidcraft.model.collision.MechanicalMaterialProfile;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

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
    private final Set<BlockCell> visited = new HashSet<>();
    private final List<BlockCell> page = new ArrayList<>();
    private ContactCrushView.Revision publication;
    private int layerRemaining;

    StructuralFront(ContactPatch patch, double force, long allowance) {
        this.allowance = allowance;
        origin = patch;
        this.force = force;
        for (var column : patch.columns()) { visited.add(column.exterior()); }
    }

    static StructuralFront restore(EpisodeRecord episode, boolean sideA, CrushProgress.Side saved) {
        var front = new StructuralFront(new ContactPatch(episode, sideA, saved), saved.force(),
                episode.progress().orElseThrow().allowance());
        front.initial = false;
        front.waiting.addAll(saved.waiting());
        front.visited.addAll(saved.waiting());
        front.layerRemaining = saved.layer();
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
        int current = cells.size() + front.layerRemaining;
        cells.addAll(front.waiting);
        return Optional.of(new CrushProgress.Side(p.ordinal(), p.frame().rotation(), p.frameVersion(),
                p.source().responsibility(), p.localCentroid(), p.areaSquareMetres(), p.closingSpeed(),
                front.force, current, cells));
    }

    boolean pending() { return initial || !waiting.isEmpty() || !page.isEmpty(); }

    /** Called after, and only after, the coordinator confirms this side's receipt. */
    void committed(ContactDamagePlan plan) {
        initial = false;
        var changed = new HashSet<BlockCell>();
        for (var change : plan.changes()) { changed.add(change.integrity().cell()); }
        // A split can buy only part of a page. Do not forget cells which have not been paid for.
        if (plan.truncated() || plan.stop() == ContactDamagePlan.Stop.WORK_EXHAUSTED) {
            for (var column : plan.patch().columns()) {
                if (!changed.contains(column.exterior())) {
                    waiting.addFirst(column.exterior());
                    layerRemaining++;
                }
            }
        }
        page.clear();
        for (var change : plan.changes()) {
            var cell = change.integrity().cell();
            if (change.block().isPresent()) { publication = plan.revision(); }
            if (change.block().orElse(null) instanceof BlockMutation.RemoveBlock) {
                for (int[] face : FACES) {
                    var next = cell.offset(face[0], face[1], face[2]);
                    if (connected(cell, next) && visited.add(next)) { waiting.addLast(next); }
                }
            } else {
                // Surviving integrity or a remnant must be paid before the load travels through it.
                waiting.addFirst(cell);
                layerRemaining++;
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
        if (layerRemaining == 0 && page.isEmpty()) { layerRemaining = waiting.size(); }
        int limit = Math.min(cap, PAGE);
        List<ContactPatch.Column> columns = new ArrayList<>();
        int reads = 0;
        for (int i = 0; i < limit && reads++ < READS;) {
            if (i == page.size()) {
                if (layerRemaining == 0) { break; }
                page.add(waiting.removeFirst());
                layerRemaining--;
            }
            BlockCell cell = page.get(i);
            var read = view.sample(origin.target(), revision, cell, tick);
            if (!read.isAvailable()) { return null; }
            var data = read.orElseThrow();
            if (data.protectedCell() || !data.surface().occupied() || !data.material().contact()
                    || data.material().shape().isEmpty()) {
                page.remove(i);
                continue;
            }
            var box = data.material().shape().get(0);
            var middle = cell.cornerInModel().plus(new ModelVector((box.minX() + box.maxX()) / 2,
                    (box.minY() + box.maxY()) / 2, (box.minZ() + box.maxZ()) / 2));
            double x = box.maxX() - box.minX();
            double y = box.maxY() - box.minY();
            double z = box.maxZ() - box.minZ();
            var n = origin.inwardNormal();
            double area = Math.abs(n.x()) * y * z + Math.abs(n.y()) * x * z + Math.abs(n.z()) * x * y;
            columns.add(new ContactPatch.Column(cell, origin.frame().toWorld(middle), area, 1, origin.firstFraction()));
            i++;
        }
        if (columns.isEmpty()) { return null; }
        double area = columns.stream().mapToDouble(ContactPatch.Column::areaSquareMetres).sum();
        double pressure = Math.min(2.0 * MechanicalMaterialProfile.MAX_YIELD_PA,
                force * Math.sqrt(residualFraction) / (area + layerRemaining));
        return new Ready(new ContactPatch(origin, columns, pressure), revision);
    }
}
