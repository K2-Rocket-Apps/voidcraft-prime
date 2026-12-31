package dev.voidcraft.application.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.application.scenario.ScenarioStage.ObserverSnapshot;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** What a stage owes a carried observer who logs out while the run stands, and what it does not. */
class CarriedObserversTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000c0b5");
    private static final ObserverSnapshot SECURED = new ObserverSnapshot(PLAYER,
            new DimensionKey("minecraft", "overworld"), new WorldPoint(0.5, 64.0, 0.5), 0f, 0f, "survival");

    @Test
    void aCarriedObserverWhoComesBackWhileItStandsIsSecuredAgainOnce() {
        CarriedObservers carried = new CarriedObservers();
        carried.leaving(PLAYER, Optional.of(SECURED), true);
        assertEquals(Optional.of(SECURED), carried.joining(PLAYER));
        assertEquals(Optional.empty(), carried.joining(PLAYER), "once");
    }

    @Test
    void oneTheRunLetGoWhileTheyWereAwayIsOwedTheirPlaceInstead() {
        CarriedObservers carried = new CarriedObservers();
        carried.leaving(PLAYER, Optional.of(SECURED), true);
        carried.released(PLAYER);
        assertEquals(Optional.empty(), carried.joining(PLAYER));
    }

    /** A scenario's observer where they stood, and a match's participant (boarded across, never secured). */
    @Test
    void neitherAnObserverNeverCarriedNorAMatchParticipantIsTouched() {
        CarriedObservers carried = new CarriedObservers();
        carried.leaving(PLAYER, Optional.of(SECURED), false);
        assertEquals(Optional.empty(), carried.joining(PLAYER));
        carried.leaving(PLAYER, Optional.empty(), true);
        assertEquals(Optional.empty(), carried.joining(PLAYER));
    }
}
