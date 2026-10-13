package dev.voidcraft.model.combat;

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
}
