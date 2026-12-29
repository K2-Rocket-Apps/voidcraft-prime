package dev.voidcraft.bootstrap.shield;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.shield.ShieldImpactBroadcast;
import dev.voidcraft.adapter.fabric.shield.ShieldImpactPacket;
import dev.voidcraft.domain.shield.ShieldFailureEvent;
import dev.voidcraft.domain.shield.ShieldImpactEvent;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldFaultCode;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldPresentationTransition;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.shield.ShieldResult;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.time.TickStamp;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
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
 *
 * <p>Also which failure edges are drawn, and in whose colour (ADR-0063 D13). The hook itself needs a
 * running server and is never constructed in a test, so that decision is a pure function it calls,
 * and a collapse that quietly reverted to the default blue would otherwise pass everything.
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
                "the struck ship's bubble colour rides every impact (ADR-0063 D13)");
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

    @Test
    @DisplayName("a collapse, recovery or strain edge carries the bank's committed colour; an impact its own")
    void everyEdgeCarriesTheStruckShipsColour() {
        ShipKey ship = new ShipKey(7L);
        ShieldResult<ShieldBankSnapshot> greenBank = ShieldResult.of(bankWithEmitters(ship, ShieldColour.GREEN));
        ShieldSurfaceAnchor anchor = dorsalAnchor();

        assertAll(Stream.of(
                        ShieldFailureEvent.Kind.COLLAPSE,
                        ShieldFailureEvent.Kind.RECOVERY,
                        ShieldFailureEvent.Kind.OVERLOAD_ENGAGED,
                        ShieldFailureEvent.Kind.OVERLOAD_CLEARED)
                .map(kind -> () -> {
                    ShieldImpactBroadcastHook.Presentation shown = ShieldImpactBroadcastHook
                            .failurePresentation(edge(ship, kind), greenBank)
                            .orElseThrow(() -> new AssertionError(kind + " was not shown at all"));
                    assertEquals(ShieldColour.GREEN.wireId(),
                            ShieldImpactBroadcastHook.payloadFor(981_733L, anchor, shown).colourWireId(),
                            "a " + kind + " edge carries no colour of its own, so its packet must carry"
                                    + " the bank's (ADR-0063 D13)");
                }));

        // An impact carries the colour committed with it, not whatever the bank says by the time
        // the hook reads it: here the event is violet and the bank green, and violet must win.
        ShieldImpactEvent hit = new ShieldImpactEvent(
                ship, ShieldRegion.DORSAL, anchor, 0, 12, ShieldImpactSeverity.HEAVY, false,
                ShieldColour.VIOLET, new TickStamp(9L), 1L);
        ShieldImpactBroadcastHook.Presentation shownHit =
                ShieldImpactBroadcastHook.impactPresentation(hit).orElseThrow();
        assertEquals(ShieldColour.VIOLET, shownHit.colour());
        assertEquals(ShieldColour.VIOLET.wireId(),
                ShieldImpactBroadcastHook.payloadFor(981_733L, anchor, shownHit).colourWireId());
    }

    @Test
    @DisplayName("ADR-0063, 2026-12-28: an impact sends what struck and what its face absorbed; an edge sends "
            + "neither")
    void anImpactSendsItsSourceAndAbsorbedEnergy() {
        ShipKey ship = new ShipKey(7L);
        ShieldSurfaceAnchor anchor = dorsalAnchor();
        ShieldImpactEvent hit = new ShieldImpactEvent(
                ship, ShieldRegion.DORSAL, anchor, 0, 3_200, ShieldImpactSeverity.HEAVY, false,
                ShieldColour.VIOLET, new TickStamp(9L), 1L, dev.voidcraft.model.shield.ShieldHitSource.TORPEDO);
        ShieldImpactPacket.Payload payload = ShieldImpactBroadcastHook.payloadFor(
                981_733L, anchor, ShieldImpactBroadcastHook.impactPresentation(hit).orElseThrow());
        assertEquals(dev.voidcraft.model.shield.ShieldHitSource.TORPEDO.wireId(), payload.sourceWireId());
        assertEquals(3_200.0, payload.absorbedEnergy());

        ShieldResult<ShieldBankSnapshot> bank = ShieldResult.of(bankWithEmitters(ship, ShieldColour.GREEN));
        for (ShieldFailureEvent.Kind kind : List.of(ShieldFailureEvent.Kind.COLLAPSE,
                ShieldFailureEvent.Kind.RECOVERY, ShieldFailureEvent.Kind.OVERLOAD_ENGAGED)) {
            ShieldImpactPacket.Payload sent = ShieldImpactBroadcastHook.payloadFor(981_733L, anchor,
                    ShieldImpactBroadcastHook.failurePresentation(edge(ship, kind), bank).orElseThrow());
            assertEquals(dev.voidcraft.model.shield.ShieldHitSource.OTHER.wireId(), sent.sourceWireId(), kind.name());
            assertEquals(0.0, sent.absorbedEnergy(), kind.name());
        }
    }

    @Test
    @DisplayName("which failure edges are drawn at all, and as what, is unchanged by the colour")
    void failureEdgeMappingIsPinned() {
        ShipKey ship = new ShipKey(7L);
        ShieldResult<ShieldBankSnapshot> bank = ShieldResult.of(bankWithEmitters(ship, ShieldColour.AMBER));

        assertEquals(Optional.of(new ShieldImpactBroadcastHook.Presentation(
                        ShieldImpactSeverity.COLLAPSE, true, ShieldPresentationTransition.IMPACT, ShieldColour.AMBER)),
                ShieldImpactBroadcastHook.failurePresentation(edge(ship, ShieldFailureEvent.Kind.COLLAPSE), bank));
        assertEquals(Optional.of(new ShieldImpactBroadcastHook.Presentation(
                        ShieldImpactSeverity.NONE, false, ShieldPresentationTransition.RECOVERY, ShieldColour.AMBER)),
                ShieldImpactBroadcastHook.failurePresentation(edge(ship, ShieldFailureEvent.Kind.RECOVERY), bank));
        assertEquals(ShieldPresentationTransition.OVERLOAD_ENGAGED, ShieldImpactBroadcastHook
                .failurePresentation(edge(ship, ShieldFailureEvent.Kind.OVERLOAD_ENGAGED), bank)
                .orElseThrow().transition());
        assertEquals(ShieldPresentationTransition.OVERLOAD_CLEARED, ShieldImpactBroadcastHook
                .failurePresentation(edge(ship, ShieldFailureEvent.Kind.OVERLOAD_CLEARED), bank)
                .orElseThrow().transition());
        for (ShieldFailureEvent.Kind unrendered : List.of(
                ShieldFailureEvent.Kind.TRIP,
                ShieldFailureEvent.Kind.EMITTER_DAMAGE,
                ShieldFailureEvent.Kind.RELAY_DAMAGE,
                ShieldFailureEvent.Kind.CONSOLE_DAMAGE)) {
            assertTrue(ShieldImpactBroadcastHook.failurePresentation(edge(ship, unrendered), bank).isEmpty(),
                    unrendered + " is an ongoing condition the bridge alerts carry, not exterior state");
        }

        // A region with nothing left to generate a field does not flash "restored".
        ShieldBankSnapshot bare = ShieldBankSnapshot.charged(ship, 100);
        assertTrue(ShieldImpactBroadcastHook.failurePresentation(
                edge(ship, ShieldFailureEvent.Kind.RECOVERY), ShieldResult.of(bare)).isEmpty());
        assertTrue(ShieldImpactBroadcastHook.failurePresentation(
                edge(ship, ShieldFailureEvent.Kind.RECOVERY),
                ShieldResult.unavailable(ShieldFaultCode.SHIELD_UNKNOWN)).isEmpty());
        assertEquals(ShieldColour.DEFAULT,
                ShieldImpactBroadcastHook.colourOf(ShieldResult.unavailable(ShieldFaultCode.SHIELD_UNKNOWN)));
    }

    /** A charged bank in {@code colour} whose dorsal region has one emitter, so it may recover. */
    private static ShieldBankSnapshot bankWithEmitters(ShipKey ship, ShieldColour colour) {
        ShieldBankSnapshot charged = ShieldBankSnapshot.charged(ship, 100);
        EnumMap<ShieldRegion, ShieldRegionState> regions = new EnumMap<>(charged.regions());
        regions.put(ShieldRegion.DORSAL,
                charged.region(ShieldRegion.DORSAL).withEmitters(List.of(new ComponentKey(5L))));
        return new ShieldBankSnapshot(ship, 3L, charged.geometry(), regions, colour);
    }

    private static ShieldFailureEvent edge(ShipKey ship, ShieldFailureEvent.Kind kind) {
        return new ShieldFailureEvent(
                ship, ShieldRegion.DORSAL, kind, Optional.empty(), Optional.empty(), new TickStamp(9L));
    }

    private static ShieldSurfaceAnchor dorsalAnchor() {
        return new ShieldSurfaceAnchor(
                ShieldRegion.DORSAL,
                ModelPoint.ORIGIN,
                new ModelVector(0, 1, 0),
                new ModelVector(1, 0, 0),
                new ModelVector(0, 0, 1),
                2.0,
                2.0,
                1.0);
    }

    @Test
    @DisplayName("the crew of a capital hull are told about a hit on her far end, and a stranger far off is not")
    void aCapitalHullsCrewAreInterestedInEveryHitOnHer() {
        ShieldFieldGeometry field = ShieldFieldGeometry.fittedTo(
                BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(265, 155, 522)),
                ShieldFieldGeometry.standard());
        ShipFrame frame = new ShipFrame(
                new DimensionKey("minecraft", "overworld"),
                field.origin(),
                new WorldPoint(0.0, 100.0, 0.0),
                Rotation.IDENTITY,
                1.0);
        ShieldImpactBroadcast.ViewerInterest interest =
                ShieldImpactBroadcastHook.viewerInterest(field, frame);
        // Her bow is 263 m ahead of her middle; take a bridge 111 m ahead of it on the same line (this test's own
        // geometry; ADR-0101 gives the Cosco's measured distances), so a hit on
        // her bow is 150 m from the bridge here, and one on her stern 374 m from it.
        WorldPoint bridge = new WorldPoint(0.0, 100.0, 111.0);
        WorldPoint sternHit = new WorldPoint(0.0, 100.0, -263.0);

        assertFalse(ShieldImpactBroadcast.withinInterest(
                sternHit.x(), sternHit.y(), sternHit.z(), bridge.x(), bridge.y(), bridge.z()),
                "the premise: the sphere alone leaves the bridge out of a hit on her stern");
        assertTrue(interest.interested(bridge.x(), bridge.y(), bridge.z()),
                "aboard her, inside her field, whatever the distance to the hit");
        assertTrue(interest.interested(0.0, 100.0, 263.0 + 150.0),
                "150 m off her bow, a ship standing in her field's reach");
        assertFalse(interest.interested(0.0, 100.0, 263.0 + 500.0), "500 m off her bow");
        assertFalse(interest.interested(2_000.0, 100.0, 0.0), "a stranger far to port");
    }
}
