package dev.voidcraft.model.tractor;

import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;

/** Shared fixtures for the tractor model tests: bodies built directly from frames and masses. */
final class TractorBodies {

    static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");

    private TractorBodies() {
    }

    static ShipFrame frame(WorldPoint worldAnchor, Rotation rotation) {
        return new ShipFrame(OVERWORLD, ModelPoint.ORIGIN, worldAnchor, rotation, 1.0);
    }

    static InertiaTensor diagonal(double value) {
        return new InertiaTensor(value, 0, 0, 0, value, 0, 0, 0, value);
    }

    static TractorSpringMath.Body body(
            ShipFrame frame, double massKg, ModelPoint centreOfMass, InertiaTensor inertia,
            WorldVector linear, WorldVector angular) {
        return new TractorSpringMath.Body(frame, new MassProperties(massKg, centreOfMass), inertia, linear, angular);
    }

    static TractorSpringMath.Body still(
            ShipFrame frame, double massKg, ModelPoint centreOfMass, InertiaTensor inertia) {
        return body(frame, massKg, centreOfMass, inertia, WorldVector.ZERO, WorldVector.ZERO);
    }
}
