package dev.voidcraft.adapter.vs.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.engine.client.draw.WarpRenderMatrix;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.core.api.ships.properties.ShipTransform;

/**
 * A warping ship is drawn with one transform whether the engine holds her or only her far hull does: the matrix
 * {@link VsWarpRenderMotion#moved} gives Valkyrien Skies is {@link WarpRenderMatrix#toWorld}, the far pass's.
 *
 * <p>Red if either drifts: the pivot of the stretch (her position in ship), the order (move, turn, roll, scale,
 * stretch), the axis of the stretch (her model {@code z}) or the offsets' scale (before her scaling). The transform is
 * a stand-in for Valkyrien Skies' own, built as its {@code copy} builds one:
 * {@code T(position) R S T(-positionInShip)}.
 */
class WarpRenderMatrixTest {

    private static final double EPSILON = 1e-9;

    /** A ship transform of these parts, whose {@code copy} makes another. */
    static ShipTransform transform(Vector3dc position, Vector3dc inShip, Quaterniondc rotation,
            Vector3dc scaling) {
        Matrix4d toWorld = new Matrix4d().translation(position).rotate(rotation).scale(scaling)
                .translate(-inShip.x(), -inShip.y(), -inShip.z());
        Matrix4d toModel = new Matrix4d(toWorld).invert();
        InvocationHandler handler = (proxy, method, args) -> switch (method.getName()) {
            case "getPosition", "getPositionInWorld" -> position;
            case "getPositionInModel", "getPositionInShip" -> inShip;
            case "getRotation", "getShipToWorldRotation" -> rotation;
            case "getScaling", "getShipToWorldScaling" -> scaling;
            case "getToWorld", "getShipToWorld" -> toWorld;
            case "getToModel", "getWorldToShip" -> toModel;
            case "copy" -> transform(new Vector3d((Vector3dc) args[0]), new Vector3d((Vector3dc) args[1]),
                    new Quaterniond((Quaterniondc) args[2]), new Vector3d((Vector3dc) args[3]));
            case "hashCode" -> System.identityHashCode(proxy);
            case "equals" -> proxy == args[0];
            case "toString" -> "test transform";
            default -> throw new UnsupportedOperationException(method.getName());
        };
        return (ShipTransform) Proxy.newProxyInstance(ShipTransform.class.getClassLoader(),
                new Class<?>[] {ShipTransform.class}, handler);
    }

    private static void assertSame(Matrix4dc expected, Matrix4dc actual, String what) {
        for (int column = 0; column < 4; column++) {
            for (int row = 0; row < 4; row++) {
                double scale = Math.max(1, Math.abs(expected.get(column, row)));
                assertEquals(expected.get(column, row), actual.get(column, row), EPSILON * scale,
                        what + " at column " + column + ", row " + row);
            }
        }
    }

    @Test
    void theEnginesMatrixAndTheFarHullsAreOneForEveryKindOfFrame() {
        Vector3d position = new Vector3d(40_123.5, 96.25, -2_017.75);
        Vector3d inShip = new Vector3d(8_388_612.5, 70.5, 12_288_007.25);
        Quaterniond rotation = new Quaterniond().rotateY(0.7).rotateX(-0.2).rotateZ(0.05);
        double[][] frames = {
            {0, 0, 0, 1, 1, 0},          // at rest
            {-3.5, 1.25, -9, 1, 1, 0},   // her crouch
            {0, 0, 120, 50, 1, 0},       // stretched fifty-fold and gone forward
            {0.4, -0.2, 7, 2.5, 1, 0.3}, // stretched and rolled
            {0, 0, 900, 50, 0, 0},       // hidden
            {0, 0, 0, 0.01, 1, 0},       // squeezed below the floor of 0.05
            {4, 2, -80, 1, 1, 0.4, 0.9, -0.3}, // her bow swung as she breaks in
            {4, 2, -80, 1.2, 1, 0.4, 0.9, -0.3, 8_388_610.5, 71, 12_288_020}, // and turned about her middle
        };
        for (Vector3d scaling : new Vector3d[] {new Vector3d(1, 1, 1), new Vector3d(0.5, 0.5, 0.5)}) {
            ShipTransform at = transform(position, inShip, rotation, scaling);
            for (double[] o : frames) {
                ShipTransform near = VsWarpRenderMotion.moved(at, o);
                Matrix4d far = WarpRenderMatrix.toWorld(position, inShip, rotation, scaling, o, new Matrix4d());
                assertSame(near.getToWorld(), far, "scale " + scaling.x + ", frame " + java.util.Arrays.toString(o));
            }
        }
    }

    @Test
    void herBowIsSwungToHerRightAndUpAboutHerMiddle() {
        Vector3d inShip = new Vector3d(10, 0, 20);
        Vector3d middle = new Vector3d(12, 3, 35);
        double[] o = {0, 0, 0, 1, 1, 0, Math.PI / 2, 0, middle.x, middle.y, middle.z};
        Matrix4d at = WarpRenderMatrix.toWorld(new Vector3d(100, 50, 100), inShip, new Quaterniond(),
                new Vector3d(1, 1, 1), new double[] {0, 0, 0, 1, 1, 0}, new Matrix4d());
        Vector3d stood = at.transformPosition(new Vector3d(middle));
        Matrix4d m = WarpRenderMatrix.toWorld(new Vector3d(100, 50, 100), inShip, new Quaterniond(),
                new Vector3d(1, 1, 1), o, new Matrix4d());
        assertTrue(m.transformPosition(new Vector3d(middle)).distance(stood) < EPSILON, "her middle stays put");
        Vector3d bow = m.transformDirection(new Vector3d(0, 0, 1));
        assertTrue(bow.distance(1, 0, 0) < EPSILON, "a quarter turn to her model x: " + bow);
        o[6] = 0;
        o[7] = 0.5;
        bow = WarpRenderMatrix.toWorld(new Vector3d(), inShip, new Quaterniond(), new Vector3d(1, 1, 1), o,
                new Matrix4d()).transformDirection(new Vector3d(0, 0, 1));
        assertTrue(bow.distance(0, Math.sin(0.5), Math.cos(0.5)) < EPSILON, "and up: " + bow);
    }

    /** However she already lies, the turn is by her own axes, and her middle stays put however long she is drawn. */
    @Test
    void sheIsTurnedByHerOwnAxesAndStretchedAboutHerMiddle() {
        Vector3d position = new Vector3d(40_123.5, 96.25, -2_017.75);
        Vector3d inShip = new Vector3d(10, 0, 20);
        Vector3d middle = new Vector3d(12, 3, 35);
        Quaterniond rotation = new Quaterniond().rotateY(1.1).rotateX(-0.4).rotateZ(0.3);
        Vector3d half = new Vector3d(0.5, 0.5, 0.5);
        Vector3d stood = WarpRenderMatrix.toWorld(position, inShip, rotation, half, new double[] {0, 0, 0, 1, 1, 0},
                new Matrix4d()).transformPosition(new Vector3d(middle));
        double yaw = 0.7;
        double pitch = -0.25;
        for (double stretch : new double[] {1, 1.35, 50}) {
            Matrix4d m = WarpRenderMatrix.toWorld(position, inShip, rotation, half, new double[] {0, 0, 0, stretch, 1,
                0.2, yaw, pitch, middle.x, middle.y, middle.z}, new Matrix4d());
            assertTrue(m.transformPosition(new Vector3d(middle)).distance(stood) < EPSILON, "her middle at " + stretch);
            Vector3d bow = m.transformDirection(new Vector3d(0, 0, 1));
            Vector3d wanted = rotation.transform(new Vector3d(Math.cos(pitch) * Math.sin(yaw), Math.sin(pitch),
                    Math.cos(pitch) * Math.cos(yaw))).mul(0.5 * stretch);
            assertTrue(bow.distance(wanted) < EPSILON * stretch, "her bow at " + stretch + ": " + bow);
        }
    }

    @Test
    void theStretchIsAlongHerBowAboutHerPivot() {
        Vector3d position = new Vector3d(100, 50, 100);
        Vector3d inShip = new Vector3d(10, 0, 20);
        Matrix4d m = WarpRenderMatrix.toWorld(position, inShip, new Quaterniond(), new Vector3d(1, 1, 1),
                new double[] {0, 0, 0, 50, 1, 0}, new Matrix4d());
        assertTrue(m.transformPosition(new Vector3d(inShip)).distance(position) < EPSILON, "her pivot stays put");
        Vector3d bow = m.transformPosition(new Vector3d(10, 0, 21));
        assertEquals(150, bow.z, EPSILON, "a metre toward her bow is fifty");
        Vector3d side = m.transformPosition(new Vector3d(11, 1, 20));
        assertEquals(101, side.x, EPSILON, "not across her");
        assertEquals(51, side.y, EPSILON, "nor up");
    }
}
