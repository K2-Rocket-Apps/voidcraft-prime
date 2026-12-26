package dev.voidcraft.bootstrap.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.bootstrap.warp.WarpBlockers;
import dev.voidcraft.domain.planet.TransferCompatibility;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/** A planet crossing and a warp both move a whole ship. She is given to one of them at a time. */
class WarpAndCrossingTest {

    private static final ShipKey SHIP = new ShipKey(43);
    private static final ShipKey OTHER = new ShipKey(44);
    private static final Predicate<ShipKey> NO = ship -> false;

    @Test
    void aShipWhoseCrossingHasBegunDoesNotEngage() {
        WarpBlockers blockers = new WarpBlockers(NO, NO, NO, SHIP::equals);
        assertEquals(List.of("planet crossing"), blockers.apply(SHIP));
        assertEquals(List.of(), blockers.apply(OTHER));
    }

    @Test
    void theDriveStillAnswersToWhatHeldItBefore() {
        assertEquals(List.of("tractor link", "transport in flight", "cloak engaged"),
                new WarpBlockers(SHIP::equals, SHIP::equals, SHIP::equals, NO).apply(SHIP));
    }

    @Test
    void aShipInWarpBeginsNoCrossing() {
        TransferCompatibility compatibility = new TransferCompatibility();
        PlanetCompatibility.register(compatibility, new PlanetCompatibility.Sources(ship -> Optional.empty(), NO, NO,
                NO, SHIP::equals));
        assertEquals(List.of("warp: her warp drive is engaged"), compatibility.blockers(SHIP));
        assertEquals(List.of(), compatibility.blockers(OTHER));
    }
}
