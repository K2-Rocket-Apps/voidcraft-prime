package dev.voidcraft.adapter.fabric.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.junit.jupiter.api.Test;

/** What vanilla's hunger and travel statistics are told a player walked, aboard and ashore. */
class CrewTravelTest {

    /** A sprint: 5.6 m/s. */
    private static final double STRIDE = 0.28;
    /** What the server's copy of a player seems to move at 100 m/s with one tick of lag. */
    private static final Vec3 HER_FLIGHT = new Vec3(-5, 0, 0);

    private static Optional<CrewTravel.Deck> deck(long ship, double x, Quaterniond turn) {
        return deck(ship, x, turn, 0);
    }

    private static Optional<CrewTravel.Deck> deck(long ship, double x, Quaterniond turn, long moves) {
        return Optional.of(new CrewTravel.Deck(ship, Optional.of(new Vec3(1_000_000 + x, 64, 1_000_000)), turn,
                moves));
    }

    @Test
    void tenSecondsOfSprintingCountTheSameAtRestAndAtAHundredMetresASecond() {
        CrewTravel aboard = new CrewTravel();
        aboard.walked(deck(7, 0, new Quaterniond()), HER_FLIGHT);
        double walked = 0;
        for (int tick = 1; tick <= 200; tick++) {
            walked += aboard.walked(deck(7, tick * STRIDE, new Quaterniond()), HER_FLIGHT.add(STRIDE, 0, 0))
                    .horizontalDistance();
        }
        assertEquals(200 * STRIDE, walked, 1e-6);
    }

    @Test
    void ashoreNothingChanges() {
        CrewTravel ashore = new CrewTravel();
        for (int tick = 0; tick < 5; tick++) {
            assertEquals(new Vec3(0.28, 0.1, -0.2), ashore.walked(Optional.empty(), new Vec3(0.28, 0.1, -0.2)));
        }
    }

    @Test
    void theDeckAxesAreTurnedIntoTheOnesTheyWalkIn() {
        CrewTravel aboard = new CrewTravel();
        Quaterniond onHerSide = new Quaterniond().rotateZ(Math.toRadians(90));
        aboard.walked(deck(7, 0, onHerSide), HER_FLIGHT);
        Vec3 climbed = aboard.walked(deck(7, STRIDE, onHerSide), HER_FLIGHT);
        assertEquals(0, climbed.horizontalDistance(), 1e-9);
        assertEquals(STRIDE, climbed.y, 1e-9);
    }

    @Test
    void boardingLeavingChangingShipsAndRidingALiftAreNotWalking() {
        CrewTravel travel = new CrewTravel();
        assertEquals(Vec3.ZERO, travel.walked(deck(7, 0, new Quaterniond()), HER_FLIGHT));
        assertEquals(Vec3.ZERO, travel.walked(deck(8, 1, new Quaterniond()), HER_FLIGHT));
        assertEquals(Vec3.ZERO, travel.walked(deck(8, 60, new Quaterniond()), HER_FLIGHT));
        assertEquals(Vec3.ZERO, travel.walked(Optional.of(new CrewTravel.Deck(8, Optional.empty(),
                new Quaterniond(), 0)), HER_FLIGHT));
        assertEquals(Vec3.ZERO, travel.walked(Optional.empty(), HER_FLIGHT));
        assertEquals(HER_FLIGHT, travel.walked(Optional.empty(), HER_FLIGHT));
    }

    @Test
    void norIsALiftOfAFewBlocks() {
        CrewTravel travel = new CrewTravel();
        travel.walked(deck(7, 0, new Quaterniond(), 3), HER_FLIGHT);
        assertEquals(Vec3.ZERO, travel.walked(deck(7, 5, new Quaterniond(), 4), HER_FLIGHT), "the lift");
        assertEquals(STRIDE, travel.walked(deck(7, 5 + STRIDE, new Quaterniond(), 4), HER_FLIGHT)
                .horizontalDistance(), 1e-6, "their first stride after it");
    }
}
