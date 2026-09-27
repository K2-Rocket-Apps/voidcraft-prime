package dev.voidcraft.adapter.fabric.systems;

import dev.voidcraft.contract.systems.ShipSystemsCodec;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * Bounded wire form of one Captain seat's whole-ship systems display for one ship, or of its
 * removal.
 *
 * <p>The shape follows {@code TacticalReadinessPacket}: the engine id the client holds for the ship,
 * a present flag that doubles as the entitlement-removal form, and then the projection as
 * {@link ShipSystemsCodec}'s own bytes, length-prefixed, because the contract module owns this
 * format and is where its malformed-payload behaviour is tested. No version travels here beyond the
 * codec's own byte: the channel is reliable and ordered, and every delivery is a whole projection
 * rather than a delta.
 */
public final class ShipSystemsPacket {

    /** The play channel this projection travels on. */
    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "ship_systems");

    /**
     * The largest encoded projection this channel carries.
     *
     * <p>Every list at its ceiling with the longest type ids the projection admits encodes to under
     * 7.5 KiB ({@code ShipSystemsCodecTest} measures it); a real frigate encodes to a fraction of
     * that. It is half of ADR-0003's smallest 16 KiB per-observer tick ceiling, and the coordinator
     * holds it back on a tick the same seat was sent a Science report or a bridge readout, so it is
     * never the packet that breaks that ceiling.
     */
    public static final int MAX_ENCODED_BYTES = 8 * 1024;

    private static final ShipSystemsCodec CODEC = new ShipSystemsCodec();

    private ShipSystemsPacket() {
    }

    /**
     * Encodes one projection or one removal.
     *
     * @param buf the buffer
     * @param payload what to encode
     */
    public static void write(FriendlyByteBuf buf, Payload payload) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(payload, "payload");
        buf.writeLong(payload.shipId());
        buf.writeBoolean(payload.projection().isPresent());
        if (payload.projection().isEmpty()) {
            return;
        }
        byte[] encoded = CODEC.encode(payload.projection().get());
        if (encoded.length > MAX_ENCODED_BYTES) {
            throw new IllegalArgumentException("ship systems projection exceeds byte budget");
        }
        buf.writeByteArray(encoded);
    }

    /**
     * Decodes and revalidates the projection the server built.
     *
     * @param buf the buffer
     * @return the payload
     */
    public static Payload read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        long shipId = buf.readLong();
        if (!buf.readBoolean()) {
            if (buf.isReadable()) {
                throw new IllegalArgumentException("ship systems removal carries trailing bytes");
            }
            return Payload.clear(shipId);
        }
        ShipSystemsProjection projection = CODEC.decode(buf.readByteArray(MAX_ENCODED_BYTES));
        if (buf.isReadable()) {
            throw new IllegalArgumentException("ship systems packet carries trailing bytes");
        }
        return Payload.projection(shipId, projection);
    }

    /**
     * One delivery: a projection for a ship, or the removal of one.
     *
     * @param shipId the id the client holds for the ship
     * @param projection the projection, empty for a removal
     */
    public record Payload(long shipId, Optional<ShipSystemsProjection> projection) {

        public Payload {
            Objects.requireNonNull(projection, "projection");
        }

        /**
         * @param shipId the id the client holds for the ship
         * @param projection the projection
         * @return a projection delivery
         */
        public static Payload projection(long shipId, ShipSystemsProjection projection) {
            return new Payload(shipId, Optional.of(Objects.requireNonNull(projection, "projection")));
        }

        /**
         * @param shipId the id the client holds for the ship
         * @return an entitlement removal
         */
        public static Payload clear(long shipId) {
            return new Payload(shipId, Optional.empty());
        }
    }
}
