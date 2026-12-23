package dev.voidcraft.engine.memory;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Objects;

/**
 * Everything the solver remembers of one contact group, so that a crash can be saved in its middle and go on later, in
 * another place if need be. Whoever makes the solver remember one more thing adds it here and to the test of it.
 *
 * @param table the name and version of the table the bodies were built with
 */
public record GroupMemory(List<BodyId> bodies, String table, List<Remembered> values) {

    public GroupMemory {
        bodies = List.copyOf(bodies);
        Objects.requireNonNull(table, "table");
        values = List.copyOf(values);
    }

    /** The same group turned about the origin of the region and then shifted. */
    public GroupMemory moved(Rotation turn, WorldVector shift) {
        return new GroupMemory(bodies, table, values.stream().map(value -> new Remembered(value.what(), value.body(),
                value.other(), value.cell(), moved(value.value(), turn, shift))).toList());
    }

    private static MemoryValue moved(MemoryValue value, Rotation turn, WorldVector shift) {
        // Nothing is calculated without a turn, so that a shift changes no bit of a direction.
        boolean turns = !turn.equals(Rotation.IDENTITY);
        if (value instanceof MemoryValue.Direction direction && turns) {
            return new MemoryValue.Direction(turned(direction.value(), turn));
        } else if (value instanceof MemoryValue.Point point) {
            WorldVector from = point.value().minus(WorldPoint.ORIGIN);
            return new MemoryValue.Point(WorldPoint.ORIGIN.plus(turns ? turned(from, turn) : from).plus(shift));
        } else if (value instanceof MemoryValue.Attitude attitude && turns) {
            Rotation was = attitude.value();
            return new MemoryValue.Attitude(Rotation.normalized(
                    turn.w() * was.x() + turn.x() * was.w() + turn.y() * was.z() - turn.z() * was.y(),
                    turn.w() * was.y() - turn.x() * was.z() + turn.y() * was.w() + turn.z() * was.x(),
                    turn.w() * was.z() + turn.x() * was.y() - turn.y() * was.x() + turn.z() * was.w(),
                    turn.w() * was.w() - turn.x() * was.x() - turn.y() * was.y() - turn.z() * was.z()));
        }
        return value;
    }

    private static WorldVector turned(WorldVector way, Rotation turn) {
        return turn.rotate(new ModelVector(way.x(), way.y(), way.z()));
    }
}
