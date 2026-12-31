package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import org.joml.Matrix4d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/**
 * The light on a hull that breaks in, and all that is hung on it, lies where her blocks are drawn: {@link WarpMates}
 * works out the one and the ship engine's matrix ({@code ClientShips.engine().warpToWorld}) the other.
 */
class WarpMatesSwungTest {

    private static double[] three(Vector3d v) {
        return new double[] {v.x, v.y, v.z};
    }

    @Test
    void herLightIsTurnedMovedAndStretchedAsHerBlocksAre() {
        Vector3d inShip = new Vector3d(8_000_012.5, 70.5, 12_000_007.25);
        Vector3d middle = new Vector3d(8_000_010.5, 74, 12_000_019);
        Vector3d position = new Vector3d(40_123.5, 196.25, -2_017.75);
        Quaterniond lies = new Quaterniond().rotateY(2.1).rotateX(-0.35).rotateZ(0.2);
        Vector3d one = new Vector3d(1, 1, 1);
        Vector3d at = ClientShips.engine().warpToWorld(position, inShip, lies, one, new double[] {0, 0, 0, 1, 1, 0},
                new Matrix4d()).transformPosition(new Vector3d(middle));
        WarpHull h = new WarpHull(three(at), three(lies.transform(new Vector3d(1, 0, 0))),
                three(lies.transform(new Vector3d(0, 1, 0))), three(lies.transform(new Vector3d(0, 0, 1))),
                new double[] {26, 14, 64});
        for (double[] turn : new double[][] {{0, 0}, {0.8, 0}, {0, -0.4}, {-1.9, 0.5}}) {
            for (double roll : new double[] {0, 0.6}) {
                for (double stretch : new double[] {1, 1.35}) {
                    double[] o = {14, -6, -120, stretch, 1, roll};
                    // By the ordinary warp nothing but the break-in itself banks her.
                    double[] by = {0, 0, 0, roll, turn[0], turn[1], 1};
                    double[] flat = WarpMates.rolled(new double[] {14, -6, -120, stretch, 1, 0}, by, true);
                    assertEquals(roll, flat[5], 1e-12, "she banks as the one who stands in for her does");
                    assertEquals(0.3, WarpMates.rolled(new double[] {0, 0, 0, 1, 1, 0.3}, by, false)[5], 1e-12,
                            "the others have it in their pose already");
                    WarpMates.Placed light = WarpMates.swung(h, flat, by);
                    Matrix4d moved = WarpMates.moved(light.hull(), light.o());
                    Matrix4d blocks = ClientShips.engine().warpToWorld(position, inShip, lies, one,
                            new double[] {o[0], o[1], o[2], stretch, 1, roll, turn[0], turn[1], middle.x, middle.y,
                                middle.z}, new Matrix4d());
                    for (Vector3d p : new Vector3d[] {new Vector3d(), new Vector3d(0, 0, 32), new Vector3d(13, 7, -32),
                        new Vector3d(-13, -7, 5)}) {
                        Vector3d drawn = blocks.transformPosition(new Vector3d(middle).add(p));
                        WarpHull g = light.hull();
                        Vector3d lit = moved.transformPosition(new Vector3d(g.centre()[0] + p.x * g.right()[0]
                                + p.y * g.up()[0] + p.z * g.bow()[0], g.centre()[1] + p.x * g.right()[1]
                                + p.y * g.up()[1] + p.z * g.bow()[1], g.centre()[2] + p.x * g.right()[2]
                                + p.y * g.up()[2] + p.z * g.bow()[2]));
                        assertEquals(0, drawn.distance(lit), 1e-5, "yaw " + turn[0] + " pitch " + turn[1] + " roll "
                                + roll + " stretch " + stretch + " at " + p);
                    }
                }
            }
        }
    }
}
