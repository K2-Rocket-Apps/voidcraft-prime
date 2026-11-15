package dev.voidcraft.model.combat;

import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.KnowledgeField;
import java.util.Objects;

/**
 * Whether a ship is still in the fight, decided by the server from committed component, power and
 * hull state (Issue #312, ADR-0121, the per-ship states of ADR-0120 D4).
 *
 * <p>{@link #OPERATIONAL} and {@link #MISSION_KILLED} move both ways: damage mission-kills a ship and
 * repair brings her back the moment she can fight again. {@link #DESTROYED} is terminal.
 */
public enum ShipCombatStatus {

    /** She can still fight: every capability she has fielded is still available. */
    OPERATIONAL,

    /** She cannot fight: a capability she fielded (weapons, propulsion or power) is lost. */
    MISSION_KILLED,

    /** Her generators are all lost, or her hull is broken past the structural threshold. Terminal. */
    DESTROYED;

    /** @return whether a ship in this status is still in the fight */
    public boolean inTheFight() {
        return this == OPERATIONAL;
    }

    /**
     * Whether a disclosed {@link KnowledgeField#COMBAT_STATUS} value says the contact is out of the
     * fight. Anything else (the field not disclosed, or a value not on its scale) is not evidence that
     * it is out, so this answers false for it.
     *
     * @param value a disclosed value of the field
     * @return true exactly for the "out of the fight" bucket
     */
    public static boolean disclosesOut(DisclosedValue value) {
        Objects.requireNonNull(value, "value");
        return value instanceof DisclosedValue.Bucket bucket
                && bucket.bucketCount() == DisclosureMatrix.COMBAT_STATUS_BUCKETS && bucket.index() == 1;
    }
}
