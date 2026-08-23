package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Locale;

/**
 * The type-owned state of one pressure or blast door: whether it is currently commanded open.
 *
 * <p>A door is the only aperture whose conductance moves, and the Ship API publishes block type
 * and occupancy but not block-state properties, so "is this door open" cannot be read back from
 * the world. It is therefore authoritative component state, mutated only through the registry on
 * the game thread, persisted with its component, and reflected into the cell mirror as
 * {@link dev.voidcraft.model.atmosphere.CellState#DOOR_OPEN} or {@code DOOR_CLOSED}.
 *
 * <p>The bulkhead grading is deliberately not here: it follows the door's <em>block</em> through
 * {@link ProductionSealCatalog}, so a blast door graded by the hull designer cannot be downgraded
 * by a command. Flow rate per kind and any automatic closing policy remain Issue #29's.
 *
 * @param open whether gas currently crosses the door
 */
public record DoorExtension(boolean open) implements ComponentExtension {

    /** Schema version 1: one state byte. */
    public static final int SCHEMA_VERSION = 1;

    /** A freshly placed door: closed, exactly as a freshly placed breaker is closed. */
    public static final DoorExtension CLOSED = new DoorExtension(false);

    @Override
    public ComponentTypeId typeId() {
        return AtmosphereTypes.DOOR;
    }

    @Override
    public int schemaVersion() {
        return SCHEMA_VERSION;
    }

    @Override
    public String diagnosticSummary() {
        return String.format(Locale.ROOT, "door:%s", open ? "open" : "closed");
    }

    /**
     * This door with a different commanded position.
     *
     * @param nextOpen the commanded position
     * @return the updated payload
     */
    public DoorExtension withOpen(boolean nextOpen) {
        return open == nextOpen ? this : new DoorExtension(nextOpen);
    }
}
