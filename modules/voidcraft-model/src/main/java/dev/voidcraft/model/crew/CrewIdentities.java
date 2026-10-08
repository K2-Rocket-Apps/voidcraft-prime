package dev.voidcraft.model.crew;

/**
 * The crew framework's identity high-water marks (ADR-0112 D10, D11).
 *
 * <p>Kept apart from every ship's file, so an identity nothing lists any more — a dismissed actor, whose key damage
 * provenance and claims may still name; an ended task, which an operator may still cancel by number — is never
 * minted again after a restart.
 *
 * @param nextActorSerial the next actor serial above {@code CrewSystem.ACTOR_BASE}
 * @param nextTaskId the next task identity
 */
public record CrewIdentities(long nextActorSerial, long nextTaskId) {

    public CrewIdentities {
        if (nextActorSerial < 1L || nextTaskId < 1L) {
            throw new IllegalArgumentException("identity marks start at one");
        }
    }
}
