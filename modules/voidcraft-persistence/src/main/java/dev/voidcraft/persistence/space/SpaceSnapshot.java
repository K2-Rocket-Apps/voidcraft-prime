package dev.voidcraft.persistence.space;

import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.SpaceTransition;
import java.util.List;
import java.util.Objects;

/**
 * Everything ADR-0025 persists: the celestial registry and the transitions that were in flight.
 *
 * <p>The two travel together because recovery needs both. A transition names sectors, and a
 * sector only means something against the layout the registry was written under; splitting them
 * into two files would make a half-restored pair possible.
 *
 * <p><b>The layout fields are checked, not just carried.</b> {@link #requireLayout} is what makes
 * the sentence above true rather than decorative: a review found both fields written, read back,
 * and compared to nothing, so a world whose span or lattice size changed would have loaded its
 * anchor sectors and in-flight transitions under a lattice where they mean somewhere else.
 *
 * <p>Ship residency is deliberately <b>not</b> here. Where a hull is comes from the hull, through
 * the Ship API, on the tick it loads — persisting a second copy would create a second truth that
 * could disagree with the first. What must survive a restart is only what the world cannot
 * re-derive: the registry's content, and the fact that a move was half-finished.
 *
 * @param layoutSpanMetres the sector span the sectors in this file were computed under
 * @param layoutMaxIndexMagnitude the lattice size those sectors were valid in
 * @param systems the registered systems
 * @param bodies the registered bodies, in registration order
 * @param transitions the transitions that had not reached a terminal stage
 */
public record SpaceSnapshot(
        long layoutSpanMetres,
        int layoutMaxIndexMagnitude,
        List<SystemDescriptor> systems,
        List<CelestialBody> bodies,
        List<SpaceTransition> transitions) {

    public SpaceSnapshot {
        systems = List.copyOf(Objects.requireNonNull(systems, "systems"));
        bodies = List.copyOf(Objects.requireNonNull(bodies, "bodies"));
        transitions = List.copyOf(Objects.requireNonNull(transitions, "transitions"));
        if (layoutSpanMetres <= 0) {
            throw new IllegalArgumentException(
                    "layoutSpanMetres must be positive, got " + layoutSpanMetres);
        }
        if (layoutMaxIndexMagnitude < 0) {
            throw new IllegalArgumentException(
                    "layoutMaxIndexMagnitude must not be negative, got "
                            + layoutMaxIndexMagnitude);
        }
    }

    /**
     * A snapshot describing a registry under one layout.
     *
     * @param layout the layout the sectors in this snapshot were computed under
     * @param systems the registered systems
     * @param bodies the registered bodies, quarantined ones included
     * @param transitions the transitions that had not reached a terminal stage
     * @return the snapshot
     */
    public static SpaceSnapshot of(
            SectorLayout layout,
            List<SystemDescriptor> systems,
            List<CelestialBody> bodies,
            List<SpaceTransition> transitions) {
        Objects.requireNonNull(layout, "layout");
        return new SpaceSnapshot(
                layout.spanMetres(), layout.maxIndexMagnitude(), systems, bodies, transitions);
    }

    /**
     * Refuse a snapshot whose sectors were computed under a different lattice.
     *
     * <p>Refuse rather than migrate, on ADR-0008 D7's principle: a mismatch is an operator running
     * a different configuration against an existing world, and every sector index in the file —
     * every system anchor, every transition endpoint — silently denotes a different volume of
     * space under the new one. Guessing which reinterpretation was intended is not something a
     * loader can do.
     *
     * @param layout the layout the server is running
     * @throws UnsupportedSpaceSchemaException when the snapshot was written under another lattice
     */
    public void requireLayout(SectorLayout layout) {
        Objects.requireNonNull(layout, "layout");
        if (layout.spanMetres() != layoutSpanMetres
                || layout.maxIndexMagnitude() != layoutMaxIndexMagnitude) {
            throw new UnsupportedSpaceSchemaException(
                    "space data was written under a " + layoutSpanMetres + " m / "
                            + layoutMaxIndexMagnitude + " lattice, but this server runs "
                            + layout.spanMetres() + " m / " + layout.maxIndexMagnitude());
        }
    }
}
