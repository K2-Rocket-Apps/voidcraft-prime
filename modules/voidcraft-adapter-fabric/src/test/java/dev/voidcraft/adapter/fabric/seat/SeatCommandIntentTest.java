package dev.voidcraft.adapter.fabric.seat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.seat.SeatCommand;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.AssistGains;
import dev.voidcraft.model.helm.FlightController;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** What the seat channel turns a stick into, and how much of it a seat may send (ADR-0130 D2, D4). */
class SeatCommandIntentTest {

    @Test
    void fighterRequestsFastBoundedTurnsWithoutChangingTheCapitalYawRate() {
        SeatCommand.Stick yaw = new SeatCommand.Stick(0, 0, 0, 0, 127, 0);
        HelmIntent fighter = SeatService.intentOf(new SeatCommand.FlightStick(yaw, true, false, false));
        assertEquals(2.0, angularDemand(fighter, 0).y(), 1e-9, "rapid initial response through real allocation");
        assertTrue(angularDemand(fighter, 1.0).y() > 1.0,
                "a fighter still accelerates past the old nineteen-degrees-per-second ceiling");
        assertEquals(0.0, angularDemand(fighter, Math.PI / 2).y(), 1e-9,
                "full stabilized stick settles at ninety degrees per second");
        assertEquals(0.3, angularDemand(SeatService.intentOf(yaw), 0).y(), 1e-9,
                "capital hover keeps its original quarter-radian-per-second yaw servo");
        HelmIntent centred = SeatService.intentOf(new SeatCommand.FlightStick(
                SeatCommand.Stick.CENTRED, true, false, false));
        assertEquals(-2.0, angularDemand(centred, 1).y(), 1e-9, "release brakes with the same available thrusters");
    }

    private static ModelVector angularDemand(HelmIntent intent, double yawRate) {
        var body = new ShipKinematics(new ShipHandle(new ShipKey(1), ShipEpoch.INITIAL),
                new ShipFrame(dev.voidcraft.model.helm.DimensionGravity.SPACE, new ModelPoint(0, 0, 0),
                        new WorldPoint(0, 0, 0), Rotation.IDENTITY, 1),
                new MassProperties(1000, new ModelPoint(0, 0, 0)),
                new InertiaTensor(1000, 0, 0, 0, 1000, 0, 0, 0, 1000),
                WorldVector.ZERO, new WorldVector(0, yawRate, 0), new TickStamp(1), 1);
        return FlightController.demand(intent, body, AssistGains.STANDARD, Optional.empty())
                .angularRadiansPerSecondSquared();
    }

    @Test
    void fighterIntentKeepsIndependentChoicesAndBrakeIgnoresHeldAxes() {
        SeatCommand.Stick stick = new SeatCommand.Stick(127, -127, 64, -32, 0, 127);
        HelmIntent coast = SeatService.intentOf(new SeatCommand.FlightStick(stick, true, false, false));
        assertTrue(coast.assists().angularDamping());
        assertFalse(coast.assists().linearDamping());
        assertTrue(coast.assists().weightSupport());
        assertFalse(coast.assists().hover());
        assertEquals(64 / 127.0, coast.translation().z(), 1e-9);
        HelmIntent drift = SeatService.intentOf(new SeatCommand.FlightStick(stick, false, true, false));
        assertFalse(drift.assists().angularDamping());
        assertTrue(drift.assists().linearDamping());
        HelmIntent brake = SeatService.intentOf(new SeatCommand.FlightStick(stick, false, false, true));
        assertTrue(brake.emergencyStop());
        assertTrue(brake.emergencyStopped().assists().weightSupport());
        assertFalse(brake.emergencyStopped().assists().hover());
    }

    @Test
    void theStickIsTheHelmIntentWithAnalogAxes() {
        HelmIntent intent = SeatService.intentOf(new SeatCommand.Stick(127, -127, 64, -32, 0, 127));

        assertEquals(1.0, intent.translation().x(), 1e-9);
        assertEquals(-1.0, intent.translation().y(), 1e-9);
        assertEquals(64 / 127.0, intent.translation().z(), 1e-9);
        assertEquals(-32 / 127.0, intent.rotation().x(), 1e-9);
        assertEquals(0.0, intent.rotation().y(), 1e-9);
        assertEquals(1.0, intent.rotation().z(), 1e-9);
        // The console's own maneuver shape: full throttle field, weight support armed, no e-stop, no targets.
        assertEquals(1.0, intent.throttle(), 1e-9);
        assertEquals(AssistFlags.HOVER, intent.assists());
        assertFalse(intent.emergencyStop());
        assertTrue(intent.headingTarget().isEmpty());
        assertTrue(intent.velocityTarget().isEmpty());
    }

    @Test
    void aCentredStickDemandsNothing() {
        HelmIntent intent = SeatService.intentOf(new SeatCommand.Stick(0, 0, 0, 0, 0, 0));

        assertEquals(0.0, intent.translation().x(), 0.0);
        assertEquals(0.0, intent.translation().y(), 0.0);
        assertEquals(0.0, intent.translation().z(), 0.0);
        assertEquals(0.0, intent.rotation().x(), 0.0);
        assertEquals(0.0, intent.rotation().y(), 0.0);
        assertEquals(0.0, intent.rotation().z(), 0.0);
    }

    @Test
    void aSeatIsAdmittedItsAllowanceInEachSecond() {
        SeatRateLimit limit = new SeatRateLimit(SeatService.COMMANDS_PER_SECOND);
        for (int request = 0; request < SeatService.COMMANDS_PER_SECOND; request++) {
            assertTrue(limit.admit(1_000 + request % 20), "request " + request);
        }
        assertFalse(limit.admit(1_019), "past the allowance inside the second");
        assertTrue(limit.admit(1_020), "a new second");
    }

    @Test
    void aClockSetBackOpensANewWindow() {
        SeatRateLimit limit = new SeatRateLimit(1);
        assertTrue(limit.admit(500));
        assertFalse(limit.admit(501));
        assertTrue(limit.admit(10), "not refused until the clock catches up");
    }

    @Test
    void releasesAreAnsweredAFewTimesASecond() {
        SeatRateLimit answers = new SeatRateLimit(SeatService.RELEASES_PER_SECOND);
        int answered = 0;
        for (int request = 0; request < 100; request++) {
            if (answers.admit(7)) {
                answered++;
            }
        }
        assertEquals(SeatService.RELEASES_PER_SECOND, answered);
    }
}
