package dev.voidcraft.bootstrap.scenario;

import java.util.Objects;

/** What one poll of a {@link ScenarioStep} decided. */
public sealed interface StepOutcome {

    /** Not yet: poll again next tick. */
    StepOutcome CONTINUE = new Continue();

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
