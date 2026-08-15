package dev.voidcraft.domain.bridge;

import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.physics.PhysicsResultFrame;
import dev.voidcraft.model.physics.Wrench;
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

/**
 * Payload builders shared by the bridge tests.
 *
 * <p>Nothing here is a stub: every value is a real record built through its real constructor, so a
 * test that builds a frame is also asserting that the frame is constructible. The bridge's whole
 * job is moving these between two threads without either of them holding a mutable reference.
 */
final class PhysicsBridgeFixture {

    static final ShipKey SHIP = new ShipKey(1L);
    static final ShipHandle FIRST = new ShipHandle(SHIP, ShipEpoch.INITIAL);
    static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");

    private PhysicsBridgeFixture() {
    }

    static ShipHandle nextIncarnationOf(ShipHandle handle) {
        return new ShipHandle(handle.ship(), handle.epoch().next());
    }

    static ActuatorFrame actuator(ShipHandle ship, long frameVersion) {
        return actuator(ship, frameVersion, ActuatorGeneration.INITIAL);
    }

    static ActuatorFrame actuator(ShipHandle ship, long frameVersion, ActuatorGeneration generation) {
        return new ActuatorFrame(
                ship,
                frameVersion,
                new TickStamp(frameVersion),
                generation,
                new Wrench(new ModelVector(0, frameVersion, 0), ModelVector.ZERO));
    }

    static PhysicsResultFrame result(ShipHandle ship, long frameVersion, long physTickIndex) {
        return new PhysicsResultFrame(
                ship,
                frameVersion,
                ActuatorGeneration.INITIAL,
                kinematics(ship, physTickIndex));
    }

    static ShipKinematics kinematics(ShipHandle ship, long physTickIndex) {
        return new ShipKinematics(
                ship,
                unitFrame(),
                new MassProperties(1000.0, new ModelPoint(8, 6.5, 8)),
                new InertiaTensor(1000.0, 0, 0, 0, 1000.0, 0, 0, 0, 1000.0),
                WorldVector.ZERO,
                WorldVector.ZERO,
                new TickStamp(physTickIndex),
                physTickIndex);
    }

    static ShipFrame unitFrame() {
        return new ShipFrame(
                OVERWORLD,
                new ModelPoint(8, 8, 8),
                new WorldPoint(1000, 70, 2000),
                Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2),
                1.0);
    }
}
