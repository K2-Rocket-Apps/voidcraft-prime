package dev.voidcraft.domain.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Mirrors the translated/rotated/moving/large-coordinate structure of
 * {@code ShieldClassificationGoldenTest.Frames}: a ray must resolve correctly regardless of the
 * ship's world-space placement — issue #25 explicitly requires "server ray/intersection on
 * moving/rotating ships and large coordinates."
 */
class WeaponRaycastGoldenTest {

    private static final ModelVector PLUS_X = new ModelVector(1, 0, 0);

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
}
