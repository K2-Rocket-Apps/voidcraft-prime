package dev.voidcraft.domain.vessel;

/**
 * Writes the world to disk, the engine's ships included, before returning.
 *
 * <p>The spawner calls it once a vessel is built and before the ledger says the vessel stands (ADR-0111 D6): a ledger
 * that says {@code STANDING} must mean the engine has saved the ship, because a hard stop between the ledger's write
 * and the engine's own autosave would otherwise leave a vessel the ledger knows and the world lost, which is never
 * rebuilt. It is the same thing an operator's {@code save-all flush} does, and it runs once per vessel built.
 */
@FunctionalInterface
public interface WorldSaver {

    /**
     * @throws RuntimeException when the world could not be written; the spawner tries again later
     */
    void save();
}
