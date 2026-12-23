package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.contact.ContactId;
import dev.voidcraft.engine.rule.BreakRule;
import dev.voidcraft.engine.rule.ContactAnswer;
import dev.voidcraft.engine.rule.PairRule;
import java.util.ArrayList;
import java.util.List;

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
    /** The places where the two are hooked in each other, the oldest first. */
    final List<Hook> hooks = new ArrayList<>();
    /**
     * How many wrecks the crash has made that this contact belongs to, and how many steps it has broken nothing. Every
     * contact of a group says the same.
     */
    int wrecks;
    private int calm;

    LiveContact(ContactId id, ContactAnswer answer) {
        this.id = id;
        this.answer = answer;
    }

    LiveContact copy() {
        LiveContact copy = new LiveContact(id, answer);
        copy.quiet = quiet;
        copy.firstGave = firstGave;
        copy.secondGave = secondGave;
        copy.wrecks = wrecks;
        copy.calm = calm;
        hooks.forEach(hook -> copy.hooks.add(hook.copy()));
        return copy;
    }

    /** Counts the wrecks of the crash. When nothing has broken for a second that crash is over. */
    void crash(int made, boolean nothingBroke) {
        calm = nothingBroke && made > 0 ? calm + 1 : 0;
        wrecks = calm > RegionConfig.STEPS_PER_SECOND ? 0 : made;
        calm = wrecks == 0 ? 0 : calm;
    }

    /**
     * This contact handed on to a piece of one of the two, or of both. It goes on with the same rule.
     *
     * @param swapped whether the piece of the second body has the lower number and goes first
     */
    LiveContact of(ContactId pieces, boolean swapped, List<Hook> theirs) {
        LiveContact contact = new LiveContact(pieces, swapped ? new ContactAnswer(new PairRule(answer.rule().second(),
                answer.rule().first(), answer.rule().noShieldContact()), answer.secondShare(), answer.firstShare())
                : answer);
        contact.quiet = quiet;
        contact.firstGave = swapped ? secondGave : firstGave;
        contact.secondGave = swapped ? firstGave : secondGave;
        contact.wrecks = wrecks;
        contact.calm = calm;
        theirs.forEach(hook -> contact.hooks.add(swapped ? hook.swapped() : hook));
        return contact;
    }

    /** Whether the two are hooked in each other. */
    boolean hooked() {
        return hooks.stream().anyMatch(Hook::holds);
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
