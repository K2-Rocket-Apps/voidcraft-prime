package dev.voidcraft.model.collision;

import static dev.voidcraft.model.collision.ContactFixtures.diagonal;
import static dev.voidcraft.model.collision.ContactFixtures.free;
import static dev.voidcraft.model.collision.ContactFixtures.solved;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * Issue #646: rotational contact kinematics, the inertia convention (model-axes tensor about the centre of mass) and
 * the momentum and energy the ideal impulse implies, against hand calculations and an independent world-space tensor.
 */
class ContactMathRotationTest {

    @Test
    void anOffAxisContactIsLighterThanTheReducedMassAndTheHandValueSaysByHowMuch() {
        // A: 1,000 kg, Izz = 2,000 kg m^2, moving east at 10 m/s into a fixed wall east of it (n = west), struck at
        // r = (1, 4, 0). r x n = (1, 4, 0) x (-1, 0, 0) = (0, 0, 4), so the compliance is 16 / 2,000 = 0.008 and
        // 1/m_eff = 1/1,000 + 0.008.
        var a = free(1000, new WorldPoint(0, 0, 0), new WorldVector(10, 0, 0), WorldVector.ZERO, Rotation.IDENTITY,
                diagonal(5000, 5000, 2000));
        ContactTrace offAxis = solved(ContactInput.of(a, new ContactBody.Fixed(), new WorldPoint(1, 4, 0),
                ContactFixtures.WEST, 0, 1));
        assertEquals(10, offAxis.closingSpeed());
        assertEquals(0.008, offAxis.bodyA().angularCompliance(), 1e-15);
        assertEquals(1 / 0.009, offAxis.effectiveNormalMassKg(), 1e-9);
        assertEquals(1000, offAxis.reducedMassKg());
        assertTrue(offAxis.effectiveNormalMassKg() < offAxis.reducedMassKg());
        // On the centreline the same body reduces to the translational formula.
        ContactTrace centreline = solved(ContactInput.of(a, new ContactBody.Fixed(), new WorldPoint(1, 0, 0),
                ContactFixtures.WEST, 0, 1));
        assertEquals(0, centreline.bodyA().angularCompliance());
        assertEquals(1000, centreline.effectiveNormalMassKg());
    }

    @Test
    void theSameBodyTurnedOnItsAxesGivesTheSameEffectiveMass() {
        // A body long along world x. Unturned, its long axis is model x: Ixx is the small moment.
        var unturned = free(50, new WorldPoint(0, 0, 0), new WorldVector(0, 0, 3), WorldVector.ZERO,
                Rotation.IDENTITY, diagonal(100, 900, 900));
        // The same physical body with its model axes turned a quarter about world y: model z now lies along world x,
        // so its long axis is model z and Izz is the small moment.
        Rotation quarter = Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2);
        assertEquals(1, quarter.rotate(new ModelVector(0, 0, 1)).x(), 1e-12);
        var turned = free(50, new WorldPoint(0, 0, 0), new WorldVector(0, 0, 3), WorldVector.ZERO, quarter,
                diagonal(900, 900, 100));
        var point = new WorldPoint(6, 0, 1);
        var normal = new WorldVector(0, 0, -1);
        ContactTrace one = solved(ContactInput.of(unturned, new ContactBody.Fixed(), point, normal, 0.3, 1));
        ContactTrace two = solved(ContactInput.of(turned, new ContactBody.Fixed(), point, normal, 0.3, 1));
        assertEquals(one.effectiveNormalMassKg(), two.effectiveNormalMassKg(), 1e-9);
        // r x n = (6, 0, 1) x (0, 0, -1) = (0, 6, 0): a turn about world y, whose moment is 900, so 36 / 900.
        assertEquals(36.0 / 900, one.bodyA().angularCompliance(), 1e-15);
        assertEquals(36.0 / 900, two.bodyA().angularCompliance(), 1e-15);
        // Turned a quarter about world x instead, world y is model -z: the compliance reads Izz, not Iyy. A kernel
        // that read the tensor on world axes would answer 36 / 900 here.
        var aboutX = free(50, new WorldPoint(0, 0, 0), new WorldVector(0, 0, 3), WorldVector.ZERO,
                Rotation.ofAxisAngle(1, 0, 0, Math.PI / 2), diagonal(100, 900, 9));
        ContactTrace three = solved(ContactInput.of(aboutX, new ContactBody.Fixed(), point, normal, 0.3, 1));
        assertEquals(36.0 / 9, three.bodyA().angularCompliance(), 1e-12);
    }

    @Test
    void opposedSpinsMoveTogetherAndMatchedSpinsCloseAtTheirTips() {
        // Two discs above and below the contact on z, the contact plane x = 0, n from B toward A = west.
        var a = new ContactBody.Free(10, new WorldPoint(0, 0, -1), WorldVector.ZERO, new WorldVector(0, 3, 0),
                Rotation.IDENTITY, diagonal(5, 5, 5), 1);
        var opposed = new ContactBody.Free(10, new WorldPoint(0, 0, 1), WorldVector.ZERO, new WorldVector(0, -3, 0),
                Rotation.IDENTITY, diagonal(5, 5, 5), 1);
        var matched = new ContactBody.Free(10, new WorldPoint(0, 0, 1), WorldVector.ZERO, new WorldVector(0, 3, 0),
                Rotation.IDENTITY, diagonal(5, 5, 5), 1);
        var origin = new WorldPoint(0, 0, 0);
        // A's tip: (0, 3, 0) x (0, 0, 1) = (3, 0, 0). The opposed disc's: (0, -3, 0) x (0, 0, -1) = (3, 0, 0).
        ContactTrace together = solved(ContactInput.of(a, opposed, origin, ContactFixtures.WEST, 0, 1));
        assertEquals(new WorldVector(3, 0, 0), together.bodyA().pointVelocity());
        assertEquals(new WorldVector(3, 0, 0), together.bodyB().pointVelocity());
        assertEquals(0, together.relativeVelocity().length());
        assertEquals(0, together.ledger().authorizedDissipated());
        // The matched disc's tip: (0, 3, 0) x (0, 0, -1) = (-3, 0, 0): the tips close at 6 m/s with neither centre
        // moving.
        ContactTrace closing = solved(ContactInput.of(a, matched, origin, ContactFixtures.WEST, 0, 1));
        assertEquals(6, closing.closingSpeed(), 1e-15);
        // r x n = (0, 0, 1) x (-1, 0, 0) = (0, -1, 0) for A, the same for B: 1/m_eff = 2/10 + 2/5.
        assertEquals(1 / 0.6, closing.effectiveNormalMassKg(), 1e-12);
    }

    @Test
    void aRotatingNacelleTipHitsAtOmegaTimesItsLength() {
        // A 2,000,000 kg hull spinning at 0.5 rad/s about y; a nacelle tip 120 m out along x meets a fixed asteroid
        // whose normal is +z (the tip moves -z: omega x r = (0, 0.5, 0) x (120, 0, 0) = (0, 0, -60)).
        double izz = 2.0e9;
        var hull = free(2_000_000, new WorldPoint(0, 0, 0), WorldVector.ZERO, new WorldVector(0, 0.5, 0),
                Rotation.IDENTITY, diagonal(1.0e9, izz, 3.0e9));
        ContactTrace trace = solved(ContactInput.of(hull, new ContactBody.Fixed(), new WorldPoint(120, 0, 0),
                new WorldVector(0, 0, 1), 0, 1));
        assertEquals(60, trace.closingSpeed(), 1e-12);
        // r x n = (120, 0, 0) x (0, 0, 1) = (0, -120, 0): compliance 14,400 / Iyy.
        assertEquals(14_400 / izz, trace.bodyA().angularCompliance(), 1e-20);
        double effective = 1 / (1 / 2_000_000.0 + 14_400 / izz);
        assertEquals(effective, trace.effectiveNormalMassKg(), 1e-6);
        assertTrue(effective < 2_000_000 / 7.0);
    }

    @Test
    void swappingTheBodiesAndTheNormalChangesNothingButWhichSideIsWhich() {
        Random random = new Random(646);
        for (int i = 0; i < 2_000; i++) {
            ContactInput input = randomPair(random, random.nextDouble());
            ContactTrace forward = solved(input);
            ContactTrace backward = solved(input.swapped());
            double scale = Math.max(1, forward.ledger().priorNormalEnergy());
            assertEquals(forward.closingSpeed(), backward.closingSpeed(), 1e-9);
            assertEquals(forward.slipSpeed(), backward.slipSpeed(), 1e-9);
            assertEquals(forward.ledger().priorNormalEnergy(), backward.ledger().priorNormalEnergy(), scale * 1e-12);
            assertEquals(forward.ledger().idealDissipated(), backward.ledger().idealDissipated(), scale * 1e-12);
            assertEquals(forward.effectiveNormalMassKg(), backward.effectiveNormalMassKg(),
                    forward.effectiveNormalMassKg() * 1e-12);
            assertEquals(forward.bodyA().idealImpulse().x(), backward.bodyB().idealImpulse().x(),
                    Math.max(1, forward.idealNormalImpulse()) * 1e-12);
        }
    }

    @Test
    void theModelSpaceProductEqualsTheWorldSpaceInverseTensorOfAnIndependentRotation() {
        Random random = new Random(11);
        for (int i = 0; i < 2_000; i++) {
            double mass = Math.exp(random.nextDouble() * Math.log(1.2e9));
            InertiaTensor tensor = randomTensor(random, mass);
            Rotation axes = randomRotation(random);
            var body = free(mass, new WorldPoint(1.0e6, 200, -3.0e6), WorldVector.ZERO, WorldVector.ZERO, axes,
                    tensor);
            WorldVector n = unit(random);
            WorldPoint point = new WorldPoint(1.0e6 + 40 * (random.nextDouble() - 0.5), 200 + 40 * random.nextDouble(),
                    -3.0e6 + 40 * (random.nextDouble() - 0.5));
            ContactTrace trace = solved(ContactInput.of(body, new ContactBody.Fixed(), point, n, 0, 1));
            WorldVector c = point.minus(body.centreOfMass()).cross(n);
            double expected = c.dot(solveWorld(tensor, axes, c));
            assertEquals(expected, trace.bodyA().angularCompliance(), Math.abs(expected) * 1e-9 + 1e-30);
        }
    }

    @Test
    void theIdealImpulseConservesMomentumAndLeavesExactlyTheIdealLoss() {
        Random random = new Random(42);
        for (int i = 0; i < 2_000; i++) {
            double e = random.nextDouble();
            ContactInput input = randomPair(random, e);
            ContactTrace trace = solved(input);
            var a = (ContactBody.Free) input.bodyA();
            var b = (ContactBody.Free) input.bodyB();
            var afterA = apply(a, trace.bodyA().idealImpulse(), trace.bodyA().leverArm());
            var afterB = apply(b, trace.bodyB().idealImpulse(), trace.bodyB().leverArm());
            // Momentum: m_A dv_A + m_B dv_B = 0.
            WorldVector momentum = afterA.linearVelocity().minus(a.linearVelocity()).scaled(a.massKg())
                    .plus(afterB.linearVelocity().minus(b.linearVelocity()).scaled(b.massKg()));
            // Tolerance: velocities near 300 m/s carry 7e-14 m/s of rounding each, times masses up to 1.2e9 kg.
            double carried = a.massKg() * a.linearVelocity().length() + b.massKg() * b.linearVelocity().length();
            assertEquals(0, momentum.length(), 1e-12 * carried + 1e-9 * trace.idealNormalImpulse());
            // Normal relative velocity after is -e times before: v_rel,after . n = e u.
            ContactTrace after = solved(ContactInput.of(afterA, afterB, input.point(), input.normalBToA(), e, 1));
            assertEquals(e * trace.closingSpeed(), after.signedNormalVelocity(),
                    1e-7 * Math.max(1, trace.closingSpeed()));
            // The pair's kinetic energy drops by exactly the ideal loss.
            ContactTrace measured = solved(input.withObservation(new ContactObservation(afterA, afterB, 0)));
            double loss = measured.ledger().observed().orElseThrow().observedDissipated();
            double scale = measured.ledger().observed().orElseThrow().preKinetic();
            assertEquals(trace.ledger().idealDissipated(), loss, scale * 1e-9 + 1e-6);
            assertTrue(measured.ledger().authorizedDissipated() <= trace.ledger().idealDissipated());
            assertEquals(ContactTrace.Basis.CONSISTENT, measured.ledger().basis(),
                    () -> "loss " + loss + " ideal " + trace.ledger().idealDissipated());
        }
    }

    /** The body after an impulse J at arm r: dv = J/m, d omega = I_world^-1 (r x J). */
    static ContactBody.Free apply(ContactBody.Free body, WorldVector impulse, WorldVector arm) {
        WorldVector dv = impulse.scaled(1 / body.massKg());
        WorldVector torque = arm.cross(impulse);
        WorldVector dw = body.axes().rotate(body.inertiaInModel().inverseTimes(body.axes().unrotate(torque)));
        return new ContactBody.Free(body.massKg(), body.centreOfMass(), body.linearVelocity().plus(dv),
                body.angularVelocity().plus(dw), body.axes(), body.inertiaInModel(), body.frameVersion());
    }

    /** A random closing pair of free bodies with random tensors, axes, velocities, spins and contact geometry. */
    static ContactInput randomPair(Random random, double restitution) {
        while (true) {
            WorldVector n = unit(random);
            WorldPoint point = new WorldPoint(3.0e7 * (random.nextDouble() - 0.5), 300 * random.nextDouble(),
                    3.0e7 * (random.nextDouble() - 0.5));
            ContactBody.Free a = randomBody(random, point.plus(n.scaled(5 + 30 * random.nextDouble()))
                    .plus(unit(random).scaled(10 * random.nextDouble())));
            ContactBody.Free b = randomBody(random, point.plus(n.scaled(-5 - 30 * random.nextDouble()))
                    .plus(unit(random).scaled(10 * random.nextDouble())));
            ContactInput input = ContactInput.of(a, b, point, n, restitution, 1 + random.nextInt(1000));
            if (solved(input).motion() == ContactTrace.Motion.CLOSING) {
                return input;
            }
        }
    }

    static ContactBody.Free randomBody(Random random, WorldPoint centre) {
        double mass = Math.exp(Math.log(10) + random.nextDouble() * Math.log(1.2e9 / 10));
        return new ContactBody.Free(mass, centre, unit(random).scaled(300 * random.nextDouble()),
                unit(random).scaled(2 * random.nextDouble()), randomRotation(random), randomTensor(random, mass), 1);
    }

    /** A box of random sides, its principal tensor turned on model axes by a random rotation: R D R^T. */
    static InertiaTensor randomTensor(Random random, double mass) {
        double x = 1 + 200 * random.nextDouble();
        double y = 1 + 200 * random.nextDouble();
        double z = 1 + 200 * random.nextDouble();
        double[] d = {mass / 12 * (y * y + z * z), mass / 12 * (x * x + z * z), mass / 12 * (x * x + y * y)};
        double[][] r = matrix(randomRotation(random));
        double[] m = new double[9];
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                double sum = 0;
                for (int k = 0; k < 3; k++) {
                    sum += r[i][k] * d[k] * r[j][k];
                }
                m[3 * i + j] = sum;
            }
        }
        // Exactly symmetric, as the adapter's tensor is.
        m[3] = m[1];
        m[6] = m[2];
        m[7] = m[5];
        return InertiaTensor.rowMajor(m[0], m[1], m[2], m[3], m[4], m[5], m[6], m[7], m[8]);
    }

    static Rotation randomRotation(Random random) {
        return Rotation.normalized(random.nextGaussian(), random.nextGaussian(), random.nextGaussian(),
                random.nextGaussian());
    }

    static WorldVector unit(Random random) {
        WorldVector v = new WorldVector(random.nextGaussian(), random.nextGaussian(), random.nextGaussian());
        return v.scaled(1 / v.length());
    }

    /** The rotation matrix of a unit quaternion (model to world), built from the standard formula, not Rotation. */
    static double[][] matrix(Rotation q) {
        double x = q.x();
        double y = q.y();
        double z = q.z();
        double w = q.w();
        return new double[][] {
            {1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)},
            {2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)},
            {2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)}};
    }

    /** {@code I_world^-1 c} by Gaussian elimination on {@code I_world = R I R^T}, independent of the kernel. */
    static WorldVector solveWorld(InertiaTensor t, Rotation axes, WorldVector c) {
        double[][] r = matrix(axes);
        double[][] m = {{t.ixx(), t.ixy(), t.ixz()}, {t.iyx(), t.iyy(), t.iyz()}, {t.izx(), t.izy(), t.izz()}};
        double[][] world = new double[3][4];
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                double sum = 0;
                for (int k = 0; k < 3; k++) {
                    for (int l = 0; l < 3; l++) {
                        sum += r[i][k] * m[k][l] * r[j][l];
                    }
                }
                world[i][j] = sum;
            }
        }
        world[0][3] = c.x();
        world[1][3] = c.y();
        world[2][3] = c.z();
        for (int col = 0; col < 3; col++) {
            int pivot = col;
            for (int row = col + 1; row < 3; row++) {
                if (Math.abs(world[row][col]) > Math.abs(world[pivot][col])) {
                    pivot = row;
                }
            }
            double[] swap = world[col];
            world[col] = world[pivot];
            world[pivot] = swap;
            for (int row = 0; row < 3; row++) {
                if (row != col) {
                    double factor = world[row][col] / world[col][col];
                    for (int k = col; k < 4; k++) {
                        world[row][k] -= factor * world[col][k];
                    }
                }
            }
        }
        return new WorldVector(world[0][3] / world[0][0], world[1][3] / world[1][1], world[2][3] / world[2][2]);
    }
}
