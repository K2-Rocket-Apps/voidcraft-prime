package dev.voidcraft.adapter.fabric.tactical;

import dev.voidcraft.contract.tactical.TacticalReadinessCodec;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * Bounded wire form of one Tactical seat's armament report for one ship, or of its removal.
 *
 * <p>The shape follows {@code BridgeReadoutPacket}: the engine id the client holds for the ship,
 * a present flag that doubles as the entitlement-removal form, and then — unlike that packet — the
 * report as {@link TacticalReadinessCodec}'s own bytes, length-prefixed, because the contract module
 * owns this format and is where its malformed-payload behaviour is tested. No version travels: the
 * channel is reliable and ordered, and every delivery is a whole report rather than a delta.
 */
public final class TacticalReadinessPacket {

    /** The play channel this report travels on. */
    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "tactical_readiness");

    /**
     * The largest encoded report this channel carries.
     *
     * <p>A full complement — every list at its ceiling, every launcher with a magazine — encodes to
     * well under one kilobyte; this is headroom, and it is far below ADR-0003's smallest 16 KiB
     * per-observer tick ceiling, so this channel can never be the one that breaks it.
     */
    public static final int MAX_ENCODED_BYTES = 2 * 1024;

    private static final TacticalReadinessCodec CODEC = new TacticalReadinessCodec();

    private TacticalReadinessPacket() {
    }

    /**
     * Encodes one report or one removal.
     *
     * @param buf the buffer
     * @param payload what to encode
     */
    public static void write(FriendlyByteBuf buf, Payload payload) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(payload, "payload");
        buf.writeLong(payload.shipId());
        buf.writeBoolean(payload.report().isPresent());
        if (payload.report().isEmpty()) {
            return;
        }
        byte[] encoded = CODEC.encode(payload.report().get());
        if (encoded.length > MAX_ENCODED_BYTES) {
            throw new IllegalArgumentException("tactical readiness exceeds byte budget");
        }
        buf.writeByteArray(encoded);
    }

    /**
     * Decodes and revalidates the report the server projected.
     *
     * @param buf the buffer
     * @return the payload
     */
    public static Payload read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        long shipId = buf.readLong();
        if (!buf.readBoolean()) {
            if (buf.isReadable()) {
                throw new IllegalArgumentException("tactical readiness removal carries trailing bytes");
            }
            return Payload.clear(shipId);
        }
        TacticalReadinessProjection report = CODEC.decode(buf.readByteArray(MAX_ENCODED_BYTES));
        if (buf.isReadable()) {
            throw new IllegalArgumentException("tactical readiness packet carries trailing bytes");
        }
        return Payload.report(shipId, report);
    }

    /**
     * One delivery: a report for a ship, or the removal of one.
     *
     * @param shipId the id the client holds for the ship
     * @param report the report, empty for a removal
     */
    public record Payload(long shipId, Optional<TacticalReadinessProjection> report) {

        public Payload {
            Objects.requireNonNull(report, "report");
        }

        /**
         * @param shipId the id the client holds for the ship
         * @param report the report
         * @return a report delivery
         */
        public static Payload report(long shipId, TacticalReadinessProjection report) {
            return new Payload(shipId, Optional.of(Objects.requireNonNull(report, "report")));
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
