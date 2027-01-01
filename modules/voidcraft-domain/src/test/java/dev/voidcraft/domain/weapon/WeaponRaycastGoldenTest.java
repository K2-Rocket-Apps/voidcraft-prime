package dev.voidcraft.domain.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Mirrors the translated/rotated/moving/large-coordinate structure of
 * {@code ShieldClassificationGoldenTest.Frames}: a ray must resolve correctly regardless of the
 * ship's world-space placement — issue #25 explicitly requires "server ray/intersection on
 * moving/rotating ships and large coordinates."
 */
class WeaponRaycastGoldenTest {

    private static final ModelVector PLUS_X = new ModelVector(1, 0, 0);

    @Test
    void traceIsBoundedByDistanceSoAnObliqueRayReachesAsFarAsAnAxialOne() {
        // Issue #226's review: along (1, 1, 1) a ray crosses about sqrt(3) boundaries per metre, so a
        // 128-crossing cast stops near 74 m. The foreign sweep runs 128 m, so a cast bounded by
        // crossings stopped looking for its own hull before the sweep stopped looking for others'.
        WeaponRaycastFixture fixture = new WeaponRaycastFixture();
        BlockCell ownHullAtNinetyMetres = new BlockCell(52, 52, 52);
        fixture.placeSolid(ownHullAtNinetyMetres);
        ShipFrame frame = WeaponRaycastFixture.identityFrame();
        ModelPoint origin = new ModelPoint(0.5, 0.5, 0.5);
        ModelVector diagonal = new ModelVector(1, 1, 1);

        assertTrue(WeaponRaycast.cast(fixture, fixture.ship(), frame, origin, diagonal, 128).isEmpty(),
                "the crossing-bounded cast runs out before 90 m");
        WeaponRaycast.Trace trace = WeaponRaycast.trace(fixture, fixture.ship(), frame, origin, diagonal, 128.0);
        assertTrue(trace.readable());
        assertEquals(ownHullAtNinetyMetres, trace.hit().orElseThrow().cell(),
                "the distance-bounded trace finds the own hull the sweep would otherwise shoot past");
        assertTrue(WeaponRaycast.trace(fixture, fixture.ship(), frame, origin, diagonal, 80.0).hit().isEmpty(),
                "and stops at its distance, not beyond it");
    }

    @Test
    void traceSaysWhenItCouldNotReadItsPath() {
        WeaponRaycastFixture fixture = new WeaponRaycastFixture();
        fixture.makeUnreadable(new BlockCell(3, 0, 0));
        fixture.placeSolid(new BlockCell(6, 0, 0));
        ShipFrame frame = WeaponRaycastFixture.identityFrame();

        WeaponRaycast.Trace trace = WeaponRaycast.trace(
                fixture, fixture.ship(), frame, new ModelPoint(0.5, 0.5, 0.5), PLUS_X, 20.0);

        assertFalse(trace.readable(), "an unreadable cell is not a clear path");
        assertTrue(trace.hit().isEmpty());
        assertTrue(WeaponRaycast.trace(fixture, fixture.ship(), frame, new ModelPoint(0.5, 0.5, 0.5), PLUS_X, 2.0)
                .readable(), "a trace that stops before the unreadable cell never read it");
    }

    @Test
    void anUnreadableCellBeyondTheShipsOwnBlocksIsOpenSpace() {
        // What a live beam meets a few metres out of its own hull: shipyard that is not resident.
        // Treating it as unknown ended every live shot as a miss before it could reach another ship.
        WeaponRaycastFixture fixture = new WeaponRaycastFixture();
        fixture.placeSolid(new BlockCell(0, 1, 0));
        fixture.makeUnreadable(new BlockCell(5, 0, 0));
        WeaponRaycastFixture beyond = new WeaponRaycastFixture();
        beyond.placeSolid(new BlockCell(0, 1, 0));
        ShipFrame frame = WeaponRaycastFixture.identityFrame();

        // The extent is (0..0, 1..1, 0..0) plus the unreadable cell for `fixture`; `beyond` knows
        // nothing of x = 5, which is exactly the live case: a cell outside the hull that will not read.
        WeaponRaycast.Trace inside = WeaponRaycast.trace(
                fixture, fixture.ship(), frame, new ModelPoint(0.5, 0.5, 0.5), PLUS_X, 20.0);
        assertFalse(inside.readable(), "an unreadable cell within the ship's own extent is unknown");

        OutsideExtent live = new OutsideExtent(beyond, new BlockCell(5, 0, 0));
        WeaponRaycast.Trace outside = WeaponRaycast.trace(
                live, beyond.ship(), frame, new ModelPoint(0.5, 0.5, 0.5), PLUS_X, 20.0);
        assertTrue(outside.readable(), "one outside every block the ship has is open space");
        assertTrue(outside.hit().isEmpty());
    }

    /** A block port that refuses one cell outside the ship's extent, as a live shipyard does. */
    private static final class OutsideExtent implements dev.voidcraft.domain.ship.ShipBlockPort {
        private final WeaponRaycastFixture ship;
        private final BlockCell refused;

        OutsideExtent(WeaponRaycastFixture ship, BlockCell refused) {
            this.ship = ship;
            this.refused = refused;
        }

        @Override
        public dev.voidcraft.model.fault.ShipResult<dev.voidcraft.model.space.BlockRegion> extentOf(
                dev.voidcraft.model.ship.ShipHandle handle) {
            return ship.extentOf(handle);
        }

        @Override
        public long maxSampleRegionCells() {
            return ship.maxSampleRegionCells();
        }

        @Override
        public dev.voidcraft.model.fault.ShipResult<dev.voidcraft.model.block.BlockSample> sample(
                dev.voidcraft.model.ship.ShipHandle handle, BlockCell cell) {
            return cell.equals(refused)
                    ? dev.voidcraft.model.fault.ShipResult.unavailable(dev.voidcraft.model.fault.ShipFault.of(
                            dev.voidcraft.model.fault.FaultCode.REGION_NOT_RESIDENT, handle))
                    : ship.sample(handle, cell);
        }

        @Override
        public dev.voidcraft.model.fault.ShipResult<java.util.List<dev.voidcraft.model.block.BlockSample>>
                sampleRegion(dev.voidcraft.model.ship.ShipHandle handle, dev.voidcraft.model.space.BlockRegion region) {
            throw new UnsupportedOperationException();
        }

        @Override
        public dev.voidcraft.model.fault.ShipResult<dev.voidcraft.model.block.CommittedPlan> commit(
                dev.voidcraft.model.block.BlockMutationPlan plan) {
            throw new UnsupportedOperationException();
        }

        @Override
        public dev.voidcraft.model.fault.ShipResult<dev.voidcraft.model.block.CommittedPlan>
                commitWithoutStructureNotification(dev.voidcraft.model.block.BlockMutationPlan plan) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void addStructureListener(dev.voidcraft.domain.ship.ShipStructureListener listener) {
            throw new UnsupportedOperationException();
        }
    }

    @Test
    void missesWhenNothingIsInThePath() {
        WeaponRaycastFixture fixture = new WeaponRaycastFixture();
        ShipFrame frame = WeaponRaycastFixture.identityFrame();

        Optional<WeaponRaycast.Hit> hit = WeaponRaycast.cast(
                fixture, fixture.ship(), frame, ModelPoint.ORIGIN, PLUS_X, 10);

        assertTrue(hit.isEmpty());
    }

    @Test
    void hitsTheNearestOccupiedCellAlongTheAxis() {
        WeaponRaycastFixture fixture = new WeaponRaycastFixture();
        fixture.placeSolid(new BlockCell(5, 0, 0));
        fixture.placeSolid(new BlockCell(9, 0, 0));
        ShipFrame frame = WeaponRaycastFixture.identityFrame();

        WeaponRaycast.Hit hit = WeaponRaycast.cast(
                fixture, fixture.ship(), frame, ModelPoint.ORIGIN, PLUS_X, 20).orElseThrow();

        assertEquals(new BlockCell(5, 0, 0), hit.cell());
        assertEquals(5, hit.travelledCells());
    }

    @Test
    void diagonalShotHitsAStaircaseCellUnitLengthSamplingWouldSkip() {
        // From origin (0.3, 0.5, 0) along direction (1, 1, 0), the true continuous ray enters
        // cells (0,0,0) -> (0,1,0) -> (1,1,0) -> (1,2,0) -> (2,2,0) in that order (hand-traced via
        // the DDA t-parameter, not by flooring unit-length sample points). A naive "sample the
        // point one unit further along the ray, every step" implementation instead samples
        // (1.0,1.2,0)->(1,1,0), (1.7,1.9,0)->(1,1,0) again, (2.4,2.6,0)->(2,2,0) - jumping straight
        // from (1,1,0) to (2,2,0) and never sampling (1,2,0) at all, so it would report a miss even
        // though the ray genuinely passes through that cell.
        WeaponRaycastFixture fixture = new WeaponRaycastFixture();
        fixture.placeSolid(new BlockCell(1, 2, 0));
        ShipFrame frame = WeaponRaycastFixture.identityFrame();
        ModelPoint origin = new ModelPoint(0.3, 0.5, 0);
        ModelVector diagonal = new ModelVector(1, 1, 0);

        WeaponRaycast.Hit hit = WeaponRaycast.cast(
                fixture, fixture.ship(), frame, origin, diagonal, 10).orElseThrow();

        assertEquals(new BlockCell(1, 2, 0), hit.cell());
        assertEquals(3, hit.travelledCells());
    }

    @Test
    void hitImpactPointHasAMarginFromTheCellBoundaryItCrossed() {
        // originModel.plus(direction.scaled(enteredAt)) alone lands exactly on the boundary plane
        // between the empty cell and the hit cell — travelled distance 0.5 from a cell-centred
        // origin is bit-exact in a double at ordinary coordinates, but downstream re-derives the
        // struck cell from frame.toModel(frame.toWorld(localImpact)) (DamagePipeline.resolveOccupied,
        // to survive a request queued across ticks), and that round trip is not exact at Valkyrien
        // Skies' shipyard-scale model coordinates (tens of millions of metres) once the ship carries
        // even a small rotation. A boundary-exact point has zero margin against that error landing on
        // either side, so a live dedicated-server run (verification/issue-25-weapon-combat) reported
        // the hit cell as REGION_NOT_RESIDENT — the round trip had silently resolved to the mount's
        // own cell instead of the cell one step further along the ray. The fix must not depend on the
        // coordinate magnitude, so this test only checks that the boundary is not landed on exactly.
        WeaponRaycastFixture fixture = new WeaponRaycastFixture();
        fixture.placeSolid(new BlockCell(5, 0, 0));
        ShipFrame frame = WeaponRaycastFixture.identityFrame();
        ModelPoint origin = new ModelPoint(4.5, 0.5, 0.5);

        WeaponRaycast.Hit hit = WeaponRaycast.cast(
                fixture, fixture.ship(), frame, origin, PLUS_X, 5).orElseThrow();

        assertEquals(new BlockCell(5, 0, 0), hit.cell());
        assertTrue(hit.localImpact().x() > 5.0,
                "impact point sits exactly on the boundary it crossed, with no margin against "
                        + "round-trip precision loss at shipyard scale: " + hit.localImpact().x());
    }

    @Test
    void hitImpactPointStaysInsideTheHitCellEvenNearASecondBoundary() {
        // A flat margin along the ray is not enough: a near-45-degree shot can enter a cell via
        // one face while sitting a hair's width from a SECOND face of that same cell. Here the ray
        // enters (0,6,5) crossing Y at parameter ~1.0000e-4, but would also cross X at
        // ~1.0010e-4 — under a millionth of a unit later. A flat 1.0e-4 nudge overshoots straight
        // through that second face, landing in cell (1,6,5): a code review of
        // hitImpactPointHasAMarginFromTheCellBoundaryItCrossed's fix found this by hand; picking
        // this exact origin reproduces it deterministically rather than leaving it to chance.
        WeaponRaycastFixture fixture = new WeaponRaycastFixture();
        fixture.placeSolid(new BlockCell(0, 6, 5));
        ShipFrame frame = WeaponRaycastFixture.identityFrame();
        ModelPoint origin = new ModelPoint(0.99992858, 5.99992929, 5.5);
        ModelVector diagonal = new ModelVector(1, 1, 0);

        WeaponRaycast.Hit hit = WeaponRaycast.cast(
                fixture, fixture.ship(), frame, origin, diagonal, 10).orElseThrow();

        assertEquals(new BlockCell(0, 6, 5), hit.cell());
        assertEquals(hit.cell(), hit.localImpact().containingCell(),
                "impact point escaped the cell it reportedly hit: " + hit.localImpact());
    }

    @Test
    void refusesToExceedMaxTravelCells() {
        WeaponRaycastFixture fixture = new WeaponRaycastFixture();
        fixture.placeSolid(new BlockCell(11, 0, 0));
        ShipFrame frame = WeaponRaycastFixture.identityFrame();

        Optional<WeaponRaycast.Hit> hit = WeaponRaycast.cast(
                fixture, fixture.ship(), frame, ModelPoint.ORIGIN, PLUS_X, 10);

        assertTrue(hit.isEmpty());
    }

    @Test
    void rejectsZeroMaxTravelCells() {
        WeaponRaycastFixture fixture = new WeaponRaycastFixture();
        ShipFrame frame = WeaponRaycastFixture.identityFrame();

        assertThrows(IllegalArgumentException.class, () -> WeaponRaycast.cast(
                fixture, fixture.ship(), frame, ModelPoint.ORIGIN, PLUS_X, 0));
    }

    @Test
    void rejectsTheZeroDirectionVector() {
        WeaponRaycastFixture fixture = new WeaponRaycastFixture();
        ShipFrame frame = WeaponRaycastFixture.identityFrame();

        assertThrows(IllegalArgumentException.class, () -> WeaponRaycast.cast(
                fixture, fixture.ship(), frame, ModelPoint.ORIGIN, ModelVector.ZERO, 10));
    }

    @Nested
    class Frames {

        @Test
        void translatedShipResolvesTheSameLocalHitAtADifferentWorldPoint() {
            WeaponRaycastFixture fixture = new WeaponRaycastFixture();
            fixture.placeSolid(new BlockCell(5, 0, 0));
            ShipFrame frame = WeaponRaycastFixture.translatedFrame(new WorldPoint(1000, 70, 2000));

            WeaponRaycast.Hit hit = WeaponRaycast.cast(
                    fixture, fixture.ship(), frame, ModelPoint.ORIGIN, PLUS_X, 20).orElseThrow();

            assertEquals(new BlockCell(5, 0, 0), hit.cell());
            assertEquals(frame.toWorld(hit.localImpact()), hit.worldImpact());
            assertFalse(hit.worldImpact().equals(WorldPoint.ORIGIN));
        }

        @Test
        void rotatedShipStillHitsTheSameShipLocalCell() {
            WeaponRaycastFixture fixture = new WeaponRaycastFixture();
            fixture.placeSolid(new BlockCell(5, 0, 0));
            ShipFrame frame = WeaponRaycastFixture.rotatedFrame(new WorldPoint(1000, 70, 2000));

            WeaponRaycast.Hit hit = WeaponRaycast.cast(
                    fixture, fixture.ship(), frame, ModelPoint.ORIGIN, PLUS_X, 20).orElseThrow();

            assertEquals(new BlockCell(5, 0, 0), hit.cell());
            assertEquals(frame.toWorld(hit.localImpact()), hit.worldImpact());
        }

        @Test
        void movingShipUsesTheFramePassedInNotAStaleOne() {
            WeaponRaycastFixture fixture = new WeaponRaycastFixture();
            fixture.placeSolid(new BlockCell(5, 0, 0));
            ShipFrame before = WeaponRaycastFixture.translatedFrame(new WorldPoint(0, 0, 0));
            ShipFrame after = WeaponRaycastFixture.translatedFrame(new WorldPoint(500, 0, 0));

            WeaponRaycast.Hit hitBefore = WeaponRaycast.cast(
                    fixture, fixture.ship(), before, ModelPoint.ORIGIN, PLUS_X, 20).orElseThrow();
            WeaponRaycast.Hit hitAfter = WeaponRaycast.cast(
                    fixture, fixture.ship(), after, ModelPoint.ORIGIN, PLUS_X, 20).orElseThrow();

            assertFalse(hitBefore.worldImpact().equals(hitAfter.worldImpact()));
            assertEquals(hitBefore.cell(), hitAfter.cell());
        }

        @Test
        void largeCoordinatesStillResolveToTheCorrectShipLocalCell() {
            WeaponRaycastFixture fixture = new WeaponRaycastFixture();
            fixture.placeSolid(new BlockCell(5, 0, 0));
            ShipFrame frame = WeaponRaycastFixture.translatedFrame(new WorldPoint(30_000_000.0, 70, -30_000_000.0));

            WeaponRaycast.Hit hit = WeaponRaycast.cast(
                    fixture, fixture.ship(), frame, ModelPoint.ORIGIN, PLUS_X, 20).orElseThrow();

            assertEquals(new BlockCell(5, 0, 0), hit.cell());
        }
    }

    /**
     * Water, lava and fire on her own deck are blocks to the Ship API and stop no shot: the ray goes on to what is
     * behind them. A breach field in the line does stop it.
     */
    @ParameterizedTest
    @ValueSource(strings = {"water", "lava", "bubble_column", "fire", "soul_fire"})
    void whatDoesNotFillItsCellIsNotHullInTheLine(String filling) {
        WeaponRaycastFixture fixture = new WeaponRaycastFixture();
        ShipFrame frame = WeaponRaycastFixture.identityFrame();
        fixture.place(new BlockCell(3, 0, 0), new BlockTypeId("minecraft", filling));
        assertEquals(Optional.empty(), WeaponRaycast.cast(
                fixture, fixture.ship(), frame, new ModelPoint(0.5, 0.5, 0.5), PLUS_X, 20)
                .map(WeaponRaycast.Hit::cell), "nothing of hers is in the line");

        fixture.placeSolid(new BlockCell(5, 0, 0));
        assertEquals(Optional.of(new BlockCell(5, 0, 0)), WeaponRaycast.cast(
                fixture, fixture.ship(), frame, new ModelPoint(0.5, 0.5, 0.5), PLUS_X, 20)
                .map(WeaponRaycast.Hit::cell), "and the hull behind it is");

        fixture.place(new BlockCell(3, 0, 0), new BlockTypeId("voidcraft", "breach_field"));
        assertEquals(Optional.of(new BlockCell(3, 0, 0)), WeaponRaycast.cast(
                fixture, fixture.ship(), frame, new ModelPoint(0.5, 0.5, 0.5), PLUS_X, 20)
                .map(WeaponRaycast.Hit::cell), "a field stops it");
    }
}
