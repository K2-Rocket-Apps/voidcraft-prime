package dev.voidcraft.model.collision;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;

/** Small builders shared by the Issue #646 contact tests. */
final class ContactFixtures {

    static final double ENDEAVOUR_KG = 2_499_300;
    static final double TEMPEST_KG = 251_000_000;
    static final WorldVector EAST = new WorldVector(1, 0, 0);
    static final WorldVector WEST = new WorldVector(-1, 0, 0);
    static final InertiaTensor UNIT = InertiaTensor.rowMajor(1, 0, 0, 0, 1, 0, 0, 0, 1);

    private ContactFixtures() {
    }

    static ContactBody.Free free(double mass, WorldPoint centre, WorldVector velocity) {
        return free(mass, centre, velocity, WorldVector.ZERO, Rotation.IDENTITY, sphere(mass, 10));
    }

    static ContactBody.Free free(double mass, WorldPoint centre, WorldVector velocity, WorldVector spin,
            Rotation axes, InertiaTensor inertia) {
        return new ContactBody.Free(mass, centre, velocity, spin, axes, inertia, 1);
    }

    /** A solid sphere of radius r: 2/5 m r^2 on every axis. */
    static InertiaTensor sphere(double mass, double radius) {
        double i = 0.4 * mass * radius * radius;
        return InertiaTensor.rowMajor(i, 0, 0, 0, i, 0, 0, 0, i);
    }

    static InertiaTensor diagonal(double x, double y, double z) {
        return InertiaTensor.rowMajor(x, 0, 0, 0, y, 0, 0, 0, z);
    }

    static ContactTrace solved(ContactInput input) {
        return assertInstanceOf(ContactSolution.Solved.class, ContactMath.solve(input)).trace();
    }

    static ContactSolution.Refusal refused(ContactInput input) {
        return assertInstanceOf(ContactSolution.Refused.class, ContactMath.solve(input)).refusal();
    }

    /**
     * Head-on: A moves east at {@code speed} into a stationary B, both centres on the x axis, contact between them. The
     * normal points from B toward A: west.
     */
    static ContactInput headOn(double massA, double massB, double speed, double restitution) {
        var a = free(massA, new WorldPoint(-50, 64, 0), new WorldVector(speed, 0, 0));
        var b = free(massB, new WorldPoint(50, 64, 0), WorldVector.ZERO);
        return ContactInput.of(a, b, new WorldPoint(0, 64, 0), WEST, restitution, 7);
    }

    /** A falls straight down at {@code speed} onto fixed ground; the normal is up. */
    static ContactInput ontoGround(double massA, double speed, double restitution) {
        var a = free(massA, new WorldPoint(0, 80, 0), new WorldVector(0, -speed, 0));
        return ContactInput.of(a, new ContactBody.Fixed(), new WorldPoint(0, 70, 0), new WorldVector(0, 1, 0),
                restitution, 3);
    }
}
