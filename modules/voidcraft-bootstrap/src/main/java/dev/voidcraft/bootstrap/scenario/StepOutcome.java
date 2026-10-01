package dev.voidcraft.bootstrap.scenario;

import java.util.Objects;

/** What one poll of a {@link ScenarioStep} decided. */
public sealed interface StepOutcome {

    /** Not yet: poll again next tick. */
    StepOutcome CONTINUE = new Continue();

    /**
     * Not yet, but the step moved forward this tick: poll again next tick, and start its watchdog
     * over. A long build that is still committing sections or still being discovered is not a hung
     * one; its {@link ScenarioStep#timeoutTicks()} then bounds how long it may go <em>without</em>
     * progress rather than how long it may take.
     */
    StepOutcome PROGRESS = new Progress();

    /** Finished: go on to the next step, this tick if the budget allows. */
    StepOutcome DONE = new Done();

    /**
     * The scenario cannot go on.
     *
     * @param reason what a developer needs to know, in one line
     * @return the outcome
     */
    static StepOutcome fail(String reason) {
        return new Fail(reason);
    }

    /**
     * Finished, and continue at a labelled step instead of the next one.
     *
     * @param label the step to go to
     * @return the outcome
     */
    static StepOutcome goTo(String label) {
        return new GoTo(label);
    }

    /** See {@link #CONTINUE}. */
    record Continue() implements StepOutcome {
    }

    /** See {@link #PROGRESS}. */
    record Progress() implements StepOutcome {
    }

    /** See {@link #DONE}. */
    record Done() implements StepOutcome {
    }

    /** See {@link #fail}. */
    record Fail(String reason) implements StepOutcome {
        public Fail {
            Objects.requireNonNull(reason, "reason");
        }
    }

    /** See {@link #goTo}. */
    record GoTo(String label) implements StepOutcome {
        public GoTo {
            Objects.requireNonNull(label, "label");
        }
    }
}
