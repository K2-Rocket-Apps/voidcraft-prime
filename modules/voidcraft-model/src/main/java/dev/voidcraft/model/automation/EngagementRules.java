package dev.voidcraft.model.automation;

import dev.voidcraft.model.sensor.IffRelation;
import java.util.Objects;
import java.util.Optional;

/**
 * Which contacts ENGAGE ALL may choose as a target (ADR-0087): its rules of engagement.
 *
 * <p>Both rules read only the relation the ship's own sensors have disclosed to the automation's
 * Tactical seat ({@code IFF_RELATION}, ADR-0053), never the server's own assessment: a contact the
 * seat has not classified has no relation at all, and neither rule will ever choose it. A friendly
 * contact is never a target under any rule.
 *
 * <p>Ordinals ride the Tactical and Helm status words, so constants are appended, never inserted.
 */
public enum EngagementRules {

    /**
     * Only contacts the seat classifies {@link IffRelation#HOSTILE}: a ship that hit this one within
     * the IFF attack memory, or holds a guiding lock on her. {@code /voidcraftdev engage <ship> on hostile}
     * orders it.
     */
    HOSTILE,

    /**
     * Every classified contact that is not {@link IffRelation#FRIENDLY}: weapons free. What the Tactical
     * console's ENGAGE ALL key orders (ADR-0096 D1): one press fights everything her sensors hold and
     * can classify, until nothing is left.
     */
    WEAPONS_FREE,

    /**
     * PURSUE &amp; DESTROY (ADR-0106): one ship, the one the ordering seat had designated, and no other. The
     * automation chases it and fires only at it until it is destroyed, then stands down and holds station. Which
     * ship is the order's, not the relation's: {@link #allows} answers for the relation alone, so a pursuit's
     * target is never a contact that reads friendly.
     */
    PURSUIT;

    /**
     * Whether a contact the seat believes to be {@code relation} may be chosen.
     *
     * @param relation the relation the seat was disclosed, empty when it has none
     * @return true when these rules allow it as a target
     */
    public boolean allows(Optional<IffRelation> relation) {
        Objects.requireNonNull(relation, "relation");
        if (relation.isEmpty()) {
            return false;
        }
        return switch (this) {
            case HOSTILE -> relation.orElseThrow() == IffRelation.HOSTILE;
            case WEAPONS_FREE, PURSUIT -> relation.orElseThrow() != IffRelation.FRIENDLY;
        };
    }
}
