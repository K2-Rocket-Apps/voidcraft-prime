package dev.voidcraft.model.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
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

/**
 * Issue #283: the Helm throttle scales what the pilot asks for and nothing the assists add
 * (ADR-0077). Every comparison is made against {@link FlightController}'s own unscaled call, so a
 * throttle that leaked into an assist, or failed to reach a stick axis, fails here.
 */
class HelmThrottleTest {

    private static final AssistGains GAINS = AssistGains.STANDARD;

    private static ShipKinematics kinematics(Rotation rotation, WorldVector linear, WorldVector angular) {
        return new ShipKinematics(
                new ShipHandle(new ShipKey(1), ShipEpoch.INITIAL),
                new ShipFrame(new DimensionKey("minecraft", "overworld"), new ModelPoint(8, 8, 8),
                        new WorldPoint(100, 90, -40), rotation, 1.0),
                new MassProperties(2_000.0, new ModelPoint(8, 8, 8)),
                new InertiaTensor(1000, 0, 0, 0, 1000, 0, 0, 0, 1000),
                linear,
                angular,
                new TickStamp(10),
                3L);
    }

    private static HelmIntent key(ModelVector translation, ModelVector rotation, AssistFlags assists) {
        return new HelmIntent(translation, rotation, Optional.empty(), Optional.empty(), 1.0, assists, false);
    }

    @Test
    @DisplayName("ten per cent throttle asks for a tenth of every stick axis; full throttle is the unscaled call")
    void tenPercentIsATenthOfTheStick() {
        ShipKinematics still = kinematics(Rotation.IDENTITY, WorldVector.ZERO, WorldVector.ZERO);
        HelmIntent stick = key(new ModelVector(0.5, -1.0, 1.0), new ModelVector(1.0, -0.5, 0.25), AssistFlags.NONE);
        AccelerationRequest full = FlightController.demand(stick, still, GAINS, Optional.empty());
        AccelerationRequest atFull = FlightController.demand(stick, still, GAINS, Optional.empty(), 1.0);
        AccelerationRequest tenth = FlightController.demand(stick, still, GAINS, Optional.empty(), 0.1);
        assertEquals(full, atFull, "a full lever is exactly the call that has no lever");
        assertVector(full.linearMetresPerSecondSquared().scaled(0.1), tenth.linearMetresPerSecondSquared());
        assertVector(full.angularRadiansPerSecondSquared().scaled(0.1), tenth.angularRadiansPerSecondSquared());
        // Concretely: Forward at 10 % is 2 m/s² of the stick's 20.
        assertEquals(0.1 * GAINS.stickLinearMetresPerSecondSquared(), tenth.linearMetresPerSecondSquared().z(), 1e-9);
    }

    @Test
    @DisplayName("hovering, weight support and the altitude hold are the same at any throttle")
    void weightSupportIsNotScaled() {
        // Tilted a little and climbing a little, so levelling and the altitude hold both have work.
        ShipKinematics flying = kinematics(Rotation.ofAxisAngle(1, 0, 0, Math.toRadians(8)),
                new WorldVector(0, 1.5, 0), new WorldVector(0.05, 0.02, 0));
        HelmIntent allStop = key(ModelVector.ZERO, ModelVector.ZERO, AssistFlags.HOVER);
        for (double lever : new double[] {0.0, 0.01, 0.1, 0.5}) {
            AccelerationRequest scaled = FlightController.demand(allStop, flying, GAINS, Optional.empty(), lever);
            AccelerationRequest full = FlightController.demand(allStop, flying, GAINS, Optional.empty(), 1.0);
            assertEquals(full, scaled, "a centred stick in hover asks the same at " + lever);
        }
        HelmIntent forward = key(new ModelVector(0, 0, 1), ModelVector.ZERO, AssistFlags.HOVER);
        AccelerationRequest full = FlightController.demand(forward, flying, GAINS, Optional.empty(), 1.0);
        AccelerationRequest tenth = FlightController.demand(forward, flying, GAINS, Optional.empty(), 0.1);
        assertVector(full.supportMetresPerSecondSquared(), tenth.supportMetresPerSecondSquared());
        assertVector(full.angularRadiansPerSecondSquared(), tenth.angularRadiansPerSecondSquared());
        assertVector(full.linearMetresPerSecondSquared().scaled(0.1), tenth.linearMetresPerSecondSquared());
        // One gravity, less hover's pull-back on the 1.5 m/s climb she is making: the altitude hold.
        double expected = AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED - 1.5 * GAINS.dampingLinearPerSecond();
        assertEquals(expected, tenth.supportMetresPerSecondSquared().length(), 1e-9,
                "her weight is still carried at ten per cent: " + tenth.supportMetresPerSecondSquared());
    }

    @Test
    @DisplayName("hovering, Up at ten per cent commands a tenth of the climb rate, carried on full weight support")
    void upClimbsAtATenthOfTheRate() {
        ShipKinematics level = kinematics(Rotation.IDENTITY, WorldVector.ZERO, WorldVector.ZERO);
        HelmIntent up = key(new ModelVector(0, 1, 0), ModelVector.ZERO, AssistFlags.HOVER);
        AccelerationRequest tenth = FlightController.demand(up, level, GAINS, Optional.empty(), 0.1);
        double climb = FlightController.HOVER_CLIMB_METRES_PER_SECOND * 0.1 * GAINS.dampingLinearPerSecond();
        assertEquals(AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED + climb,
                tenth.supportMetresPerSecondSquared().y(), 1e-9);
    }

    @Test
    @DisplayName("an emergency stop damps and holds exactly the same at any throttle")
    void emergencyStopIsNotScaled() {
        ShipKinematics moving = kinematics(Rotation.IDENTITY, new WorldVector(3, -2, 12), new WorldVector(0, 0.3, 0));
        HelmIntent stop = new HelmIntent(ModelVector.ZERO, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                0.0, AssistFlags.HOVER, true).emergencyStopped();
        assertEquals(FlightController.demand(stop, moving, GAINS, Optional.empty(), 1.0),
                FlightController.demand(stop, moving, GAINS, Optional.empty(), 0.05));
    }

    @Test
    @DisplayName("the lever stops at both ends and refuses a position off its travel")
    void leverTravel() {
        assertEquals(1000, HelmThrottle.FULL.stepped(10).permille());
        assertEquals(990, HelmThrottle.FULL.stepped(-10).permille());
        assertEquals(0, new HelmThrottle(5).stepped(-100).permille());
        assertEquals(0.25, new HelmThrottle(250).fraction(), 1e-12);
        assertThrows(IllegalArgumentException.class, () -> new HelmThrottle(1001));
        assertThrows(IllegalArgumentException.class, () -> new HelmThrottle(-1));
        ShipKinematics still = kinematics(Rotation.IDENTITY, WorldVector.ZERO, WorldVector.ZERO);
        assertThrows(IllegalArgumentException.class, () -> FlightController.demand(
                HelmIntent.IDLE, still, GAINS, Optional.empty(), 1.5));
    }

    private static void assertVector(ModelVector expected, ModelVector actual) {
        assertEquals(expected.x(), actual.x(), 1e-9, "x of " + actual);
        assertEquals(expected.y(), actual.y(), 1e-9, "y of " + actual);
        assertEquals(expected.z(), actual.z(), 1e-9, "z of " + actual);
    }
}
