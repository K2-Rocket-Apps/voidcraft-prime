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

    private static ShipKinematics pitched(double radians, WorldVector angular) {
        ShipKinematics level = kinematics(WorldVector.ZERO, angular);
        ShipFrame tilted = new ShipFrame(level.frame().dimension(), level.frame().modelAnchor(),
                level.frame().worldAnchor(), Rotation.ofAxisAngle(1, 0, 0, radians), 1.0);
        return new ShipKinematics(level.ship(), tilted, level.mass(), level.momentOfInertia(),
                WorldVector.ZERO, angular, level.sourceTick(), level.physTickIndex());
    }

    @Test
    @DisplayName("hovering, she levels on the axes nobody is turning her about and damps a spin")
    void hoverLevelsTheAxesThePilotLeavesAlone() {
        HelmIntent up = new HelmIntent(new ModelVector(0, 1, 0), ModelVector.ZERO, Optional.empty(),
                Optional.empty(), 1.0, AssistFlags.HOVER, false);
        // Pitched +10 degrees about her own +X during a climb, and still pitching that way: the
        // live failure. Levelling asks for rotation back about -X, harder while she is still turning.
        double tilt = Math.toRadians(10.0);
        ModelVector still = FlightController.demand(up, pitched(tilt, WorldVector.ZERO), GAINS, Optional.empty())
                .angularRadiansPerSecondSquared();
        assertEquals(-GAINS.headingProportionalPerSecondSquared() * tilt, still.x(), 1e-9);
        assertEquals(0.0, still.y(), 1e-9);
        assertEquals(0.0, still.z(), 1e-9);
        ShipKinematics turning = pitched(tilt, pitchedWorld(tilt, 0.15));
        ModelVector damped = FlightController.demand(up, turning, GAINS, Optional.empty())
                .angularRadiansPerSecondSquared();
        assertTrue(damped.x() < still.x(), "and more while she is still pitching: " + damped);

        // Holding Pitch Up tilts her toward twenty degrees nose-up (about -X) and holds her there: the
        // key asks for tilt, not for a spin that lasts as long as the key is held.
        HelmIntent pitchUp = new HelmIntent(ModelVector.ZERO, new ModelVector(-1, 0, 0), Optional.empty(),
                Optional.empty(), 1.0, AssistFlags.HOVER, false);
        ModelVector held = FlightController.demand(pitchUp, pitched(tilt, WorldVector.ZERO), GAINS, Optional.empty())
                .angularRadiansPerSecondSquared();
        assertEquals(GAINS.headingProportionalPerSecondSquared() * (-FlightController.HOVER_MAX_TILT_RADIANS - tilt),
                held.x(), 1e-9);
        ModelVector atTilt = FlightController.demand(pitchUp,
                pitched(-FlightController.HOVER_MAX_TILT_RADIANS, WorldVector.ZERO), GAINS, Optional.empty())
                .angularRadiansPerSecondSquared();
        assertEquals(0.0, atTilt.x(), 1e-9, "at the tilt limit the key asks for nothing more");
        // A held yaw key turns her at a steady rate.
        HelmIntent yaw = new HelmIntent(ModelVector.ZERO, new ModelVector(0, 1, 0), Optional.empty(),
                Optional.empty(), 1.0, AssistFlags.HOVER, false);
        ModelVector yawing = FlightController.demand(yaw,
                kinematics(WorldVector.ZERO, new WorldVector(0, FlightController.HOVER_TURN_RADIANS_PER_SECOND, 0)),
                GAINS, Optional.empty()).angularRadiansPerSecondSquared();
        assertEquals(0.0, yawing.y(), 1e-9, "at the turn rate the key asks for nothing more");

        // Level and still: nothing to correct.
        HelmIntent stop = new HelmIntent(ModelVector.ZERO, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                0.0, AssistFlags.HOVER, false);
        assertEquals(0.0, FlightController.demand(stop, kinematics(WorldVector.ZERO, WorldVector.ZERO), GAINS,
                Optional.empty()).angularRadiansPerSecondSquared().length(), 1e-12);
        // A yaw spin is damped, not levelled.
        ModelVector spin = FlightController.demand(stop, kinematics(WorldVector.ZERO, new WorldVector(0, 0.5, 0)),
                GAINS, Optional.empty()).angularRadiansPerSecondSquared();
        assertEquals(-GAINS.dampingAngularPerSecond() * 0.5, spin.y(), 1e-9);
        // No hover, no levelling: a hull without weight support flies exactly as before.
        HelmIntent bare = new HelmIntent(ModelVector.ZERO, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                0.0, AssistFlags.NONE, false);
        assertEquals(0.0, FlightController.demand(bare, pitched(tilt, WorldVector.ZERO), GAINS, Optional.empty())
                .angularRadiansPerSecondSquared().length(), 1e-12);
    }

    @Test
    @DisplayName("hovering with Up and Down released, she holds altitude; forward speed still coasts")
    void hoverHoldsAltitudeButCoastsHorizontally() {
        HelmIntent stop = new HelmIntent(ModelVector.ZERO, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                0.0, AssistFlags.HOVER, false);
        ModelVector climbing = FlightController.demand(stop, kinematics(new WorldVector(0, 36, 20), WorldVector.ZERO),
                GAINS, Optional.empty()).linearMetresPerSecondSquared();
        assertEquals(-GAINS.dampingLinearPerSecond() * 36, climbing.y(), 1e-9, "the climb is damped out");
        assertEquals(0.0, climbing.z(), 1e-9, "the forward speed is left to coast");
    }

    @Test
    @DisplayName("hovering, Up and Down command a climb or sink rate of ten metres a second, not an acceleration")
    void hoverUpAndDownFlyAClimbRate() {
        HelmIntent up = new HelmIntent(new ModelVector(0, 1, 0), ModelVector.ZERO, Optional.empty(),
                Optional.empty(), 1.0, AssistFlags.HOVER, false);
        HelmIntent down = new HelmIntent(new ModelVector(0, -1, 0), ModelVector.ZERO, Optional.empty(),
                Optional.empty(), 1.0, AssistFlags.HOVER, false);
        double rate = FlightController.HOVER_CLIMB_METRES_PER_SECOND;
        assertEquals(GAINS.dampingLinearPerSecond() * rate, FlightController.demand(up,
                kinematics(WorldVector.ZERO, WorldVector.ZERO), GAINS, Optional.empty())
                .linearMetresPerSecondSquared().y(), 1e-9, "from rest Up climbs");
        assertEquals(0.0, FlightController.demand(up, kinematics(new WorldVector(0, rate, 0), WorldVector.ZERO),
                GAINS, Optional.empty()).linearMetresPerSecondSquared().y(), 1e-9,
                "at the climb rate Up asks for nothing more");
        assertTrue(FlightController.demand(up, kinematics(new WorldVector(0, 51, 0), WorldVector.ZERO),
                GAINS, Optional.empty()).linearMetresPerSecondSquared().y() < 0.0,
                "faster than that, Up slows her (live she reached 51 m/s)");
        assertEquals(0.0, FlightController.demand(down, kinematics(new WorldVector(0, -rate, 0), WorldVector.ZERO),
                GAINS, Optional.empty()).linearMetresPerSecondSquared().y(), 1e-9,
                "Down sinks her at the same rate");
        assertTrue(FlightController.demand(down, kinematics(new WorldVector(0, -50, 0), WorldVector.ZERO),
                GAINS, Optional.empty()).linearMetresPerSecondSquared().y() > 0.0,
                "and never lets her fall (live she fell at 50 m/s)");
    }

    /** A rate about her own +X, expressed in the world for a hull pitched by {@code radians}. */
    private static WorldVector pitchedWorld(double radians, double rate) {
        return Rotation.ofAxisAngle(1, 0, 0, radians).rotate(new ModelVector(rate, 0, 0));
    }

    @Test
    @DisplayName("hover asks for one gravity straight up in the world, as support and not as a maneuver")
    void hoverSupportsWeightWhateverHerAttitude() {
        HelmIntent level = new HelmIntent(ModelVector.ZERO, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                0.0, AssistFlags.HOVER, false);
        AccelerationRequest held = FlightController.demand(
                level, kinematics(WorldVector.ZERO, WorldVector.ZERO), GAINS, Optional.empty());
        assertEquals(new ModelVector(0, AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED, 0),
                held.supportMetresPerSecondSquared());
        assertEquals(ModelVector.ZERO, held.linearMetresPerSecondSquared(), "support is not a maneuver");
        MassProperties mass = new MassProperties(1000.0, new ModelPoint(8, 8, 8));
        assertEquals(ModelVector.ZERO, held.maneuverForce(mass), "so it never admits an alignment cone");
        assertEquals(AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED * 1000.0,
                held.demandedWrench(mass, new InertiaTensor(1, 0, 0, 0, 1, 0, 0, 0, 1)).forceNewtons().y(), 1e-9,
                "but it is force the actuators must find");

        // Rolled onto her port side, "up" in the world is her ship-local -X.
        ShipKinematics rolled = kinematics(WorldVector.ZERO, WorldVector.ZERO);
        ShipFrame side = new ShipFrame(rolled.frame().dimension(), rolled.frame().modelAnchor(),
                rolled.frame().worldAnchor(), Rotation.ofAxisAngle(0, 0, 1, Math.PI / 2), 1.0);
        rolled = new ShipKinematics(rolled.ship(), side, rolled.mass(), rolled.momentOfInertia(),
                WorldVector.ZERO, WorldVector.ZERO, rolled.sourceTick(), rolled.physTickIndex());
        ModelVector support = FlightController.demand(level, rolled, GAINS, Optional.empty())
                .supportMetresPerSecondSquared();
        WorldVector inWorld = side.toWorld(support);
        assertEquals(AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED, inWorld.y(), 1e-9);
        assertEquals(0.0, Math.hypot(inWorld.x(), inWorld.z()), 1e-9);

        HelmIntent none = new HelmIntent(ModelVector.ZERO, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                0.0, AssistFlags.NONE, false);
        assertEquals(ModelVector.ZERO, FlightController.demand(none, kinematics(WorldVector.ZERO, WorldVector.ZERO),
                GAINS, Optional.empty()).supportMetresPerSecondSquared(), "no hover, no support");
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
