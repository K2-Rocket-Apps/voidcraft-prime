package dev.voidcraft.adapter.fabric.client.shield;

import dev.voidcraft.adapter.fabric.shield.ShieldImpactPacket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.shield.ShieldImpactAnchors;
import dev.voidcraft.model.shield.ShieldFeedbackTuning;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldImpactSurface;
import dev.voidcraft.model.shield.ShieldPresentationTransition;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import dev.voidcraft.model.space.ModelPoint;
import io.netty.buffer.Unpooled;
import java.lang.reflect.RecordComponent;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The impact event's wire contract: exactly what it costs, exactly what it round-trips, and — the
 * part a review cannot enforce on its own — exactly what it is structurally incapable of carrying.
 */
class ShieldImpactPacketTest {

    private static final ShieldFeedbackTuning TUNING = ShieldFeedbackTuning.defaults();

    private static ShieldSurfaceAnchor anchor(ShieldRegion region) {
        return ShieldImpactSurface.anchor(
                ShieldFieldGeometry.standard(), region, new ModelPoint(3.0, 2.0, 9.0), TUNING);
    }

    private static ShieldImpactPacket.Payload payload(ShieldRegion region) {
        ShieldSurfaceAnchor at = anchor(region);
        return new ShieldImpactPacket.Payload(
                981_733L,
                region.ordinal(),
                ShieldImpactSeverity.OVERLOAD.ordinal(),
                false,
                ShieldPresentationTransition.IMPACT.ordinal(),
                at.point().x(),
                at.point().y(),
                at.point().z(),
                at.rippleRadiusCapMetres(),
                at.halfExtentU(),
                at.halfExtentV());
    }

    @Test
    @DisplayName("one impact event costs exactly the documented number of bytes")
    void encodedSizeIsTheDocumentedBudget() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        ShieldImpactPacket.write(buf, payload(ShieldRegion.FORWARD));
        assertEquals(ShieldImpactPacket.ENCODED_BYTES, buf.readableBytes());
    }

    @Test
    @DisplayName("a burst of impacts costs bytes proportional to impacts, not to ships or regions")
    void burstThroughputStaysInsideItsBudget() {
        // Issue #22's performance section: transmit compact impact parameters per event. Six
        // regions on each of eight ships, every one hit in the same tick, is the worst realistic
        // burst a single tick can produce from six independent quadrant simulations.
        int impacts = ShieldRegion.values().length * 8;
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        for (int i = 0; i < impacts; i++) {
            ShieldImpactPacket.write(buf, payload(ShieldRegion.values()[i % 6]));
        }
        assertEquals(impacts * ShieldImpactPacket.ENCODED_BYTES, buf.readableBytes());
        assertTrue(buf.readableBytes() < 4096,
                "a full six-quadrant, eight-ship tick must stay well under a single MTU-scale "
                        + "budget, got " + buf.readableBytes() + " bytes");
    }

    @Test
    @DisplayName("a payload round-trips, and the client rebuilds the server's exact anchor")
    void roundTripRebuildsTheAnchorExactly() {
        for (ShieldRegion region : ShieldRegion.values()) {
            ShieldImpactPacket.Payload sent = payload(region);
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            ShieldImpactPacket.write(buf, sent);
            ShieldImpactPacket.Payload received = ShieldImpactPacket.read(buf);
            assertEquals(0, buf.readableBytes(), "the reader must consume exactly what was written");
            assertEquals(sent.shipId(), received.shipId());
            assertEquals(sent.regionOrdinal(), received.regionOrdinal());
            assertEquals(sent.severityOrdinal(), received.severityOrdinal());
            assertEquals(sent.localX(), received.localX());
            assertEquals(sent.localY(), received.localY());
            assertEquals(sent.localZ(), received.localZ());

            ShieldSurfaceAnchor rebuilt = ShieldImpactAnchors.rebuild(
                    received.regionOrdinal(),
                    received.localX(),
                    received.localY(),
                    received.localZ(),
                    received.rippleRadiusCapMetres(),
                    received.halfExtentU(),
                    received.halfExtentV()).orElseThrow();
            ShieldSurfaceAnchor original = anchor(region);
            assertEquals(original.region(), rebuilt.region());
            assertEquals(original.point(), rebuilt.point(),
                    "the ship-local point must survive the wire exactly, not to float precision");
            assertEquals(original.outward(), rebuilt.outward());
            assertEquals(original.tangentU(), rebuilt.tangentU());
            assertEquals(original.tangentV(), rebuilt.tangentV());
        }
    }

    @Test
    @DisplayName("model-space coordinates survive the far-from-origin shipyard placements VS uses")
    void farFromOriginCoordinatesSurviveTheWire() {
        ShieldImpactPacket.Payload sent = new ShieldImpactPacket.Payload(
                1L, 0, 1, false, ShieldPresentationTransition.IMPACT.ordinal(),
                12_345_678.5, -9_876_543.25, 4_194_304.125, 3.0, 16.0, 8.0);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        ShieldImpactPacket.write(buf, sent);
        ShieldImpactPacket.Payload received = ShieldImpactPacket.read(buf);
        assertEquals(sent.localX(), received.localX());
        assertEquals(sent.localY(), received.localY());
        assertEquals(sent.localZ(), received.localZ());
    }

    @Test
    @DisplayName("an unknown region or severity ordinal draws nothing instead of throwing")
    void unknownOrdinalsAreRefusedQuietly() {
        assertTrue(ShieldImpactAnchors.rebuild(99, 0, 0, 0, 1.0, 4.0, 4.0).isEmpty());
        assertTrue(ShieldImpactAnchors.rebuild(-1, 0, 0, 0, 1.0, 4.0, 4.0).isEmpty());
        assertTrue(ShieldImpactAnchors.severity(99).isEmpty());
        assertTrue(ShieldImpactAnchors.region(-1).isEmpty());
        assertTrue(ShieldImpactAnchors.rebuild(0, 0, 0, 0, 9.0, 4.0, 4.0).isEmpty(),
                "a cap that could span its own face is not a drawable anchor");
        Optional<ShieldSurfaceAnchor> nonFinite =
                ShieldImpactAnchors.rebuild(0, Double.NaN, 0, 0, 1.0, 4.0, 4.0);
        assertTrue(nonFinite.isEmpty());
        assertTrue(ShieldImpactAnchors.transition(99).isEmpty());
        assertTrue(ShieldImpactAnchors.transition(-1).isEmpty());
    }

    @Test
    @DisplayName("Issue #151's transition rides the wire and round-trips like every other field")
    void transitionRoundTrips() {
        for (ShieldPresentationTransition transition : ShieldPresentationTransition.values()) {
            ShieldImpactPacket.Payload sent = new ShieldImpactPacket.Payload(
                    981_733L, ShieldRegion.PORT.ordinal(), ShieldImpactSeverity.OVERLOAD.ordinal(),
                    false, transition.ordinal(), 1.0, 2.0, 3.0, 2.25, 6.0, 4.0);
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            ShieldImpactPacket.write(buf, sent);
            assertEquals(ShieldImpactPacket.ENCODED_BYTES, buf.readableBytes());
            ShieldImpactPacket.Payload received = ShieldImpactPacket.read(buf);
            assertEquals(0, buf.readableBytes());
            assertEquals(transition.ordinal(), received.transitionOrdinal());
            assertEquals(transition,
                    ShieldImpactAnchors.transition(received.transitionOrdinal()).orElseThrow());
        }
    }

    @Test
    @DisplayName("the payload structurally cannot name a frequency, an energy, or a ShipKey")
    void payloadCannotCarryHiddenState() {
        for (RecordComponent component : ShieldImpactPacket.Payload.class.getRecordComponents()) {
            String name = component.getName().toLowerCase(Locale.ROOT);
            assertFalse(name.contains("frequency") && !name.contains("radius"),
                    "impact payload must not name a frequency: " + component.getName());
            assertFalse(name.contains("energy"), component.getName());
            assertFalse(name.contains("bypass"), component.getName());
            assertFalse(name.contains("charge"), component.getName());
            assertFalse(name.contains("shipkey"), component.getName());
        }
    }
}
