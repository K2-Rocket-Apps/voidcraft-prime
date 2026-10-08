package dev.voidcraft.model.crew;

import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationId;
import java.util.Objects;

/**
 * One request an actor makes of the ship (ADR-0112 D5).
 *
 * <p>The whole vocabulary is the two doors a player has. There is deliberately no variant that names a power
 * network, a compartment, a hit point or a shield face: an action that could would be a mutation path the
 * human crew does not have.
 */
public sealed interface CrewAction {

    /** @return a short description, for diagnostics */
    String describe();

    /**
     * Submit a station command from a seat at one console.
     *
     * @param station the console to sit at
     * @param kind the command kind
     * @param target what it is aimed at
     * @param payload its arguments
     */
    record IssueCommand(StationId station, StationCommandKind kind, CommandTarget target, CommandPayload payload)
            implements CrewAction {

        public IssueCommand {
            Objects.requireNonNull(station, "station");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(payload, "payload");
        }

        @Override
        public String describe() {
            return kind.id() + " at station#" + station.value();
        }
    }

    /**
     * Begin the server-issued repair work order at one ship-local cell with one tool, through the same access
     * and material gate a player's repair tool goes through.
     *
     * @param cell the ship-local cell
     * @param tool the tool
     */
    record StartRepair(BlockCell cell, RepairToolId tool) implements CrewAction {

        public StartRepair {
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(tool, "tool");
        }

        @Override
        public String describe() {
            return "repair " + cell.x() + "," + cell.y() + "," + cell.z() + " with " + tool;
        }
    }
}
