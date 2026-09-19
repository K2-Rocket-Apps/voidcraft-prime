package dev.voidcraft.adapter.fabric.pointdefense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.weapon.WeaponFireBroadcast;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The rule that decides who is told a ship's point defense fired. Split out of the send loop, as
 * {@code ThrusterPlumeBroadcastTest}'s is, so the audience can be asserted without a server: an
 * inverted comparison here would tell every player outside the radius and nobody inside it while
 * every other test in the feature still passed.
 */
class PointDefenseFireBroadcastTest {

    @Test
    @DisplayName("point defense is broadcast on exactly the radius the beam weapons use")
    void theRadiusIsTheWeaponFireRadius() {
        assertEquals(WeaponFireBroadcast.INTEREST_RADIUS_METRES, PointDefenseFireBroadcast.INTEREST_RADIUS_METRES);
    }

    @Test
    @DisplayName("a viewer inside the radius is told, one outside it is not, in three dimensions")
    void theRadiusIsTheRule() {
        double radius = PointDefenseFireBroadcast.INTEREST_RADIUS_METRES;

        assertTrue(PointDefenseFireBroadcast.withinInterest(0, 0, 0, radius, 0, 0));
        assertFalse(PointDefenseFireBroadcast.withinInterest(0, 0, 0, radius + 1.0, 0, 0));
        assertFalse(PointDefenseFireBroadcast.withinInterest(0, 0, 0, 0, radius + 1.0, 0));
        double justOutside = radius / Math.sqrt(3.0) + 1.0;
        assertFalse(PointDefenseFireBroadcast.withinInterest(0, 0, 0, justOutside, justOutside, justOutside));
    }

    @Test
    @DisplayName("a viewer near any one mount is told, even when the hull's other end is far away")
    void anyMountInRangeIsEnough() {
        double[] mounts = {0.0, 0.0, 0.0, 0.0, 0.0, -400.0};

        assertTrue(PointDefenseFireBroadcast.withinInterestOfAny(mounts, 0.0, 0.0, -390.0));
        assertTrue(PointDefenseFireBroadcast.withinInterestOfAny(mounts, 10.0, 0.0, 0.0));
        assertFalse(PointDefenseFireBroadcast.withinInterestOfAny(mounts, 0.0, 0.0, -200.0));
    }

    @Test
    @DisplayName("a malformed or empty source list tells nobody rather than guessing")
    void aMalformedSourceListTellsNobody() {
        assertFalse(PointDefenseFireBroadcast.withinInterestOfAny(null, 0.0, 0.0, 0.0));
        assertFalse(PointDefenseFireBroadcast.withinInterestOfAny(new double[0], 0.0, 0.0, 0.0));
        assertFalse(PointDefenseFireBroadcast.withinInterestOfAny(new double[] {0.0, 0.0}, 0.0, 0.0, 0.0));
    }
}
