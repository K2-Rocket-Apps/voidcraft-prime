package dev.voidcraft.adapter.vs.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import dev.voidcraft.contract.warp.WarpRenderMotion;
import java.lang.reflect.Proxy;
import org.joml.Matrix4dc;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.core.api.ships.ClientShipTransformProvider;
import org.valkyrienskies.core.api.ships.properties.ShipTransform;

/** Where a moving ship is, before her motion: the place her camera, her light and her tunnel are drawn round. */
class VsWarpRenderMotionTest {

    private static final double EPSILON = 1e-9;
    private static final double SPEED = 10;

    private static ShipTransform at(double z) {
        return WarpRenderMatrixTest.transform(new Vector3d(0, 100, z), new Vector3d(), new Quaterniond(),
                new Vector3d(1));
    }

    /** Drawn between her last place and this one, as Valkyrien Skies does. */
    private static VsWarpRenderMotion.Provider provider() {
        return new VsWarpRenderMotion.Provider((ClientShipTransformProvider) Proxy.newProxyInstance(
                ClientShipTransformProvider.class.getClassLoader(), new Class<?>[] {ClientShipTransformProvider.class},
                (proxy, method, args) -> {
                    double from = ((ShipTransform) args[0]).getPositionInWorld().z();
                    double to = ((ShipTransform) args[1]).getPositionInWorld().z();
                    return at(from + (to - from) * (double) args[2]);
                }));
    }

    private static WarpRenderMotion back(double metres, boolean holds) {
        return new WarpRenderMotion() {
            @Override
            public double[] at(long nanos) {
                return new double[] {0, 0, metres, 1, 1, 0};
            }

            @Override
            public boolean holdsThroughJump() {
                return holds;
            }
        };
    }

    private static double z(Matrix4dc m) {
        return m.transformPosition(new Vector3d()).z;
    }

    @Test
    void whatIsDrawnRoundHerGoesWithHerEveryFrameAndNotEveryTick() {
        VsWarpRenderMotion.Provider her = provider();
        her.move(back(-3, false));
        for (int tick = 0; tick < 3; tick++) {
            for (double part = 0; part < 1; part += 0.25) {
                double drawn = z(((ShipTransform) her.render(at(tick * SPEED), at((tick + 1) * SPEED), part))
                        .getShipToWorld());
                assertEquals((tick + part) * SPEED, z(her.rest()), EPSILON, "where she is");
                assertEquals(-3, drawn - z(her.rest()), EPSILON, "her motion alone is between them");
            }
        }
    }

    @Test
    void herPlaceIsKnownToTheMotionThatIsDrawnFromIt() {
        VsWarpRenderMotion.Provider her = provider();
        double[] seen = {Double.NaN};
        her.move(new WarpRenderMotion() {
            @Override
            public double[] at(long nanos) {
                seen[0] = her.rest() == null ? Double.NaN : z(her.rest());
                return new double[] {0, 0, 0, 1, 1, 0};
            }

            @Override
            public boolean holdsThroughJump() {
                return false;
            }
        });
        her.render(at(0), at(SPEED), 0.5);
        assertEquals(SPEED / 2, seen[0], EPSILON);
    }

    @Test
    void oneHeldThroughHerJumpIsWhereSheReallyWent() {
        VsWarpRenderMotion.Provider her = provider();
        her.move(back(0, true));
        her.render(at(0), at(0), 1);
        double drawn = z(((ShipTransform) her.render(at(50_000), at(50_000), 1)).getShipToWorld());
        assertEquals(0, drawn, EPSILON, "she is seen to go from where she was");
        assertEquals(50_000, z(her.rest()), EPSILON, "and is where she is");
    }

    @Test
    void aMotionThatIsOverLeavesNothing() {
        VsWarpRenderMotion.Provider her = provider();
        her.move(back(-3, false));
        her.render(at(0), at(SPEED), 0.5);
        her.move(new WarpRenderMotion() {
            @Override
            public double[] at(long nanos) {
                return null;
            }

            @Override
            public boolean holdsThroughJump() {
                return false;
            }
        });
        her.render(at(0), at(SPEED), 0.75);
        assertNull(her.rest());
        her.render(at(SPEED), at(2 * SPEED), 0.25);
        assertNull(her.rest());
    }
}
