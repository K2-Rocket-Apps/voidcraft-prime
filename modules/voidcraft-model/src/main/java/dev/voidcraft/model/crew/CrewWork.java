package dev.voidcraft.model.crew;

import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.atmosphere.DamageControlTaskKind;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import java.util.Objects;
import java.util.Optional;

/**
 * What a crew task asks to be done (ADR-0112 D2).
 *
 * <p>Two shapes, and both are requests to an existing system rather than outcomes. A {@link StationOrder} is a
 * station command exactly as a console would submit it; a {@link DamageControl} is one of the ship's merged
 * damage-control tasks (ADR-0068). Neither carries a way to change ship state: the action an actor takes for
 * either goes through the station pipeline or the physical repair gate, the same two doors a player uses.
 */
public sealed interface CrewWork {

    /** @return a short operator-facing description, for diagnostics */
    String describe();

    /**
     * Submit one station command from a console of the task's role.
     *
     * @param kind the registered command kind
     * @param target what it is aimed at
     * @param payload its arguments
     */
    record StationOrder(StationCommandKind kind, CommandTarget target, CommandPayload payload) implements CrewWork {

        public StationOrder {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(payload, "payload");
        }

        @Override
        public String describe() {
            return kind.id();
        }
    }

    /**
     * One damage-control task, identified by what it is and where.
     *
     * @param kind the damage-control task kind
     * @param cell its ship-local cell
     * @param connection the aperture it concerns, if any
     * @param component the component it concerns, if any
     * @param tool the repair tool its work order names, when it is physical repair work
     */
    record DamageControl(
            DamageControlTaskKind kind,
            BlockCell cell,
            Optional<ConnectionId> connection,
            Optional<ComponentKey> component,
            Optional<RepairToolId> tool) implements CrewWork {

        public DamageControl {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(connection, "connection");
            Objects.requireNonNull(component, "component");
            Objects.requireNonNull(tool, "tool");
        }

        @Override
        public String describe() {
            return kind.name().toLowerCase(java.util.Locale.ROOT) + " at " + cell.x() + "," + cell.y() + ","
                    + cell.z() + tool.map(held -> " with " + held).orElse("");
        }
    }
}
