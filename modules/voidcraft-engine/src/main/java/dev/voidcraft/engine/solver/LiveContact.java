package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.contact.ContactId;
import dev.voidcraft.engine.rule.BreakRule;
import dev.voidcraft.engine.rule.ContactAnswer;
import dev.voidcraft.engine.rule.PairRule;

/** What is remembered of one contact from first touch until the two are apart. */
final class LiveContact {

    /** Steps without a touch after which the two are apart and the next touch is a new contact. */
    static final int APART = 15;
    /** The least share of the closing speed a body has to bring by herself to have driven into the other. */
    private static final double SHE_DROVE = 0.25;

    final ContactId id;
    /** Whether the blocks of each body break here, and the share each brought. It is settled once. */
    final ContactAnswer answer;
    /** Steps since the last touch. */
    int quiet;
    /** Joules the blocks of the first and of the second body have given so far. */
    double firstGave;
    double secondGave;
    /** Joules of damage nobody was slowed for yet: blocks that had to go before their work was used up. */
    double owed;

    LiveContact(ContactId id, ContactAnswer answer) {
        this.id = id;
        this.answer = answer;
    }

    LiveContact copy() {
        LiveContact copy = new LiveContact(id, answer);
        copy.quiet = quiet;
        copy.firstGave = firstGave;
        copy.secondGave = secondGave;
        copy.owed = owed;
        return copy;
    }

    /** Settles who may break, from the rule and from the share of the closing speed each side brought. */
    static ContactAnswer answer(PairRule rule, double firstShare, double secondShare) {
        return new ContactAnswer(new PairRule(settled(rule.first(), firstShare), settled(rule.second(), secondShare),
                rule.noShieldContact()), firstShare, secondShare);
    }

    private static BreakRule settled(BreakRule rule, double share) {
        return rule != BreakRule.HOLDS_UNLESS_SHE_DROVE ? rule
                : share >= SHE_DROVE ? BreakRule.BREAKS : BreakRule.HOLDS;
    }
}
