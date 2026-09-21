package dev.voidcraft.adapter.fabric.cascade;

import dev.voidcraft.adapter.fabric.atmosphere.DecompressionStatePacket;
import dev.voidcraft.adapter.fabric.bridge.BridgeReadoutPacket;
import dev.voidcraft.adapter.fabric.shield.ShieldImpactPacket;
import dev.voidcraft.contract.atmosphere.DecompressionShipProjection;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import io.netty.buffer.Unpooled;
import java.util.Objects;
import net.minecraft.network.FriendlyByteBuf;

/**
 * The wire, for a test that needs one on both sides of it.
 *
 * <p>This exists in the transport module rather than beside the cascade it serves because ADR-0002
 * forbids {@code voidcraft-bootstrap} the {@code net.minecraft.network} package outright: the one
 * module that can reach the domain must not also be able to speak the wire, which is what makes the
 * transport-to-domain prohibition mean anything. Issue #31's cascade wants real encoded bytes, so
 * the encoding lives here and hands back {@code byte[]} — a type the composition root may name.
 *
 * <p>It adds no format. Every method delegates to the shipped codec, so a field added to a packet
 * shows up in these byte counts without anything here changing.
 */
public final class CascadeWire {

    private CascadeWire() {
    }

    /**
     * Encodes one role-scoped decompression update.
     *
     * @param shipId the id the receiving client holds for the ship
     * @param projection the authoritative projection
     * @return the bytes a dedicated server would queue
     */
    public static byte[] encodeDecompression(long shipId, DecompressionShipProjection projection) {
        Objects.requireNonNull(projection, "projection");
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        DecompressionStatePacket.write(
                buf, DecompressionStatePacket.Payload.state(shipId, projection));
        return drain(buf);
    }

    /**
     * Encodes one entitlement removal.
     *
     * @param shipId the id the receiving client holds for the ship
     * @return the bytes a dedicated server would queue
     */
    public static byte[] encodeDecompressionClear(long shipId) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        DecompressionStatePacket.write(buf, DecompressionStatePacket.Payload.clear(shipId));
        return drain(buf);
    }

    /**
     * Decodes what a client received on the decompression channel.
     *
     * @param wire the queued bytes
     * @return the payload, revalidated against the same contract the server encoded
     */
    public static DecompressionStatePacket.Payload decodeDecompression(byte[] wire) {
        return DecompressionStatePacket.read(wrap(wire));
    }

    /**
     * Encodes one role-scoped bridge readout.
     *
     * @param shipId the id the receiving client holds for the ship
     * @param readout the authoritative readout
     * @return the bytes a dedicated server would queue
     */
    public static byte[] encodeBridgeReadout(long shipId, BridgeReadoutProjection readout) {
        Objects.requireNonNull(readout, "readout");
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        BridgeReadoutPacket.write(buf, BridgeReadoutPacket.Payload.readout(shipId, readout));
        return drain(buf);
    }

    /**
     * Encodes one bridge-readout entitlement removal.
     *
     * @param shipId the id the receiving client holds for the ship
     * @return the bytes a dedicated server would queue
     */
    public static byte[] encodeBridgeReadoutClear(long shipId) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        BridgeReadoutPacket.write(buf, BridgeReadoutPacket.Payload.clear(shipId));
        return drain(buf);
    }

    /**
     * Decodes what a client received on the bridge-readout channel.
     *
     * @param wire the queued bytes
     * @return the payload, revalidated against the same contract the server encoded
     */
    public static BridgeReadoutPacket.Payload decodeBridgeReadout(byte[] wire) {
        return BridgeReadoutPacket.read(wrap(wire));
    }

    /**
     * Encodes one committed shield impact.
     *
     * @param payload the mapping the shipped broadcast hook produced
     * @return the bytes a dedicated server would queue
     */
    public static byte[] encodeImpact(ShieldImpactPacket.Payload payload) {
        Objects.requireNonNull(payload, "payload");
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        ShieldImpactPacket.write(buf, payload);
        return drain(buf);
    }

    /**
     * Decodes what a client received on the impact channel.
     *
     * @param wire the queued bytes
     * @return the payload
     */
    public static ShieldImpactPacket.Payload decodeImpact(byte[] wire) {
        return ShieldImpactPacket.read(wrap(wire));
    }

    private static byte[] drain(FriendlyByteBuf buf) {
        byte[] wire = new byte[buf.readableBytes()];
        buf.getBytes(buf.readerIndex(), wire);
        return wire;
    }

    private static FriendlyByteBuf wrap(byte[] wire) {
        Objects.requireNonNull(wire, "wire");
        return new FriendlyByteBuf(Unpooled.wrappedBuffer(wire));
    }
}
