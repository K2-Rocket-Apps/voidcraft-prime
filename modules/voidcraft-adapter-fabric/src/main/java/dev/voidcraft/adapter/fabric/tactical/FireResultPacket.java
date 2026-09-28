package dev.voidcraft.adapter.fabric.tactical;

import dev.voidcraft.contract.tactical.FireResultCodec;
import dev.voidcraft.contract.tactical.FireResultProjection;
import dev.voidcraft.model.firecontrol.WeaponBank;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * Bounded wire form of one Tactical seat's fire results for one ship, or of their removal
 * (ADR-0067).
 *
 * <p>The shape is {@link TacticalReadinessPacket}'s: the engine id the client holds for the ship, a
 * present flag that doubles as the removal form, then {@link FireResultCodec}'s own bytes,
 * length-prefixed, because the contract module owns the format and is where malformed input is
 * tested.
 */
public final class FireResultPacket {

    /** The play channel fire results travel on. */
    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "fire_result");

    /**
     * The largest encoded projection this channel carries: the version, the count, every result at
     * its fixed width, and a salvo naming all 24 banks (Issue #272, ADR-0071). Four results are 165
     * bytes; the widest salvo adds 278, 443 in all.
     */
    public static final int MAX_ENCODED_BYTES =
            4 + 1 + FireResultProjection.MAXIMUM_RESULTS * FireResultCodec.RESULT_BYTES
                    + 1 + FireResultCodec.SALVO_HEADER_BYTES
                    + WeaponBank.COUNT * FireResultCodec.SALVO_ROW_BYTES;

    private static final FireResultCodec CODEC = new FireResultCodec();

    private FireResultPacket() {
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
        buf.writeBoolean(payload.results().isPresent());
        if (payload.results().isEmpty()) {
            return;
        }
        byte[] encoded = CODEC.encode(payload.results().get());
        if (encoded.length > MAX_ENCODED_BYTES) {
            throw new IllegalArgumentException("fire results exceed byte budget");
        }
        buf.writeByteArray(encoded);
    }

    /**
     * Decodes and revalidates what the server sent.
     *
     * @param buf the buffer
     * @return the payload
     */
    public static Payload read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        long shipId = buf.readLong();
        if (!buf.readBoolean()) {
            if (buf.isReadable()) {
                throw new IllegalArgumentException("fire result removal carries trailing bytes");
            }
            return Payload.clear(shipId);
        }
        FireResultProjection results = CODEC.decode(buf.readByteArray(MAX_ENCODED_BYTES));
        if (buf.isReadable()) {
            throw new IllegalArgumentException("fire result packet carries trailing bytes");
        }
        return Payload.results(shipId, results);
    }

    /**
     * One delivery: a seat's results for a ship, or their removal.
     *
     * @param shipId the id the client holds for the ship
     * @param results the results, empty for a removal
     */
    public record Payload(long shipId, Optional<FireResultProjection> results) {

        public Payload {
            Objects.requireNonNull(results, "results");
        }

        /**
         * @param shipId the id the client holds for the ship
         * @param results the results
         * @return a delivery
         */
        public static Payload results(long shipId, FireResultProjection results) {
            return new Payload(shipId, Optional.of(Objects.requireNonNull(results, "results")));
        }

        /**
         * @param shipId the id the client holds for the ship
         * @return a removal
         */
        public static Payload clear(long shipId) {
            return new Payload(shipId, Optional.empty());
        }
    }
}
