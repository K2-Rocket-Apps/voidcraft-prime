package dev.voidcraft.model.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.propulsion.AccelerationRequest;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** ADR-0197: the law asks for a velocity where she points, and never for more than her engines can give. */
class SwivelFlightTest {

    private static final double REACH = 10.0;
    private static final double MASS = 2_500_000.0;

    @Test
    void aSlideIsAskedAwayWhileSheKeepsGoingAhead() {
        ModelVector push = demand(stick(0, 0, 1, AssistFlags.HOVER), new WorldVector(30, 0, 40))
                .linearMetresPerSecondSquared();
        assertTrue(push.x() < -1, "against the slide: " + push);
        assertTrue(push.z() > 1, "and still ahead: " + push);
        assertTrue(push.length() <= SwivelFlight.PUSH_SHARE * REACH + 1e-9, "within her engines: " + push);
    }

    @Test
    void aCentredStickStopsHerUnlessThePilotSwitchedDampingOff() {
        WorldVector moving = new WorldVector(5, 0, 20);
        assertTrue(demand(stick(0, 0, 0, AssistFlags.HOVER), moving).linearMetresPerSecondSquared().z() < -1);
        HelmIntent coasting = new HelmIntent(ModelVector.ZERO, ModelVector.ZERO, Optional.empty(), Optional.empty(), 1,
                new AssistFlags(false, false, false, false, true, false, true), false, HelmIntent.Handling.FIGHTER);
        assertEquals(ModelVector.ZERO, demand(coasting, moving).linearMetresPerSecondSquared());
        assertTrue(demand(coasting.emergencyStopped(), moving).linearMetresPerSecondSquared().z() < -1, "brake works");
    }

    @Test
    void fasterThanAskedIsNeverBrakedWhileHoldingAhead() {
        assertEquals(0, demand(stick(0, 0, 1, AssistFlags.HOVER), new WorldVector(0, 0, 250))
                .linearMetresPerSecondSquared().z(), 1e-9);
    }

    @Test
    void heavierShipsTurnSlowerWithinBounds() {
        assertEquals(SwivelFlight.TURN_AT_MASS, SwivelFlight.turnRate(MASS), 1e-9);
        assertEquals(SwivelFlight.TURN_AT_MASS / 2, SwivelFlight.turnRate(8 * MASS), 1e-9);
        assertEquals(SwivelFlight.MOST_TURN, SwivelFlight.turnRate(1_000), 1e-9);
        assertEquals(SwivelFlight.LEAST_TURN, SwivelFlight.turnRate(1e13), 1e-9);
    }

    @Test
    void holdingAHeadingStaysWithTheHelmsOwnLaw() {
        assertTrue(SwivelFlight.flies(stick(0, 0, 1, AssistFlags.HOVER)));
        assertFalse(SwivelFlight.flies(stick(0, 0, 1, new AssistFlags(false, true, false, false))));
    }

    private static HelmIntent stick(double x, double y, double z, AssistFlags assists) {
        return new HelmIntent(new ModelVector(x, y, z), ModelVector.ZERO, assists.headingHold()
                ? Optional.of(new WorldVector(0, 0, 1)) : Optional.empty(), Optional.empty(), 1, assists, false);
    }

    private static AccelerationRequest demand(HelmIntent intent, WorldVector velocity) {
        ShipKinematics ship = new ShipKinematics(new ShipHandle(new ShipKey(1), ShipEpoch.INITIAL),
                new ShipFrame(new DimensionKey("voidcraft", "space"), new ModelPoint(8, 8, 8),
                        new WorldPoint(1000, 70, 2000), Rotation.IDENTITY, 1.0),
                new MassProperties(MASS, new ModelPoint(8, 8, 8)),
                new InertiaTensor(1e8, 0, 0, 0, 1e8, 0, 0, 0, 1e8), velocity, WorldVector.ZERO, new TickStamp(10), 3L);
        return SwivelFlight.demand(intent, ship, 1, way -> REACH);
    }
}
