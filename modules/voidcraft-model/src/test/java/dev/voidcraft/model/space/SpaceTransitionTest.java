package dev.voidcraft.model.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The transition record and its stage machine. */
class SpaceTransitionTest {

    private static final ShipKey SHIP = new ShipKey(7);
    private static final SectorIndex FROM = new SectorIndex(0, 0, 0);
    private static final SectorIndex TO = new SectorIndex(1, 0, 0);
    private static final WorldPoint ARRIVAL = new WorldPoint(1_000_000, 64, 0);
    private static final TickStamp TICK = new TickStamp(500);

    private SpaceTransition prepared() {
        return new SpaceTransition(
                new TransitionId(1), SHIP, FROM, TO, ARRIVAL, TransitionStage.PREPARED, TICK);
    }

    @Test
    @DisplayName("the stage machine allows exactly the paths recovery depends on")
    void stageMachine() {
        assertEquals(Set.of(TransitionStage.COMMITTED, TransitionStage.ROLLED_BACK),
                TransitionStage.PREPARED.successors());
        assertEquals(Set.of(TransitionStage.SETTLED), TransitionStage.COMMITTED.successors(),
                "a committed move cannot be undone: the relocation already happened");
        assertEquals(Set.of(), TransitionStage.SETTLED.successors());
        assertEquals(Set.of(), TransitionStage.ROLLED_BACK.successors());
        assertTrue(TransitionStage.SETTLED.isTerminal());
        assertTrue(TransitionStage.ROLLED_BACK.isTerminal());
        assertFalse(TransitionStage.PREPARED.isTerminal());
    }

    @Test
    @DisplayName("a prepared transition can commit, and a committed one can settle")
    void advance() {
        SpaceTransition committed =
                prepared().advancedTo(TransitionStage.COMMITTED, new TickStamp(501));
        assertEquals(TransitionStage.COMMITTED, committed.stage());
        assertEquals(new TickStamp(501), committed.stagedAt());
        assertEquals(TransitionStage.SETTLED,
                committed.advancedTo(TransitionStage.SETTLED, new TickStamp(502)).stage());
    }

    @Test
    @DisplayName("skipping a stage, undoing a commit, or leaving a terminal stage is refused")
    void illegalAdvance() {
        assertThrows(IllegalArgumentException.class,
                () -> prepared().advancedTo(TransitionStage.SETTLED, TICK));
        SpaceTransition committed = prepared().advancedTo(TransitionStage.COMMITTED, TICK);
        assertThrows(IllegalArgumentException.class,
                () -> committed.advancedTo(TransitionStage.ROLLED_BACK, TICK));
        SpaceTransition settled = committed.advancedTo(TransitionStage.SETTLED, TICK);
        assertThrows(IllegalArgumentException.class,
                () -> settled.advancedTo(TransitionStage.ROLLED_BACK, TICK));
    }

    @Test
    @DisplayName("advancing does not change identity, hull, sectors, or arrival")
    void advanceKeepsTheRest() {
        SpaceTransition committed = prepared().advancedTo(TransitionStage.COMMITTED, TICK);
        assertEquals(new TransitionId(1), committed.id());
        assertEquals(SHIP, committed.ship());
        assertEquals(FROM, committed.from());
        assertEquals(TO, committed.to());
        assertEquals(ARRIVAL, committed.arrival());
    }

    @Test
    @DisplayName("a transition that does not change sector is refused")
    void sameSectorRefused() {
        assertThrows(IllegalArgumentException.class, () -> new SpaceTransition(
                new TransitionId(1), SHIP, FROM, FROM, ARRIVAL, TransitionStage.PREPARED, TICK));
    }

    @Test
    @DisplayName("a zero transition id is refused so a default field cannot pass for one")
    void zeroIdRefused() {
        assertThrows(IllegalArgumentException.class, () -> new TransitionId(0));
        assertThrows(IllegalArgumentException.class, () -> new TransitionId(-1));
    }
}
