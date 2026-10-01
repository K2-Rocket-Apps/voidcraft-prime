package dev.voidcraft.model.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The named boundary a typed waypoint crosses from world space onto the ship's axes (Issue #283).
 *
 * <p>The frames here sit in a Valkyrien Skies shipyard — a model anchor millions of metres from the
 * world point she is at — and turned, because a conversion that only worked for an unrotated ship
 * at the origin is exactly the kind that passes every test and flies the wrong way live.
 */
class WaypointGeometryTest {

    private static final ModelPoint SHIPYARD = new ModelPoint(-28_672_000.5, 64.5, 12_288_000.5);

    private static ShipFrame at(WorldPoint where, double yawDegrees) {
        return new ShipFrame(new DimensionKey("minecraft", "overworld"), SHIPYARD, where,
                Rotation.ofAxisAngle(0, 1, 0, Math.toRadians(yawDegrees)), 1.0);
    }

    @Test
    @DisplayName("the ship's position is her world anchor, never her shipyard coordinates")
    void positionIsTheWorldAnchor() {
        ShipFrame frame = at(new WorldPoint(120.5, 84.0, -300.25), 33.0);
        assertEquals(new WorldPoint(120.5, 84.0, -300.25), WaypointGeometry.shipPosition(frame));
        assertEquals(new WorldVector(0, 16, 50.25),
                WaypointGeometry.worldOffset(frame, new WorldPoint(120.5, 100.0, -250.0)));
    }

    @Test
    @DisplayName("turned to face world +X, a waypoint east of her is dead ahead on her own axes")
    void aTurnedShipSeesAWorldWaypointOnHerOwnAxes() {
        // A positive turn about +Y swings the bow from +Z toward +X.
        ShipFrame facingEast = at(new WorldPoint(0, 90, 0), 90.0);
        ModelVector ahead = WaypointGeometry.shipOffset(facingEast, new WorldPoint(60, 90, 0));
        assertEquals(60.0, ahead.z(), 1e-9, "ahead: " + ahead);
        assertEquals(0.0, ahead.x(), 1e-9);
        // World +Z is then on her starboard side: ship -X (port is +X, ADR-0062).
        ModelVector beam = WaypointGeometry.shipOffset(facingEast, new WorldPoint(0, 90, 40));
        assertEquals(-40.0, beam.x(), 1e-9, "starboard: " + beam);
        assertEquals(0.0, beam.z(), 1e-9);
        ModelVector above = WaypointGeometry.shipOffset(facingEast, new WorldPoint(0, 130, 0));
        assertEquals(40.0, above.y(), 1e-9, "and up is up: " + above);
    }

    @Test
    @DisplayName("bearings are in the Helm's heading convention: clockwise from above, zero along world +Z")
    void compassBearings() {
        ShipFrame frame = at(new WorldPoint(10, 70, 10), 0.0);
        assertEquals(0.0, WaypointGeometry.bearingDegrees(frame, new WorldPoint(10, 70, 50)).orElseThrow(), 1e-9);
        assertEquals(90.0, WaypointGeometry.bearingDegrees(frame, new WorldPoint(-30, 70, 10)).orElseThrow(), 1e-9);
        assertEquals(180.0, WaypointGeometry.bearingDegrees(frame, new WorldPoint(10, 70, -5)).orElseThrow(), 1e-9);
        assertEquals(270.0, WaypointGeometry.bearingDegrees(frame, new WorldPoint(40, 70, 10)).orElseThrow(), 1e-9);
        assertTrue(WaypointGeometry.bearingDegrees(frame, new WorldPoint(10, 200, 10)).isEmpty(),
                "straight up has no bearing");
    }

    @Test
    @DisplayName("the turn to face a direction is positive to port, the sign a positive yaw stick closes")
    void turnToFaceSigns() {
        ShipFrame north = at(new WorldPoint(0, 70, 0), 0.0);
        assertEquals(0.0, WaypointGeometry.turnToFaceRadians(north, new WorldVector(0, 0, 5)), 1e-12);
        assertEquals(Math.PI / 2, WaypointGeometry.turnToFaceRadians(north, new WorldVector(5, 0, 0)), 1e-12,
                "world +X is her port side at this heading");
        assertEquals(-Math.PI / 2, WaypointGeometry.turnToFaceRadians(north, new WorldVector(-5, 0, 0)), 1e-12);
        ShipFrame turned = at(new WorldPoint(0, 70, 0), 90.0);
        assertEquals(0.0, WaypointGeometry.turnToFaceRadians(turned, new WorldVector(5, 0, 0)), 1e-12);
    }

    @Test
    @DisplayName("a face point for an aspect puts the target on that bearing off her bow, however she is turned")
    void aspectFacePointPutsTheTargetOnTheNamedBearing() {
        for (double yaw : new double[] {0.0, 33.0, -120.0, 179.0}) {
            ShipFrame frame = at(new WorldPoint(120.5, 84.0, -300.25), yaw);
            WorldPoint target = new WorldPoint(180.0, 90.0, -250.0);
            assertEquals(target, WaypointGeometry.facePointForAspect(frame, target, 0.0), "zero faces it");
            for (double aspect : new double[] {90.0, -90.0, 45.0, 180.0}) {
                WorldPoint face = WaypointGeometry.facePointForAspect(frame, target, aspect);
                // Turn her until her bow is on the face point; the target then stands at the aspect.
                double turn = WaypointGeometry.turnToFaceRadians(
                        frame, face.minus(WaypointGeometry.shipPosition(frame)));
                ShipFrame turned = at(WaypointGeometry.shipPosition(frame), yaw + Math.toDegrees(turn));
                double bearing = Math.toDegrees(WaypointGeometry.turnToFaceRadians(
                        turned, target.minus(WaypointGeometry.shipPosition(turned))));
                double error = Math.abs(((bearing - aspect) % 360.0 + 540.0) % 360.0 - 180.0);
                assertTrue(error < 1e-6, "yaw " + yaw + " aspect " + aspect + ": the target stands at " + bearing);
                assertEquals(target.y(), face.y(), 1e-9, "the face point keeps the target's height");
            }
        }
    }

    @Test
    @DisplayName("only a target-relative order names an aspect, and never past dead astern")
    void onlyApproachAndFollowNameAnAspect() {
        assertEquals(90.0, AutopilotOrder.follow(60.0, 90.0).aspectDegrees());
        assertEquals(0.0, AutopilotOrder.follow(60.0).aspectDegrees(), "the keys still face the target");
        assertEquals(0.0, AutopilotOrder.HOLD.aspectDegrees());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> AutopilotOrder.follow(60.0, 181.0));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> AutopilotOrder.follow(60.0, Double.NaN));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new AutopilotOrder(AutopilotMode.HOLD, java.util.Optional.empty(), 0.0, 90.0));
    }
}
