package dev.voidcraft.domain.atmosphere;

/**
 * Per-call metrics of one {@code pumpP4}.
 *
 * @param examined dirty ships looked at this call
 * @param syncVisits game-thread visits consumed
 * @param submitted jobs handed to the executor
 * @param rejected jobs the bounded executor refused
 * @param published views committed to readers
 * @param stale completed jobs dropped for a staleness mismatch
 * @param cancelled completed jobs dropped as cancelled, unloaded, or ownership-invalid
 * @param remaining ships still dirty after this call
 */
public record CompartmentTickResult(
        int examined,
        int syncVisits,
        int submitted,
        int rejected,
        int published,
        int stale,
        int cancelled,
        int remaining) {
}
