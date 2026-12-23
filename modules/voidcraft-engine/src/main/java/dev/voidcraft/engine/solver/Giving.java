package dev.voidcraft.engine.solver;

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
     * Whether the block of {@link Touching#one} gives way. Between two that push the same the more worn one goes on
     * giving; between two fresh ones it is the side that has given less so far, so that both hulls are crushed.
     */
    boolean oneGives(Touching pair, boolean oneHolds, int rowOne, double wearOne, boolean otherHolds, int rowOther,
            double wearOther) {
        double pushOne = oneHolds ? Double.POSITIVE_INFINITY : materials.push[rowOne];
        double pushOther = otherHolds ? Double.POSITIVE_INFINITY : materials.push[rowOther];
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
