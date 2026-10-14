package dev.voidcraft.client.seat.holo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.systems.CrewStatusProjection;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.Arrays;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * ADR-0127 Amendment 3: a bystander's own-ship glass is drawn from the crew status alone, with none of the
 * occupant's own feeds (no pips, no banks).
 */
class CrewStatusOwnShipTest {

    @Test
    void theGlassIsTheStatusAndNothingOfTheOccupants() {
        CrewStatusProjection status = new CrewStatusProjection(Arrays.stream(ShieldRegion.values())
                .map(region -> new CrewStatusProjection.Face(region, region != ShieldRegion.PORT, true,
                        region == ShieldRegion.FORWARD, region == ShieldRegion.FORWARD ? 0 : 750)).toList(),
                Optional.of(new CrewStatusProjection.Power(800, 1000, 900, 800, 500)), 1, 2, 640, 3, 7, 2);
        SeatHudModel.OwnShip own = SeatHudModel.ownShip(status);
        assertEquals(6, own.faces().size());
        assertTrue(own.faces().get(ShieldRegion.FORWARD.ordinal()).collapsed());
        assertEquals(800, own.power().orElseThrow().servedWatts());
        assertEquals(new SeatHudModel.Plant(1, 2, 640), own.plant().orElseThrow());
        assertEquals(new SeatHudModel.Hull(3, 7, 2), own.hull().orElseThrow());
        assertTrue(own.pips().isEmpty(), "the occupant's pips are theirs");
        assertTrue(own.banks().isEmpty(), "the occupant's banks are theirs");
        assertTrue(own.fed(), "the glass reads the status, not NO FEED (the review found it reading NO FEED)");
    }

    @Test
    void withNoFeedTheGlassSaysSo() {
        SeatHudModel.OwnShip none = SeatHudModel.ownShip(Optional.empty(), Optional.empty(),
                java.util.OptionalInt.empty(), word -> new SeatHudModel.Pips(0, 0, 0));
        org.junit.jupiter.api.Assertions.assertFalse(none.fed());
    }
}
