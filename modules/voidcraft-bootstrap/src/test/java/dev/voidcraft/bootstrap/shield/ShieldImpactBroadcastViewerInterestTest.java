package dev.voidcraft.bootstrap.shield;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.shield.ShieldImpactBroadcast;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import org.junit.jupiter.api.Test;

/**
 * {@link ShieldImpactBroadcastHook#viewerInterest}: who besides the players near an impact is told about it
 * (ADR-0101). The geometry is exercised where an identity frame hides mistakes: a ship turned a quarter turn, a model
 * anchor away from the field's centre, a ship far from the world's origin, the negative side of every axis, and the
 * 192 m edge itself.
 */
class ShieldImpactBroadcastViewerInterestTest {

    private static ShieldFieldGeometry box() {
        return ShieldFieldGeometry.fittedTo(
                BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(265, 155, 522)),
                ShieldFieldGeometry.standard());
    }

    @Test
    void rotatedNinetyDegreesWithAnAnchorAwayFromTheBoxCentre() {
        ShieldFieldGeometry field = box();
        ShipFrame frame = new ShipFrame(
                new DimensionKey("minecraft", "overworld"),
                new ModelPoint(10.0, 20.0, 30.0),
                new WorldPoint(1000.0, 200.0, -500.0),
                Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2),
                1.0);
        ShieldImpactBroadcast.ViewerInterest interest = ShieldImpactBroadcastHook.viewerInterest(field, frame);
        WorldPoint centre = frame.toWorld(field.origin());
        // 90 degrees about Y: model +z -> world +x, model +x -> world -z. So the 263 m half-extent lies on
        // world x and the 134.5 m one on world z.
        assertTrue(interest.interested(centre.x() + 263.0 + 191.99, centre.y(), centre.z()), "long axis, just in");
        assertFalse(interest.interested(centre.x() + 263.0 + 192.01, centre.y(), centre.z()), "long axis, just out");
        assertTrue(interest.interested(centre.x(), centre.y(), centre.z() + 134.5 + 191.99), "short axis, just in");
        assertFalse(interest.interested(centre.x(), centre.y(), centre.z() + 134.5 + 192.01), "short axis, just out");
        // The point a non-rotating implementation would call near (263 + 100 on z), which really is 228.5 m off.
        assertFalse(interest.interested(centre.x(), centre.y(), centre.z() + 263.0 + 100.0), "wrong-axis probe");
        assertTrue(interest.interested(centre.x(), centre.y(), centre.z()), "the middle");
    }

    @Test
    void theEdgeIsInclusiveAndInsideAndOnTheBoxAreInterested() {
        ShieldFieldGeometry field = box();
        ShipFrame frame = new ShipFrame(
                new DimensionKey("minecraft", "overworld"),
                field.origin(),
                new WorldPoint(0.0, 0.0, 0.0),
                Rotation.IDENTITY,
                1.0);
        ShieldImpactBroadcast.ViewerInterest interest = ShieldImpactBroadcastHook.viewerInterest(field, frame);
        double zFace = field.halfExtents().z();
        assertTrue(interest.interested(0.0, 0.0, zFace), "exactly on the +z face");
        assertTrue(interest.interested(0.0, 0.0, zFace + 192.0), "exactly 192 m off the face");
        assertFalse(interest.interested(0.0, 0.0, zFace + 192.0 + 1.0e-6), "just past 192 m");
        assertFalse(interest.interested(Double.NaN, 0.0, 0.0), "NaN viewer");
        assertFalse(interest.interested(Double.POSITIVE_INFINITY, 0.0, 0.0), "infinite viewer");
    }

    @Test
    void aModelAnchorFarFromTheBoxCentreWithAMovedShip() {
        ShieldFieldGeometry field = box();
        // A realistic VS frame: the model anchor is far from the box centre and the world anchor is far from 0.
        ShipFrame frame = new ShipFrame(
                new DimensionKey("minecraft", "overworld"),
                new ModelPoint(2.0e6, 64.0, 2.0e6),
                new WorldPoint(12345.0, 300.0, -98765.0),
                Rotation.IDENTITY,
                1.0);
        ShieldFieldGeometry far = new ShieldFieldGeometry(
                new ModelPoint(2.0e6 + 100.0, 64.0 + 10.0, 2.0e6 - 50.0),
                field.halfExtents(),
                field.surfaceEpsilonMetres(),
                field.maxNormalizedDistance(),
                field.interiorPolicy(),
                field.outsidePolicy(),
                field.tieOrder());
        ShieldImpactBroadcast.ViewerInterest interest = ShieldImpactBroadcastHook.viewerInterest(far, frame);
        WorldPoint centre = frame.toWorld(far.origin());
        assertTrue(interest.interested(centre.x(), centre.y(), centre.z()));
        assertTrue(interest.interested(centre.x() + 134.5 + 191.0, centre.y(), centre.z()));
        assertFalse(interest.interested(centre.x() + 134.5 + 193.0, centre.y(), centre.z()));
        // The world origin is not near her unless she is.
        assertFalse(interest.interested(0.0, 0.0, 0.0));
    }
}
