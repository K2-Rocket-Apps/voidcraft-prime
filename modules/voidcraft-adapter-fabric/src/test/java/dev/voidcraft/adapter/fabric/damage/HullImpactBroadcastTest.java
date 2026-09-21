package dev.voidcraft.adapter.fabric.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The interest rule that decides who is told a hull was hit. Split out of the send loop, the same
 * discipline {@code ShieldImpactBroadcastTest} and {@code PointDefenseFireBroadcastTest} follow, so
 * the audience can be asserted without a running server.
 */
class HullImpactBroadcastTest {

    @Test
    @DisplayName("hull impacts share the same disclosure radius shield impacts use")
    void theRadiusMatchesShieldImpact() {
        assertEquals(192.0, HullImpactBroadcast.INTEREST_RADIUS_METRES);
    }

    @Test
    @DisplayName("a viewer inside the radius is told, one outside it is not, in three dimensions")
    void theRadiusIsTheRule() {
        double radius = HullImpactBroadcast.INTEREST_RADIUS_METRES;

        assertTrue(HullImpactBroadcast.withinInterest(0, 0, 0, radius, 0, 0));
        assertFalse(HullImpactBroadcast.withinInterest(0, 0, 0, radius + 1.0, 0, 0));
        assertTrue(HullImpactBroadcast.withinInterest(0, 0, 0, 0, radius, 0));
        assertFalse(HullImpactBroadcast.withinInterest(0, 0, 0, 0, radius + 1.0, 0));
        assertTrue(HullImpactBroadcast.withinInterest(0, 0, 0, 0, 0, radius));
        assertFalse(HullImpactBroadcast.withinInterest(0, 0, 0, 0, 0, radius + 1.0));
    }

    @Test
    @DisplayName("an off-origin impact still measures from the impact, not from world origin")
    void measuresFromTheImpactItself() {
        assertTrue(HullImpactBroadcast.withinInterest(1_000, 500, -200, 1_010, 505, -195));
        assertFalse(HullImpactBroadcast.withinInterest(1_000, 500, -200, 1_500, 500, -200));
    }

    @Test
    @DisplayName("null server, dimension, payloads, or predicate tells nobody rather than throwing")
    void nullArgumentsTellNobody() {
        HullImpactPacket.Payload payload = new HullImpactPacket.Payload(
                1L, 0, 10, 0, 0, 0, false, "", "");
        assertEquals(0, HullImpactBroadcast.broadcast(
                null, "voidcraft", "overworld", 0, 0, 0, payload, payload, player -> true));
        assertEquals(0, HullImpactBroadcast.broadcast(
                null, null, null, 0, 0, 0, payload, null, null));
    }
}
