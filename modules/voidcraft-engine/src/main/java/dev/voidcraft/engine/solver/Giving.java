package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.Foot;
import dev.voidcraft.engine.rule.BodyPair;
import dev.voidcraft.engine.rule.BreakRule;
import dev.voidcraft.engine.rule.BreakRules;
import dev.voidcraft.engine.rule.PairRule;
import dev.voidcraft.model.space.BlockCell;

/** Decides which of two blocks that are pressed together gives way: the one that can push less. */
final class Giving {

    final Materials materials;
    private final BreakRules rules;

    Giving(Materials materials, BreakRules rules) {
        this.materials = materials;
        this.rules = rules;
    }

    /** What the caller said of two bodies, or of a body and the ground, before anybody knows who drove. */
    PairRule rule(Mover first, Mover second) {
        BreakRule own = rules.bodies().getOrDefault(first.body.id(), BreakRule.BREAKS);
        if (second.body == null) {
            return new PairRule(own, BreakRule.BREAKS, false);
        }
        PairRule pair = rules.pairs().get(BodyPair.of(first.body.id(), second.body.id()));
        return pair != null ? pair
                : new PairRule(own, rules.bodies().getOrDefault(second.body.id(), BreakRule.BREAKS), false);
    }

    /** Whether both bodies of a contact hold. Against the ground it is enough that the body does. */
    static boolean hard(PairRule rule, boolean ground) {
        return rule.first() != BreakRule.BREAKS && (ground || rule.second() != BreakRule.BREAKS);
    }

    static boolean anyHolds(PairRule rule) {
        return rule.first() == BreakRule.HOLDS || rule.second() == BreakRule.HOLDS;
    }

    /** Whether a cell of the ground may not break, whoever touches it. */
    boolean stays(Mover owner, int x, int y, int z) {
        if (owner.ground == null) {
            return false;
        }
        BreakRule said = rules.ground().isEmpty() ? null : rules.ground().get(new BlockCell(x, y, z));
        return said != null && said != BreakRule.BREAKS || owner.ground.rigid(x, y, z);
    }

    /** Whether a block may not break in this contact. Its strength never runs out then. */
    boolean holds(Touching pair, Mover owner, int x, int y, int z) {
        if (owner.ground != null) {
            return stays(owner, x, y, z);
        }
        if (pair.contact == null) {
            return false;
        }
        PairRule rule = pair.contact.answer.rule();
        return (owner == pair.first() ? rule.first() : rule.second()) == BreakRule.HOLDS;
    }

    /**
     * Whether a pair of blocks pushes down on the ground, and not from the side: the middle of the block that is not
     * ground lies above the middle of the other one more than beside it.
     *
     * @param dx how far, along the ground's axes, and so on
     */
    static boolean down(double dx, double dy, double dz) {
        return dy > 0.0 && Patches.front(dx, dy, dz) == 1;
    }

    /**
     * What a block holds when it is pushed this way.
     *
     * @param in whether it is ground that is pushed down, or a landing foot that is pushed in
     */
    Strength strength(Mover owner, int x, int y, int z, int row, boolean in) {
        if (owner.ground != null) {
            return owner.ground.strength(x, y, z, row, in, in ? owner.ground.packed(x, y, z) : 0);
        }
        Foot foot = in ? foot(owner, x, y, z) : null;
        return foot == null ? materials.strength[row] : materials.strength[row].pushing(foot.strut().push());
    }

    /** The foot in a cell that can still give way, or null. */
    static Foot foot(Mover owner, int x, int y, int z) {
        Foot foot = owner.body == null ? null : owner.body.foot(x, y, z);
        return foot == null || foot.left() < 1e-9 ? null : foot;
    }

    /** Whether something that lies this way from a foot, in the axes of the foot's body, pushes it in. */
    static boolean in(Foot foot, double dx, double dy, double dz) {
        int face = foot.strut().toward().ordinal();
        int axis = Patches.front(dx, dy, dz);
        return axis == Boxes.AXIS[face] && (axis == 0 ? dx : axis == 1 ? dy : dz) * Boxes.SIDE[face] > 0.0;
    }

    /** What the first block of a pair holds against the second one. */
    Strength one(Touching pair, int at) {
        int x = pair.cells[6 * at];
        int y = pair.cells[6 * at + 1];
        int z = pair.cells[6 * at + 2];
        Foot foot = foot(pair.one, x, y, z);
        boolean in = false;
        if (foot != null) {
            double dx = pair.apart[3 * at];
            double dy = pair.apart[3 * at + 1];
            double dz = pair.apart[3 * at + 2];
            double[] r = pair.r;
            in = in(foot, -(r[0] * dx + r[3] * dy + r[6] * dz), -(r[1] * dx + r[4] * dy + r[7] * dz),
                    -(r[2] * dx + r[5] * dy + r[8] * dz));
        }
        return strength(pair.one, x, y, z, pair.one.cells.materialAt(x, y, z), in);
    }

    /** What the second block of a pair holds against the first one. */
    Strength other(Touching pair, int at) {
        int x = pair.cells[6 * at + 3];
        int y = pair.cells[6 * at + 4];
        int z = pair.cells[6 * at + 5];
        double dx = pair.apart[3 * at];
        double dy = pair.apart[3 * at + 1];
        double dz = pair.apart[3 * at + 2];
        Foot foot = foot(pair.other, x, y, z);
        return strength(pair.other, x, y, z, pair.other.cells.materialAt(x, y, z),
                foot == null ? pair.other.ground != null && down(dx, dy, dz) : in(foot, dx, dy, dz));
    }

    /**
     * Whether the block of {@link Touching#one} gives way. Between two that push the same the more worn one goes on
     * giving; between two fresh ones it is the side that has given less so far, so that both hulls are crushed.
     */
    boolean oneGives(Touching pair, boolean oneHolds, Strength one, double wearOne, boolean otherHolds,
            Strength other, double wearOther) {
        double pushOne = oneHolds ? Double.POSITIVE_INFINITY : one.push();
        double pushOther = otherHolds ? Double.POSITIVE_INFINITY : other.push();
        if (pushOne != pushOther) {
            return pushOne < pushOther;
        }
        if (wearOne != wearOther && !oneHolds) {
            return wearOne > wearOther;
        }
        if (pair.contact != null && pair.contact.firstGave != pair.contact.secondGave) {
            return pair.contact.firstGave < pair.contact.secondGave == pair.oneIsFirst;
        }
        return pair.one.rank > pair.other.rank;
    }
}
