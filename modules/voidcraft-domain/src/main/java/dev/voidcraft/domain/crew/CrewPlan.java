package dev.voidcraft.domain.crew;

import dev.voidcraft.model.crew.CrewAction;
import dev.voidcraft.model.crew.CrewReason;
import java.util.Objects;
import java.util.Optional;

/**
 * What a role policy would do about one task, or why it would not.
 *
 * @param action the action, empty when there is none
 * @param reason {@link CrewReason#HIGHEST_SCORE} for an action, otherwise why there is none
 * @param detail a short elaboration
 */
public record CrewPlan(Optional<CrewAction> action, CrewReason reason, String detail) {

    public CrewPlan {
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(detail, "detail");
    }

    /**
     * @param action the action
     * @return a plan that takes it
     */
    public static CrewPlan act(CrewAction action) {
        return new CrewPlan(Optional.of(Objects.requireNonNull(action, "action")), CrewReason.HIGHEST_SCORE, "");
    }

    /**
     * @param reason why not
     * @param detail elaboration
     * @return a plan with no action
     */
    public static CrewPlan none(CrewReason reason, String detail) {
        return new CrewPlan(Optional.empty(), reason, detail);
    }
}
