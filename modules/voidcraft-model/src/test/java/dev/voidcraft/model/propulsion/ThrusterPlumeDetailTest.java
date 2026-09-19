package dev.voidcraft.model.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ThrusterPlumeDetailTest {

    private static final double AGGREGATE_BEYOND = 64.0;
    private static final double CULL_BEYOND = 192.0;

    @Test
    @DisplayName("inside the aggregate threshold every plume is drawn")
    void nearShipDrawsEveryPlume() {
        assertEquals(
                ThrusterPlumeDetail.FULL,
                ThrusterPlumeDetail.select(0.0, AGGREGATE_BEYOND, CULL_BEYOND));
        assertEquals(
                ThrusterPlumeDetail.FULL,
                ThrusterPlumeDetail.select(63.9, AGGREGATE_BEYOND, CULL_BEYOND));
    }

    @Test
    @DisplayName("at and past the aggregate threshold a ship collapses to a few glows")
    void pastThresholdCollapsesToAggregateGlows() {
        assertEquals(
                ThrusterPlumeDetail.AGGREGATE,
                ThrusterPlumeDetail.select(64.0, AGGREGATE_BEYOND, CULL_BEYOND));
        assertEquals(
                ThrusterPlumeDetail.AGGREGATE,
                ThrusterPlumeDetail.select(191.9, AGGREGATE_BEYOND, CULL_BEYOND));
    }

    @Test
    @DisplayName("at and past the interest radius nothing is drawn at all")
    void pastInterestRadiusDrawsNothing() {
        assertEquals(
                ThrusterPlumeDetail.CULLED,
                ThrusterPlumeDetail.select(192.0, AGGREGATE_BEYOND, CULL_BEYOND));
        assertEquals(
                ThrusterPlumeDetail.CULLED,
                ThrusterPlumeDetail.select(5_000.0, AGGREGATE_BEYOND, CULL_BEYOND));
    }

    @Test
    @DisplayName("a negative distance is treated as zero rather than wrapping to CULLED")
    void negativeDistanceIsTreatedAsZero() {
        assertEquals(
                ThrusterPlumeDetail.FULL,
                ThrusterPlumeDetail.select(-2.0, AGGREGATE_BEYOND, CULL_BEYOND));
    }

    @Test
    @DisplayName("a distance that cannot be computed culls rather than drawing at an unknown range")
    void nonFiniteDistanceCulls() {
        assertEquals(
                ThrusterPlumeDetail.CULLED,
                ThrusterPlumeDetail.select(Double.NaN, AGGREGATE_BEYOND, CULL_BEYOND));
        assertEquals(
                ThrusterPlumeDetail.CULLED,
                ThrusterPlumeDetail.select(
                        Double.POSITIVE_INFINITY, AGGREGATE_BEYOND, CULL_BEYOND));
    }

    @Test
    @DisplayName("a finite range past what a vertex buffer can hold is culled, not drawn")
    void unreachableRangeIsCulled() {
        assertEquals(
                ThrusterPlumeDetail.CULLED,
                ThrusterPlumeDetail.select(
                        ThrusterPlumeDetail.MAX_DRAWABLE_RANGE_METRES + 1.0,
                        AGGREGATE_BEYOND,
                        CULL_BEYOND));
    }

    @Test
    @DisplayName("thresholds that do not order are refused rather than silently reordered")
    void thresholdsMustOrder() {
        assertThrows(IllegalArgumentException.class,
                () -> ThrusterPlumeDetail.select(1.0, 192.0, 64.0));
        assertThrows(IllegalArgumentException.class,
                () -> ThrusterPlumeDetail.select(1.0, 0.0, 64.0));
        assertThrows(IllegalArgumentException.class,
                () -> ThrusterPlumeDetail.select(1.0, 64.0, Double.NaN));
    }

    @Test
    @DisplayName("the drawable-range test is available per plume, not only per ship")
    void drawableRangeIsItsOwnQuestion() {
        assertTrue(ThrusterPlumeDetail.isDrawableRange(0.0));
        assertTrue(ThrusterPlumeDetail.isDrawableRange(
                ThrusterPlumeDetail.MAX_DRAWABLE_RANGE_METRES));
        assertFalse(ThrusterPlumeDetail.isDrawableRange(
                ThrusterPlumeDetail.MAX_DRAWABLE_RANGE_METRES + 1.0));
        assertFalse(ThrusterPlumeDetail.isDrawableRange(Double.NaN));
        assertFalse(ThrusterPlumeDetail.isDrawableRange(Double.POSITIVE_INFINITY));
        assertFalse(ThrusterPlumeDetail.isDrawableRange(-1.0));
    }

    @Test
    @DisplayName("what each level draws is a property of the level, not of the renderer")
    void levelsDeclareWhatTheyDraw() {
        assertTrue(ThrusterPlumeDetail.FULL.drawsPlumes());
        assertFalse(ThrusterPlumeDetail.FULL.drawsAggregateGlows());
        assertFalse(ThrusterPlumeDetail.AGGREGATE.drawsPlumes());
        assertTrue(ThrusterPlumeDetail.AGGREGATE.drawsAggregateGlows());
        assertFalse(ThrusterPlumeDetail.CULLED.drawsPlumes());
        assertFalse(ThrusterPlumeDetail.CULLED.drawsAggregateGlows());
    }
}
