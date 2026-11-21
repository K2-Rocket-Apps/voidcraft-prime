package dev.voidcraft.model.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Issue #646: a witness of a spinning, turned hull struck off-centre, at a contact frame that is not the sample's own
 * frame. A2's tracker takes the point velocity from the sample's velocities and the centre of mass placed by the
 * contact frame; the kernel must read the witness the same way, and refuse one built any other way.
 */
class ContactMathWitnessTest {

    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final ModelPoint CENTRE = new ModelPoint(0.5, 0.5, 0.5);
    private static final ShipHandle SHIP = new ShipHandle(new ShipKey(7), ShipEpoch.INITIAL);
    private static final WorldVector VELOCITY = new WorldVector(5, -1, 2);
    private static final WorldVector SPIN = new WorldVector(0.1, 0.8, -0.3);

    @Test
    void theKernelPlacesTheCentreOfMassByTheContactFrame() {
        var sampleFrame = frame(new WorldPoint(100, 64, 50), Rotation.ofAxisAngle(0, 1, 0, 0.5));
        // The contact is half a step later: the hull has moved and turned.
        var contactFrame = frame(new WorldPoint(100.04, 63.99, 50.02), Rotation.ofAxisAngle(0.1, 1, -0.3, 0.507));
        var modelPoint = new ModelPoint(6.5, 0.5, -2.5);
        WorldPoint point = contactFrame.toWorld(modelPoint);
        WorldVector tracker = pointVelocity(point, contactFrame);
        var solved = assertInstanceOf(ContactSolution.Solved.class,
                ContactMath.solve(witness(sampleFrame, contactFrame, modelPoint, tracker), 0.3));
        ContactTrace trace = solved.trace();
        assertEquals(tracker, trace.bodyA().pointVelocity());
        assertEquals(tracker.length(), trace.closingSpeed(), 1e-12);
        assertEquals(contactFrame.toWorld(CENTRE), trace.bodyA().centreOfMass().orElseThrow());
        // A lever arm of (6, 0, -3) and a spin of 0.86 rad/s: the tip speed differs measurably by frame.
        WorldVector bySampleFrame = pointVelocity(point, sampleFrame);
        assertEquals(true, bySampleFrame.minus(tracker).length() > 1.0e-3);
        var refused = assertInstanceOf(ContactSolution.Refused.class,
                ContactMath.solve(witness(sampleFrame, contactFrame, modelPoint, bySampleFrame), 0.3));
        assertEquals(ContactSolution.Refusal.WITNESS_INCONSISTENT, refused.refusal());
    }

    /** {@code v + omega x (p - c)} with the centre placed by {@code placement}, as the tracker computes it. */
    private static WorldVector pointVelocity(WorldPoint point, ShipFrame placement) {
        return VELOCITY.plus(SPIN.cross(point.minus(placement.toWorld(CENTRE))));
    }

    private static ShipFrame frame(WorldPoint anchor, Rotation rotation) {
        return new ShipFrame(SPACE, ModelPoint.ORIGIN, anchor, rotation, 1);
    }

    private static CollisionWitness witness(ShipFrame sampleFrame, ShipFrame contactFrame, ModelPoint modelPoint,
            WorldVector pointVelocity) {
        var inertia = InertiaTensor.rowMajor(4000, 120, -60, 120, 9000, 30, -60, 30, 7000);
        var mass = new MassProperties(1000, CENTRE);
        var before = new CollisionWitness.Sample(new ShipKinematics(SHIP, sampleFrame, mass, inertia, VELOCITY, SPIN,
                new TickStamp(3), 10), ActuatorGeneration.INITIAL, 1, 10, 10);
        var after = new CollisionWitness.Sample(new ShipKinematics(SHIP, sampleFrame, mass, inertia, VELOCITY, SPIN,
                new TickStamp(3), 11), ActuatorGeneration.INITIAL, 1, 11, 11);
        // The normal opposes the point velocity, so the closing speed is its length.
        WorldVector normal = pointVelocity.scaled(-1 / pointVelocity.length());
        var body = new CollisionWitness.Body(before, before, after, contactFrame, new BlockCell(6, 0, -3), modelPoint,
                contactFrame.toModel(normal), pointVelocity, Optional.of(new WorldVector(-100, 0, 0)));
        WorldPoint point = contactFrame.toWorld(modelPoint);
        return new CollisionWitness(SPACE, body, new CollisionWitness.Terrain(new BlockCell(107, 64, 47), 1), point,
                normal, 0.5, pointVelocity.length(), Optional.empty(), CollisionWitness.Confidence.MEASURED,
                new CollisionWitness.Engine("fake", "test"),
                CollisionWitness.Provenance.SWEPT_OCCUPIED_CELLS_AND_BODY_RESPONSE, 0);
    }
}
