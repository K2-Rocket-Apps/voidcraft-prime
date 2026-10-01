package dev.voidcraft.model.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Golden geometric ingress cases for the field boundary shared by every primary damage source.
 *
 * <p>The field envelope is the same model-space ellipsoid used by swept collision and rendering.
 * These tests make its source/trajectory rule independent of beams, projectiles, TNT, and any
 * later weapon implementation.</p>
 */
class ShieldBoundaryTest {

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final ShieldFieldGeometry UNIT = ShieldFieldGeometry.unitBox();
    private static final ShipFrame IDENTITY = new ShipFrame(
            OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0);

    @Test
    @DisplayName("an exterior trajectory entering the hull resolves at its forward field face")
    void exteriorTrajectoryUsesFieldEntryRatherThanHullImpact() {
        var crossing = ShieldBoundary.externalCrossing(
                UNIT, IDENTITY, new WorldPoint(0, 0, 8), new WorldPoint(0, 0, 0));

        assertTrue(crossing.isAvailable());
        ShieldClassification hit = crossing.orElseThrow().orElseThrow();
        assertEquals(ShieldRegion.FORWARD, hit.region());
        assertEquals(1.0, hit.localImpact().z(), 1.0e-9);
    }

    @Test
    @DisplayName("a blast far outside the classifier range still intersects the nearby field face")
    void distantExteriorBlastIsNotRejectedByImpactClassifierRange() {
        var crossing = ShieldBoundary.externalCrossing(
                UNIT, IDENTITY, new WorldPoint(-1_000_000, 0, 0), new WorldPoint(0, 0, 0));

        assertTrue(crossing.isAvailable());
        ShieldClassification hit = crossing.orElseThrow().orElseThrow();
        assertEquals(ShieldRegion.STARBOARD, hit.region());
        assertEquals(-1.0, hit.localImpact().x(), 1.0e-9);
    }

    @Test
    @DisplayName("an explosion whose origin is inside the envelope bypasses the field")
    void interiorOriginDoesNotCreateAShieldCrossing() {
        var crossing = ShieldBoundary.externalCrossing(
                UNIT, IDENTITY, new WorldPoint(0, 0, 0), new WorldPoint(0, 0, 0.5));

        assertTrue(crossing.isAvailable());
        assertTrue(crossing.orElseThrow().isEmpty());
    }

    @Test
    @DisplayName("an exterior path that never enters the envelope does not claim a shield face")
    void exteriorMissDoesNotCreateAShieldCrossing() {
        var crossing = ShieldBoundary.externalCrossing(
                UNIT, IDENTITY, new WorldPoint(0, 0, 8), new WorldPoint(8, 0, 8));

        assertTrue(crossing.isAvailable());
        assertTrue(crossing.orElseThrow().isEmpty());
    }

    @Test
    @DisplayName("an origin on the field surface is not an external ingress")
    void surfaceOriginDoesNotCreateAShieldCrossing() {
        var crossing = ShieldBoundary.externalCrossing(
                UNIT, IDENTITY, new WorldPoint(0, 0, 1), new WorldPoint(0, 0, 0));

        assertTrue(crossing.isAvailable());
        assertTrue(crossing.orElseThrow().isEmpty());
    }

    @Test
    @DisplayName("a corner entry obeys the shield region tie order")
    void cornerEntryUsesTheExistingFaceTieOrder() {
        var crossing = ShieldBoundary.externalCrossing(
                UNIT, IDENTITY, new WorldPoint(8, 8, 8), new WorldPoint(0, 0, 0));

        assertTrue(crossing.isAvailable());
        assertEquals(ShieldRegion.FORWARD, crossing.orElseThrow().orElseThrow().region());
    }

    @Test
    @DisplayName("a scaled ship refuses boundary classification just like ordinary shield impacts")
    void scaledFrameIsRefused() {
        ShipFrame scaled = new ShipFrame(
                OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 2.0);

        var crossing = ShieldBoundary.externalCrossing(
                UNIT, scaled, new WorldPoint(0, 0, 8), new WorldPoint(0, 0, 0));

        assertFalse(crossing.isAvailable());
        assertEquals(ShieldFaultCode.INVALID_IMPACT, crossing.fault().orElseThrow().code());
    }
}
