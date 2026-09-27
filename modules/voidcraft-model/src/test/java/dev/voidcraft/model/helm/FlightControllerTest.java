package dev.voidcraft.model.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Stick, e-stop, and assists become acceleration requests; they never invent force. */
class FlightControllerTest {

    private static final AssistGains GAINS = new AssistGains(2.0, 0.4, 1.0, 1.0, 2.0, 0.5, 1.0);

    private static ShipKinematics kinematics(WorldVector linear, WorldVector angular) {
        ShipHandle ship = new ShipHandle(new ShipKey(1), ShipEpoch.INITIAL);
        ShipFrame frame = new ShipFrame(
                new DimensionKey("minecraft", "overworld"),
                new ModelPoint(8, 8, 8),
                new WorldPoint(1000, 70, 2000),
                Rotation.IDENTITY,
                1.0);
        return new ShipKinematics(
                ship,
                frame,
                new MassProperties(1000.0, new ModelPoint(8, 8, 8)),
                new InertiaTensor(1000, 0, 0, 0, 1000, 0, 0, 0, 1000),
                linear,
                angular,
                new TickStamp(10),
                3L);
    }

    @Test
    @DisplayName("a unit forward stick at full throttle asks for the configured linear scale")
    void stickMapsToConfiguredAccel() {
        HelmIntent intent = new HelmIntent(
                new ModelVector(0, 0, 1), ModelVector.ZERO, Optional.empty(), Optional.empty(),
                1.0, AssistFlags.NONE, false);
        AccelerationRequest demand = FlightController.demand(
                intent, kinematics(WorldVector.ZERO, WorldVector.ZERO), GAINS, Optional.empty());
        assertEquals(2.0, demand.linearMetresPerSecondSquared().z(), 1e-12);
        assertEquals(0.0, demand.angularRadiansPerSecondSquared().length(), 1e-12);
    }

    @Test
    @DisplayName("emergency stop ignores stick and damps toward rest")
    void emergencyStopIgnoresStick() {
        HelmIntent intent = new HelmIntent(
                new ModelVector(0, 0, 1), ModelVector.ZERO, Optional.empty(), Optional.empty(),
                1.0, AssistFlags.NONE, true).emergencyStopped();
        AccelerationRequest demand = FlightController.demand(
                intent,
                kinematics(new WorldVector(0, 0, 4), WorldVector.ZERO),
                GAINS,
                Optional.empty());
        assertEquals(-4.0, demand.linearMetresPerSecondSquared().z(), 1e-12);
        assertEquals(0.0, demand.linearMetresPerSecondSquared().x(), 1e-12);
    }

    @Test
    @DisplayName("damping opposes current velocity; heading hold yaws toward a world target")
    void assistsAddToTheAsk() {
        HelmIntent damping = new HelmIntent(
                ModelVector.ZERO, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                0.0, AssistFlags.DAMPING, false);
        AccelerationRequest damped = FlightController.demand(
                damping,
                kinematics(new WorldVector(0, 0, 2), WorldVector.ZERO),
                GAINS,
                Optional.empty());
        assertEquals(-2.0, damped.linearMetresPerSecondSquared().z(), 1e-12);

        HelmIntent heading = new HelmIntent(
                ModelVector.ZERO, ModelVector.ZERO,
                Optional.of(new WorldVector(1, 0, 0)), Optional.empty(),
                0.0, new AssistFlags(false, true, false), false);
        AccelerationRequest held = FlightController.demand(
                heading,
                kinematics(WorldVector.ZERO, WorldVector.ZERO),
                GAINS,
                Optional.empty());
        assertTrue(held.angularRadiansPerSecondSquared().y() > 0.0,
                "a +X heading from +Z forward is a positive yaw");
    }

    @Test
    @DisplayName("velocity match asks to close the world-velocity error on ship axes")
    void velocityMatch() {
        HelmIntent intent = new HelmIntent(
                ModelVector.ZERO, ModelVector.ZERO, Optional.empty(),
                Optional.of(new WorldVector(0, 0, 3)),
                0.0, new AssistFlags(false, false, true), false);
        AccelerationRequest demand = FlightController.demand(
                intent,
                kinematics(new WorldVector(0, 0, 1), WorldVector.ZERO),
                GAINS,
                Optional.empty());
        assertEquals(2.0, demand.linearMetresPerSecondSquared().z(), 1e-12);
    }

    @Test
    @DisplayName("a +X rotation stick is pitch about the port axis, not roll")
    void pitchStickIsAboutX() {
        HelmIntent intent = new HelmIntent(
                ModelVector.ZERO, new ModelVector(1, 0, 0), Optional.empty(), Optional.empty(),
                0.0, AssistFlags.NONE, false);
        AccelerationRequest demand = FlightController.demand(
                intent, kinematics(WorldVector.ZERO, WorldVector.ZERO), GAINS, Optional.empty());
        assertEquals(0.4, demand.angularRadiansPerSecondSquared().x(), 1e-12);
        assertEquals(0.0, demand.angularRadiansPerSecondSquared().z(), 1e-12);
    }

    @Test
    @DisplayName("heading hold does not command anti-roll from a pure roll rate")
    void headingHoldIgnoresRollRate() {
        HelmIntent heading = new HelmIntent(
                ModelVector.ZERO, ModelVector.ZERO,
                Optional.of(new WorldVector(0, 0, 1)), Optional.empty(),
                0.0, new AssistFlags(false, true, false), false);
        AccelerationRequest held = FlightController.demand(
                heading,
                kinematics(WorldVector.ZERO, new WorldVector(0, 0, 2)),
                GAINS,
                Optional.empty());
        assertEquals(0.0, held.angularRadiansPerSecondSquared().z(), 1e-12);
    }
}
