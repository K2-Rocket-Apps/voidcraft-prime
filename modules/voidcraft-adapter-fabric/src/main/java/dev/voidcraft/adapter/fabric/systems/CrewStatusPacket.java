package dev.voidcraft.adapter.fabric.systems;

import dev.voidcraft.contract.systems.CrewStatusCodec;
import dev.voidcraft.contract.systems.CrewStatusProjection;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * Bounded wire form of one ship's crew status for a crew member beside an occupied chair (ADR-0127 Amendment 3), or of
 * its removal. The shape is {@link ShipSystemsPacket}'s: the engine id the client holds for the ship, a present flag
 * that doubles as the removal form, then {@link CrewStatusCodec}'s own bytes, length-prefixed.
 */
public final class CrewStatusPacket {

    /** The play channel the crew status travels on. */
    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "crew_status");

    private static final CrewStatusCodec CODEC = new CrewStatusCodec();

    private CrewStatusPacket() {
    }

    /**
     * Encodes one status or one removal.
     *
     * @param buf the buffer
     * @param payload what to encode
     */
    public static void write(FriendlyByteBuf buf, Payload payload) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(payload, "payload");
        buf.writeLong(payload.shipId());
        buf.writeBoolean(payload.status().isPresent());
        if (payload.status().isPresent()) {
            buf.writeByteArray(CODEC.encode(payload.status().get()));
        }
    }

    /**
     * Decodes and revalidates the status the server built.
     *
     * @param buf the buffer
     * @return the payload
     */
    public static Payload read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        long shipId = buf.readLong();
        if (!buf.readBoolean()) {
            if (buf.isReadable()) {
                throw new IllegalArgumentException("crew status removal carries trailing bytes");
            }
            return new Payload(shipId, Optional.empty());
        }
        CrewStatusProjection status = CODEC.decode(buf.readByteArray(CrewStatusCodec.MAXIMUM_BYTES));
        if (buf.isReadable()) {
            throw new IllegalArgumentException("crew status packet carries trailing bytes");
        }
        return new Payload(shipId, Optional.of(status));
    }

    /**
     * One delivery: a status for a ship, or the removal of one.
     *
     * @param shipId the id the client holds for the ship
     * @param status the status, empty for a removal
     */
    public record Payload(long shipId, Optional<CrewStatusProjection> status) {

        public Payload {
            Objects.requireNonNull(status, "status");
        }
    }
}
