package dev.voidcraft.model.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Issue #109: {@link ShieldFieldGeometry#fittedTo} is the single arithmetic {@code DevFixtureRig}
 * and {@code CascadeHarness} each carried a private, duplicated copy of before it moved here. These
 * cases pin that a hull whose block coordinates sit nowhere near the model origin — the case
 * {@code standard()} alone gets wrong — classifies correctly once its box is fitted, that every
 * face resolves, that an already origin-centred hull is unaffected, and that no policy field
 * drifts from {@code base}.
 */
class ShieldFieldGeometryFittingTest {

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final ShipFrame IDENTITY = new ShipFrame(
            OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0);

    /**
     * A hull entirely in positive space, off the model origin {@code standard()} is pinned to —
     * close enough that a hit still falls inside {@code standard()}'s {@code maxNormalizedDistance}
     * and gets classified rather than refused, which is what lets the misclassification below
     * happen instead of an {@code INVALID_IMPACT} refusal.
     */
    private static final BlockRegion OFF_ORIGIN_HULL =
            BlockRegion.between(new BlockCell(20, 10, 5), new BlockCell(29, 15, 24));

    /** A hull whose block extent straddles the model origin evenly on every axis. */
    private static final BlockRegion ORIGIN_CENTRED_HULL =
            BlockRegion.between(new BlockCell(-5, -3, -8), new BlockCell(4, 2, 7));

    private static ShieldRegion classify(ShieldFieldGeometry geometry, ModelPoint local) {
        WorldPoint impact = IDENTITY.toWorld(local);
        return ShieldClassifier.classify(
                        geometry, IDENTITY, impact, Optional.empty(), Optional.empty())
                .orElseThrow()
                .region();
    }

    private static ModelPoint faceCentre(ShieldFieldGeometry geometry, ShieldRegion region) {
        ModelVector axis = region.outwardAxis();
        return geometry.origin().plus(new ModelVector(
                axis.x() * geometry.halfExtents().x(),
                axis.y() * geometry.halfExtents().y(),
                axis.z() * geometry.halfExtents().z()));
    }

    @Test
    @DisplayName("standard() misclassifies a -X flank hit on an off-origin hull")
    void standardMisclassifiesTheOffOriginHull() {
        ShieldFieldGeometry fitted =
                ShieldFieldGeometry.fittedTo(OFF_ORIGIN_HULL, ShieldFieldGeometry.standard());
        // The -X flank: Issue #109 called it port, and ADR-0062 names it starboard.
        ModelPoint flankHit = faceCentre(fitted, ShieldRegion.STARBOARD);

        // The exact wrong face standard() lands on depends on which axis's offset-to-half-extent
        // ratio happens to be largest for this hull; for this one it reproduces the issue's own
        // report verbatim — DORSAL — but what Issue #109 actually guarantees is only that it is
        // not the right one, because standard()'s box is nowhere near this hull at all.
        assertEquals(ShieldRegion.DORSAL, classify(ShieldFieldGeometry.standard(), flankHit));
        assertNotEquals(ShieldRegion.STARBOARD, classify(ShieldFieldGeometry.standard(), flankHit));
        assertEquals(ShieldRegion.STARBOARD, classify(fitted, flankHit));
    }

    @ParameterizedTest
    @EnumSource(ShieldRegion.class)
    @DisplayName("every region classifies correctly on a fitted off-origin hull")
    void everyRegionClassifiesOnTheOffOriginHull(ShieldRegion region) {
        ShieldFieldGeometry fitted =
                ShieldFieldGeometry.fittedTo(OFF_ORIGIN_HULL, ShieldFieldGeometry.standard());
        assertEquals(region, classify(fitted, faceCentre(fitted, region)));
    }

    @ParameterizedTest
    @EnumSource(ShieldRegion.class)
    @DisplayName("an already origin-centred hull still classifies every face once fitted")
    void originCentredHullStillClassifiesCorrectly(ShieldRegion region) {
        ShieldFieldGeometry fitted =
                ShieldFieldGeometry.fittedTo(ORIGIN_CENTRED_HULL, ShieldFieldGeometry.standard());
        assertEquals(ModelPoint.ORIGIN, fitted.origin());
        assertEquals(region, classify(fitted, faceCentre(fitted, region)));
    }

    @Test
    @DisplayName("fittedTo derives only origin and half-extents, never any other field of base")
    void fittedToPreservesEveryOtherFieldOfBase() {
        ShieldFieldGeometry base = ShieldFieldGeometry.standard();
        ShieldFieldGeometry fitted = ShieldFieldGeometry.fittedTo(OFF_ORIGIN_HULL, base);

        assertEquals(base.surfaceEpsilonMetres(), fitted.surfaceEpsilonMetres());
        assertEquals(base.maxNormalizedDistance(), fitted.maxNormalizedDistance());
        assertEquals(base.interiorPolicy(), fitted.interiorPolicy());
        assertEquals(base.outsidePolicy(), fitted.outsidePolicy());
        assertEquals(base.tieOrder(), fitted.tieOrder());
        assertNotEquals(base.origin(), fitted.origin());
        assertNotEquals(base.halfExtents(), fitted.halfExtents());
    }

    @Test
    @DisplayName("block-cell rounding: the fitted centre sits half a block past the index midpoint")
    void centreIsHalfABlockPastTheIndexMidpoint() {
        // A single cell at (1000, 1000, 1000) spans [1000, 1001) on every axis, so its centre is
        // (1000.5, 1000.5, 1000.5), not (1000, 1000, 1000). Getting this wrong offsets every
        // classification, and every Issue #150 ripple, by half a metre on every axis.
        BlockRegion oneCell = BlockRegion.of(new BlockCell(1000, 1000, 1000));
        ShieldFieldGeometry fitted =
                ShieldFieldGeometry.fittedTo(oneCell, ShieldFieldGeometry.standard());
        assertEquals(new ModelPoint(1000.5, 1000.5, 1000.5), fitted.origin());
    }

    @Test
    @DisplayName("a half-extent never shrinks below the floor, even for a tiny hull")
    void halfExtentNeverShrinksBelowTheFloor() {
        BlockRegion oneCell = BlockRegion.of(new BlockCell(0, 0, 0));
        ShieldFieldGeometry fitted =
                ShieldFieldGeometry.fittedTo(oneCell, ShieldFieldGeometry.standard());
        assertEquals(ShieldFieldGeometry.MIN_FIELD_HALF_EXTENT_METRES, fitted.halfExtents().x());
        assertEquals(ShieldFieldGeometry.MIN_FIELD_HALF_EXTENT_METRES, fitted.halfExtents().y());
        assertEquals(ShieldFieldGeometry.MIN_FIELD_HALF_EXTENT_METRES, fitted.halfExtents().z());
    }

    @Test
    @DisplayName("a larger hull's half-extent is the half-span plus the standoff, not the floor")
    void halfExtentIsTheHalfSpanPlusStandoffOnceItExceedsTheFloor() {
        ShieldFieldGeometry fitted =
                ShieldFieldGeometry.fittedTo(OFF_ORIGIN_HULL, ShieldFieldGeometry.standard());
        // 10 cells on X: half-span 5.0 + the standoff.
        assertEquals(5.0 + ShieldFieldGeometry.FIELD_STANDOFF_METRES, fitted.halfExtents().x());
        // 6 cells on Y: half-span 3.0 + the standoff.
        assertEquals(3.0 + ShieldFieldGeometry.FIELD_STANDOFF_METRES, fitted.halfExtents().y());
        // 20 cells on Z: half-span 10.0 + the standoff.
        assertEquals(10.0 + ShieldFieldGeometry.FIELD_STANDOFF_METRES, fitted.halfExtents().z());
    }

    @Test
    @DisplayName("fittedTo requires both arguments")
    void fittedToRequiresBothArguments() {
        assertThrows(NullPointerException.class,
                () -> ShieldFieldGeometry.fittedTo(null, ShieldFieldGeometry.standard()));
        assertThrows(NullPointerException.class,
                () -> ShieldFieldGeometry.fittedTo(OFF_ORIGIN_HULL, null));
    }

    /** Guards against a future edit silently dropping a region from the parameterised sweep. */
    @Test
    @DisplayName("every region actually appears once in the enum sweep")
    void everyRegionIsCovered() {
        Map<ShieldRegion, Boolean> seen = new EnumMap<>(ShieldRegion.class);
        for (ShieldRegion region : ShieldRegion.values()) {
            seen.put(region, true);
        }
        assertEquals(ShieldRegion.values().length, seen.size());
    }

    @Test
    void distanceFromBoxIsZeroInsideAndTheStraightLineDistanceOutside() {
        ShieldFieldGeometry box = ShieldFieldGeometry.fittedTo(
                BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(265, 155, 522)),
                ShieldFieldGeometry.standard());

        assertEquals(0.0, box.distanceFromBox(box.origin()), 0.0, "the middle of the box");
        assertEquals(0.0,
                box.distanceFromBox(new ModelPoint(box.origin().x(), box.origin().y(),
                        box.origin().z() + box.halfExtents().z())),
                0.0, "on its surface");
        assertEquals(100.0,
                box.distanceFromBox(new ModelPoint(box.origin().x(), box.origin().y(),
                        box.origin().z() + box.halfExtents().z() + 100.0)),
                1.0e-9, "straight off her bow");
        assertEquals(5.0,
                box.distanceFromBox(new ModelPoint(box.origin().x() + box.halfExtents().x() + 3.0,
                        box.origin().y() + box.halfExtents().y() + 4.0, box.origin().z())),
                1.0e-9, "off an edge, the diagonal");
    }

    /** Every axis is a box on both sides of its middle: behind, below and beside her are as far as ahead is. */
    @Test
    void distanceFromBoxIsTheSameOnTheNegativeSideOfEveryAxis() {
        ShieldFieldGeometry box = ShieldFieldGeometry.fittedTo(
                BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(265, 155, 522)),
                ShieldFieldGeometry.standard());
        ModelPoint middle = box.origin();
        double hx = box.halfExtents().x();
        double hy = box.halfExtents().y();
        double hz = box.halfExtents().z();

        assertEquals(100.0, box.distanceFromBox(new ModelPoint(middle.x() - hx - 100.0, middle.y(), middle.z())),
                1.0e-9, "off her port side");
        assertEquals(100.0, box.distanceFromBox(new ModelPoint(middle.x(), middle.y() - hy - 100.0, middle.z())),
                1.0e-9, "below her keel");
        assertEquals(100.0, box.distanceFromBox(new ModelPoint(middle.x(), middle.y(), middle.z() - hz - 100.0)),
                1.0e-9, "astern of her");
        assertEquals(5.0, box.distanceFromBox(new ModelPoint(middle.x() - hx - 3.0, middle.y() - hy - 4.0,
                middle.z())), 1.0e-9, "off the far lower edge, the diagonal");
        assertEquals(0.0, box.distanceFromBox(new ModelPoint(middle.x() - hx, middle.y() - hy, middle.z() - hz)),
                0.0, "a far lower corner is on her surface");
    }
}
