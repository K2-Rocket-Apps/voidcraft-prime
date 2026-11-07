package dev.voidcraft.domain.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Plan section 8, mode 6: where a space deployment may put its passengers, 4 to 12 m outside the hull. */
class SpaceDeploymentTest {

    /** A 16 by 2 by 8 hull: x 0 to 16, y 8 to 10, z 0 to 8 in metres. */
    private static final BlockRegion BOX = BlockRegion.between(new BlockCell(0, 8, 0), new BlockCell(15, 9, 7));

    @Test
    @DisplayName("the side nearest the pad comes first, at 4, 8 and 12 m from her face, at the pad's height")
    void nearestSideFirst() {
        ModelPoint pad = new ModelPoint(14.5, 10.0, 3.5);
        List<List<ModelPoint>> candidates = SpaceDeployment.candidates(BOX, pad, 1);
        assertEquals(6 * SpaceDeployment.DISTANCES.length, candidates.size(), "six sides, three distances each");
        assertEquals(new ModelPoint(20.0, 10.0, 3.5), candidates.get(0).get(0), "+x face at 16, then 4 m");
        assertEquals(new ModelPoint(24.0, 10.0, 3.5), candidates.get(1).get(0));
        assertEquals(new ModelPoint(28.0, 10.0, 3.5), candidates.get(2).get(0));
        for (List<ModelPoint> set : candidates) {
            ModelPoint feet = set.get(0);
            boolean outside = feet.x() <= -4.0 || feet.x() >= 20.0 || feet.z() <= -4.0 || feet.z() >= 12.0
                    || feet.y() >= 14.0 || feet.y() <= 2.0;
            assertTrue(outside, "every place is at least 4 m outside her box: " + feet);
        }
    }

    @Test
    @DisplayName("above her and below her come after the four sides; below, a head clears her keel")
    void aboveThenBelow() {
        ModelPoint pad = new ModelPoint(8.5, 10.0, 3.5);
        List<List<ModelPoint>> candidates = SpaceDeployment.candidates(BOX, pad, 1);
        ModelPoint above = candidates.get(12).get(0);
        ModelPoint below = candidates.get(15).get(0);
        assertEquals(14.0, above.y(), 1e-9, "her top at 10, then 4 m");
        assertEquals(8.0 - 4.0 - 2.0, below.y(), 1e-9, "her keel at 8, 4 m and a body's height below");
    }

    @Test
    @DisplayName("three passengers stand side by side, 2 m apart, across the side they leave from")
    void sideBySide() {
        ModelPoint pad = new ModelPoint(14.5, 10.0, 3.5);
        List<ModelPoint> first = SpaceDeployment.candidates(BOX, pad, 3).get(0);
        assertEquals(3, first.size());
        assertEquals(1.5, first.get(0).z(), 1e-9);
        assertEquals(3.5, first.get(1).z(), 1e-9);
        assertEquals(5.5, first.get(2).z(), 1e-9);
        assertTrue(first.stream().allMatch(feet -> feet.x() == 20.0));
        assertThrows(IllegalArgumentException.class, () -> SpaceDeployment.candidates(BOX, pad, 0));
    }
}
