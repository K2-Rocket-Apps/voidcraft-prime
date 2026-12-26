package dev.voidcraft.bootstrap.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.planet.PlanetProof.Move;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Ownership;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The world stays live while a hull crosses: only a hull whose owner is in doubt may lock it. */
class PlanetProofTest {
    private static final BlockRegion BOX = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(15, 3, 15));
    private static final BlockCell LAMP = new BlockCell(4, 1, 4);
    private static final BlockCell WALL = new BlockCell(9, 2, 9);

    /** Two worlds' worth of cells: what stands there, and what the crossing knows should. */
    private final Map<BlockCell, String> stands = new HashMap<>(Map.of(LAMP, "lamp[lit=false]", WALL, "stone"));
    private final Map<BlockCell, String> known = new HashMap<>(stands);

    private PlanetCensus census(boolean followed) {
        return new PlanetCensus(cell -> stands.getOrDefault(cell, ""), BOX,
                followed ? Optional.of(cell -> known.getOrDefault(cell, "")) : Optional.empty());
    }

    private static PlanetCensus walked(PlanetCensus census) {
        while (!census.complete()) { census.advance(1_024); }
        return census;
    }

    @Test
    void aLampThatChangedSinceTheManifestDoesNotMakeTheHullIncomplete() {
        String manifest = walked(census(true)).fingerprint();
        stands.put(LAMP, "lamp[lit=true]");
        known.put(LAMP, "lamp[lit=true]");
        PlanetCensus after = walked(census(true));
        assertNotEquals(manifest, after.fingerprint());
        assertTrue(after.asKnown(), "every cell holds what it should");
    }

    @Test
    void aLampThatBlinksWhileTheHullIsReadIsNoReasonToReadHerAgain() {
        PlanetCensus census = census(true);
        census.advance(300); // past the lamp
        stands.put(LAMP, "lamp[lit=true]");
        known.put(LAMP, "lamp[lit=true]");
        assertTrue(walked(census).asKnown());
    }

    @Test
    void aBlockTheMoveLostIsMissedWhateverElseChanged() {
        stands.put(LAMP, "lamp[lit=true]");
        known.put(LAMP, "lamp[lit=true]");
        stands.remove(WALL);
        assertFalse(walked(census(true)).asKnown());
        assertEquals(Ownership.PARTIAL, PlanetProof.storage(0, 1, false, Move.ASKED));
    }

    @Test
    void aRunThatDidNotFollowHerHasOnlyTheManifest() {
        assertFalse(walked(census(false)).asKnown());
    }

    @Test
    void aHullThatWasNeverAskedToMoveIsWhereSheWasWhateverWasBuiltOnHer() {
        assertEquals(Ownership.SOURCE, PlanetProof.storage(50, 0, false, Move.NOT_ASKED));
        assertTrue(PlanetProof.accounted("a", Optional.of("b"), false, Ownership.SOURCE, Move.NOT_ASKED));
    }

    @Test
    void afterARestartNothingIsTakenOnTrust() {
        assertEquals(Ownership.PARTIAL, PlanetProof.storage(50, 0, false, Move.UNKNOWN));
        assertFalse(PlanetProof.accounted("a", Optional.of("b"), false, Ownership.SOURCE, Move.UNKNOWN));
        assertFalse(PlanetProof.accounted("a", Optional.empty(), false, Ownership.SOURCE, Move.UNKNOWN));
    }

    @Test
    void blocksInBothWorldsOrInNoneAreAlwaysADoubt() {
        for (Move move : Move.values()) {
            assertEquals(Ownership.BOTH, PlanetProof.storage(50, 1, true, move));
            assertEquals(Ownership.ABSENT, PlanetProof.storage(0, 0, true, move));
        }
    }

    @Test
    void aHopperThatWorksOnAfterTheMoveDoesNotUndoTheProofOfTheMovesOwnTick() {
        assertTrue(PlanetProof.accounted("a", Optional.of("b"), true, Ownership.DESTINATION, Move.ASKED));
        assertFalse(PlanetProof.accounted("a", Optional.of("b"), false, Ownership.DESTINATION, Move.ASKED),
                "without that proof the items may have been lost");
        assertTrue(PlanetProof.accounted("a", Optional.of("a"), false, Ownership.DESTINATION, Move.ASKED));
    }
}
