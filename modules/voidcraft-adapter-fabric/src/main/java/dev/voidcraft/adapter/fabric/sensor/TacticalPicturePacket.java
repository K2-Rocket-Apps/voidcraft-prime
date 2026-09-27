package dev.voidcraft.adapter.fabric.sensor;

import dev.voidcraft.contract.sensor.TacticalPictureCodec;
import dev.voidcraft.contract.sensor.TacticalPictureProjection;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * Wire form of ADR-0065's bridge tactical picture: the engine id of the ship whose screens show it, and
 * either the picture or a clear.
 *
 * <p>A clear is sent once to a reader who has left the screens' range, so the client stops drawing a
 * picture the server has stopped sending.
 */
public final class TacticalPicturePacket {

    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "tactical_picture");

    /** The Science report's own ceiling plus the header. */
    public static final int MAX_ENCODED_BYTES = TacticalPictureCodec.MAXIMUM_PICTURE_BYTES + 64;

    private static final TacticalPictureCodec CODEC = new TacticalPictureCodec();

    private TacticalPicturePacket() {
    }

    /** One decoded packet: the ship, and its picture or nothing (a clear). */
    public record Decoded(long engineShipId, Optional<TacticalPictureProjection> picture) {

        public Decoded {
            Objects.requireNonNull(picture, "picture");
        }
    }

    /**
     * @param buf the buffer
     * @param engineShipId the engine id the receiving client holds for the ship
     * @param picture the picture, or empty to clear
     */
    public static void write(FriendlyByteBuf buf, long engineShipId, Optional<TacticalPictureProjection> picture) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(picture, "picture");
        buf.writeLong(engineShipId);
        buf.writeBoolean(picture.isPresent());
        if (picture.isPresent()) {
            byte[] encoded = CODEC.encode(picture.get());
            if (encoded.length > MAX_ENCODED_BYTES) {
                throw new IllegalArgumentException("tactical picture exceeds byte budget");
            }
            buf.writeByteArray(encoded);
        }
    }

    /**
     * @param buf the buffer
     * @return the decoded packet, revalidated by the contract's own rules
     */
    public static Decoded read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        long ship = buf.readLong();
        if (!buf.readBoolean()) {
            return new Decoded(ship, Optional.empty());
        }
        return new Decoded(ship, Optional.of(CODEC.decode(buf.readByteArray(MAX_ENCODED_BYTES))));
    }
}
