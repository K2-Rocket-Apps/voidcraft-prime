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

    @Test
    void explicitFighterHandlingPreservesInversionAndSeparatesRateDampingFromCoast() {
        for (boolean angular : new boolean[] {false, true}) {
            for (boolean linear : new boolean[] {false, true}) {
                HelmIntent intent = new HelmIntent(ModelVector.ZERO, ModelVector.ZERO, Optional.empty(),
                        Optional.empty(), 1, new AssistFlags(false, false, false, false, angular, linear, true),
                        false, HelmIntent.Handling.FIGHTER);
                var demand = FlightController.demand(intent,
                        kinematics(new WorldVector(0, 3, 2), new WorldVector(0.1, 0.2, 0.3)),
                        GAINS, Optional.empty());
                assertEquals(angular ? new ModelVector(-0.4, -0.8, -1.2) : ModelVector.ZERO,
                        demand.angularRadiansPerSecondSquared());
                assertEquals(linear ? -3 : 0, demand.linearMetresPerSecondSquared().y(), 1e-12);
                for (double tilt : new double[] {0, Math.PI / 2, Math.PI, 3 * Math.PI / 2}) {
                    assertEquals(ModelVector.ZERO, FlightController.demand(intent,
                            pitched(tilt, WorldVector.ZERO), GAINS, Optional.empty()).angularRadiansPerSecondSquared(),
                            "rate stabilization holds an inverted attitude; automatic leveling was not selected");
                }
                HelmIntent brake = intent.emergencyStopped();
                assertEquals(HelmIntent.Handling.FIGHTER, brake.handling());
                assertEquals(-2, FlightController.demand(brake,
                        kinematics(WorldVector.ZERO, new WorldVector(0, 1, 0)), GAINS, Optional.empty(), 0)
                        .angularRadiansPerSecondSquared().y(), 1e-12);
            }
        }
    }

    @Test
    void fighterDampingChoicesAreIndependentAndNeverLevelAttitude() {
        for (boolean angular : new boolean[] {false, true}) {
            for (boolean linear : new boolean[] {false, true}) {
                AssistFlags flags = new AssistFlags(false, false, false, false, angular, linear, true);
                HelmIntent intent = new HelmIntent(ModelVector.ZERO, ModelVector.ZERO, Optional.empty(),
                        Optional.empty(), 1.0, flags, false);
                AccelerationRequest demand = FlightController.demand(intent,
                        kinematics(new WorldVector(0, 3, 2), new WorldVector(0.2, 0.4, 0.6)),
                        GAINS, Optional.empty());
                assertEquals(linear ? -3.0 : 0.0, demand.linearMetresPerSecondSquared().y(), 1e-12);
                assertEquals(linear ? -2.0 : 0.0, demand.linearMetresPerSecondSquared().z(), 1e-12);
                assertEquals(angular ? -0.2 : 0.0, demand.angularRadiansPerSecondSquared().x(), 1e-12);
                assertEquals(angular ? -0.6 : 0.0, demand.angularRadiansPerSecondSquared().z(), 1e-12);
                assertEquals(DimensionGravity.metresPerSecondSquared(
                        new DimensionKey("minecraft", "overworld")),
                        demand.supportMetresPerSecondSquared().y(), 1e-12);
                AccelerationRequest tilted = FlightController.demand(intent, pitched(0.4, WorldVector.ZERO),
                        GAINS, Optional.empty());
                assertEquals(ModelVector.ZERO, tilted.angularRadiansPerSecondSquared(),
                        "weight support and stabilization do not level a fighter");
            }
        }
    }

    @Test
    void fighterVerticalStickIsAccelerationAndBrakeWorksAtZeroThrottle() {
        AssistFlags flags = new AssistFlags(false, false, false, false, false, false, true);
        HelmIntent climb = new HelmIntent(new ModelVector(0, 1, 0), ModelVector.ZERO, Optional.empty(),
                Optional.empty(), 1.0, flags, false);
        AccelerationRequest up = FlightController.demand(climb,
                kinematics(new WorldVector(0, 30, 0), WorldVector.ZERO), GAINS, Optional.empty());
        assertEquals(2.0, up.linearMetresPerSecondSquared().y(), 1e-12,
                "a fighter is not flown by hover's ten metre per second climb servo");
        HelmIntent brake = climb.emergencyStopped();
        assertTrue(brake.assists().weightSupport());
        assertTrue(!brake.assists().hover());
        AccelerationRequest stopped = FlightController.demand(brake,
                kinematics(new WorldVector(0, 2, 3), new WorldVector(0.1, 0.2, 0.3)),
                GAINS, Optional.empty(), 0.0);
        assertEquals(-3.0, stopped.linearMetresPerSecondSquared().z(), 1e-12);
        assertEquals(-0.3, stopped.angularRadiansPerSecondSquared().z(), 1e-12);
        assertTrue(stopped.supportMetresPerSecondSquared().y() > 0.0);
        assertEquals(0.0, FlightController.demand(brake, pitched(0.4, WorldVector.ZERO),
                GAINS, Optional.empty(), 0.0).angularRadiansPerSecondSquared().length(), 1e-12);
    }

    private static ShipKinematics kinematics(WorldVector linear, WorldVector angular) {
        return kinematicsIn(new DimensionKey("minecraft", "overworld"), linear, angular);
    }

    private static ShipKinematics kinematicsIn(DimensionKey dimension, WorldVector linear, WorldVector angular) {
        ShipHandle ship = new ShipHandle(new ShipKey(1), ShipEpoch.INITIAL);
        ShipFrame frame = new ShipFrame(
                dimension,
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
        AccelerationRequest rising = FlightController.demand(stop,
                kinematics(new WorldVector(0, 3, 20), WorldVector.ZERO), GAINS, Optional.empty());
        assertEquals(G - GAINS.dampingLinearPerSecond() * 3, rising.supportMetresPerSecondSquared().y(), 1e-9,
                "the climb is damped out by carrying less than her weight");
        assertEquals(ModelVector.ZERO, rising.linearMetresPerSecondSquared(), "and forward speed is left to coast");
        // Climbing faster than gravity alone would stop: the lift lets go, and the excess is asked of whatever pushes
        // down (ADR-0064 Amendment 1); a hull with nothing that does is asked for nothing (PropulsionSystem).
        AccelerationRequest soaring = FlightController.demand(stop,
                kinematics(new WorldVector(0, 36, 0), WorldVector.ZERO), GAINS, Optional.empty());
        assertEquals(G - GAINS.dampingLinearPerSecond() * 36, soaring.supportMetresPerSecondSquared().y(), 1e-9,
                soaring.toString());
        assertTrue(soaring.supportMetresPerSecondSquared().y() < 0.0, "it points down");
    }

    @Test
    @DisplayName("in voidcraft:space there is no weight: a hovering hull at rest is asked for nothing")
    void spaceHasNoWeight() {
        // Issue #37's live run found a fixture plate climbing at 9 m/s in space: Valkyrien Skies had
        // been made weightless there, and this feed-forward still carried a weight that was gone.
        HelmIntent stop = new HelmIntent(ModelVector.ZERO, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                0.0, AssistFlags.HOVER, false);
        AccelerationRequest atRest = FlightController.demand(stop,
                kinematicsIn(DimensionGravity.SPACE, WorldVector.ZERO, WorldVector.ZERO), GAINS, Optional.empty());
        assertEquals(ModelVector.ZERO, atRest.supportMetresPerSecondSquared());
        assertEquals(ModelVector.ZERO, atRest.linearMetresPerSecondSquared());
    }

    @Test
    @DisplayName("in space, holding altitude damps a drift both ways: nothing pulls her back down")
    void spaceHoldsAltitudeBothWays() {
        HelmIntent stop = new HelmIntent(ModelVector.ZERO, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                0.0, AssistFlags.HOVER, false);
        AccelerationRequest rising = FlightController.demand(stop,
                kinematicsIn(DimensionGravity.SPACE, new WorldVector(0, 3, 0), WorldVector.ZERO), GAINS,
                Optional.empty());
        assertEquals(-GAINS.dampingLinearPerSecond() * 3, rising.supportMetresPerSecondSquared().y(), 1e-9,
                "a rising hull is pushed down, which in a gravity well the lift only had to let go for");
        assertEquals(ModelVector.ZERO, rising.linearMetresPerSecondSquared(), "the hold is not a maneuver");
        AccelerationRequest sinking = FlightController.demand(stop,
                kinematicsIn(DimensionGravity.SPACE, new WorldVector(0, -3, 0), WorldVector.ZERO), GAINS,
                Optional.empty());
        assertEquals(GAINS.dampingLinearPerSecond() * 3, sinking.supportMetresPerSecondSquared().y(), 1e-9);
    }

    @Test
    @DisplayName("in space, Forward while drifting vertically is still a pure Forward maneuver for the mains' cone")
    void spaceForwardStaysInTheMainsCone() {
        // A review found the first zero-g hold added to the maneuver, so Forward plus a vertical
        // drift pointed the maneuver 20-odd degrees off the bow and the main engines sat out
        // (ADR-0064 D10's defect, back in space).
        HelmIntent forward = new HelmIntent(new ModelVector(0, 0, 1), ModelVector.ZERO, Optional.empty(),
                Optional.empty(), 1.0, AssistFlags.HOVER, false);
        AccelerationRequest drifting = FlightController.demand(forward,
                kinematicsIn(DimensionGravity.SPACE, new WorldVector(0, 8, 0), WorldVector.ZERO), GAINS,
                Optional.empty());
        ModelVector maneuver = drifting.linearMetresPerSecondSquared();
        assertEquals(0.0, maneuver.x(), 1e-12);
        assertEquals(0.0, maneuver.y(), 1e-12, "no vertical term in what the cone judges");
        assertTrue(maneuver.z() != 0.0, drifting.toString());
        assertTrue(drifting.supportMetresPerSecondSquared().y() < 0.0, "the drift is still damped, as support");
    }

    @Test
    @DisplayName("in space the hold keeps her at rest across the world too: nothing else would ever slow her")
    void spaceHoldKeepsStation() {
        HelmIntent stop = new HelmIntent(ModelVector.ZERO, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                0.0, AssistFlags.HOVER, false);
        double kd = GAINS.dampingLinearPerSecond();
        AccelerationRequest drifting = FlightController.demand(stop,
                kinematicsIn(DimensionGravity.SPACE, new WorldVector(5, 2, 7), WorldVector.ZERO), GAINS,
                Optional.empty());
        assertEquals(-kd * 5, drifting.linearMetresPerSecondSquared().x(), 1e-9, drifting.toString());
        assertEquals(0.0, drifting.linearMetresPerSecondSquared().y(), 1e-9, "vertical is the climb hold's");
        assertEquals(-kd * 7, drifting.linearMetresPerSecondSquared().z(), 1e-9, drifting.toString());
        assertEquals(-kd * 2, drifting.supportMetresPerSecondSquared().y(), 1e-9, "and the climb is held too");
    }

    @Test
    @DisplayName("in space a held Forward is the pilot's: no station keeping, so the mains' cone sees Forward alone")
    void spaceHoldLeavesAHeldKeyAlone() {
        // A review found the hold's sideways damping in the maneuver tipped Forward out of the mains' 15 degree
        // cone at 7 m/s of drift, as the climb once did (spaceForwardStaysInTheMainsCone).
        HelmIntent forward = new HelmIntent(new ModelVector(0, 0, 1), ModelVector.ZERO, Optional.empty(),
                Optional.empty(), 1.0, AssistFlags.HOVER, false);
        AccelerationRequest cruising = FlightController.demand(forward,
                kinematicsIn(DimensionGravity.SPACE, new WorldVector(12, 0, 20), WorldVector.ZERO), GAINS,
                Optional.empty());
        assertEquals(new ModelVector(0, 0, GAINS.stickLinearMetresPerSecondSquared()),
                cruising.linearMetresPerSecondSquared(), "full Forward and nothing else");
    }

    @Test
    @DisplayName("in space the hold pushes only across the world, whatever her attitude")
    void spaceHoldIsHorizontalWhenTilted() {
        HelmIntent stop = new HelmIntent(ModelVector.ZERO, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                0.0, AssistFlags.HOVER, false);
        // Pitched 20 degrees, moving north at 20 m/s and not climbing.
        double pitch = Math.toRadians(20.0);
        Rotation tilted = new Rotation(Math.sin(pitch / 2), 0, 0, Math.cos(pitch / 2));
        ShipFrame frame = new ShipFrame(DimensionGravity.SPACE, new ModelPoint(8, 8, 8),
                new WorldPoint(1000, 70, 2000), tilted, 1.0);
        ShipKinematics kinematics = new ShipKinematics(new ShipHandle(new ShipKey(1), ShipEpoch.INITIAL), frame,
                new MassProperties(1000.0, new ModelPoint(8, 8, 8)), new InertiaTensor(1000, 0, 0, 0, 1000, 0, 0, 0,
                1000), new WorldVector(0, 0, 20), WorldVector.ZERO, new TickStamp(10), 3L);
        AccelerationRequest holding = FlightController.demand(stop, kinematics, GAINS, Optional.empty());
        WorldVector world = frame.toWorld(holding.linearMetresPerSecondSquared());
        assertEquals(0.0, world.y(), 1e-9, "no vertical push from the horizontal hold");
        assertEquals(-GAINS.dampingLinearPerSecond() * 20, world.z(), 1e-9, "she is braked along her motion");
    }

    @Test
    @DisplayName("the flight environment follows the dimension: space where there is no gravity, atmosphere elsewhere")
    void flightEnvironmentByDimension() {
        assertEquals(FlightEnvironment.SPACE, FlightEnvironment.of(DimensionGravity.SPACE));
        assertEquals(FlightEnvironment.ATMOSPHERE, FlightEnvironment.of(new DimensionKey("minecraft", "overworld")));
        assertEquals(FlightEnvironment.ATMOSPHERE, FlightEnvironment.of(new DimensionKey("minecraft", "the_end")));
    }

    @Test
    @DisplayName("in space an emergency stop carries no weight either")
    void spaceEmergencyStop() {
        HelmIntent estop = new HelmIntent(ModelVector.ZERO, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                0.0, AssistFlags.HOVER, true);
        AccelerationRequest stop = FlightController.demand(estop,
                kinematicsIn(DimensionGravity.SPACE, new WorldVector(5, 0, 0), WorldVector.ZERO), GAINS,
                Optional.empty());
        assertEquals(ModelVector.ZERO, stop.supportMetresPerSecondSquared());
    }

    @Test
    @DisplayName("gravity is a property of the dimension: ten everywhere Valkyrien Skies says so, none in space")
    void gravityByDimension() {
        assertEquals(0.0, DimensionGravity.metresPerSecondSquared(DimensionGravity.SPACE));
        assertEquals(AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED,
                DimensionGravity.metresPerSecondSquared(new DimensionKey("minecraft", "overworld")));
        assertEquals(AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED,
                DimensionGravity.metresPerSecondSquared(new DimensionKey("minecraft", "the_nether")));
    }

    @Test
    @DisplayName("hovering, Up and Down command a climb or sink rate of ten metres a second, not an acceleration")
    void hoverUpAndDownFlyAClimbRate() {
        assertEquals(10.0, FlightController.HOVER_CLIMB_METRES_PER_SECOND, "the climb rate ADR-0064 D9 names");
        HelmIntent up = new HelmIntent(new ModelVector(0, 1, 0), ModelVector.ZERO, Optional.empty(),
                Optional.empty(), 1.0, AssistFlags.HOVER, false);
        HelmIntent down = new HelmIntent(new ModelVector(0, -1, 0), ModelVector.ZERO, Optional.empty(),
                Optional.empty(), 1.0, AssistFlags.HOVER, false);
        double kd = GAINS.dampingLinearPerSecond();
        assertEquals(G + kd * 10, lift(up, 0), 1e-9, "from rest Up climbs");
        assertEquals(G, lift(up, 10), 1e-9, "at ten metres a second Up carries her weight and no more");
        assertTrue(lift(up, 12) < G, "faster than that, Up slows her");
        assertEquals(G - kd * 10, lift(down, 0), 1e-9, "from rest Down eases the lift");
        assertEquals(G, lift(down, -10), 1e-9, "and sinks her at ten metres a second on her full weight");
        assertTrue(lift(down, -50) > G, "and never lets her fall (live she fell at 50 m/s)");
        for (HelmIntent key : new HelmIntent[] {up, down}) {
            assertEquals(ModelVector.ZERO, FlightController.demand(key, kinematics(WorldVector.ZERO, WorldVector.ZERO),
                    GAINS, Optional.empty()).linearMetresPerSecondSquared(), "none of it is a maneuver");
        }
    }

    @Test
    @DisplayName("hovering, Forward stays on the bow while she climbs or sinks, inside the main engines' cone")
    void forwardWhileClimbingStaysOnTheBow() {
        HelmIntent forward = new HelmIntent(new ModelVector(0, 0, 1), ModelVector.ZERO, Optional.empty(),
                Optional.empty(), 1.0, AssistFlags.HOVER, false);
        for (double vy : new double[] {-10, -7, 7, 10}) {
            ModelVector maneuver = FlightController.demand(forward,
                    kinematics(new WorldVector(0, vy, 0), WorldVector.ZERO), GAINS, Optional.empty())
                    .linearMetresPerSecondSquared();
            assertEquals(0.0, maneuver.y(), 1e-12, "at " + vy + " m/s: " + maneuver);
            assertTrue(maneuver.z() > 0.0);
        }
    }

    @Test
    @DisplayName("hover keeps heading hold's yaw and gives velocity match the vertical")
    void hoverComposesWithHeadingHoldAndVelocityMatch() {
        WorldVector port = new WorldVector(1, 0, 0);
        double without = FlightController.demand(new HelmIntent(ModelVector.ZERO, ModelVector.ZERO, Optional.of(port),
                Optional.empty(), 0.0, new AssistFlags(false, true, false, false), false),
                kinematics(WorldVector.ZERO, WorldVector.ZERO), GAINS, Optional.empty())
                .angularRadiansPerSecondSquared().y();
        double with = FlightController.demand(new HelmIntent(ModelVector.ZERO, ModelVector.ZERO, Optional.of(port),
                Optional.empty(), 0.0, new AssistFlags(false, true, false, true), false),
                kinematics(WorldVector.ZERO, WorldVector.ZERO), GAINS, Optional.empty())
                .angularRadiansPerSecondSquared().y();
        assertTrue(without > 0.1, "heading hold turns her toward the target");
        assertEquals(without, with, 1e-9, "and still does with hover armed");

        WorldVector target = new WorldVector(0, 5, 0);
        AccelerationRequest matched = FlightController.demand(new HelmIntent(ModelVector.ZERO, ModelVector.ZERO,
                Optional.empty(), Optional.of(target), 0.0, new AssistFlags(false, false, true, true), false),
                kinematics(target, WorldVector.ZERO), GAINS, Optional.empty());
        assertEquals(0.0, matched.linearMetresPerSecondSquared().y(), 1e-9,
                "at its target velocity match asks nothing");
        assertEquals(G, matched.supportMetresPerSecondSquared().y(), 1e-9, "and hover's hold does not fight it");
    }

    @Test
    @DisplayName("an emergency stop in the air keeps her weight carried and levels her")
    void emergencyStopInTheAirCarriesAndLevels() {
        HelmIntent stop = new HelmIntent(new ModelVector(0, 0, 1), new ModelVector(1, 0, 0), Optional.empty(),
                Optional.empty(), 1.0, AssistFlags.HOVER, true).emergencyStopped();
        assertTrue(stop.assists().hover(), "the stop keeps hover armed: " + stop.assists());
        AccelerationRequest tilted = FlightController.demand(stop, pitched(0.3, WorldVector.ZERO), GAINS,
                Optional.empty());
        assertEquals(G, tilted.supportMetresPerSecondSquared().length(), 1e-9, "her weight is still carried");
        assertTrue(tilted.angularRadiansPerSecondSquared().x() < 0.0,
                "and a hull pitched about +X is turned back about -X: " + tilted);
        HelmIntent grounded = new HelmIntent(ModelVector.ZERO, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                0.0, AssistFlags.NONE, true).emergencyStopped();
        assertEquals(AssistFlags.DAMPING, grounded.assists(), "a stop with nothing carried only damps");
    }

    private static double lift(HelmIntent intent, double verticalSpeed) {
        return FlightController.demand(intent, kinematics(new WorldVector(0, verticalSpeed, 0), WorldVector.ZERO),
                GAINS, Optional.empty()).supportMetresPerSecondSquared().y();
    }

    private static final double G = AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED;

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
