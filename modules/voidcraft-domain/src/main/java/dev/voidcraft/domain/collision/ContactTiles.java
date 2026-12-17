package dev.voidcraft.domain.collision;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/** Disjoint full-cell pieces of a single bearing layer, in the opposing body's grid. */
final class ContactTiles {
    private final ShipFrame first;
    private final ShipFrame compressed;
    private final ShipFrame other;
    private final ModelVector inward;
    private final BlockCell anchor;
    private final double fraction;
    private final Function<BlockCell, Optional<CollisionMaterialPort.Sample>> sample;
    private final int axis;
    private final ModelVector half;

    ContactTiles(ShipFrame first, ShipFrame compressed, ShipFrame other, ModelVector inward,
            BlockCell anchor, double fraction, Function<BlockCell, Optional<CollisionMaterialPort.Sample>> sample) {
        this.first = first;
        this.compressed = compressed;
        this.other = other;
        this.inward = inward;
        this.anchor = anchor;
        this.fraction = fraction;
        this.sample = sample;
        axis = dominant(other.toModel(first.toWorld(inward)));
        var x = other.toModel(first.toWorld(new ModelVector(1, 0, 0)));
        var y = other.toModel(first.toWorld(new ModelVector(0, 1, 0)));
        var z = other.toModel(first.toWorld(new ModelVector(0, 0, 1)));
        half = new ModelVector(Math.abs(x.x()) + Math.abs(y.x()) + Math.abs(z.x()),
                Math.abs(x.y()) + Math.abs(y.y()) + Math.abs(z.y()),
                Math.abs(x.z()) + Math.abs(y.z()) + Math.abs(z.z())).scaled(.5);
    }

    // Clip all pieces at one instant. Never draw support from a deeper layer across empty space.
    List<ContactPatch.Column> measure(BlockCell cell, ModelPoint plane) {
        var cut = ContactFootprint.section(first, new ContactFootprint.Shape(compressed, cell,
                BlockCollisionBox.FULL_CELL), new ContactFootprint.Shape(other, anchor, BlockCollisionBox.FULL_CELL),
                plane, inward);
        if (cut.isEmpty()) { return List.of(); }
        var section = cut.get();
        var centre = other.toModel(section.hull().frame().toWorld(cell.centreInModel()));
        var grid = new BlockCell((int) Math.floor(centre.x()), (int) Math.floor(centre.y()),
                (int) Math.floor(centre.z()));
        var base = switch (axis) {
            case 0 -> new BlockCell(anchor.x(), grid.y(), grid.z());
            case 1 -> new BlockCell(grid.x(), anchor.y(), grid.z());
            default -> new BlockCell(grid.x(), grid.y(), anchor.z());
        };
        var parts = new ArrayList<ContactPatch.Column>();
        // Even a rotated unit cube fits within sqrt(3)/2 metres of its centre in every axis.
        for (int a = -1; a <= 1; a++) {
            for (int b = -1; b <= 1; b++) {
                var tile = lateral(base, axis, a, b);
                if (tile.x() >= centre.x() + half.x() || tile.x() + 1.0 <= centre.x() - half.x()
                        || tile.y() >= centre.y() + half.y() || tile.y() + 1.0 <= centre.y() - half.y()
                        || tile.z() >= centre.z() + half.z() || tile.z() + 1.0 <= centre.z() - half.z()) {
                    continue;
                }
                var shape = new ContactFootprint.Shape(other, tile, BlockCollisionBox.FULL_CELL);
                var part = section.clip(first, shape, plane, inward, fraction);
                if (part.isEmpty()) { continue; }
                var read = sample.apply(tile);
                if (read.isEmpty() || !read.get().contact()) { continue; }
                if (!full(read.get())) { return List.of(); }
                parts.add(part.get());
            }
        }
        return List.copyOf(parts);
    }

    // One hull cell can be charged only once. Preserve area, volume and first moment.
    static ContactPatch.Column combine(List<ContactPatch.Column> parts) {
        var firstPart = parts.get(0);
        if (parts.size() == 1) { return firstPart; }
        double area = 0;
        double volume = 0;
        var offset = WorldVector.ZERO;
        for (var part : parts) {
            double weight = part.areaSquareMetres();
            area += weight;
            volume += weight * part.depthMetres();
            offset = offset.plus(part.centroid().minus(firstPart.centroid()).scaled(weight));
        }
        var at = firstPart.centroid().plus(offset.scaled(1 / area));
        return new ContactPatch.Column(firstPart.exterior(), at, area, volume / area, firstPart.firstFraction());
    }

    static boolean full(CollisionMaterialPort.Sample sample) {
        return sample.contact() && sample.shape().size() == 1
                && sample.shape().get(0).equals(BlockCollisionBox.FULL_CELL);
    }

    private static int dominant(ModelVector v) {
        double x = Math.abs(v.x());
        double y = Math.abs(v.y());
        double z = Math.abs(v.z());
        return x >= y && x >= z ? 0 : y >= z ? 1 : 2;
    }

    private static BlockCell lateral(BlockCell cell, int axis, int a, int b) {
        return switch (axis) {
            case 0 -> cell.offset(0, a, b);
            case 1 -> cell.offset(a, 0, b);
            default -> cell.offset(a, b, 0);
        };
    }
}
