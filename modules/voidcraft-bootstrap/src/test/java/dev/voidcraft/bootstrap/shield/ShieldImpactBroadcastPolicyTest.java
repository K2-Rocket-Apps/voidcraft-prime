package dev.voidcraft.bootstrap.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.shield.ShieldImpactPacket;
import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldPresentationTransition;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.shield.ShieldColour;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The one disclosure decision the impact broadcast makes: which committed severities a client may
 * be told about at all.
 *
 * <p>Worth a test rather than a comment because the failure it guards against is invisible in
 * play. A fully bypassed hit renders nothing on an honest client, so shipping the event anyway
 * would look harmless while handing a modified one a "that frequency matched" signal it could
 * binary-search against — the sensor oracle Issue #22's non-goals forbid and Issue #35 owns.
 */
class ShieldImpactBroadcastPolicyTest {

    @Test
    @DisplayName("a fully bypassed impact is never put on the wire")
    void noneIsNotBroadcast() {
        assertFalse(ShieldImpactBroadcastHook.broadcasts(ShieldImpactSeverity.NONE));
    }

    @Test
    @DisplayName("every severity a client can actually draw is broadcast")
    void everyVisibleSeverityIsBroadcast() {
        for (ShieldImpactSeverity severity : ShieldImpactSeverity.values()) {
            if (severity == ShieldImpactSeverity.NONE) {
                continue;
            }
            assertTrue(ShieldImpactBroadcastHook.broadcasts(severity), severity.name());
        }
    }

    @Test
    @DisplayName("the wire payload carries the committed anchor and nothing the anchor did not hold")
    void payloadCarriesTheCommittedAnchor() {
        ShieldSurfaceAnchor anchor = new ShieldSurfaceAnchor(
                ShieldRegion.PORT,
                new ModelPoint(1.5, 2.5, 3.5),
                new ModelVector(-1, 0, 0),
                new ModelVector(0, 0, 1),
                new ModelVector(0, 1, 0),
                6.0,
                4.0,
                2.25);

        ShieldImpactPacket.Payload payload = ShieldImpactBroadcastHook.payloadFor(
                981_733L, anchor, ShieldImpactSeverity.HEAVY, false,
                ShieldPresentationTransition.IMPACT, ShieldColour.GREEN);

        assertEquals(981_733L, payload.shipId());
        assertEquals(ShieldRegion.PORT.ordinal(), payload.regionOrdinal());
        assertEquals(ShieldImpactSeverity.HEAVY.ordinal(), payload.severityOrdinal());
        assertFalse(payload.collapsed());
        assertEquals(ShieldPresentationTransition.IMPACT.ordinal(), payload.transitionOrdinal());
        assertEquals(ShieldColour.GREEN.wireId(), payload.colourWireId(),
                "the struck ship's bubble colour rides every impact (ADR-0060 D13)");
        assertEquals(1.5, payload.localX());
        assertEquals(2.5, payload.localY());
        assertEquals(3.5, payload.localZ());
        assertEquals(2.25, payload.rippleRadiusCapMetres());
        assertEquals(6.0, payload.halfExtentU());
        assertEquals(4.0, payload.halfExtentV());
    }

    @Test
    @DisplayName("a collapse is carried as a collapse, not inferred by the client from severity")
    void collapseRidesAsItsOwnField() {
        ShieldSurfaceAnchor anchor = new ShieldSurfaceAnchor(
                ShieldRegion.DORSAL,
                ModelPoint.ORIGIN,
                new ModelVector(0, 1, 0),
                new ModelVector(1, 0, 0),
                new ModelVector(0, 0, 1),
                2.0,
                2.0,
                1.0);

        assertTrue(ShieldImpactBroadcastHook
                .payloadFor(7L, anchor, ShieldImpactSeverity.COLLAPSE, true,
                        ShieldPresentationTransition.IMPACT, ShieldColour.DEFAULT)
                .collapsed());
    }

    @Test
    @DisplayName("a recovery and the overload pair ride their own transition, not IMPACT")
    void standingTransitionsRideTheirOwnField() {
        ShieldSurfaceAnchor anchor = new ShieldSurfaceAnchor(
                ShieldRegion.DORSAL,
                ModelPoint.ORIGIN,
                new ModelVector(0, 1, 0),
                new ModelVector(1, 0, 0),
                new ModelVector(0, 0, 1),
                2.0,
                2.0,
                1.0);

        assertEquals(ShieldPresentationTransition.RECOVERY.ordinal(),
                ShieldImpactBroadcastHook.payloadFor(
                                7L, anchor, ShieldImpactSeverity.NONE, false,
                                ShieldPresentationTransition.RECOVERY, ShieldColour.DEFAULT)
                        .transitionOrdinal());
        assertEquals(ShieldPresentationTransition.OVERLOAD_ENGAGED.ordinal(),
                ShieldImpactBroadcastHook.payloadFor(
                                7L, anchor, ShieldImpactSeverity.OVERLOAD, false,
                                ShieldPresentationTransition.OVERLOAD_ENGAGED, ShieldColour.DEFAULT)
                        .transitionOrdinal());
        assertEquals(ShieldPresentationTransition.OVERLOAD_CLEARED.ordinal(),
                ShieldImpactBroadcastHook.payloadFor(
                                7L, anchor, ShieldImpactSeverity.OVERLOAD, false,
                                ShieldPresentationTransition.OVERLOAD_CLEARED, ShieldColour.DEFAULT)
                        .transitionOrdinal());
    }
}
