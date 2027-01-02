package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.contact.MarkedOverlap;
import dev.voidcraft.model.space.BlockCell;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.ObjLongConsumer;
import java.util.function.Predicate;

/**
 * Blocks that are inside something no motion put them in. A marked block has no contact with the body it is marked
 * against, so either of the two may move out. The mark ends when the block is in nothing of that body any more.
 */
final class Marks {

    /**
     * One mark.
     *
     * @param owner   the number of the body the cell belongs to, 0 for the ground
     * @param against the number of the body it is marked against, 0 for the ground
     */
    record Mark(long owner, BlockCell cell, long against) {
    }

    /** Two blocks that neither side would break and that motion pressed into each other. They are never marked. */
    record Driven(long one, BlockCell a, long other, BlockCell b) {
    }

    /** Each mark and the step it was made in. */
    private final Map<Mark, Long> marks = new HashMap<>();
    private final Set<Driven> driven = new HashSet<>();
    /** The blocks of bodies that were found inside something they are not in contact with, in this step. */
    private final Map<Mark, Long> seen = new HashMap<>();

    /** The marks between bodies of one group. */
    Marks of(Set<Long> numbers) {
        Marks part = new Marks();
        marks.forEach((mark, since) -> {
            if (among(numbers, mark)) {
                part.marks.put(mark, since);
            }
        });
        for (Driven pair : driven) {
            if (among(numbers, pair)) {
                part.driven.add(pair);
            }
        }
        return part;
    }

    /** Takes over what a group made of its part. */
    void replace(Set<Long> numbers, Marks part) {
        marks.keySet().removeIf(mark -> among(numbers, mark));
        driven.removeIf(pair -> among(numbers, pair));
        marks.putAll(part.marks);
        driven.addAll(part.driven);
    }

    private static boolean among(Set<Long> numbers, Mark mark) {
        return numbers.contains(mark.owner()) && numbers.contains(mark.against());
    }

    private static boolean among(Set<Long> numbers, Driven pair) {
        return numbers.contains(pair.one()) && numbers.contains(pair.other());
    }

    /** Hands the marks of a body on to a piece that came off it, for the blocks the piece has. */
    void handOn(long parent, long piece, Predicate<BlockCell> has) {
        Map<Mark, Long> before = new HashMap<>(marks);
        marks.clear();
        before.forEach((mark, since) -> {
            boolean moved = mark.owner() == parent && has.test(mark.cell());
            marks.put(moved ? new Mark(piece, mark.cell(), mark.against()) : mark, since);
            if (mark.against() == parent) {
                // Nobody looked which of its blocks the other one is in. The mark that is not needed ends by itself.
                marks.put(new Mark(mark.owner(), mark.cell(), piece), since);
            }
        });
        Set<Driven> pairs = new HashSet<>(driven);
        driven.clear();
        for (Driven pair : pairs) {
            driven.add(new Driven(pair.one() == parent && has.test(pair.a()) ? piece : pair.one(), pair.a(),
                    pair.other() == parent && has.test(pair.b()) ? piece : pair.other(), pair.b()));
        }
    }

    void forget(long body) {
        marks.keySet().removeIf(mark -> mark.owner() == body || mark.against() == body);
        driven.removeIf(pair -> pair.one() == body || pair.other() == body);
    }

    /** The bodies a body has a mark against, or the other way round. The ground is not among them. */
    Set<Long> beside(long body) {
        Set<Long> beside = new HashSet<>();
        for (Mark mark : marks.keySet()) {
            if (mark.owner() == body || mark.against() == body) {
                beside.add(mark.owner() == body ? mark.against() : mark.owner());
            }
        }
        beside.remove(0L);
        return beside;
    }

    /** All marks in one order that depends on nothing else. */
    void each(ObjLongConsumer<Mark> visitor) {
        marks.keySet().stream().sorted(Comparator.comparingLong(Mark::owner).thenComparingLong(Mark::against)
                .thenComparing(Mark::cell, GroupStep.BY_CELL)).forEach(mark -> visitor.accept(mark, marks.get(mark)));
    }

    void eachDriven(Consumer<Driven> visitor) {
        driven.stream().sorted(Comparator.comparingLong(Driven::one).thenComparingLong(Driven::other)
                .thenComparing(Driven::a, GroupStep.BY_CELL).thenComparing(Driven::b, GroupStep.BY_CELL))
                .forEach(visitor);
    }

    void put(Mark mark, long since) {
        marks.put(mark, since);
    }

    void put(Driven pair) {
        driven.add(pair);
    }

    boolean about(long body) {
        return marks.keySet().stream().anyMatch(mark -> mark.owner() == body || mark.against() == body);
    }

    boolean between(Mover one, Mover other) {
        for (Mark mark : marks.keySet()) {
            if (mark.owner() == one.number() && mark.against() == other.number()
                    || mark.owner() == other.number() && mark.against() == one.number()) {
                return true;
            }
        }
        return false;
    }

    boolean skips(Mover one, int ax, int ay, int az, Mover other, int bx, int by, int bz) {
        return marks.containsKey(new Mark(one.number(), new BlockCell(ax, ay, az), other.number()))
                || marks.containsKey(new Mark(other.number(), new BlockCell(bx, by, bz), one.number()));
    }

    void add(Mover owner, int x, int y, int z, Mover against, long step) {
        marks.putIfAbsent(new Mark(owner.number(), new BlockCell(x, y, z), against.number()), step);
    }

    /** Notes that a pair of blocks was found in each other and left out. */
    void seen(Touching pair, Touching.Skipped skipped) {
        Mark a = new Mark(pair.one.number(), skipped.a(), pair.other.number());
        Mark b = new Mark(pair.other.number(), skipped.b(), pair.one.number());
        long since = Math.min(marks.getOrDefault(a, Long.MAX_VALUE), marks.getOrDefault(b, Long.MAX_VALUE));
        seen.merge(a, since, Math::min);
        if (pair.other.body != null && marks.containsKey(b)) {
            seen.merge(b, since, Math::min);
        }
    }

    boolean drove(Mover one, int ax, int ay, int az, Mover other, int bx, int by, int bz) {
        return !driven.isEmpty() && (driven.contains(driven(one, ax, ay, az, other, bx, by, bz))
                || driven.contains(driven(other, bx, by, bz, one, ax, ay, az)));
    }

    void motionDid(Mover one, int ax, int ay, int az, Mover other, int bx, int by, int bz) {
        driven.add(driven(one, ax, ay, az, other, bx, by, bz));
    }

    private static Driven driven(Mover one, int ax, int ay, int az, Mover other, int bx, int by, int bz) {
        return new Driven(one.number(), new BlockCell(ax, ay, az), other.number(), new BlockCell(bx, by, bz));
    }

    static final Comparator<MarkedOverlap> IN_ORDER = Comparator.comparing(MarkedOverlap::body)
            .thenComparing(MarkedOverlap::cell, GroupStep.BY_CELL)
            .thenComparing(overlap -> overlap.other().map(BodyId::value).orElse(0L));

    /** Ends the marks of blocks that are in nothing now, and lists every block that was left out in this step. */
    void end(List<Touching> pairs, List<MarkedOverlap> list) {
        driven.clear();
        if (marks.isEmpty()) {
            return;
        }
        Set<Mark> still = new HashSet<>();
        for (Touching pair : pairs) {
            for (Touching.Skipped skipped : pair.skipped) {
                if (pair.deep(skipped)) {
                    still.add(new Mark(pair.one.number(), skipped.a(), pair.other.number()));
                    still.add(new Mark(pair.other.number(), skipped.b(), pair.one.number()));
                }
            }
        }
        marks.keySet().retainAll(still);
        seen.forEach((mark, since) -> list.add(new MarkedOverlap(new BodyId(mark.owner()), mark.cell(),
                mark.against() == 0 ? Optional.empty() : Optional.of(new BodyId(mark.against())), since)));
        list.sort(IN_ORDER);
        seen.clear();
    }
}
