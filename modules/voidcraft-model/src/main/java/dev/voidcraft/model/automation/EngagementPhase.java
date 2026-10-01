package dev.voidcraft.model.automation;

/**
 * What a ship's ENGAGE ALL automation is doing (ADR-0087).
 *
 * <p>Ordinals ride the Tactical and Helm status words, so constants are appended, never inserted.
 */
public enum EngagementPhase {

    /** Not engaged: the Helm and Tactical are the crew's. */
    OFF,

    /** Seated at Helm and Tactical, point defense set to automatic, waiting for its sensors. */
    STARTING,

    /** Engaged, and choosing its next target among the hostiles its sensors hold. */
    SEARCHING,

    /** On one target: designated, closing and firing until the sensors no longer hold it. */
    ENGAGING,

    /** No hostile is held: she holds station, still watching, and engages the next one to appear. */
    COMPLETE;

    /**
     * Whether the automation holds the Helm and Tactical in this phase.
     *
     * @return true for every phase but {@link #OFF}
     */
    public boolean active() {
        return this != OFF;
    }
}
