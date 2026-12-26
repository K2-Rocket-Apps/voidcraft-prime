package dev.voidcraft.bootstrap.planet;

import dev.voidcraft.domain.planet.PlanetTransferPorts.Ownership;
import java.util.Optional;

/**
 * What a finished census and the participants' digests prove about where a hull is (ADR-0163 D5). Nothing here reads
 * the world. The rule it serves: a world is locked only when her owner is in doubt, and a block or an item that the
 * live world changed is not a doubt.
 */
final class PlanetProof {
    /** Whether this run asked the engine for the native move. A run after a restart cannot know. */
    enum Move { NOT_ASKED, ASKED, UNKNOWN }

    private PlanetProof() { }

    /**
     * @param sourceBlocks blocks found in her shipyard in the source dimension
     * @param destinationBlocks the same in the destination
     * @param whole whether the side that holds blocks holds all of her
     * @param move whether the native move was asked for
     */
    static Ownership storage(int sourceBlocks, int destinationBlocks, boolean whole, Move move) {
        if (sourceBlocks > 0 && destinationBlocks > 0) { return Ownership.BOTH; }
        if (sourceBlocks == 0 && destinationBlocks == 0) { return Ownership.ABSENT; }
        if (!whole) { return Ownership.PARTIAL; }
        return sourceBlocks > 0 ? Ownership.SOURCE : Ownership.DESTINATION;
    }

    /**
     * Whether one participant's state is accounted for.
     *
     * @param expected its digest in the manifest
     * @param actual its digest now, empty while it cannot be read
     * @param carried whether it was equal on both sides in the native move's own tick
     * @param storage where the hull was found
     * @param move whether the native move was asked for
     */
    static boolean accounted(String expected, Optional<String> actual, boolean carried, Ownership storage, Move move) {
        return actual.filter(expected::equals).isPresent();
    }
}
