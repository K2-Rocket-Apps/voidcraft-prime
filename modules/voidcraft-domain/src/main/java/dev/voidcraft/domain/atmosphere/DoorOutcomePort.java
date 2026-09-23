package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.BulkheadOutcome;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.Optional;

/**
 * What the door system last decided about one door cell.
 *
 * <p>The airlock needs this because {@link DoorCommandPort} answers a different question. Its
 * result says whether the P3 intake <em>took</em> the request; whether the door then moved is
 * decided a tick later, in P6, against power, damage and obstruction the intake never looks at. A
 * cycle that only read the intake's answer would report that it was advancing while a destroyed
 * door sat open in front of it — which is exactly the state {@code AirlockStall.DOOR_REFUSED} was
 * named for and could not previously reach.
 */
@FunctionalInterface
public interface DoorOutcomePort {

    /**
     * The last published outcome for the door at one ship-local cell.
     *
     * @param ship the ship
     * @param cell the door cell
     * @return the outcome, or empty when nothing has decided this door yet
     */
    Optional<BulkheadOutcome> lastDoorOutcome(ShipKey ship, BlockCell cell);
}
