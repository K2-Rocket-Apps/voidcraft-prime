package dev.voidcraft.domain.targeting;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/**
 * The subsystem half of a target solution: which physical component, and how much to trust it.
 *
 * <p>The component identity is here because this object never leaves the server. Weapons resolve a
 * subsystem against the target's own registry; a client holds only the opaque index it was
 * disclosed, and the server does the join.
 *
 * <p>{@link #ageTicks} is the honest half of the contract, and it is the age of the <em>analysis</em>
 * rather than a comparison against the target's live state. That distinction is the whole of it.
 * Comparing the discovered revision against the component's current one is the obvious way to
 * decide whether a scan is out of date, and it is a live per-component feed: an observer who holds
 * a stale analysis can poll it, learn the moment a specific component is repaired or destroyed, and
 * do so without rescanning and without the reading ever decaying. {@code SUBSYSTEM_HEALTH} is
 * analysis-tier and role-gated precisely so that is earned and perishable.
 *
 * <p>So the solution never reads the live registry. It says how old the analysis behind it is,
 * which is a fact about the observer's own knowledge, and pays for the age in quality. A weapon
 * aimed at a component that has since been destroyed simply misses, which is the correct outcome
 * and discloses nothing in advance.
 *
 * @param index the index the observer was disclosed, non-negative
 * @param component the target's component, never disclosed
 * @param revision the revision the scan found it at, never disclosed
 * @param subsystemClass what the scan called it
 * @param cell the ship-local cell the scan found it in
 * @param ageTicks how long ago the analysis that resolved it was taken, non-negative
 * @param surveyVersion the seat's supplementary page number, zero for the primary analysis
 */
public record SubsystemAimPoint(
        int index,
        ComponentKey component,
        ComponentRevision revision,
        SubsystemClass subsystemClass,
        BlockCell cell,
        int ageTicks,
        int surveyVersion) {

    public SubsystemAimPoint(int index, ComponentKey component, ComponentRevision revision,
            SubsystemClass subsystemClass, BlockCell cell, int ageTicks) {
        this(index, component, revision, subsystemClass, cell, ageTicks, 0);
    }

    public SubsystemAimPoint {
        Objects.requireNonNull(component, "component");
        Objects.requireNonNull(revision, "revision");
        Objects.requireNonNull(subsystemClass, "subsystemClass");
        Objects.requireNonNull(cell, "cell");
        if (surveyVersion < 0 || surveyVersion > 1023 || surveyVersion != 0 && (index < 16 || index >= 144)) {
            throw new IllegalArgumentException("invalid survey slot");
        }
        if (index < 0) {
            throw new IllegalArgumentException("subsystem index must not be negative, got " + index);
        }
        if (ageTicks < 0) {
            throw new IllegalArgumentException("age must not be negative, got " + ageTicks);
        }
    }

    /**
     * Whether the analysis behind this aim point is older than a configured freshness window.
     *
     * @param freshTicks how long an analysis stays fresh, positive
     * @return true when the analysis is past that window
     */
    public boolean stale(int freshTicks) {
        if (freshTicks < 1) {
            throw new IllegalArgumentException("freshness window must be positive, got " + freshTicks);
        }
        return ageTicks >= freshTicks;
    }
}
