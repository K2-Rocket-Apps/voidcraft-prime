package dev.voidcraft.engine.memory;

import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;

/**
 * One value the solver remembers. Its kind says what has to happen to it when a group is turned and moved to another
 * place: a plain number and a value in a ship's axes stay as they are, a direction is turned, a point is turned and
 * moved. How a ship lies is turned as well.
 */
public sealed interface MemoryValue permits MemoryValue.Plain, MemoryValue.InShip, MemoryValue.Direction,
        MemoryValue.Point, MemoryValue.Attitude {

    /** A plain number. */
    record Plain(double value) implements MemoryValue {
    }

    /** A value in the axes of the body it belongs to. */
    record InShip(ModelVector value) implements MemoryValue {
    }

    /** A direction or a speed in the region. */
    record Direction(WorldVector value) implements MemoryValue {
    }

    /** A place in the region. */
    record Point(WorldPoint value) implements MemoryValue {
    }

    /** How a body lies in the region. */
    record Attitude(Rotation value) implements MemoryValue {
    }
}
