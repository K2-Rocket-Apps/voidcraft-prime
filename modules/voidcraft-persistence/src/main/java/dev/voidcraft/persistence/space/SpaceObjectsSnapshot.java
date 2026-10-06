package dev.voidcraft.persistence.space;

import dev.voidcraft.model.space.SectorLayout;
import java.util.Objects;

/**
 * What {@code space-objects.dat} holds in schema 1: the lattice, the world's space seed and the
 * placement generation the world is pinned to (ADR-0108 D2, D8).
 *
 * <p>The seed and generation are what make procedural identity stable: every procedural object is a
 * pure function of them, so they are written once, when a world first runs content, and never
 * recomputed. Later schemas append object state after these fields.
 *
 * @param layoutSpanMetres the span of the sector lattice this world runs
 * @param layoutMaxIndexMagnitude the lattice's largest sector index magnitude
 * @param spaceSeed the world's pinned space seed
 * @param generation the placement generation the world is pinned to; an unimplemented one is still
 *     recorded faithfully, and the server reports it rather than guessing
 */
public record SpaceObjectsSnapshot(
        long layoutSpanMetres, int layoutMaxIndexMagnitude, long spaceSeed, int generation) {

    public SpaceObjectsSnapshot {
        if (layoutSpanMetres < 1 || layoutMaxIndexMagnitude < 0) {
            throw new IllegalArgumentException("layout " + layoutSpanMetres + " m / " + layoutMaxIndexMagnitude
                    + " is not a lattice");
        }
        if (generation < 1) {
            throw new IllegalArgumentException("a pinned generation is at least 1, got " + generation);
        }
    }

    /**
     * @param layout the layout the world runs
     * @param spaceSeed the pinned space seed
     * @param generation the pinned placement generation, at least 1
     * @return the snapshot
     */
    public static SpaceObjectsSnapshot of(SectorLayout layout, long spaceSeed, int generation) {
        Objects.requireNonNull(layout, "layout");
        return new SpaceObjectsSnapshot(layout.spanMetres(), layout.maxIndexMagnitude(), spaceSeed, generation);
    }

    /**
     * Refuse a snapshot written under a different lattice, on the same principle as
     * {@link SpaceSnapshot#requireLayout}: the cell and sector arithmetic that placed every object
     * would mean something else under another one.
     *
     * @param layout the layout the server is running
     * @throws UnsupportedSpaceSchemaException when the file was written under another lattice
     */
    public void requireLayout(SectorLayout layout) {
        Objects.requireNonNull(layout, "layout");
        if (layout.spanMetres() != layoutSpanMetres || layout.maxIndexMagnitude() != layoutMaxIndexMagnitude) {
            throw new UnsupportedSpaceSchemaException("space objects were pinned under a " + layoutSpanMetres
                    + " m / " + layoutMaxIndexMagnitude + " lattice, but this server runs " + layout.spanMetres()
                    + " m / " + layout.maxIndexMagnitude());
        }
    }
}
