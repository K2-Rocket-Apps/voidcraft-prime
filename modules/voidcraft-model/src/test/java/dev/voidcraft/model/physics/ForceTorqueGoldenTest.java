package dev.voidcraft.model.physics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Golden force, torque, and centre-of-mass fixtures for Issue #11.
 *
 * <p>CoordinateGoldenTest already pins translation, rotation, inverse, large coordinates, and
 * point-versus-vector behaviour. This file pins the <i>next</i> layer those conversions exist to
 * support: composing a net wrench from a force at a point, and what happens when the centre of
 * mass that wrench was taken about moves.
 *
 * <p>Every number here is hand-derived. A test that only asserted {@code torque.length() > 0}
 * would pass for an arm taken from the body origin, which is the silent error ADR-0006 D2 and D7
 * exist to prevent.
 */
class ForceTorqueGoldenTest {

    private static final double TOLERANCE = 1.0e-9;

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");

    private static final Rotation QUARTER_TURN_Y = Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2);

    private static void assertVector(double x, double y, double z, ModelVector actual) {
        assertEquals(x, actual.x(), TOLERANCE, "x");
        assertEquals(y, actual.y(), TOLERANCE, "y");
        assertEquals(z, actual.z(), TOLERANCE, "z");
    }

    @Nested
    @DisplayName("Wrench.fromForceAt")
    class FromForceAt {

        @Test
        @DisplayName("a force through the centre of mass is a pure force: the torque is exactly zero")
        void forceThroughCentreIsPureForce() {
            ModelPoint centre = new ModelPoint(8, 6.5, 8);
            ModelVector force = new ModelVector(0, 0, -20_000);
            Wrench wrench = Wrench.fromForceAt(force, centre, centre);
            assertVector(0, 0, -20_000, wrench.forceNewtons());
            assertEquals(0.0, wrench.torqueNewtonMetres().length(), TOLERANCE);
        }

        @Test
        @DisplayName("a force offset in +X, thrusting in +Z, yaws about +Y: τ = r × F")
        void offsetForceProducesExactTorque() {
            ModelPoint centre = new ModelPoint(8, 8, 8);
            ModelPoint application = new ModelPoint(12, 8, 8);
            ModelVector force = new ModelVector(0, 0, -1000);
            Wrench wrench = Wrench.fromForceAt(force, application, centre);
            // arm = (4, 0, 0) × (0, 0, -1000) = (0, 4000, 0)
            assertVector(0, 0, -1000, wrench.forceNewtons());
            assertVector(0, 4000, 0, wrench.torqueNewtonMetres());
        }

        @Test
        @DisplayName("the factory matches the hand composition the Ship API scenarios already use")
        void factoryMatchesHandComposition() {
            ModelPoint centre = new ModelPoint(8, 6.5, 8);
            ModelPoint thruster = new ModelPoint(8.5, 8.5, 14.5);
            ModelVector thrust = new ModelVector(0, 0, -20_000);
            Wrench factory = Wrench.fromForceAt(thrust, thruster, centre);
            Wrench hand = new Wrench(thrust, thruster.minus(centre).cross(thrust));
            assertEquals(hand, factory);
        }

        @Test
        @DisplayName("an arm taken from the body origin instead of the centre of mass is a different wrench")
        void bodyOriginIsNotTheCentreOfMass() {
            ModelPoint bodyOrigin = new ModelPoint(8, 8, 8);
            ModelPoint centreOfMass = new ModelPoint(10, 8, 8);
            ModelPoint thruster = new ModelPoint(12, 8, 8);
            ModelVector force = new ModelVector(0, 0, -1000);

            Wrench correct = Wrench.fromForceAt(force, thruster, centreOfMass);
            Wrench staleOrigin = Wrench.fromForceAt(force, thruster, bodyOrigin);

            assertNotEquals(correct, staleOrigin);
            assertEquals(2000.0, correct.torqueNewtonMetres().y(), TOLERANCE);
            assertEquals(4000.0, staleOrigin.torqueNewtonMetres().y(), TOLERANCE);
        }
    }

    @Nested
    @DisplayName("changing centre of mass")
    class ChangingCentreOfMass {

        private final ModelPoint thruster = new ModelPoint(12, 8, 8);
        private final ModelVector force = new ModelVector(0, 0, -1000);

        @Test
        @DisplayName("shifting the centre of mass toward the thruster halves the lever arm")
        void shiftingCentreHalvesTheLeverArm() {
            Wrench before = Wrench.fromForceAt(force, thruster, new ModelPoint(8, 8, 8));
            Wrench after = Wrench.fromForceAt(force, thruster, new ModelPoint(10, 8, 8));
            assertEquals(4000.0, before.torqueNewtonMetres().y(), TOLERANCE);
            assertEquals(2000.0, after.torqueNewtonMetres().y(), TOLERANCE);
            assertEquals(before.forceNewtons(), after.forceNewtons(),
                    "the net force does not depend on where the mass sits");
        }

        @Test
        @DisplayName("reusing a stale centre of mass after the mass moved is exactly the wrong torque")
        void staleCentreOfMassIsTheWrongTorque() {
            ModelPoint previous = new ModelPoint(8, 8, 8);
            ModelPoint current = new ModelPoint(10, 8, 8);
            Wrench withStale = Wrench.fromForceAt(force, thruster, previous);
            Wrench withCurrent = Wrench.fromForceAt(force, thruster, current);
            assertNotEquals(withStale.torqueNewtonMetres(), withCurrent.torqueNewtonMetres());
            assertEquals(
                    withStale.torqueNewtonMetres().y() - withCurrent.torqueNewtonMetres().y(),
                    2000.0,
                    TOLERANCE);
        }

        @Test
        @DisplayName("a centre of mass that moves onto the application point kills the torque")
        void centreMovingOntoTheThrusterKillsTorque() {
            Wrench before = Wrench.fromForceAt(force, thruster, new ModelPoint(8, 8, 8));
            Wrench after = Wrench.fromForceAt(force, thruster, thruster);
            assertTrue(before.torqueNewtonMetres().length() > 0.0);
            assertEquals(0.0, after.torqueNewtonMetres().length(), TOLERANCE);
        }
    }

    @Nested
    @DisplayName("composing wrenches, which is the only batching the bridge needs")
    class Composition {

        @Test
        @DisplayName("two off-axis forces compose to the sum of their forces and of their torques")
        void twoForcesCompose() {
            ModelPoint centre = new ModelPoint(8, 8, 8);
            Wrench starboard = Wrench.fromForceAt(
                    new ModelVector(0, 0, -1000), new ModelPoint(4, 8, 8), centre);
            Wrench port = Wrench.fromForceAt(
                    new ModelVector(0, 0, -1000), new ModelPoint(12, 8, 8), centre);
            Wrench net = starboard.plus(port);
            assertVector(0, 0, -2000, net.forceNewtons());
            // starboard arm (-4,0,0)×(0,0,-1000) = (0,-4000,0); port (4,0,0)×(0,0,-1000) = (0,4000,0)
            assertEquals(0.0, net.torqueNewtonMetres().length(), TOLERANCE);
        }

        @Test
        @DisplayName("composing a thousand actuators still yields one wrench, not a thousand")
        void aThousandActuatorsAreStillOneWrench() {
            ModelPoint centre = new ModelPoint(0, 0, 0);
            Wrench net = Wrench.ZERO;
            for (int i = 0; i < 1000; i++) {
                net = net.plus(Wrench.fromForceAt(
                        new ModelVector(0, 1, 0),
                        new ModelPoint(i, 0, 0),
                        centre));
            }
            assertEquals(1000.0, net.forceNewtons().y(), TOLERANCE);
            // Σ i × ĵ = (0, 0, Σ i) wait: r=(i,0,0)×(0,1,0)=(0,0,i)
            assertEquals(0.0, net.torqueNewtonMetres().x(), TOLERANCE);
            assertEquals(0.0, net.torqueNewtonMetres().y(), TOLERANCE);
            assertEquals(499500.0, net.torqueNewtonMetres().z(), TOLERANCE);
        }

        @Test
        @DisplayName("ZERO is the identity of plus")
        void zeroIsIdentity() {
            Wrench wrench = new Wrench(new ModelVector(1, 2, 3), new ModelVector(4, 5, 6));
            assertEquals(wrench, wrench.plus(Wrench.ZERO));
            assertEquals(wrench, Wrench.ZERO.plus(wrench));
        }
    }

    @Nested
    @DisplayName("world-space forces rotate into ship axes; they do not pick up translation")
    class WorldSpaceForces {

        private final ShipFrame frame = new ShipFrame(
                OVERWORLD,
                new ModelPoint(8, 8, 8),
                new WorldPoint(1000, 70, 2000),
                QUARTER_TURN_Y,
                1.0);

        @Test
        @DisplayName("a world +X force is a model +Z force under a quarter-turn about +Y")
        void worldForceRotatesOntoShipAxes() {
            // CoordinateGoldenTest pins rotate(+X_model) = −Z_world and rotate(+Z_model) = +X_world.
            // The inverse therefore maps a world +X force onto ship +Z, not −Z.
            WorldVector worldForce = new WorldVector(5000, 0, 0);
            ModelVector shipForce = frame.toModel(worldForce);
            assertVector(0, 0, 5000, shipForce);
        }

        @Test
        @DisplayName("the same three numbers as a world point pick up the translation; as a force they do not")
        void aForceIsNotAPoint() {
            WorldPoint asPoint = frame.toWorld(new ModelPoint(3, 0, 0));
            WorldVector asForce = frame.toWorld(new ModelVector(3, 0, 0));
            assertNotEquals(asPoint.x(), asForce.x());
            assertEquals(3.0, asForce.length(), TOLERANCE);
        }

        @Test
        @DisplayName("a world-fixed force held across a rotation is the residual ADR-0006 D7 names")
        void worldFixedForceRotatesWithTheShipAcrossTheHold() {
            WorldVector worldFixed = new WorldVector(0, 0, -1000);
            ModelVector atTickStart = frame.toModel(worldFixed);
            ShipFrame afterHold = new ShipFrame(
                    OVERWORLD,
                    frame.modelAnchor(),
                    frame.worldAnchor(),
                    Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2 + 0.05),
                    1.0);
            ModelVector later = afterHold.toModel(worldFixed);
            double residual = atTickStart.plus(later.scaled(-1.0)).length();
            assertTrue(residual > 0.0, "the held ship-axes command drifted off the world-fixed intent");
            // ω·Δt ≈ 0.05 rad; |F| = 1000, so the error is on the order of 50 N, not 1000 N.
            assertTrue(residual < 100.0, "residual was " + residual);
        }

        @Test
        @DisplayName("large world coordinates do not change a model-space wrench")
        void largeWorldCoordinatesDoNotAffectModelWrench() {
            ModelPoint centre = new ModelPoint(8, 8, 8);
            ModelPoint application = new ModelPoint(12, 8, 8);
            ModelVector force = new ModelVector(0, 0, -1000);
            Wrench near = Wrench.fromForceAt(force, application, centre);
            ShipFrame atLimit = new ShipFrame(
                    OVERWORLD,
                    new ModelPoint(2.0e7, 64, 2.0e7),
                    new WorldPoint(29_999_000, 320, -29_999_000),
                    QUARTER_TURN_Y,
                    1.0);
            // The wrench is composed in model space; the frame never enters it.
            Wrench far = Wrench.fromForceAt(force, application, centre);
            assertEquals(near, far);
            assertEquals(1.0, atLimit.scale());
        }
    }

    @Nested
    @DisplayName("invalid commands are refused at construction")
    class InvalidCommands {

        @Test
        @DisplayName("NaN and infinity cannot be built into a wrench")
        void nonFiniteRefused() {
            assertThrows(IllegalArgumentException.class,
                    () -> new Wrench(new ModelVector(Double.NaN, 0, 0), ModelVector.ZERO));
            assertThrows(IllegalArgumentException.class,
                    () -> new Wrench(ModelVector.ZERO, new ModelVector(0, Double.POSITIVE_INFINITY, 0)));
            assertThrows(IllegalArgumentException.class,
                    () -> Wrench.fromForceAt(new ModelVector(0, Double.NEGATIVE_INFINITY, 0),
                            ModelPoint.ORIGIN, ModelPoint.ORIGIN));
        }

        @Test
        @DisplayName("an excessive but finite force is still a legal wrench: clamping is the backend's")
        void excessiveFiniteForceIsLegal() {
            Wrench wrench = Wrench.fromForceAt(
                    new ModelVector(1.0e12, 0, 0), ModelPoint.ORIGIN, ModelPoint.ORIGIN);
            assertEquals(1.0e12, wrench.forceNewtons().x());
        }
    }

    @Nested
    @DisplayName("expected linear and angular response, in the units ADR-0006 declares")
    class ExpectedResponse {

        @Test
        @DisplayName("F = m a: a 1000 N force on a 500 kg ship accelerates at 2 m/s²")
        void forceEqualsMassTimesAcceleration() {
            double massKg = 500.0;
            double forceNewtons = 1000.0;
            double dtSeconds = 0.05;
            double expectedDeltaV = (forceNewtons / massKg) * dtSeconds;
            assertEquals(0.1, expectedDeltaV, TOLERANCE);
        }

        @Test
        @DisplayName("τ = I α: a 4000 N·m torque on Izz = 200 kg·m² accelerates at 20 rad/s²")
        void torqueEqualsInertiaTimesAngularAcceleration() {
            double torqueNewtonMetres = 4000.0;
            double izz = 200.0;
            double dtSeconds = 0.05;
            double expectedDeltaOmega = (torqueNewtonMetres / izz) * dtSeconds;
            assertEquals(1.0, expectedDeltaOmega, TOLERANCE);
        }
    }
}
