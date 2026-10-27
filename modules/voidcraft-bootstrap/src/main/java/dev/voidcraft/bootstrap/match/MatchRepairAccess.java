package dev.voidcraft.bootstrap.match;

import dev.voidcraft.domain.match.MatchSideRegistry;
import dev.voidcraft.domain.repair.RepairAccessPort;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;

/**
 * Who may repair a match ship (Issue #316, ADR-0143 D5): her own crew, by crew membership, never by operator level.
 *
 * <p>Outside a match nothing changes: a ship no match holds is judged by the shipped operator rule, exactly as before.
 * On a match ship the crew rule answers instead: her crew are judged by the crew port, which keeps the tool, reach and
 * protection checks but asks for neither operator level 2 nor a build-capable game mode (a participant is in Adventure,
 * ADR-0120 D8); anyone else, enemy or bystander, is refused as {@link RepairFaultCode#ACTOR_UNAUTHORIZED}.
 */
public final class MatchRepairAccess {

    private MatchRepairAccess() {
    }

    /**
     * @param sides the match's sides and crew
     * @param crew the checks for a match ship's own crew
     * @param outsideMatch the shipped rule for every ship no match holds
     * @return the combined port
     */
    public static RepairAccessPort of(MatchSideRegistry sides, RepairAccessPort crew, RepairAccessPort outsideMatch) {
        Objects.requireNonNull(sides, "sides");
        Objects.requireNonNull(crew, "crew");
        Objects.requireNonNull(outsideMatch, "outsideMatch");
        return (action, task) -> {
            ShipKey ship = task.ship().ship();
            if (sides.sideOf(ship).isEmpty()) {
                return outsideMatch.validate(action, task);
            }
            return crewOf(sides, action.actor(), ship) ? crew.validate(action, task)
                    : Optional.of(RepairFaultCode.ACTOR_UNAUTHORIZED);
        };
    }

    private static boolean crewOf(MatchSideRegistry sides, ActorKey actor, ShipKey ship) {
        return sides.crewShipOf(actor).filter(ship::equals).isPresent();
    }
}
