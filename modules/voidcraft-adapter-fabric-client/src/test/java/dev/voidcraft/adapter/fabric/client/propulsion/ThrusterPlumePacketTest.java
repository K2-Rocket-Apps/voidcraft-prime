package dev.voidcraft.adapter.fabric.client.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.propulsion.ThrusterPlumePacket;
import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.propulsion.ThrusterPlumeStyle;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ThrusterPlumePacketTest {

    @Test
    void legacyAndExplicitOriginPeersUseDisjointNegotiatedChannels() {
        var legacy = new net.minecraft.resources.ResourceLocation("voidcraft", "thruster_plumes");
        var modern = new net.minecraft.resources.ResourceLocation("voidcraft", "thruster_v2");
        assertEquals(modern, ThrusterPlumePacket.CHANNEL);
        assertTrue(!java.util.Set.of(legacy).contains(ThrusterPlumePacket.CHANNEL),
                "the broadcaster must not send the new layout to a legacy-only receiver");
        assertTrue(!java.util.Set.of(ThrusterPlumePacket.CHANNEL).contains(legacy),
                "new clients must not register the legacy unversioned layout");
        assertEquals(2, ThrusterPlumePacket.VERSION);
    }

    @Test
    void unversionedTrafficAndTheEarlierOriginVersionAreRefusedAndDrained() {
        FriendlyByteBuf legacy = buffer();
        legacy.writeLong(42).writeByte(2).writeZero(22);
        assertEquals(0, ThrusterPlumePacket.read(legacy).shipId());
        assertEquals(0, legacy.readableBytes());
        FriendlyByteBuf earlier = buffer();
        earlier.writeByte(1).writeLong(42).writeZero(ThrusterPlumePacket.HEADER_BYTES - 9);
        assertEquals(0, ThrusterPlumePacket.read(earlier).shipId());
        assertEquals(0, earlier.readableBytes());
    }

    private static FriendlyByteBuf buffer() {
        return new FriendlyByteBuf(Unpooled.buffer());
    }

    @Test
    void theLargeExplicitPublicationAnchorSurvivesTheVersionedWire() {
        ModelPoint anchor = new ModelPoint(-28700000.25, 128.25, 12300000.25);
        var sent = new ThrusterPlumePacket.Payload(5L, anchor,
                List.of(plume(2.25, ActuatorClass.MAIN_ENGINE, 1, false)));
        FriendlyByteBuf buf = buffer();
        ThrusterPlumePacket.write(buf, sent);
        assertEquals(20 + ThrusterPlumePacket.BYTES_PER_PLUME, buf.readableBytes());
        var received = ThrusterPlumePacket.read(buf);
        assertEquals(anchor, received.modelAnchor());
        assertEquals(sent, received);
    }

    private static ActuatorPlumeSample plume(
            double x, ActuatorClass actuatorClass, double magnitude, boolean impaired) {
        return ActuatorPlumeSample.of(
                new ModelPoint(x, 1.5, -8.25), new ModelVector(0.0, 0.0, 1.0), actuatorClass,
                magnitude, impaired);
    }

    @Test
    @DisplayName("a set survives the wire: position, direction, family, magnitude, impaired bit")
    void roundTripPreservesEveryField() {
        ThrusterPlumePacket.Payload sent = new ThrusterPlumePacket.Payload(
                4_812L,
                List.of(
                        plume(2.0, ActuatorClass.MAIN_ENGINE, 1.0, false),
                        plume(-2.0, ActuatorClass.MANEUVERING_THRUSTER, 0.4, true)));

        FriendlyByteBuf buf = buffer();
        ThrusterPlumePacket.write(buf, sent);
        ThrusterPlumePacket.Payload received = ThrusterPlumePacket.read(buf);

        assertEquals(4_812L, received.shipId());
        assertEquals(2, received.plumes().size());
        ActuatorPlumeSample engine = received.plumes().get(0);
        assertEquals(2.0, engine.position().x(), 0.0);
        assertEquals(1.5, engine.position().y(), 0.0);
        assertEquals(-8.25, engine.position().z(), 0.0);
        assertEquals(1.0, engine.thrustDirection().z(), 1e-6);
        assertEquals(ActuatorClass.MAIN_ENGINE, engine.actuatorClass());
        assertEquals(1.0, engine.magnitude(), 1e-6);
        assertTrue(!engine.impaired());
        ActuatorPlumeSample thruster = received.plumes().get(1);
        assertEquals(ActuatorClass.MANEUVERING_THRUSTER, thruster.actuatorClass());
        assertEquals(0.4, thruster.magnitude(), 1.0 / ActuatorPlumeSample.MAGNITUDE_STEPS);
        assertTrue(thruster.impaired());
    }

    @Test
    @DisplayName("an empty set is a legitimate payload: it is how a burn is cut")
    void emptySetRoundTrips() {
        FriendlyByteBuf buf = buffer();
        ThrusterPlumePacket.write(buf, new ThrusterPlumePacket.Payload(9L, List.of()));

        assertEquals(ThrusterPlumePacket.HEADER_BYTES, buf.readableBytes());

        ThrusterPlumePacket.Payload received = ThrusterPlumePacket.read(buf);

        assertEquals(9L, received.shipId());
        assertTrue(received.plumes().isEmpty());
    }

    @Test
    @DisplayName("the documented encoded size is the size the encoder actually produces")
    void encodedSizeMatchesTheEncoder() {
        for (int count = 0; count <= ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP; count++) {
            List<ActuatorPlumeSample> plumes = new ArrayList<>();
            for (int index = 0; index < count; index++) {
                plumes.add(plume(index, ActuatorClass.MAIN_ENGINE, 0.5, false));
            }
            FriendlyByteBuf buf = buffer();
            ThrusterPlumePacket.write(buf, new ThrusterPlumePacket.Payload(1L, plumes));

            assertEquals(
                    ThrusterPlumePacket.encodedBytes(count), buf.readableBytes(),
                    "a payload of " + count + " plumes");
        }
    }

    @Test
    @DisplayName("the worst case on this channel is the per-ship cap, and it is what is documented")
    void worstCaseIsTheDocumentedOne() {
        assertEquals(
                ThrusterPlumePacket.encodedBytes(ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP),
                ThrusterPlumePacket.MAX_ENCODED_BYTES);
        assertEquals(152, ThrusterPlumePacket.MAX_ENCODED_BYTES);
        assertEquals(
                ThrusterPlumePacket.MAX_ENCODED_BYTES + ThrusterPlumePacket.WIRE_OVERHEAD_BYTES,
                ThrusterPlumePacket.wireBytes(ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP));
    }

    @Test
    @DisplayName("the framing the budget is spent on is the channel's own, counted exactly")
    void wireOverheadIsTheChannelsOwnFraming() {
        // The packet id as a VarInt plus the channel identifier as a length-prefixed string. This
        // is what a per-observer budget actually pays for, over and above the body.
        int identifier = ThrusterPlumePacket.CHANNEL.toString().length();
        assertEquals(21, identifier);
        assertEquals(1 + 1 + identifier, ThrusterPlumePacket.WIRE_OVERHEAD_BYTES);
    }

    @Test
    @DisplayName("a position survives the wire exactly, because the wire holds quarter-blocks")
    void positionsRoundTripExactly() {
        List<ActuatorPlumeSample> plumes = List.of(
                plume(-12.75, ActuatorClass.MAIN_ENGINE, 0.5, false),
                plume(31.25, ActuatorClass.MANEUVERING_THRUSTER, 0.5, false));

        FriendlyByteBuf buf = buffer();
        ThrusterPlumePacket.write(buf, new ThrusterPlumePacket.Payload(3L, plumes));
        ThrusterPlumePacket.Payload received = ThrusterPlumePacket.read(buf);

        assertEquals(-12.75, received.plumes().get(0).position().x(), 0.0);
        assertEquals(31.25, received.plumes().get(1).position().x(), 0.0);
    }

    @Test
    @DisplayName("no decoded position can be an infinity, a NaN, or outside the contract's range")
    void everyDecodedPositionIsDrawable() {
        FriendlyByteBuf buf = buffer();
        writeHeader(buf, 5L, 2);
        writeExtremePlume(buf, Short.MAX_VALUE);
        writeExtremePlume(buf, Short.MIN_VALUE);

        ThrusterPlumePacket.Payload received = ThrusterPlumePacket.read(buf);

        assertEquals(2, received.plumes().size());
        for (ActuatorPlumeSample plume : received.plumes()) {
            assertTrue(ActuatorPlumeSample.withinWireRange(plume.position()));
            assertTrue(Double.isFinite(plume.position().x()));
            assertTrue(Double.isFinite(plume.position().y()));
            assertTrue(Double.isFinite(plume.position().z()));
        }
    }

    @Test
    @DisplayName("a payload too short to name a ship decodes as nothing rather than throwing")
    void aTruncatedHeaderIsSurvivable() {
        FriendlyByteBuf buf = buffer();
        buf.writeInt(7);

        ThrusterPlumePacket.Payload received = ThrusterPlumePacket.read(buf);

        assertEquals(0L, received.shipId());
        assertTrue(received.plumes().isEmpty());
        assertEquals(0, buf.readableBytes());
    }

    @Test
    @DisplayName("a payload over the per-ship cap is refused before it can reach the wire")
    void overCapPayloadIsRefused() {
        List<ActuatorPlumeSample> tooMany = new ArrayList<>();
        for (int index = 0; index <= ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP; index++) {
            tooMany.add(plume(index, ActuatorClass.MAIN_ENGINE, 0.5, false));
        }

        assertThrows(
                IllegalArgumentException.class,
                () -> new ThrusterPlumePacket.Payload(1L, tooMany));
    }

    @Test
    @DisplayName("a count past the cap is clamped rather than read, and the buffer is drained")
    void overCapCountIsClamped() {
        FriendlyByteBuf buf = buffer();
        writeHeader(buf, 5L, 255);
        for (int index = 0; index < ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP + 4; index++) {
            writeRawPlume(buf, ActuatorClass.MAIN_ENGINE.ordinal());
        }

        ThrusterPlumePacket.Payload received = ThrusterPlumePacket.read(buf);

        assertEquals(ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP, received.plumes().size());
        assertEquals(0, buf.readableBytes(), "a malformed payload does not leave trailing bytes");
    }

    @Test
    @DisplayName("a truncated payload yields what was readable instead of throwing on the netty thread")
    void truncatedPayloadIsSurvivable() {
        FriendlyByteBuf buf = buffer();
        writeHeader(buf, 5L, 3);
        writeRawPlume(buf, ActuatorClass.MAIN_ENGINE.ordinal());
        buf.writeByte(1);
        buf.writeByte(2);
        buf.writeByte(3);

        ThrusterPlumePacket.Payload received = ThrusterPlumePacket.read(buf);

        assertEquals(1, received.plumes().size());
        assertEquals(0, buf.readableBytes());
    }

    @Test
    @DisplayName("an actuator family this build has never heard of is dropped, not drawn")
    void unknownActuatorClassIsDropped() {
        FriendlyByteBuf buf = buffer();
        writeHeader(buf, 5L, 2);
        writeRawPlume(buf, 7);
        writeRawPlume(buf, ActuatorClass.MAIN_ENGINE.ordinal());

        ThrusterPlumePacket.Payload received = ThrusterPlumePacket.read(buf);

        assertEquals(1, received.plumes().size());
        assertEquals(ActuatorClass.MAIN_ENGINE, received.plumes().get(0).actuatorClass());
    }

    @Test
    @DisplayName("a direction that quantised to nothing is dropped rather than normalised to noise")
    void zeroDirectionIsDropped() {
        FriendlyByteBuf buf = buffer();
        writeHeader(buf, 5L, 1);
        buf.writeShort(0);
        buf.writeShort(0);
        buf.writeShort(0);
        buf.writeByte(0);
        buf.writeByte(0);
        buf.writeByte(0);
        buf.writeByte(ActuatorClass.MAIN_ENGINE.ordinal() << 1);
        buf.writeByte(200);

        assertTrue(ThrusterPlumePacket.read(buf).plumes().isEmpty());
    }

    private static void writeRawPlume(FriendlyByteBuf buf, int classOrdinal) {
        buf.writeShort(4);
        buf.writeShort(8);
        buf.writeShort(12);
        buf.writeByte(0);
        buf.writeByte(0);
        buf.writeByte(127);
        buf.writeByte(classOrdinal << 1);
        buf.writeByte(128);
    }

    private static void writeHeader(FriendlyByteBuf buf, long ship, int count) {
        buf.writeByte(ThrusterPlumePacket.VERSION);
        buf.writeLong(ship);
        buf.writeInt(0);
        buf.writeShort(0);
        buf.writeInt(0);
        buf.writeByte(count);
    }

    @Test
    void unknownVersionAndUnboundedOrNonfiniteAnchorsAreDrainedAndNeverDrawn() {
        for (int invalid : new int[] {Integer.MAX_VALUE, Integer.MIN_VALUE, 120000001, -120000001}) {
            FriendlyByteBuf buf = buffer();
            buf.writeByte(ThrusterPlumePacket.VERSION);
            buf.writeLong(5);
            buf.writeInt(invalid);
            buf.writeShort(0);
            buf.writeInt(0);
            buf.writeByte(1);
            writeRawPlume(buf, ActuatorClass.MAIN_ENGINE.ordinal());
            assertTrue(ThrusterPlumePacket.read(buf).plumes().isEmpty());
            assertEquals(0, buf.readableBytes());
        }
        FriendlyByteBuf unknown = buffer();
        writeHeader(unknown, 5, 1);
        unknown.setByte(0, ThrusterPlumePacket.VERSION + 1);
        writeRawPlume(unknown, ActuatorClass.MAIN_ENGINE.ordinal());
        assertTrue(ThrusterPlumePacket.read(unknown).plumes().isEmpty());
        assertEquals(0, unknown.readableBytes());
        assertThrows(IllegalArgumentException.class, () -> new ThrusterPlumePacket.Payload(5,
                new ModelPoint(30000001, 0, 0), List.of()));
        assertThrows(IllegalArgumentException.class, () -> new ThrusterPlumePacket.Payload(5,
                new ModelPoint(0.1, 0, 0), List.of()));
        assertThrows(IllegalArgumentException.class, () -> new ModelPoint(Double.NaN, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new ModelPoint(Double.POSITIVE_INFINITY, 0, 0));
    }

    private static void writeExtremePlume(FriendlyByteBuf buf, int steps) {
        buf.writeShort(steps);
        buf.writeShort(steps);
        buf.writeShort(steps);
        buf.writeByte(0);
        buf.writeByte(0);
        buf.writeByte(127);
        buf.writeByte(ActuatorClass.MAIN_ENGINE.ordinal() << 1);
        buf.writeByte(255);
    }
}
