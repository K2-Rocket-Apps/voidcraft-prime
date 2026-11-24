package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.DoorControlMode;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Locale;
import java.util.Objects;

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
 * by a command. Flow rate per kind remains Issue #29's; Issue #30 owns the automatic policy.
 *
 * @param open whether gas currently crosses the door
 * @param controlMode the durable crew-selected control policy
 */
public record DoorExtension(boolean open, DoorControlMode controlMode, ComponentTypeId typeId)
        implements ComponentExtension {

    /** Schema version 2: one position byte and one control-mode byte. */
    public static final int SCHEMA_VERSION = 2;

    /** A freshly placed door: closed, exactly as a freshly placed breaker is closed. */
    public static final DoorExtension CLOSED =
            new DoorExtension(false, DoorControlMode.MANUAL_CLOSED);

    public static final DoorExtension LEAF_CLOSED =
            new DoorExtension(false, DoorControlMode.MANUAL_CLOSED, AtmosphereTypes.BAY_LEAF);

    public DoorExtension(boolean open, DoorControlMode controlMode) {
        this(open, controlMode, AtmosphereTypes.DOOR);
    }

    public DoorExtension {
        if (!AtmosphereTypes.isAtmosphereType(typeId)) {
            throw new IllegalArgumentException("unexpected aperture type " + typeId);
        }
        Objects.requireNonNull(controlMode, "controlMode");
        if (controlMode == DoorControlMode.MANUAL_OPEN && !open) {
            throw new IllegalArgumentException("manual-open control mode requires an open door");
        }
        if (controlMode == DoorControlMode.MANUAL_CLOSED && open) {
            throw new IllegalArgumentException("manual-closed control mode requires a closed door");
        }
    }

    @Override
    public int schemaVersion() {
        return SCHEMA_VERSION;
    }

    @Override
    public String diagnosticSummary() {
        return String.format(
                Locale.ROOT, "door:%s:%s", open ? "open" : "closed",
                controlMode.name().toLowerCase(Locale.ROOT));
    }

    /**
     * This door with a different commanded position.
     *
     * @param nextOpen the commanded position
     * @return the updated payload
     */
    public DoorExtension withOpen(boolean nextOpen) {
        if (open == nextOpen) {
            return this;
        }
        DoorControlMode nextMode = controlMode == DoorControlMode.AUTOMATIC
                ? DoorControlMode.AUTOMATIC
                : (nextOpen ? DoorControlMode.MANUAL_OPEN : DoorControlMode.MANUAL_CLOSED);
        return new DoorExtension(nextOpen, nextMode, typeId);
    }

    /** Apply a crew control policy, including its immediate manual position. */
    public DoorExtension withControlMode(DoorControlMode nextMode) {
        Objects.requireNonNull(nextMode, "nextMode");
        return switch (nextMode) {
            case MANUAL_OPEN -> new DoorExtension(true, nextMode, typeId);
            case MANUAL_CLOSED -> new DoorExtension(false, nextMode, typeId);
            case AUTOMATIC -> controlMode == nextMode ? this : new DoorExtension(open, nextMode, typeId);
        };
    }
}
