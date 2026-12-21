package dev.voidcraft.domain.collision;

import dev.voidcraft.domain.collision.CollisionWitnessTracker.Classification;
import dev.voidcraft.domain.collision.CollisionWitnessTracker.Pose;
import dev.voidcraft.domain.collision.CollisionWitnessTracker.Reason;
import dev.voidcraft.domain.collision.CollisionWitnessTracker.Report;
import dev.voidcraft.domain.collision.CollisionWitnessTracker.Result;
import dev.voidcraft.model.collision.CollisionConfig;
import dev.voidcraft.model.collision.CollisionDimension;
import dev.voidcraft.model.collision.CollisionGate;
import dev.voidcraft.model.collision.CollisionWitness;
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
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Synthetic A2 reports for Issue #647's tests: real {@link CollisionWitness} values (A3 solves them), touching facts
 * and poses, with no world. Every ship is 1,000 kg with a unit inertia, unturned, its model origin at its frame's
 * anchor.
 */
final class EpisodeFixtures {

    static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    static final double MASS = 1_000;
    static final ModelPoint CONTACT_ON_A = new ModelPoint(0.5, 0, 0.5);
    static final InertiaTensor INERTIA = InertiaTensor.rowMajor(1_000, 0, 0, 0, 1_000, 0, 0, 0, 1_000);

    /** Every damage gate on, so work stays pending for a planner. */
    static final CollisionConfig OPEN = new CollisionConfig(
            EnumSet.of(CollisionGate.SHIP_TERRAIN_DAMAGE, CollisionGate.SHIP_SHIP_DAMAGE),
            EnumSet.allOf(CollisionDimension.class), CollisionConfig.GATES_OFF.caps(), Optional.empty());

    private EpisodeFixtures() {
    }

    static ShipHandle ship(long key) {
        return new ShipHandle(new ShipKey(key), ShipEpoch.INITIAL);
    }

    static ShipHandle ship(long key, long epoch) {
        return new ShipHandle(new ShipKey(key), new ShipEpoch(epoch));
    }

    static ShipFrame frame(DimensionKey dimension, double x, double y, double z) {
        return new ShipFrame(dimension, ModelPoint.ORIGIN, new WorldPoint(x, y, z), Rotation.IDENTITY, 1);
    }

    /**
     * Ship {@code a} falls at {@code speed} onto the ground at y = 64; its model point (0.5, 0, 0.5) touches (x+0.5,
     * 64, z+0.5). The normal is up (from the ground toward the ship). Ideal inelastic loss: ½ m v².
     */
    static CollisionWitness ontoGround(ShipHandle a, long callback, double speed, double x, double z,
            BlockCell cellA) {
        ShipFrame frame = frame(SPACE, x, 64, z);
        WorldVector velocity = new WorldVector(0, -speed, 0);
        CollisionWitness.Body body = body(a, frame, velocity, callback, cellA, new ModelPoint(cellA.x() + 0.5, 0,
                cellA.z() + 0.5), new ModelVector(0, 1, 0), new WorldVector(0, MASS * speed, 0));
        WorldPoint point = frame.toWorld(body.point());
        return new CollisionWitness(SPACE, body, new CollisionWitness.Terrain(
                new BlockCell((int) Math.floor(point.x()), 63, (int) Math.floor(point.z())), 1), point,
                new WorldVector(0, 1, 0), 0.5, speed, Optional.empty(), CollisionWitness.Confidence.MEASURED,
                new CollisionWitness.Engine("fake", "test"),
                CollisionWitness.Provenance.SWEPT_OCCUPIED_CELLS_AND_BODY_RESPONSE, 0);
    }

    /**
     * As {@link #ontoGround(ShipHandle, long, double)} with the body's published mass and centre of mass changed, as
     * after a crush commit removed blocks (Issue #666, B8).
     */
    static CollisionWitness ontoGround(ShipHandle a, long callback, double speed, double massKg, ModelPoint centre) {
        CollisionWitness base = ontoGround(a, callback, speed);
        CollisionWitness.Body body = base.bodyA();
        MassProperties mass = new MassProperties(massKg, centre);
        return new CollisionWitness(base.dimension(), new CollisionWitness.Body(withMass(body.before(), mass),
                withMass(body.beforeResponse(), mass), withMass(body.after(), mass), body.contactFrame(), body.cell(),
                body.point(), body.normal(), body.preContactPointVelocity(),
                Optional.of(new WorldVector(0, massKg * speed, 0))), base.bodyB(), base.point(), base.normal(),
                base.stepFraction(), base.closingSpeed(), base.engineImpulse(), base.confidence(), base.engine(),
                base.provenance(), base.separationMetres());
    }

    private static CollisionWitness.Sample withMass(CollisionWitness.Sample sample, MassProperties mass) {
        ShipKinematics k = sample.kinematics();
        return new CollisionWitness.Sample(new ShipKinematics(k.ship(), k.frame(), mass, k.momentOfInertia(),
                k.linearVelocityMetresPerSecond(), k.angularVelocityRadiansPerSecond(), k.sourceTick(),
                k.physTickIndex()), sample.actuatorGeneration(), sample.frameVersion(), sample.callback(),
                sample.capturedNanos());
    }

    /**
     * Ship {@code a} moving at {@code velocity} meets terrain whose surface normal (from the world toward the ship) is
     * {@code normal}, a unit vector: a floor (+y), a wall (horizontal), an overhang (-y) or a slope (Issue #650, B3).
     */
    static CollisionWitness againstTerrain(ShipHandle a, long callback, WorldVector velocity, WorldVector normal) {
        ShipFrame frame = frame(SPACE, 0, 64, 0);
        double closing = Math.max(0, -velocity.dot(normal));
        BlockCell cell = new BlockCell(0, 0, 0);
        CollisionWitness.Body body = body(a, frame, velocity, callback, cell, new ModelPoint(0.5, 0, 0.5),
                new ModelVector(normal.x(), normal.y(), normal.z()), normal.scaled(MASS * closing));
        WorldPoint point = frame.toWorld(body.point());
        return new CollisionWitness(SPACE, body, new CollisionWitness.Terrain(new BlockCell(0, 63, 0), 1), point,
                normal, 0.5, closing, Optional.empty(), CollisionWitness.Confidence.MEASURED,
                new CollisionWitness.Engine("fake", "test"),
                CollisionWitness.Provenance.SWEPT_OCCUPIED_CELLS_AND_BODY_RESPONSE, 0);
    }

    /**
     * Issue #676 (C9): ship {@code a} slides along the ground at y = 64 at {@code slip} m/s in +x, pressed down with
     * {@code normalImpulse} N s over the step, and leaves it at {@code slipAfter} m/s.
     */
    static CollisionWitness sliding(ShipHandle a, long callback, double slip, double slipAfter, double normalImpulse) {
        ShipFrame frame = frame(SPACE, 0, 64, 0);
        MassProperties mass = new MassProperties(MASS, new ModelPoint(0.5, 0.5, 0.5));
        // Gravity presses a sliding hull into the ground every step: a small closing speed, as A2 measures it.
        WorldVector velocity = new WorldVector(slip, -0.5, 0);
        CollisionWitness.Sample before = new CollisionWitness.Sample(new ShipKinematics(a, frame, mass, INERTIA,
                velocity, WorldVector.ZERO, new TickStamp(1), callback), ActuatorGeneration.INITIAL, 1, callback,
                callback);
        CollisionWitness.Sample after = new CollisionWitness.Sample(new ShipKinematics(a, frame, mass, INERTIA,
                new WorldVector(slipAfter, 0, 0), WorldVector.ZERO, new TickStamp(1), callback + 1),
                ActuatorGeneration.INITIAL, 1, callback + 1, callback + 1);
        CollisionWitness.Body body = new CollisionWitness.Body(before, before, after, frame, new BlockCell(0, 0, 0),
                new ModelPoint(0.5, 0, 0.5), new ModelVector(0, 1, 0), velocity,
                Optional.of(new WorldVector(MASS * (slipAfter - slip), normalImpulse, 0)));
        WorldPoint point = frame.toWorld(body.point());
        return new CollisionWitness(SPACE, body, new CollisionWitness.Terrain(new BlockCell(0, 63, 0), 1), point,
                new WorldVector(0, 1, 0), 0.5, 0.5, Optional.empty(), CollisionWitness.Confidence.MEASURED,
                new CollisionWitness.Engine("fake", "test"),
                CollisionWitness.Provenance.SWEPT_OCCUPIED_CELLS_AND_BODY_RESPONSE, 0);
    }

    static CollisionWitness ontoGround(ShipHandle a, long callback, double speed) {
        return ontoGround(a, callback, speed, 0, 0, new BlockCell(0, 0, 0));
    }

    /**
     * Ship {@code a} (smaller key), at x = 0 moving +x at {@code speed}, strikes ship {@code b} at rest whose model
     * origin is at x = 1: A's model point (1, 0.5, 0.5) touches B's (0, 0.5, 0.5). The normal from B to A is -x.
     */
    static CollisionWitness shipOnShip(ShipHandle a, ShipHandle b, long callback, double speed, double y,
            BlockCell cellA) {
        ShipFrame frameA = frame(SPACE, 0, y, 0);
        ShipFrame frameB = frame(SPACE, 1, y, 0);
        ModelPoint onA = new ModelPoint(1, cellA.y() + 0.5, 0.5);
        ModelPoint onB = new ModelPoint(0, cellA.y() + 0.5, 0.5);
        CollisionWitness.Body bodyA = body(a, frameA, new WorldVector(speed, 0, 0), callback, cellA, onA,
                new ModelVector(-1, 0, 0), new WorldVector(-MASS * speed / 2, 0, 0));
        CollisionWitness.Body bodyB = body(b, frameB, WorldVector.ZERO, callback, new BlockCell(0, cellA.y(), 0), onB,
                new ModelVector(-1, 0, 0), new WorldVector(MASS * speed / 2, 0, 0));
        return new CollisionWitness(SPACE, bodyA, bodyB, frameA.toWorld(onA), new WorldVector(-1, 0, 0), 0.5, speed,
                Optional.empty(), CollisionWitness.Confidence.MEASURED, new CollisionWitness.Engine("fake", "test"),
                CollisionWitness.Provenance.SWEPT_OCCUPIED_CELLS_AND_BODY_RESPONSE, 0);
    }

    private static CollisionWitness.Body body(ShipHandle ship, ShipFrame frame, WorldVector velocity, long callback,
            BlockCell cell, ModelPoint point, ModelVector normal, WorldVector impulse) {
        MassProperties mass = new MassProperties(MASS, new ModelPoint(0.5, 0.5, 0.5));
        CollisionWitness.Sample before = new CollisionWitness.Sample(new ShipKinematics(ship, frame, mass, INERTIA,
                velocity, WorldVector.ZERO, new TickStamp(1), callback), ActuatorGeneration.INITIAL, 1, callback,
                callback);
        CollisionWitness.Sample after = new CollisionWitness.Sample(new ShipKinematics(ship, frame, mass, INERTIA,
                velocity, WorldVector.ZERO, new TickStamp(1), callback + 1), ActuatorGeneration.INITIAL, 1,
                callback + 1, callback + 1);
        return new CollisionWitness.Body(before, before, after, frame, cell, point, normal, velocity,
                Optional.of(impulse));
    }

    static Result impact(CollisionWitness witness) {
        return new Result(Classification.VALIDATED, Reason.MEASURED, witness.bodyA().after().callback(),
                witness.bodyA().before().kinematics().ship(), witness.bodyB() instanceof CollisionWitness.Body b
                        ? Optional.of(b.before().kinematics().ship()) : Optional.empty(), Optional.of(witness));
    }

    static Result touching(ShipHandle a, Optional<ShipHandle> b, long callback) {
        return new Result(Classification.NON_DAMAGING_REST, Reason.TOUCHING, callback, a, b, Optional.empty());
    }

    static Pose pose(ShipHandle ship, long callback, double x, double y, double z) {
        return new Pose(SPACE, callback, callback, ship, frame(SPACE, x, y, z));
    }

    static Report report(List<Result> results, List<Pose> poses) {
        return new Report(results, Map.of(), 0, 0, 0, 0, 0, List.of(), 0, 0, poses);
    }

    static Report report(Result... results) {
        return report(List.of(results), List.of());
    }

    /** A ship at rest on the ground: touching and posed where it landed, steps {@code from} to {@code to}. */
    static Report resting(ShipHandle a, long from, long to) {
        List<Result> results = new ArrayList<>();
        List<Pose> poses = new ArrayList<>();
        for (long callback = from; callback <= to; callback++) {
            results.add(touching(a, Optional.empty(), callback));
            poses.add(pose(a, callback, 0, 64, 0));
        }
        return report(results, poses);
    }

    /** Ship {@code a} posed {@code height} metres above where it landed, steps {@code from} to {@code to}. */
    static Report lifted(ShipHandle a, long from, long to, double height) {
        List<Pose> poses = new ArrayList<>();
        for (long callback = from; callback <= to; callback++) {
            poses.add(pose(a, callback, 0, 64 + height, 0));
        }
        return report(List.of(), poses);
    }
}
