package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/**
 * Where {@link WarpMates#moved} puts a point of a hull: her move along her own axes, her stretch along her bow and her
 * roll about it, all about her middle, in the order {@code VsWarpRenderMotion} gives a ship (stretch, then roll, then
 * the move). Every expected point is worked out by hand. Pure, no game.
 */
class WarpMatesMovedTest {

    private static final double EPS = 1e-9;

    /** A hull turned a quarter about the up axis and away from the origin: right is -z, up is +y, the bow is +x. */
    private static final WarpHull TURNED = new WarpHull(new double[] {100, 64, -40}, new double[] {0, 0, -1},
            new double[] {0, 1, 0}, new double[] {1, 0, 0}, new double[] {9, 5, 31});

    /** A hull standing on her stern, her bow up: right is +x, up is -z, the bow is +y. */
    private static final WarpHull ON_END = new WarpHull(new double[] {-7, 200, 12}, new double[] {1, 0, 0},
            new double[] {0, 0, -1}, new double[] {0, 1, 0}, new double[] {4, 4, 20});

    private static double[] o(double right, double up, double along, double stretch, double roll) {
        return new double[] {right, up, along, stretch, 1, roll};
    }

    /** @return the point {@code r} right, {@code u} up and {@code b} ahead of the hull's middle, in the world */
    private static Vector3d on(WarpHull h, double r, double u, double b) {
        double[] c = h.centre();
        return new Vector3d(c[0] + r * h.right()[0] + u * h.up()[0] + b * h.bow()[0],
                c[1] + r * h.right()[1] + u * h.up()[1] + b * h.bow()[1],
                c[2] + r * h.right()[2] + u * h.up()[2] + b * h.bow()[2]);
    }

    private static void at(Vector3d expected, Matrix4d m, Vector3d point, String what) {
        Vector3d got = m.transformPosition(new Vector3d(point));
        assertEquals(expected.x, got.x, EPS, what + " x");
        assertEquals(expected.y, got.y, EPS, what + " y");
        assertEquals(expected.z, got.z, EPS, what + " z");
    }

    @Test
    void nothingMovesNothing() {
        for (WarpHull h : new WarpHull[] {TURNED, ON_END}) {
            Matrix4d m = WarpMates.moved(h, o(0, 0, 0, 1, 0));
            for (Vector3d p : new Vector3d[] {new Vector3d(), new Vector3d(h.centre()), on(h, 3, -2, 11),
                new Vector3d(1e4, -3, 7)}) {
                at(p, m, p, "unmoved " + p);
            }
        }
    }

    @Test
    void theMoveIsAlongHerOwnAxes() {
        Matrix4d m = WarpMates.moved(TURNED, o(2, 3, 5, 1, 0));
        // 2 right (-z), 3 up (+y), 5 ahead (+x): (+5, +3, -2) in the world, for every point of her.
        at(new Vector3d(105, 67, -42), m, new Vector3d(100, 64, -40), "her middle");
        at(new Vector3d(5, 3, -2), m, new Vector3d(), "the origin");
        Matrix4d up = WarpMates.moved(ON_END, o(0, 0, 50, 1, 0));
        at(new Vector3d(-7, 250, 12), up, new Vector3d(-7, 200, 12), "ahead is up for one standing on end");
    }

    @Test
    void sheIsStretchedAlongHerBowAboutHerMiddle() {
        Matrix4d m = WarpMates.moved(TURNED, o(0, 0, 0, 2, 0));
        at(new Vector3d(TURNED.centre()), m, new Vector3d(TURNED.centre()), "her middle stays");
        at(on(TURNED, 0, 0, 8), m, on(TURNED, 0, 0, 4), "her bow goes twice as far ahead");
        at(on(TURNED, 0, 0, -8), m, on(TURNED, 0, 0, -4), "her stern twice as far behind");
        at(on(TURNED, 3, -2, 0), m, on(TURNED, 3, -2, 0), "across her she is not stretched");
        at(on(TURNED, 3, -2, 2), m, on(TURNED, 3, -2, 1), "a point off her axis is stretched along it only");
    }

    @Test
    void aStretchOfNothingIsHeldAtAShortHull() {
        Matrix4d m = WarpMates.moved(TURNED, o(0, 0, 0, 0, 0));
        at(on(TURNED, 0, 0, 0.5), m, on(TURNED, 0, 0, 10), "a twentieth of her length is left");
        Matrix4d back = WarpMates.moved(TURNED, o(0, 0, 0, -3, 0));
        at(on(TURNED, 0, 0, 0.5), back, on(TURNED, 0, 0, 10), "nor is she turned inside out");
    }

    @Test
    void sheRollsAboutHerBowAsTheRightHandTurns() {
        Matrix4d m = WarpMates.moved(TURNED, o(0, 0, 0, 1, Math.PI / 2));
        at(on(TURNED, 0, 1, 0), m, on(TURNED, 1, 0, 0), "a quarter roll takes her right to her up");
        at(on(TURNED, -1, 0, 0), m, on(TURNED, 0, 1, 0), "and her up to her left");
        at(on(TURNED, 0, 0, 6), m, on(TURNED, 0, 0, 6), "her bow stays");
        Matrix4d end = WarpMates.moved(ON_END, o(0, 0, 0, 1, Math.PI));
        at(on(ON_END, -2, -3, 4), end, on(ON_END, 2, 3, 4), "a half roll turns her over about her bow");
    }

    @Test
    void sheIsStretchedAndRolledFirstAndMovedAfter() {
        // Stretched to twice, then moved 5 ahead: 4 ahead becomes 8, then 13. The move itself is not stretched.
        Matrix4d stretched = WarpMates.moved(TURNED, o(0, 0, 5, 2, 0));
        at(on(TURNED, 0, 0, 13), stretched, on(TURNED, 0, 0, 4), "stretched, then moved");
        // Rolled a quarter, then moved 1 right: her right goes up first, and the move is along her right at rest.
        Matrix4d rolled = WarpMates.moved(TURNED, o(1, 0, 0, 1, Math.PI / 2));
        at(on(TURNED, 1, 1, 0), rolled, on(TURNED, 1, 0, 0), "rolled, then moved");
        // All three: (2 right, 1 up, 3 ahead) is stretched to 6 ahead, rolled to (-1 right, 2 up), then moved.
        Matrix4d all = WarpMates.moved(ON_END, o(10, -4, 7, 2, Math.PI / 2));
        at(on(ON_END, 9, -2, 13), all, on(ON_END, 2, 1, 3), "stretched, rolled, then moved");
    }

    @Test
    void unstretchedSheKeepsHerShape() {
        Matrix4d m = WarpMates.moved(ON_END, o(31, -17, 400, 1, 0.83));
        Vector3d a = on(ON_END, 2, 1, -9);
        Vector3d b = on(ON_END, -1, 2, 9);
        Vector3d ma = m.transformPosition(new Vector3d(a));
        Vector3d mb = m.transformPosition(new Vector3d(b));
        assertEquals(a.distance(b), ma.distance(mb), EPS, "a moved and rolled hull is the same size");
        assertEquals(1, m.determinant3x3(), EPS, "and is not turned inside out");
    }
}
