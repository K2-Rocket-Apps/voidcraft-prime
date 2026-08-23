package dev.voidcraft.model.atmosphere;

/**
 * What one ship-local cell means to compartment topology.
 *
 * <p>These are Voidcraft's atmosphere semantics for authored blocks, not block identities. Issue
 * #28 owns mapping real block states onto them; this model fixes what each class does to
 * connectivity so every algorithm and the offline oracle agree on the same rules:
 *
 * <ul>
 *   <li><b>Members.</b> Only {@link #AIR} cells belong to compartments. Two air cells conduct
 *       through their shared face, and nothing else conducts freely.
 *   <li><b>Seals.</b> A {@link #SOLID} cell seals every face absolutely and is never a member.
 *   <li><b>Connectors.</b> Doors, vents, and breaches are boundary cells, not members. A
 *       face-connected cluster of same-kind connector cells forms one identified
 *       {@link CompartmentConnection} between the compartments (or the vacuum) its cells touch.
 *       Toggling a door between {@link #DOOR_OPEN} and {@link #DOOR_CLOSED} flips that
 *       connection's conductance and never changes compartment membership, which is what keeps a
 *       door cycle free of flood-fill work.
 *   <li><b>Vacuum.</b> Air connected to unstored space is the exterior, not a compartment. A
 *       {@link #BREACH} cell is a damage-minted connector holding a hull opening's identity, so a
 *       breached room keeps its compartment while venting; air that merges with the exterior
 *       through free faces simply is exterior.
 * </ul>
 */
public enum CellSubstance {

    /** Open interior or exterior space. The only substance compartments count as a member. */
    AIR,

    /** Sealed structure. Blocks gas on every face. */
    SOLID,

    /** A door connector currently conducting gas. */
    DOOR_OPEN,

    /** A door connector currently sealing, while still naming the connection it can open. */
    DOOR_CLOSED,

    /** A grate or duct: sealed to movement, permanently conducting gas as a connection. */
    VENT,

    /** A damage-minted hull opening: permanently conducting to whatever its faces touch. */
    BREACH;

    /** Whether cells of this substance are compartment members. */
    public boolean member() {
        return this == AIR;
    }

    /** Whether cells of this substance mediate an identified connection instead of membership. */
    public boolean connector() {
        return switch (this) {
            case DOOR_OPEN, DOOR_CLOSED, VENT, BREACH -> true;
            case AIR, SOLID -> false;
        };
    }

    /**
     * The connection kind a connector cell contributes to.
     *
     * @return the kind
     * @throws IllegalStateException when this substance is not a connector
     */
    public ConnectionKind connectionKind() {
        return switch (this) {
            case DOOR_OPEN, DOOR_CLOSED -> ConnectionKind.DOOR;
            case VENT -> ConnectionKind.VENT;
            case BREACH -> ConnectionKind.BREACH;
            case AIR, SOLID -> throw new IllegalStateException(this + " is not a connector");
        };
    }

    /**
     * Whether a connector cell currently conducts gas.
     *
     * @return true for open doors, vents, and breaches
     * @throws IllegalStateException when this substance is not a connector
     */
    public boolean openAsConnection() {
        return switch (this) {
            case DOOR_OPEN, VENT, BREACH -> true;
            case DOOR_CLOSED -> false;
            case AIR, SOLID -> throw new IllegalStateException(this + " is not a connector");
        };
    }
}
