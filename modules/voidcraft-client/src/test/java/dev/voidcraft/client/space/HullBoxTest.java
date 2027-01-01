package dev.voidcraft.client.space;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Matrix4d;
import org.joml.primitives.AABBd;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Whether a mote's streak touches the room a ship's hull encloses, on a turned hull far from the origin. */
class HullBoxTest {

    /** A 20 x 10 x 40 hull whose blocks sit in the shipyard and which is drawn at (150000, 500, -7), yawed 45. */
    private static final HullBox HULL = HullBox.drawn(
            new Matrix4d().translate(150_000, 500, -7).rotateY(Math.toRadians(45))
                    .translate(-28_672_010, -133, -12_290_020),
            new AABBd(28_672_000, 128, 12_290_000, 28_672_020, 138, 12_290_040));

    @Test
    @DisplayName("a point inside the hull is inside, one beside her is not, though her world box holds it")
    void points() {
        assertTrue(crosses(150_000, 500, -7, 150_000, 500, -7), "her middle");
        assertFalse(crosses(150_000, 506, -7, 150_000, 506, -7), "a metre over her roof");
        // 19 m along the world's x is inside the box a 45 degree hull's corners reach, and outside the hull.
        assertFalse(crosses(150_019, 500, -7, 150_019, 500, -7), "beside her flank");
    }

    @Test
    @DisplayName("a streak that passes through her counts, whichever end is outside")
    void streaks() {
        assertTrue(crosses(150_000, 500, -7, 150_000, 507, -7), "one end inside");
        assertTrue(crosses(150_000, 507, -7, 150_000, 500, -7), "the other end inside");
        assertTrue(crosses(150_000, 507, -7, 150_000, 493, -7), "right through, both ends outside");
        assertFalse(crosses(150_000, 507, -7, 150_000, 512, -7), "wholly above her");
    }

    @Test
    @DisplayName("near is measured from her sides as she lies, not from her middle or her world box")
    void near() {
        assertTrue(HULL.near(150_000, 500, -7, 0), "her middle");
        assertTrue(HULL.near(150_000, 514, -7, 10), "9 m over her roof, within 10");
        assertFalse(HULL.near(150_000, 516, -7, 10), "11 m over it");
        assertFalse(HULL.near(150_019, 500, -7, 3), "3.4 m off her flank");
    }

    private static boolean crosses(double ax, double ay, double az, double bx, double by, double bz) {
        return HULL.crosses(ax, ay, az, bx, by, bz);
    }
}
