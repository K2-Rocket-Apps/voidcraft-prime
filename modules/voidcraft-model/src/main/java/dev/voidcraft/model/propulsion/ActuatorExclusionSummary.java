package dev.voidcraft.model.propulsion;

import dev.voidcraft.model.component.ComponentKey;
import java.util.Map;
import java.util.Objects;

/**
 * How many actuators the feasibility reduction excluded for each named reason.
 *
 * <p>{@link ActuatorFeasibility#exclusions()} names one {@link ActuatorExclusionReason} per
 * excluded actuator, keyed by the numeric {@link ComponentKey} nothing player-facing can render.
 * This is the tally a console shows instead: how many, by reason, never a per-actuator identity.
 * {@link ActuatorExclusionReason#GRAVITY_HELD} is not counted: it is not missing authority.
 *
 * @param destroyed actuators excluded for {@link ActuatorExclusionReason#DESTROYED}
 * @param inoperative actuators excluded for {@link ActuatorExclusionReason#INOPERATIVE}
 * @param disabled actuators excluded for {@link ActuatorExclusionReason#DISABLED}
 * @param heatLocked actuators excluded for {@link ActuatorExclusionReason#HEAT_LOCKED}
 * @param powerStarved actuators excluded for {@link ActuatorExclusionReason#POWER_STARVED}
 * @param alignmentExcluded actuators excluded for {@link ActuatorExclusionReason#ALIGNMENT_EXCLUDED}
 */
public record ActuatorExclusionSummary(
        int destroyed,
        int inoperative,
        int disabled,
        int heatLocked,
        int powerStarved,
        int alignmentExcluded) {

    /** No actuator excluded for any reason. */
    public static final ActuatorExclusionSummary EMPTY = new ActuatorExclusionSummary(0, 0, 0, 0, 0, 0);

    public ActuatorExclusionSummary {
        if (destroyed < 0 || inoperative < 0 || disabled < 0
                || heatLocked < 0 || powerStarved < 0 || alignmentExcluded < 0) {
            throw new IllegalArgumentException("exclusion counts must not be negative");
        }
    }

    /**
     * Tallies a feasibility reduction's per-actuator reasons into counts by reason.
     *
     * @param exclusions the reduction's excluded actuators, from {@link ActuatorFeasibility#exclusions()}
     * @return the tally
     */
    public static ActuatorExclusionSummary tally(Map<ComponentKey, ActuatorExclusionReason> exclusions) {
        Objects.requireNonNull(exclusions, "exclusions");
        int destroyed = 0;
        int inoperative = 0;
        int disabled = 0;
        int heatLocked = 0;
        int powerStarved = 0;
        int alignmentExcluded = 0;
        for (ActuatorExclusionReason reason : exclusions.values()) {
            switch (reason) {
                case DESTROYED -> destroyed++;
                case INOPERATIVE -> inoperative++;
                case DISABLED -> disabled++;
                case HEAT_LOCKED -> heatLocked++;
                case POWER_STARVED -> powerStarved++;
                case ALIGNMENT_EXCLUDED -> alignmentExcluded++;
                // Held, not lost: a down-pushing lift engine under gravity is not authority the hull is missing.
                case GRAVITY_HELD -> { }
            }
        }
        return new ActuatorExclusionSummary(
                destroyed, inoperative, disabled, heatLocked, powerStarved, alignmentExcluded);
    }

    /**
     * @return every excluded actuator, across all reasons
     */
    public int total() {
        return destroyed + inoperative + disabled + heatLocked + powerStarved + alignmentExcluded;
    }
}
