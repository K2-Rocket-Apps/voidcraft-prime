package dev.voidcraft.model.physics;

/**
 * The seven reasons phase P1 discards a physics result, from ADR-0002 Decision D3.
 *
 * <p>The rule ids are carried on the constants so a metric, a trace, and the decision record can be
 * read against one another without a translation table. ADR-0002 requires physics frame rejections
 * to be metered by reason, and a rejected frame never touches domain state.
 */
public enum PhysicsResultRejection {

    /** R1: a save, shutdown, or unload is in progress. */
    SERVER_QUIESCING("R1"),

    /** R2: the ship is quiescing, suspended, reconciling, missing, or retired. */
    SHIP_NOT_ACTIVE("R2"),

    /** R3: produced under a superseded ship epoch. */
    EPOCH_MISMATCH("R3"),

    /** R4: not newer than the last accepted index for this ship since its last lifecycle fence. */
    OUT_OF_ORDER("R4"),

    /** R5: outside the absolute ceiling, or an absurd forward jump. Applies to the first frame too. */
    IMPLAUSIBLE_TICK_INDEX("R5"),

    /** R6: the actuator set changed after the frame was produced. */
    ACTUATOR_GENERATION_STALE("R6"),

    /** R7: NaN or infinity from the backend. */
    NON_FINITE_VALUE("R7");

    private final String ruleId;

    PhysicsResultRejection(String ruleId) {
        this.ruleId = ruleId;
    }

    /**
     * The ADR-0002 rule number this reason implements.
     *
     * @return the rule id, for example {@code R3}
     */
    public String ruleId() {
        return ruleId;
    }
}
