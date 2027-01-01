package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.contact.ContactId;
import dev.voidcraft.engine.contact.LossCause;
import dev.voidcraft.engine.rule.BreakRule;
import dev.voidcraft.engine.rule.ContactAnswer;
import dev.voidcraft.engine.rule.PairRule;
import dev.voidcraft.model.space.BlockCell;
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
    /**
     * What is left of the hit that began it, in joules: never more than it was, and never more than the motion the two
     * still have against each other. Only this pays when a hull snaps, and no push of weight or engines adds to it.
     */
    double hit;
    /** The places where the two are hooked in each other, the oldest first. */
    final HookList hooks = new HookList();
    /**
     * How many wrecks the crash has made that this contact belongs to, and how many steps it has broken nothing. Every
     * contact of a group says the same.
     */
    int wrecks;
    private int calm;
    /** Blocks whose work is used up and that come off in the next step, because one step takes off only so many. */
    final List<Waiting> waiting = new ArrayList<>();
    /** Whether the last step left blocks too deep in each other, because it had taken off as many as it may. */
    boolean crowded;

    /**
     * A block that has to wait.
     *
     * @param first whether it is a block of the first body
     * @param row   the material of the block that broke it
     * @param work  joules contributed by this contact, or zero for a single breaker
     * @param reports whether this contact names the one loss event for the cell
     */
    record Waiting(boolean first, BlockCell cell, LossCause cause, int row, double work, boolean reports) {
        Waiting(boolean first, BlockCell cell, LossCause cause, int row) {
            this(first, cell, cause, row, 0, true);
        }

        Waiting {
            if (!(work >= 0 && Double.isFinite(work)) || work == 0 && !reports) {
                throw new IllegalArgumentException("invalid work on a deferred block");
            }
        }
    }

    LiveContact(ContactId id, ContactAnswer answer) {
        this.id = id;
        this.answer = answer;
    }

    LiveContact copy() {
        LiveContact copy = new LiveContact(id, answer);
        copy.quiet = quiet;
        copy.firstGave = firstGave;
        copy.secondGave = secondGave;
        copy.hit = hit;
        copy.wrecks = wrecks;
        copy.calm = calm;
        hooks.forEach(hook -> copy.hooks.add(hook.copy()));
        copy.waiting.addAll(waiting);
        copy.crowded = crowded;
        return copy;
    }

    /** For how many steps the crash has broken nothing since it made a wreck. */
    int calm() {
        return calm;
    }

    void calm(int steps) {
        calm = steps;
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
    LiveContact of(ContactId pieces, boolean swapped, List<Hook> theirs, List<Waiting> theirBlocks) {
        LiveContact contact = new LiveContact(pieces, swapped ? new ContactAnswer(new PairRule(answer.rule().second(),
                answer.rule().first(), answer.rule().noShieldContact()), answer.secondShare(), answer.firstShare())
                : answer);
        contact.quiet = quiet;
        contact.firstGave = swapped ? secondGave : firstGave;
        contact.secondGave = swapped ? firstGave : secondGave;
        contact.hit = hit;
        contact.wrecks = wrecks;
        contact.calm = calm;
        contact.crowded = crowded;
        theirs.forEach(hook -> contact.hooks.add(swapped ? hook.swapped() : hook));
        theirBlocks.forEach(block -> contact.waiting.add(new Waiting(block.first() != swapped, block.cell(),
                block.cause(), block.row(), block.work(), block.reports())));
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
