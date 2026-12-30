package dev.voidcraft.model.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.space.ModelVector;
import org.junit.jupiter.api.Test;

/** A hull's disclosed outline as a Helm flies by it: shell cells about her box's centre, on her own axes. */
class HullOutlineTest {

    @Test
    void itHoldsEachCellsOffsetAndItsSize() {
        HullOutline outline = new HullOutline(16.0, new double[] {1, 2, 3, -4, -5, -6});

        assertEquals(2, outline.cells());
        assertEquals(new ModelVector(-4, -5, -6), outline.offset(1));
        assertEquals(16.0, outline.cellMetres());
    }

    @Test
    void itIsImmutable() {
        double[] offsets = {1, 2, 3};
        HullOutline outline = new HullOutline(8.0, offsets);
        offsets[0] = 99;

        assertEquals(new ModelVector(1, 2, 3), outline.offset(0));
    }

    @Test
    void itRefusesWhatIsNotAnOutline() {
        assertThrows(IllegalArgumentException.class, () -> new HullOutline(0.0, new double[] {1, 2, 3}));
        assertThrows(IllegalArgumentException.class, () -> new HullOutline(8.0, new double[] {1, 2}));
        assertThrows(IllegalArgumentException.class, () -> new HullOutline(8.0, new double[] {1, Double.NaN, 3}));
        assertThrows(IllegalArgumentException.class,
                () -> new HullOutline(8.0, new double[3 * (HullOutline.MAX_CELLS + 1)]));
    }
}
