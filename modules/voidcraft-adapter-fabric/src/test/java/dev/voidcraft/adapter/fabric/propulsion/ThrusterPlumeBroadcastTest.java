package dev.voidcraft.adapter.fabric.propulsion;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The rule that decides who is told a ship is burning.
 *
 * <p>Worth its own test rather than a comment: this is the function the whole disclosure argument
 * in ADR-0042 rests on, and it was split out of the send loop precisely so it could be asserted
 * without standing up a server. A review pointed out that nothing was asserting it — an inverted
 * comparison here would have told every player <i>outside</i> the radius and nobody inside it, and
 * every other test in the feature would still have passed.
 */
class ThrusterPlumeBroadcastTest {

    @Test
    @DisplayName("a viewer inside the radius is told, one outside it is not")
    void theRadiusIsTheRule() {
        double radius = ThrusterPlumeBroadcast.INTEREST_RADIUS_METRES;

        assertTrue(ThrusterPlumeBroadcast.withinInterest(0, 0, 0, 0, 0, 0));
        assertTrue(ThrusterPlumeBroadcast.withinInterest(0, 0, 0, radius - 1.0, 0, 0));
        assertTrue(ThrusterPlumeBroadcast.withinInterest(0, 0, 0, radius, 0, 0));
        assertFalse(ThrusterPlumeBroadcast.withinInterest(0, 0, 0, radius + 1.0, 0, 0));
        assertFalse(ThrusterPlumeBroadcast.withinInterest(0, 0, 0, 0, radius + 1.0, 0));
        assertFalse(ThrusterPlumeBroadcast.withinInterest(0, 0, 0, 0, 0, radius + 1.0));
    }

    @Test
    @DisplayName("distance is measured in three dimensions, not two")
    void distanceIsSpherical() {
        double radius = ThrusterPlumeBroadcast.INTEREST_RADIUS_METRES;
        double justInside = radius / Math.sqrt(3.0) - 0.1;
        double justOutside = radius / Math.sqrt(3.0) + 1.0;

        assertTrue(ThrusterPlumeBroadcast.withinInterest(
                0, 0, 0, justInside, justInside, justInside));
        assertFalse(ThrusterPlumeBroadcast.withinInterest(
                0, 0, 0, justOutside, justOutside, justOutside));
    }

    @Test
    @DisplayName("a viewer near any one nozzle is told, even when the hull's anchor is far away")
    void anyNozzleInRangeIsEnough() {
        // A hull longer than the radius: the anchor is at the origin and one engine is 400m aft.
        double[] sources = {0.0, 0.0, 0.0, 0.0, 0.0, -400.0};

        assertTrue(ThrusterPlumeBroadcast.withinInterestOfAny(sources, 0.0, 0.0, -390.0));
        assertTrue(ThrusterPlumeBroadcast.withinInterestOfAny(sources, 10.0, 0.0, 0.0));
        // Amidships, between the two: 200m from the anchor and 200m from the aft engine.
        assertFalse(ThrusterPlumeBroadcast.withinInterestOfAny(sources, 0.0, 0.0, -200.0));
        assertFalse(ThrusterPlumeBroadcast.withinInterestOfAny(sources, 0.0, 0.0, -800.0));
    }

    @Test
    @DisplayName("a malformed or empty source list tells nobody rather than guessing")
    void aMalformedSourceListTellsNobody() {
        assertFalse(ThrusterPlumeBroadcast.withinInterestOfAny(null, 0.0, 0.0, 0.0));
        assertFalse(ThrusterPlumeBroadcast.withinInterestOfAny(new double[0], 0.0, 0.0, 0.0));
        assertFalse(ThrusterPlumeBroadcast.withinInterestOfAny(
                new double[] {0.0, 0.0}, 0.0, 0.0, 0.0));
    }
}
