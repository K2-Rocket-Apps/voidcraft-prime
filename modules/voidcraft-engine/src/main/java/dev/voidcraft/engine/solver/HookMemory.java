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
 * Writes the hooks of a contact out and reads them back. Each hook is six values that follow each other, and the hooks
 * keep their order. All of it is plain or in the axes of a body, so it stays as it is when a group is turned or moved.
 */
final class HookMemory {

    private static final String PLACE = "hook place";
    private static final String WAY = "hook way";
    private static final String DEEPEST = "hook deepest place";
    private static final String AREA = "hook area";
    private static final String DEPTH = "hook driven in";
    private static final String TAKEN = "hook taken";
    /** The values of one hook, in their order. */
    static final List<String> NAMES = List.of(PLACE, WAY, DEEPEST, AREA, DEPTH, TAKEN);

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
        }
        return out;
    }

    /** Hooks the two of a contact as they were when these values were written. */
    static void read(LiveContact contact, List<Remembered> values) {
        contact.hooks.clear();
        List<Remembered> hooks = values.stream().filter(value -> NAMES.contains(value.what())).toList();
        for (int at = 0; at + NAMES.size() <= hooks.size(); at += NAMES.size()) {
            for (int of = 0; of < NAMES.size(); of++) {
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
            contact.hooks.add(hook);
        }
    }

    private static MemoryValue inShip(double[] value) {
        return new MemoryValue.InShip(new ModelVector(value[0], value[1], value[2]));
    }

    private static double[] numbers(Remembered value) {
        ModelVector vector = ((MemoryValue.InShip) value.value()).value();
        return new double[] {vector.x(), vector.y(), vector.z()};
    }

    private static double number(Remembered value) {
        return ((MemoryValue.Plain) value.value()).value();
    }
}
