package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.memory.MemoryValue;
import dev.voidcraft.engine.memory.Remembered;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Writes the hooks of a contact out and reads them back. Each hook has consecutive values, and the hooks
 * keep their order. All of it is plain or in the axes of a body, so it stays as it is when a group is turned or moved.
 */
final class HookMemory {

    private static final String PLACE = "hook place";
    private static final String WAY = "hook way";
    private static final String DEEPEST = "hook deepest place";
    private static final String AREA = "hook area";
    private static final String DEPTH = "hook driven in";
    private static final String TAKEN = "hook taken";
    private static final String U = "hook first arm";
    private static final String V = "hook second arm";
    private static final String CAUGHT_U = "hook first arm in other block";
    private static final String CAUGHT_V = "hook second arm in other block";
    private static final String CLEAR = "hook clear";
    private static final String SLACK = "hook unpaid travel";
    /** The values of one hook, in their order. Earlier saves have the first six or eleven. */
    static final List<String> NAMES = List.of(PLACE, WAY, DEEPEST, AREA, DEPTH, TAKEN,
            U, V, CAUGHT_U, CAUGHT_V, CLEAR, SLACK, "travel 0", "travel 1", "travel 2", "travel 3");

    private HookMemory() {
    }

    /** The hooks of a contact. What names a body first is about a place or a block of that one. */
    static List<Remembered> write(LiveContact contact) {
        List<Remembered> out = new ArrayList<>();
        for (Hook hook : contact.hooks) {
            BodyId first = contact.id.first();
            BodyId second = contact.id.second().orElseThrow();
            BodyId driver = hook.firstDrives ? first : second;
            BodyId taker = hook.firstDrives ? second : first;
            Optional<BlockCell> cell = Optional.ofNullable(hook.of(hook.firstDrives));
            Optional<BlockCell> other = Optional.ofNullable(hook.of(!hook.firstDrives));
            out.add(new Remembered(PLACE, driver, Optional.of(taker), cell, inShip(hook.place)));
            out.add(new Remembered(WAY, driver, Optional.of(taker), cell, inShip(hook.way)));
            out.add(new Remembered(DEEPEST, taker, Optional.of(driver), other, inShip(hook.deepest)));
            out.add(new Remembered(AREA, driver, Optional.of(taker), cell, new MemoryValue.Plain(hook.area)));
            out.add(new Remembered(DEPTH, driver, Optional.of(taker), cell, new MemoryValue.Plain(hook.depth)));
            out.add(new Remembered(TAKEN, driver, Optional.of(taker), cell, new MemoryValue.Plain(hook.taken)));
            if (hook.span != null) {
                out.add(new Remembered(U, driver, Optional.of(taker), cell, new MemoryValue.InShip(hook.span.u())));
                out.add(new Remembered(V, driver, Optional.of(taker), cell, new MemoryValue.InShip(hook.span.v())));
                out.add(new Remembered(CAUGHT_U, taker, Optional.of(driver), other,
                        new MemoryValue.InShip(hook.span.caughtU())));
                out.add(new Remembered(CAUGHT_V, taker, Optional.of(driver), other,
                        new MemoryValue.InShip(hook.span.caughtV())));
                out.add(new Remembered(CLEAR, driver, Optional.of(taker), cell, new MemoryValue.Plain(hook.clear)));
                if (hook.slack > 0) {
                    out.add(new Remembered(SLACK, driver, Optional.of(taker), cell, new MemoryValue.Plain(hook.slack)));
                    if (hook.uneven()) {
                        for (int point = 0; point < 4; point++) {
                            out.add(new Remembered(NAMES.get(12 + point), driver, Optional.of(taker), cell,
                                    new MemoryValue.Plain(hook.gap(point))));
                        }
                    }
                }
            }
        }
        return out;
    }

    /** Hooks the two of a contact as they were when these values were written. */
    static void read(LiveContact contact, List<Remembered> values) {
        contact.hooks.clear();
        List<Remembered> hooks = values.stream().filter(value -> NAMES.contains(value.what())).toList();
        for (int at = 0; at < hooks.size();) {
            boolean arms = at + 6 < hooks.size() && hooks.get(at + 6).what().equals(U);
            boolean slack = arms && at + 11 < hooks.size() && hooks.get(at + 11).what().equals(SLACK);
            boolean uneven = slack && at + 12 < hooks.size() && hooks.get(at + 12).what().equals(NAMES.get(12));
            int length = uneven ? 16 : slack ? 12 : arms ? 11 : 6;
            if (at + length > hooks.size()) {
                throw new IllegalArgumentException("incomplete hook");
            }
            for (int of = 0; of < length; of++) {
                if (!hooks.get(at + of).what().equals(NAMES.get(of))) {
                    throw new IllegalArgumentException("a hook misses its value \"" + NAMES.get(of) + "\"");
                }
            }
            Hook hook = new Hook();
            hook.firstDrives = hooks.get(at).body().equals(contact.id.first());
            hook.of(hook.firstDrives, hooks.get(at).cell().orElse(null));
            hook.of(!hook.firstDrives, hooks.get(at + 2).cell().orElse(null));
            hook.place = numbers(hooks.get(at));
            hook.way = numbers(hooks.get(at + 1));
            hook.deepest = numbers(hooks.get(at + 2));
            hook.area = number(hooks.get(at + 3));
            hook.depth = number(hooks.get(at + 4));
            hook.taken = number(hooks.get(at + 5));
            if (arms) {
                hook.span = new Hook.Span(vector(hooks.get(at + 6)), vector(hooks.get(at + 7)),
                        vector(hooks.get(at + 8)), vector(hooks.get(at + 9)));
                hook.clear = (int) number(hooks.get(at + 10));
                hook.slack = slack ? number(hooks.get(at + 11)) : 0;
                if (uneven) {
                    double[] gaps = new double[4];
                    for (int point = 0; point < 4; point++) {
                        gaps[point] = number(hooks.get(at + 12 + point));
                    }
                    hook.distances(gaps);
                }
            }
            contact.hooks.add(hook);
            at += length;
        }
    }

    private static MemoryValue inShip(double[] value) {
        return new MemoryValue.InShip(new ModelVector(value[0], value[1], value[2]));
    }

    private static ModelVector vector(Remembered value) {
        return ((MemoryValue.InShip) value.value()).value();
    }

    private static double[] numbers(Remembered value) {
        ModelVector vector = vector(value);
        return new double[] {vector.x(), vector.y(), vector.z()};
    }

    private static double number(Remembered value) {
        return ((MemoryValue.Plain) value.value()).value();
    }
}
