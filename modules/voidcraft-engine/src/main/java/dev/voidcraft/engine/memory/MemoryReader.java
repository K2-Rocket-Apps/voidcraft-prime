package dev.voidcraft.engine.memory;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Reads values in the order {@link MemoryWriter} wrote them. Whatever is not as it should be is an
 * {@link IllegalArgumentException} that says what is missing.
 */
public final class MemoryReader {

    private final List<Remembered> values;
    private int at;
    private Remembered last;

    public MemoryReader(List<Remembered> values) {
        this.values = values;
    }

    /** Whether the next value has this name. */
    public boolean comes(String what) {
        return at < values.size() && values.get(at).what().equals(what);
    }

    /** All that follows now and has one of these names. */
    public List<Remembered> run(Collection<String> names) {
        List<Remembered> run = new ArrayList<>();
        while (at < values.size() && names.contains(values.get(at).what())) {
            run.add(values.get(at++));
        }
        return run;
    }

    /** The body the last value was about. */
    public BodyId body() {
        return last.body();
    }

    /** The other body of the last value, or nothing for the ground. */
    public Optional<BodyId> other() {
        return last.other();
    }

    /** The block the last value was about. */
    public BlockCell cell() {
        return last.cell().orElseThrow(() -> wrong(last.what() + " without its block"));
    }

    public double plain(String what) {
        return next(what, MemoryValue.Plain.class).value();
    }

    public long whole(String what) {
        double value = plain(what);
        if (value != Math.rint(value)) {
            throw wrong(what + " is " + value);
        }
        return (long) value;
    }

    public int small(String what) {
        return Math.toIntExact(whole(what));
    }

    public boolean flag(String what) {
        return plain(what) != 0.0;
    }

    public <T> T one(String what, T[] of) {
        long number = whole(what);
        if (number < 0 || number >= of.length) {
            throw wrong(what + " is number " + number + " of " + of.length);
        }
        return of[(int) number];
    }

    public ModelVector inShip(String what) {
        return next(what, MemoryValue.InShip.class).value();
    }

    public WorldVector direction(String what) {
        return next(what, MemoryValue.Direction.class).value();
    }

    public WorldPoint point(String what) {
        return next(what, MemoryValue.Point.class).value();
    }

    public Rotation attitude(String what) {
        return next(what, MemoryValue.Attitude.class).value();
    }

    /** A cell of the ground. */
    public BlockCell ground(String what) {
        WorldPoint point = point(what);
        return new BlockCell((int) Math.floor(point.x()), (int) Math.floor(point.y()), (int) Math.floor(point.z()));
    }

    /** Nothing may follow any more. */
    public void end() {
        if (at < values.size()) {
            throw wrong("nobody knows what to do with \"" + values.get(at).what() + "\"");
        }
    }

    private <T extends MemoryValue> T next(String what, Class<T> kind) {
        if (!comes(what)) {
            throw wrong("\"" + what + "\" is missing" + (at < values.size() ? " before \"" + values.get(at).what()
                    + "\"" : " at the end"));
        }
        last = values.get(at++);
        if (!kind.isInstance(last.value())) {
            throw wrong("\"" + what + "\" is no " + kind.getSimpleName());
        }
        return kind.cast(last.value());
    }

    private static IllegalArgumentException wrong(String why) {
        return new IllegalArgumentException("this memory cannot be read: " + why);
    }
}
