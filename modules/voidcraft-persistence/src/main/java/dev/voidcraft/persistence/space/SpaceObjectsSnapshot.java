package dev.voidcraft.persistence.space;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.ObjectState;
import dev.voidcraft.model.space.SectorLayout;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * What {@code space-objects.dat} holds (ADR-0109 D2, D8): the lattice, the world's space seed and the
 * placement generation the world is pinned to, and, since schema 2, the state of every object the server has
 * begun to build.
 *
 * <p>The seed and generation are what make procedural identity stable: every procedural object is a
 * pure function of them, so they are written once, when a world first runs content, and never
 * recomputed. The states are keyed by the whole object key, which embeds the generation, so a record for an
 * object of a generation this build lacks is kept faithfully and never applied.
 *
 * <p>The states are held sorted by key, so two snapshots with the same content are equal and write the same
 * bytes whatever order they were assembled in. A snapshot is immutable: it is what the writer takes off the
 * server thread.
 *
 * @param layoutSpanMetres the span of the sector lattice this world runs
 * @param layoutMaxIndexMagnitude the lattice's largest sector index magnitude
 * @param spaceSeed the world's pinned space seed
 * @param generation the placement generation the world is pinned to; an unimplemented one is still
 *     recorded faithfully, and the server reports it rather than guessing
 * @param states the object state records, in key order, at most one per key
 */
public record SpaceObjectsSnapshot(
        long layoutSpanMetres, int layoutMaxIndexMagnitude, long spaceSeed, int generation,
        List<ObjectState> states) {

    public SpaceObjectsSnapshot {
        if (layoutSpanMetres < 1 || layoutMaxIndexMagnitude < 0) {
            throw new IllegalArgumentException("layout " + layoutSpanMetres + " m / " + layoutMaxIndexMagnitude
                    + " is not a lattice");
        }
        if (generation < 1) {
            throw new IllegalArgumentException("a pinned generation is at least 1, got " + generation);
        }
        Objects.requireNonNull(states, "states");
        // Records that arrive already in key order (the state table's snapshot always does) are checked in one
        // pass that allocates nothing and are not copied or sorted again: this runs on the server thread. Any
        // other order is sorted here, so two snapshots of the same content are equal and write the same bytes.
        states = List.copyOf(states);
        if (!strictlyInOrder(states)) {
            List<ObjectState> sorted = new ArrayList<>(states);
            sorted.sort(Comparator.comparing(ObjectState::key, CelestialKey.TEXT_ORDER));
            for (int i = 1; i < sorted.size(); i++) {
                if (CelestialKey.TEXT_ORDER.compare(sorted.get(i - 1).key(), sorted.get(i).key()) == 0) {
                    throw new IllegalArgumentException("two records for one object: " + sorted.get(i).key());
                }
            }
            states = List.copyOf(sorted);
        }
    }

    private static boolean strictlyInOrder(List<ObjectState> states) {
        for (int i = 1; i < states.size(); i++) {
            if (CelestialKey.TEXT_ORDER.compare(states.get(i - 1).key(), states.get(i).key()) >= 0) {
                return false;
            }
        }
        return true;
    }

    /**
     * A pin with no object state, which is what schema 1 held.
     *
     * @param layoutSpanMetres the span of the sector lattice this world runs
     * @param layoutMaxIndexMagnitude the lattice's largest sector index magnitude
     * @param spaceSeed the world's pinned space seed
     * @param generation the placement generation the world is pinned to
     */
    public SpaceObjectsSnapshot(long layoutSpanMetres, int layoutMaxIndexMagnitude, long spaceSeed, int generation) {
        this(layoutSpanMetres, layoutMaxIndexMagnitude, spaceSeed, generation, List.of());
    }

    /**
     * @param layout the layout the world runs
     * @param spaceSeed the pinned space seed
     * @param generation the pinned placement generation, at least 1
     * @return the snapshot, with no object state
     */
    public static SpaceObjectsSnapshot of(SectorLayout layout, long spaceSeed, int generation) {
        Objects.requireNonNull(layout, "layout");
        return new SpaceObjectsSnapshot(layout.spanMetres(), layout.maxIndexMagnitude(), spaceSeed, generation);
    }

    /**
     * @param newStates the object state records to hold instead
     * @return the same pin with those records
     */
    public SpaceObjectsSnapshot withStates(List<ObjectState> newStates) {
        return new SpaceObjectsSnapshot(layoutSpanMetres, layoutMaxIndexMagnitude, spaceSeed, generation, newStates);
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
