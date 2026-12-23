package dev.voidcraft.engine.memory;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Writes values down one after the other. {@link MemoryReader} reads them in the same order. */
public final class MemoryWriter {

    private final List<Remembered> values = new ArrayList<>();
    private BodyId body;
    private Optional<BodyId> other = Optional.empty();
    private Optional<BlockCell> cell = Optional.empty();

    /** What follows is about this body. */
    public MemoryWriter about(BodyId next) {
        body = next;
        other = Optional.empty();
        cell = Optional.empty();
        return this;
    }

    /** What follows is about the two. Null is the ground. */
    public MemoryWriter against(BodyId next) {
        other = Optional.ofNullable(next);
        return this;
    }

    /** What follows is about a block of the body. */
    public MemoryWriter in(BlockCell next) {
        cell = Optional.of(next);
        return this;
    }

    public MemoryWriter plain(String what, double value) {
        return value(what, new MemoryValue.Plain(value));
    }

    public MemoryWriter flag(String what, boolean value) {
        return plain(what, value ? 1.0 : 0.0);
    }

    public MemoryWriter one(String what, Enum<?> value) {
        return plain(what, value.ordinal());
    }

    public MemoryWriter inShip(String what, ModelVector value) {
        return value(what, new MemoryValue.InShip(value));
    }

    public MemoryWriter direction(String what, WorldVector value) {
        return value(what, new MemoryValue.Direction(value));
    }

    public MemoryWriter point(String what, WorldPoint value) {
        return value(what, new MemoryValue.Point(value));
    }

    public MemoryWriter attitude(String what, Rotation value) {
        return value(what, new MemoryValue.Attitude(value));
    }

    /** A cell of the ground. It is written as the point in its middle, so that it moves with the group. */
    public MemoryWriter ground(String what, BlockCell value) {
        return point(what, new WorldPoint(value.x() + 0.5, value.y() + 0.5, value.z() + 0.5));
    }

    private MemoryWriter value(String what, MemoryValue value) {
        values.add(new Remembered(what, body, other, cell, value));
        return this;
    }

    public void all(List<Remembered> more) {
        values.addAll(more);
    }

    public List<Remembered> values() {
        return List.copyOf(values);
    }
}
