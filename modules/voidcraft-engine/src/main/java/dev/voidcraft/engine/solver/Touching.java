package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.contact.ContactId;
import dev.voidcraft.engine.rule.BreakRule;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Two bodies of a group, or a body and the ground, that touch in this step or did a moment ago. */
final class Touching {

    /** The one whose blocks are gone through; the ground is always the other one. */
    final Mover one;
    final Mover other;
    /** Whether {@link #one} is the first body of the contact's id. */
    final boolean oneIsFirst;
    /** Null until the first touch. */
    LiveContact contact;
    /** A hull face has been resolved in this step, independently of a shield. */
    boolean hull;
    /** This contact supplied a load to a hull in this step, independently of its remembered hit. */
    boolean strained;
    /** Last part of this step in which contact work was applied, or -1. */
    int pressedIn = -1;
    boolean touched;
    /** Whether the two were put back since the last look, to where they were not too deep in each other. */
    boolean putBack;

    /** The pairs of blocks that were in each other at the last look: six cell numbers and three distances a pair. */
    int count;
    int[] cells = new int[6 * 32];
    double[] apart = new double[3 * 32];
    /** The pairs that were left out because one of them is marked. */
    final List<Skipped> skipped = new ArrayList<>();
    /** Turns the axes of {@link #one} into those of the other, at the last look. */
    double[] r;

    /** A pair of blocks of which one is marked. */
    record Skipped(BlockCell a, BlockCell b, double dx, double dy, double dz) {
    }

    Touching(Mover one, Mover other, LiveContact contact) {
        boolean swap = one.ground != null || other.body != null && (other.body.cellCount() < one.body.cellCount()
                || other.body.cellCount() == one.body.cellCount() && other.rank < one.rank);
        this.one = swap ? other : one;
        this.other = swap ? one : other;
        this.oneIsFirst = this.other.body == null || this.one.number() < this.other.number();
        this.contact = contact;
    }

    /**
     * Finds the pairs of blocks that are in each other where the two were told to look, the marked ones apart.
     *
     * @param near finds blocks as well that are no further apart than this
     */
    void look(Marks marks, double near) {
        count = 0;
        putBack = false;
        skipped.clear();
        r = PairLook.turn(one, other);
        boolean marked = marks.between(one, other);
        PairLook.at(one, other, near, (ax, ay, az, bx, by, bz, dx, dy, dz) -> {
            if (marked && marks.skips(one, ax, ay, az, other, bx, by, bz)) {
                skipped.add(new Skipped(new BlockCell(ax, ay, az), new BlockCell(bx, by, bz), dx, dy, dz));
            } else {
                add(ax, ay, az, bx, by, bz, dx, dy, dz);
            }
            return true;
        });
        for (Skipped pair : skipped) {
            marks.seen(this, pair);
        }
    }

    /** Records the load of loose material or an overlap correction. */
    boolean loads(Mover mover) {
        boolean loads = snaps(mover);
        strained |= loads;
        return loads;
    }

    /** Whether what is left of the hit between the two may snap this one of them. */
    boolean snaps(Mover mover) {
        return contact != null && contact.hit > 0.0 && !mover.still && (mover == first() ? contact.answer.rule().first()
                : contact.answer.rule().second()) == BreakRule.BREAKS;
    }

    /** Whether the two blocks of a pair that was left out are still in each other. */
    boolean deep(Skipped pair) {
        return Boxes.deep(one.cells.depthAt(pair.a().x(), pair.a().y(), pair.a().z()).packed(),
                other.cells.depthAt(pair.b().x(), pair.b().y(), pair.b().z()).packed(), pair.dx(), pair.dy(),
                pair.dz(), r) > 1e-9;
    }

    private void add(int ax, int ay, int az, int bx, int by, int bz, double dx, double dy, double dz) {
        if (6 * count == cells.length) {
            cells = Arrays.copyOf(cells, 2 * cells.length);
            apart = Arrays.copyOf(apart, 2 * apart.length);
        }
        int at = 6 * count;
        cells[at] = ax;
        cells[at + 1] = ay;
        cells[at + 2] = az;
        cells[at + 3] = bx;
        cells[at + 4] = by;
        cells[at + 5] = bz;
        apart[3 * count] = dx;
        apart[3 * count + 1] = dy;
        apart[3 * count + 2] = dz;
        count++;
    }

    /** The first body of the contact's id. */
    Mover first() {
        return oneIsFirst ? one : other;
    }

    Mover second() {
        return oneIsFirst ? other : one;
    }

    Mover against(Mover mover) {
        return mover == one ? other : one;
    }

    ContactId id() {
        return contact.id;
    }
}
