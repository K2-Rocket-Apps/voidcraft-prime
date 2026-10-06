package dev.voidcraft.model.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Golden geometric ingress cases for the field boundary shared by every primary damage source.
 *
 * <p>The field envelope is the same model-space ellipsoid used by swept collision and rendering.
 * These tests fix the default weapon boundary and the primed-TNT rule for detonations already
 * inside the visible bubble.</p>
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
    @DisplayName("a ship standing inside a long hull's bubble but outside her field box is stopped at the box face")
    void aCloseShipInsideTheBubbleTipIsStillOutside() {
        // A capital hull's field: 266 x 156 x 523 m. Her bubble reaches ~190 m past her bow; a
        // ship 70 m off it is inside the bubble and outside the hull.
        ShieldFieldGeometry capital = new ShieldFieldGeometry(ModelPoint.ORIGIN, new ModelVector(133, 78, 261.5),
                1.0e-9, 8.0, ShieldInteriorPolicy.CLASSIFY_BY_INCOMING, ShieldOutsidePolicy.CLASSIFY,
                ShieldRegion.DEFAULT_TIE_ORDER);
        WorldPoint corvette = new WorldPoint(0, 0, 261.5 + 70);
        assertTrue(ShieldBubbleShape.around(capital).contains(new ModelPoint(0, 0, 261.5 + 70)),
                "the corvette stands inside her bubble");

        var crossing = ShieldBoundary.externalCrossing(capital, IDENTITY, corvette, new WorldPoint(0, 0, 250));

        assertTrue(crossing.isAvailable());
        ShieldClassification hit = crossing.orElseThrow().orElseThrow();
        assertEquals(ShieldRegion.FORWARD, hit.region());
        assertEquals(261.5, hit.localImpact().z(), 1.0e-9);
    }

    @Test
    @DisplayName("primed TNT in the visible bubble gap bypasses while a weapon still meets the box")
    void physicalTntInsideTheVisibleTipBypassesTheWeaponBoxRule() {
        ShieldFieldGeometry capital = new ShieldFieldGeometry(ModelPoint.ORIGIN, new ModelVector(133, 78, 261.5),
                1.0e-9, 8.0, ShieldInteriorPolicy.CLASSIFY_BY_INCOMING, ShieldOutsidePolicy.CLASSIFY,
                ShieldRegion.DEFAULT_TIE_ORDER);
        WorldPoint insideBubbleOutsideBox = new WorldPoint(0, 0, 331.5);
        WorldPoint target = new WorldPoint(0, 0, 250);

        assertTrue(ShieldBoundary.externalCrossing(
                capital, IDENTITY, insideBubbleOutsideBox, target).orElseThrow().isPresent());
        assertTrue(ShieldBoundary.externalCrossing(
                capital, IDENTITY, insideBubbleOutsideBox, target, true).orElseThrow().isEmpty());
    }

    @Test
    @DisplayName("an origin inside the field box of a long hull still bypasses, wherever her bubble reaches")
    void anInteriorOriginOfALongHullStillBypasses() {
        ShieldFieldGeometry capital = new ShieldFieldGeometry(ModelPoint.ORIGIN, new ModelVector(133, 78, 261.5),
                1.0e-9, 8.0, ShieldInteriorPolicy.CLASSIFY_BY_INCOMING, ShieldOutsidePolicy.CLASSIFY,
                ShieldRegion.DEFAULT_TIE_ORDER);

        var crossing = ShieldBoundary.externalCrossing(
                capital, IDENTITY, new WorldPoint(0, 0, 200), new WorldPoint(0, 0, 250));

        assertTrue(crossing.isAvailable());
        assertTrue(crossing.orElseThrow().isEmpty());
    }

    @Test
    @DisplayName("a path from inside a long hull's bubble that passes beside her box claims no face")
    void aCloseMissBesideALongHullClaimsNothing() {
        ShieldFieldGeometry capital = new ShieldFieldGeometry(ModelPoint.ORIGIN, new ModelVector(133, 78, 261.5),
                1.0e-9, 8.0, ShieldInteriorPolicy.CLASSIFY_BY_INCOMING, ShieldOutsidePolicy.CLASSIFY,
                ShieldRegion.DEFAULT_TIE_ORDER);

        var crossing = ShieldBoundary.externalCrossing(
                capital, IDENTITY, new WorldPoint(0, 0, 331.5), new WorldPoint(150, 0, 331.5));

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
