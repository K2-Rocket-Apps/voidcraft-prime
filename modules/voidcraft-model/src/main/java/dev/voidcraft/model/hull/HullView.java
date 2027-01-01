package dev.voidcraft.model.hull;

import java.util.Map;
import java.util.Objects;

/** A single published generation of a hull. Unchanged sections are shared across generations. */
public record HullView(ShipId ship, long number, int incarnation, int hullVersion, int shapeVersion,
        CellBox shapeChanged, Map<Integer, FrozenSection> sections) {

    public HullView {
        Objects.requireNonNull(ship);
        Objects.requireNonNull(shapeChanged);
        if (number <= 0 || number >= ShipNumberBlock.LIMIT || incarnation < 0 || hullVersion < 0 || shapeVersion < 0) {
            throw new IllegalArgumentException("invalid ship identity or version");
        }
        sections = Map.copyOf(sections);
        sections.forEach((key, section) -> {
            if (key != section.number()) {
                throw new IllegalArgumentException("ship section under the wrong number");
            }
        });
    }
}
