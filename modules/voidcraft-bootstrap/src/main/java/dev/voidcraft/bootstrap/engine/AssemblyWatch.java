package dev.voidcraft.bootstrap.engine;

import java.util.Set;
import java.util.UUID;

/** Hears that a player used the engine's assembler item, so the one ship that use created can be given to them. */
public interface AssemblyWatch {

    /** @return the engine ids of the ships that exist now */
    Set<Long> engineIds();

    /**
     * @param before the ids before the item was used
     * @param after the ids after it
     * @param player who used it
     */
    void assembled(Set<Long> before, Set<Long> after, UUID player);
}
