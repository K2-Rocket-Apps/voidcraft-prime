package dev.voidcraft.application.scenario;

import dev.voidcraft.application.scenario.ScenarioStage.ObserverSnapshot;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * What a stage owes a scenario's observer it carried to another dimension ({@link ScenarioStage#boardPlayerAcross}),
 * across a log-out while the run stands.
 *
 * <p>A stage puts a secured observer's own game mode back as they leave, before the game saves them, so that a crash
 * never leaves anyone Creative. A carried observer is saved where the fight is, which for the ambush and the warp
 * scenario is open space. Logging back in while the run stands, they would stand there in Survival, unsuited, in
 * vacuum. So the stage remembers them as they leave, and makes them the run's Creative observer again as they come
 * back; once the run lets them go while they are away, they are owed their place instead, and nothing here.
 *
 * <p>A match's participants are boarded across too, but never secured: they are held in Adventure aboard a ship, and
 * nothing here touches them. Not thread-safe; a stage calls it on the server thread.
 */
public final class CarriedObservers {

    private final Map<UUID, ObserverSnapshot> away = new HashMap<>();

    /**
     * A player leaves.
     *
     * @param player who
     * @param secured the secured game mode the stage just put back, empty when they were not a secured observer
     * @param carried whether a run still holds them carried to another dimension
     */
    public void leaving(UUID player, Optional<ObserverSnapshot> secured, boolean carried) {
        Objects.requireNonNull(player, "player");
        if (secured.isPresent() && carried) {
            away.put(player, secured.orElseThrow());
        }
    }

    /**
     * The run let a player go while they were away: put back on their next join, not secured again.
     *
     * @param player who
     */
    public void released(UUID player) {
        away.remove(player);
    }

    /**
     * A player joins.
     *
     * @param player who
     * @return the secured snapshot to make them the run's observer again with, once; empty when they are owed nothing
     */
    public Optional<ObserverSnapshot> joining(UUID player) {
        return Optional.ofNullable(away.remove(player));
    }
}
