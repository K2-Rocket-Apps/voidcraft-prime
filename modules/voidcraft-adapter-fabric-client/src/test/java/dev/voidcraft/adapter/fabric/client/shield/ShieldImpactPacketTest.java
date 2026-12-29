package dev.voidcraft.adapter.fabric.client.shield;

import dev.voidcraft.adapter.fabric.shield.ShieldImpactPacket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.shield.ShieldImpactAnchors;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldFeedbackTuning;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldHitSource;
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
                ShieldColour.GREEN.wireId(),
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
            assertEquals(sent.colourWireId(), received.colourWireId());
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
                1L, 0, 1, false, ShieldPresentationTransition.IMPACT.ordinal(), ShieldColour.BLUE.wireId(),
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
                    false, transition.ordinal(), ShieldColour.AMBER.wireId(), 1.0, 2.0, 3.0, 2.25, 6.0, 4.0);
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            ShieldImpactPacket.write(buf, sent);
            assertEquals(ShieldImpactPacket.ENCODED_BYTES, buf.readableBytes());
            ShieldImpactPacket.Payload received = ShieldImpactPacket.read(buf);
            assertEquals(0, buf.readableBytes());
            assertEquals(transition.ordinal(), received.transitionOrdinal());
            assertEquals(ShieldColour.AMBER, ShieldImpactAnchors.colour(received.colourWireId()),
                    "a recovery or a strain edge carries the ship's colour too");
            assertEquals(transition,
                    ShieldImpactAnchors.transition(received.transitionOrdinal()).orElseThrow());
        }
    }

    @Test
    @DisplayName("ADR-0063 D13: the struck ship's bubble colour costs one byte and round-trips, every colour")
    void everyBubbleColourRoundTripsInOneByte() {
        assertEquals(54, ShieldImpactPacket.ENCODED_BYTES,
                "one colour byte on top of the 48 an impact cost, then ADR-0063's 2026-12-28 source byte and "
                        + "absorbed-energy float");
        for (ShieldColour colour : ShieldColour.values()) {
            ShieldImpactPacket.Payload sent = new ShieldImpactPacket.Payload(
                    5L, ShieldRegion.AFT.ordinal(), ShieldImpactSeverity.WEAK.ordinal(), false,
                    ShieldPresentationTransition.IMPACT.ordinal(), colour.wireId(), 1.0, 2.0, 3.0, 2.25, 6.0, 4.0);
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            ShieldImpactPacket.write(buf, sent);
            assertEquals(ShieldImpactPacket.ENCODED_BYTES, buf.readableBytes());
            ShieldImpactPacket.Payload received = ShieldImpactPacket.read(buf);
            assertEquals(sent, received);
            assertEquals(colour, ShieldImpactAnchors.colour(received.colourWireId()));
        }
    }

    @Test
    @DisplayName("a colour id this client does not know draws the impact in the default colour, not nothing")
    void anUnknownColourFallsBackToTheDefault() {
        ShieldImpactPacket.Payload sent = new ShieldImpactPacket.Payload(
                5L, ShieldRegion.AFT.ordinal(), ShieldImpactSeverity.WEAK.ordinal(), false,
                ShieldPresentationTransition.IMPACT.ordinal(), 200, 1.0, 2.0, 3.0, 2.25, 6.0, 4.0);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        ShieldImpactPacket.write(buf, sent);
        ShieldImpactPacket.Payload received = ShieldImpactPacket.read(buf);
        assertEquals(200, received.colourWireId(), "the byte is read unsigned");
        assertEquals(ShieldColour.DEFAULT, ShieldImpactAnchors.colour(received.colourWireId()));
        assertEquals(ShieldColour.DEFAULT, ShieldImpactAnchors.colour(-1));
        assertTrue(ShieldImpactAnchors.rebuild(
                received.regionOrdinal(), received.localX(), received.localY(), received.localZ(),
                received.rippleRadiusCapMetres(), received.halfExtentU(), received.halfExtentV()).isPresent(),
                "the impact itself is still drawn");
    }

    @Test
    @DisplayName("ADR-0063, 2026-12-28: what struck and how much the face absorbed round-trip")
    void theSourceAndTheAbsorbedEnergyRoundTrip() {
        for (ShieldHitSource source : ShieldHitSource.values()) {
            ShieldImpactPacket.Payload sent = new ShieldImpactPacket.Payload(
                    5L, ShieldRegion.AFT.ordinal(), ShieldImpactSeverity.HEAVY.ordinal(), false,
                    ShieldPresentationTransition.IMPACT.ordinal(), ShieldColour.GREEN.wireId(), 1.0, 2.0, 3.0, 2.25,
                    6.0, 4.0, source.wireId(), 36_000.0);
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            ShieldImpactPacket.write(buf, sent);
            assertEquals(ShieldImpactPacket.ENCODED_BYTES, buf.readableBytes());
            ShieldImpactPacket.Payload received = ShieldImpactPacket.read(buf);
            assertEquals(0, buf.readableBytes());
            assertEquals(sent, received, "every game energy is an integer far inside a float's exact range");
            assertEquals(source, ShieldHitSource.fromWireId(received.sourceWireId()));
        }
    }

    @Test
    @DisplayName("an unknown source reads as OTHER and a broken energy as zero; the impact is still drawn")
    void anUnknownSourceAndABrokenEnergyAreReadLeniently() {
        for (float broken : new float[] {Float.NaN, Float.NEGATIVE_INFINITY, -12f, Float.POSITIVE_INFINITY}) {
            ShieldImpactPacket.Payload sent = new ShieldImpactPacket.Payload(
                    5L, ShieldRegion.AFT.ordinal(), ShieldImpactSeverity.WEAK.ordinal(), false,
                    ShieldPresentationTransition.IMPACT.ordinal(), 0, 1.0, 2.0, 3.0, 2.25, 6.0, 4.0);
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            ShieldImpactPacket.write(buf, sent);
            // Overwrite the trailing source byte and energy float as a newer or broken sender might.
            buf.setByte(ShieldImpactPacket.ENCODED_BYTES - 5, 0xF0);
            buf.setFloat(ShieldImpactPacket.ENCODED_BYTES - 4, broken);
            ShieldImpactPacket.Payload received = ShieldImpactPacket.read(buf);
            assertEquals(0xF0, received.sourceWireId(), "the byte is read unsigned");
            assertEquals(ShieldHitSource.OTHER, ShieldHitSource.fromWireId(received.sourceWireId()));
            assertEquals(0.0, received.absorbedEnergy(), "energy " + broken);
        }
    }

    @Test
    @DisplayName("a payload of any other length than the layout's is refused, short or long, and nothing is read")
    void aPayloadOfAnotherLengthIsRefused() {
        FriendlyByteBuf whole = new FriendlyByteBuf(Unpooled.buffer());
        ShieldImpactPacket.write(whole, payload(ShieldRegion.FORWARD));

        FriendlyByteBuf shorter = new FriendlyByteBuf(whole.copy(0, ShieldImpactPacket.ENCODED_BYTES - 5));
        assertThrows(IllegalArgumentException.class, () -> ShieldImpactPacket.read(shorter),
                "an older sender's 49-byte layout");
        assertEquals(0, shorter.readerIndex(), "refused before reading");

        FriendlyByteBuf longer = new FriendlyByteBuf(Unpooled.buffer());
        longer.writeBytes(whole.copy());
        longer.writeByte(7);
        assertThrows(IllegalArgumentException.class, () -> ShieldImpactPacket.read(longer),
                "a newer sender's longer layout");
        assertEquals(0, longer.readerIndex());

        assertEquals(981_733L, ShieldImpactPacket.read(whole).shipId(), "the layout's own length is read");
    }

    @Test
    @DisplayName("a payload built without a source names OTHER and no energy")
    void aPayloadWithoutASourceIsOtherAtZero() {
        ShieldImpactPacket.Payload transition = new ShieldImpactPacket.Payload(
                5L, ShieldRegion.AFT.ordinal(), ShieldImpactSeverity.NONE.ordinal(), false,
                ShieldPresentationTransition.RECOVERY.ordinal(), 0, 1.0, 2.0, 3.0, 2.25, 6.0, 4.0);
        assertEquals(ShieldHitSource.OTHER.wireId(), transition.sourceWireId());
        assertEquals(0.0, transition.absorbedEnergy());
    }

    @Test
    @DisplayName("the payload structurally cannot name a frequency, a bypass, a charge, or a ShipKey, and its "
            + "one energy is the absorbed energy")
    void payloadCannotCarryHiddenState() {
        for (RecordComponent component : ShieldImpactPacket.Payload.class.getRecordComponents()) {
            String name = component.getName().toLowerCase(Locale.ROOT);
            assertFalse(name.contains("frequency") && !name.contains("radius"),
                    "impact payload must not name a frequency: " + component.getName());
            assertFalse(name.contains("energy") && !name.equals("absorbedenergy"), component.getName());
            assertFalse(name.contains("bypass"), component.getName());
            assertFalse(name.contains("charge"), component.getName());
            assertFalse(name.contains("shipkey"), component.getName());
        }
    }
}
