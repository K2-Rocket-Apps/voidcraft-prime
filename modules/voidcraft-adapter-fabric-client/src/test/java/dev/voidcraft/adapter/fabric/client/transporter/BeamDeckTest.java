package dev.voidcraft.adapter.fabric.client.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.transporter.TransporterEmitterBlock;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** What is over a beam's feet, searched over a column of fake cells (#1114). */
class BeamDeckTest {

    private final Map<Integer, BeamDeck.Cell> cells = new HashMap<>();

    private BeamDeck.Overhead search(double feetY) {
        return BeamDeck.search(feetY, up -> cells.getOrDefault(up, BeamDeck.Cell.OPEN));
    }

    @Test
    @DisplayName("an emitter facing down 4 cells over a pad gives its lens: the cell's top less the plate")
    void anEmitterGivesItsLens() {
        cells.put(4, BeamDeck.Cell.EMITTER);
        BeamDeck.Overhead overhead = search(65.0);
        assertEquals(4.0 + 1.0 - TransporterEmitterBlock.PLATE_PIXELS / 16.0, overhead.headroom(), 1e-9);
        assertTrue(overhead.emitter());
    }

    @Test
    @DisplayName("without an emitter the first block with collision is the ceiling, at its shape's underside")
    void aCeiling() {
        cells.put(3, BeamDeck.Cell.solid(0.5));
        cells.put(5, BeamDeck.Cell.EMITTER);
        BeamDeck.Overhead overhead = search(65.0);
        assertEquals(3.5, overhead.headroom(), 1e-9, "a top slab three cells up");
        assertFalse(overhead.emitter(), "an emitter over the ceiling is not this beam's");
    }

    @Test
    @DisplayName("open sky is 7 m; nothing beyond 7 cells is looked at")
    void open() {
        assertEquals(new BeamDeck.Overhead(BeamDeck.OPEN_METRES, false, BeamDeck.NO_CELL), search(65.0));
        cells.put(7, BeamDeck.Cell.solid(0.0));
        assertEquals(BeamDeck.OPEN_METRES, search(65.0).headroom(), 1e-9);
        cells.put(6, BeamDeck.Cell.solid(0.0));
        assertEquals(6.0, search(65.0).headroom(), 1e-9);
    }

    @Test
    @DisplayName("what the feet stand in or on is not a ceiling: a carpet, or the slab they stand on")
    void notUnderfoot() {
        cells.put(0, BeamDeck.Cell.solid(0.0));
        assertEquals(BeamDeck.OPEN_METRES, search(65.0625).headroom(), 1e-9, "a carpet under the feet");
        cells.clear();
        cells.put(1, BeamDeck.Cell.solid(0.0));
        assertEquals(0.5, search(65.5).headroom(), 1e-9, "feet on a bottom slab, a block overhead");
        cells.clear();
        cells.put(6, BeamDeck.Cell.solid(0.9));
        assertEquals(6.4, search(65.5).headroom(), 1e-9, "feet part way up a cell look seven cells from theirs");
    }

    @Test
    @DisplayName("finding 9: the search names the cell it found, so the emitter it found can be told")
    void theCellFound() {
        cells.put(4, BeamDeck.Cell.EMITTER);
        assertEquals(69, search(65.0).cell(), "four cells over the feet's cell at 65");
        cells.clear();
        cells.put(2, BeamDeck.Cell.solid(0.0));
        assertEquals(67, search(65.0).cell());
        cells.clear();
        assertEquals(BeamDeck.NO_CELL, search(65.0).cell(), "open sky names none");
    }
}
