package dev.voidcraft.engine.solver;

import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * The hooks of a contact, in the order they came. Two big hulls have thousands, and thousands of blocks go in one step,
 * so the hooks of one block are found without a look at all the others.
 */
final class HookList implements Iterable<Hook> {

    private final Set<Hook> all = new LinkedHashSet<>();
    /** The hooks of each block of the first and of the second body, or null when they have to be sorted again. */
    private ByBlock firsts;
    private ByBlock seconds;

    /** Hooks by one of their blocks, those of the same block in the order they came. */
    static final class ByBlock {

        private final boolean first;
        private final Map<BlockCell, List<Hook>> hooks = new HashMap<>();

        ByBlock(boolean first, Iterable<Hook> of) {
            this.first = first;
            of.forEach(this::add);
        }

        List<Hook> of(BlockCell cell) {
            return cell == null ? List.of() : hooks.getOrDefault(cell, List.of());
        }

        void add(Hook hook) {
            BlockCell cell = hook.of(first);
            if (cell != null) {
                List<Hook> same = hooks.computeIfAbsent(cell, missing -> new ArrayList<>(2));
                int at = same.size();
                while (at > 0 && same.get(at - 1).order > hook.order) {
                    at--;
                }
                same.add(at, hook);
            }
        }

        void remove(Hook hook) {
            BlockCell cell = hook.of(first);
            if (cell != null) {
                hooks.getOrDefault(cell, List.of()).remove(hook);
            }
        }

        List<Hook> take(BlockCell cell) {
            List<Hook> taken = hooks.remove(cell);
            return taken == null ? List.of() : taken;
        }
    }

    /** Gives hooks the numbers of their order. */
    static void number(Iterable<Hook> hooks) {
        int order = 0;
        for (Hook hook : hooks) {
            hook.order = order++;
        }
    }

    int size() {
        return all.size();
    }

    boolean isEmpty() {
        return all.isEmpty();
    }

    Stream<Hook> stream() {
        return all.stream();
    }

    @Override
    public Iterator<Hook> iterator() {
        return all.iterator();
    }

    void add(Hook hook) {
        all.add(hook);
        changed();
    }

    void clear() {
        all.clear();
        changed();
    }

    /** The test may change the hooks it looks at. */
    void removeIf(Predicate<Hook> test) {
        all.removeIf(test);
        changed();
    }

    /** Call it after the blocks of a hook were changed from outside. */
    void changed() {
        firsts = null;
        seconds = null;
    }

    void remove(Hook hook) {
        if (all.remove(hook) && firsts != null) {
            firsts.remove(hook);
            seconds.remove(hook);
        }
    }

    private static boolean prefer(Hook front, Hook back) {
        // A longer bite at another point may already have slid completely out in the last motion.
        // Only compare depths when the bites are both live or both released.
        if ((front.clear == 15) != (back.clear == 15)) {
            return back.clear == 15;
        }
        return front.depth > back.depth || front.depth == back.depth && front.order < back.order;
    }

    /**
     * A block is gone. Its hooks go to another block each, or have none on that side any more.
     *
     * @param first whether it was a block of the first body
     * @param next  the block a hook goes to, or null
     */
    void lost(boolean first, BlockCell cell, Function<Hook, BlockCell> next) {
        // When the two grids share axes, opposite drivers load the same axis of the interface.
        lost(first, cell, next, (a, b) -> Hook.face(a.way) / 2 == Hook.face(b.way) / 2);
    }

    void lost(boolean first, BlockCell cell, Function<Hook, BlockCell> next, BiPredicate<Hook, Hook> reversed) {
        lost(first, cell, next, reversed, (front, back) -> { });
    }

    void lost(boolean first, BlockCell cell, Function<Hook, BlockCell> next, BiPredicate<Hook, Hook> reversed,
            BiConsumer<Hook, Hook> combine) {
        if (all.isEmpty()) {
            return;
        }
        if (firsts == null) {
            number(all);
            firsts = new ByBlock(true, all);
            seconds = new ByBlock(false, all);
        }
        ByBlock mine = first ? firsts : seconds;
        for (Hook hook : mine.take(cell)) {
            hook.of(first, next.apply(hook));
            boolean known = hook.first == null && hook.second == null;
            if (hook.holds()) {
                for (Hook other : mine.of(hook.of(first))) {
                    if (hook.of(!first).equals(other.of(!first))
                            && (hook.firstDrives == other.firstDrives
                                    ? Hook.face(hook.way) == Hook.face(other.way) : reversed.test(hook, other))) {
                        combine.accept(hook, other);
                        if (prefer(hook, other)) {
                            other.biteFrom(hook);
                        }
                        known = true;
                        break;
                    }
                }
            }
            if (known) {
                all.remove(hook);
                (first ? seconds : firsts).remove(hook);
            } else {
                mine.add(hook);
            }
        }
    }
}
