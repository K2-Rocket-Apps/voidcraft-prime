package dev.voidcraft.domain.shield;

import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** An immutable, dimension-scoped AABB hierarchy of the active ships' visible shield bubbles. */
final class ShieldBubbleBoundsIndex {

    private static final int LEAF_SIZE = 4;

    record Entry(ShipHandle ship, WorldAabb bounds) {
        Entry {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(bounds, "bounds");
        }
    }

    private record Node(WorldAabb bounds, Node left, Node right, List<Entry> entries) {
    }

    private final Map<DimensionKey, Node> roots;

    private ShieldBubbleBoundsIndex(Map<DimensionKey, Node> roots) {
        this.roots = Map.copyOf(roots);
    }

    static ShieldBubbleBoundsIndex of(Collection<Entry> entries) {
        Map<DimensionKey, List<Entry>> grouped = new HashMap<>();
        for (Entry entry : entries) {
            grouped.computeIfAbsent(entry.bounds().dimension(), ignored -> new ArrayList<>()).add(entry);
        }
        Map<DimensionKey, Node> roots = new HashMap<>();
        grouped.forEach((dimension, group) -> roots.put(dimension, build(group)));
        return new ShieldBubbleBoundsIndex(roots);
    }

    List<ShipHandle> intersecting(WorldAabb query) {
        Objects.requireNonNull(query, "query");
        Node root = roots.get(query.dimension());
        if (root == null) {
            return List.of();
        }
        List<ShipHandle> found = new ArrayList<>();
        collect(root, query, found);
        return List.copyOf(found);
    }

    /** The eight transformed box corners conservatively enclose even a rotated ellipsoid. */
    static WorldAabb boundsOf(ShieldBubbleShape bubble, ShipFrame frame) {
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        for (int corner = 0; corner < 8; corner++) {
            WorldPoint point = frame.toWorld(new ModelPoint(
                    bubble.centre().x() + (((corner & 1) == 0) ? -bubble.radii().x() : bubble.radii().x()),
                    bubble.centre().y() + (((corner & 2) == 0) ? -bubble.radii().y() : bubble.radii().y()),
                    bubble.centre().z() + (((corner & 4) == 0) ? -bubble.radii().z() : bubble.radii().z())));
            minX = Math.min(minX, point.x());
            minY = Math.min(minY, point.y());
            minZ = Math.min(minZ, point.z());
            maxX = Math.max(maxX, point.x());
            maxY = Math.max(maxY, point.y());
            maxZ = Math.max(maxZ, point.z());
        }
        return new WorldAabb(frame.dimension(), new WorldPoint(minX, minY, minZ),
                new WorldPoint(maxX, maxY, maxZ));
    }

    private static Node build(List<Entry> entries) {
        WorldAabb bounds = union(entries);
        if (entries.size() <= LEAF_SIZE) {
            return new Node(bounds, null, null, List.copyOf(entries));
        }
        double x = bounds.max().x() - bounds.min().x();
        double y = bounds.max().y() - bounds.min().y();
        double z = bounds.max().z() - bounds.min().z();
        int axis = x >= y && x >= z ? 0 : y >= z ? 1 : 2;
        List<Entry> sorted = new ArrayList<>(entries);
        sorted.sort(Comparator.comparingDouble((Entry entry) -> centre(entry.bounds(), axis))
                .thenComparingLong(entry -> entry.ship().ship().value()));
        int midpoint = sorted.size() / 2;
        return new Node(bounds, build(sorted.subList(0, midpoint)),
                build(sorted.subList(midpoint, sorted.size())), List.of());
    }

    private static WorldAabb union(List<Entry> entries) {
        WorldAabb first = entries.get(0).bounds();
        double minX = first.min().x();
        double minY = first.min().y();
        double minZ = first.min().z();
        double maxX = first.max().x();
        double maxY = first.max().y();
        double maxZ = first.max().z();
        for (int i = 1; i < entries.size(); i++) {
            WorldAabb box = entries.get(i).bounds();
            minX = Math.min(minX, box.min().x());
            minY = Math.min(minY, box.min().y());
            minZ = Math.min(minZ, box.min().z());
            maxX = Math.max(maxX, box.max().x());
            maxY = Math.max(maxY, box.max().y());
            maxZ = Math.max(maxZ, box.max().z());
        }
        return new WorldAabb(first.dimension(), new WorldPoint(minX, minY, minZ),
                new WorldPoint(maxX, maxY, maxZ));
    }

    private static double centre(WorldAabb bounds, int axis) {
        return switch (axis) {
            case 0 -> (bounds.min().x() + bounds.max().x()) * 0.5;
            case 1 -> (bounds.min().y() + bounds.max().y()) * 0.5;
            default -> (bounds.min().z() + bounds.max().z()) * 0.5;
        };
    }

    private static void collect(Node node, WorldAabb query, List<ShipHandle> found) {
        if (!intersects(node.bounds(), query)) {
            return;
        }
        if (node.left() == null) {
            for (Entry entry : node.entries()) {
                if (intersects(entry.bounds(), query)) {
                    found.add(entry.ship());
                }
            }
            return;
        }
        collect(node.left(), query, found);
        collect(node.right(), query, found);
    }

    private static boolean intersects(WorldAabb left, WorldAabb right) {
        return left.max().x() >= right.min().x() && left.min().x() <= right.max().x()
                && left.max().y() >= right.min().y() && left.min().y() <= right.max().y()
                && left.max().z() >= right.min().z() && left.min().z() <= right.max().z();
    }
}
