package dev.voidcraft.adapter.fabric.projectile;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * Nullstar wave progress: radius, break count and up to 64 sampled cell coords (ADR-0151).
 *
 * <p>Sampled cells ride as packed int triples (x,y,z); count is a unsigned byte (0..64).
 */
public final class NullstarWaveProgressPacket {

    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "nullstar_wave_progress");

    public static final int MAX_SAMPLES = 64;

    private NullstarWaveProgressPacket() {
    }

    /** Fixed prefix: key(8) + radius(4) + broken(4) + sampleCount(1) = 17, plus 12 bytes per sample. */
    public static int encodedBytes(Payload payload) {
        return 17 + payload.sampleCoords().size() * 4;
    }

    public static void write(FriendlyByteBuf buf, Payload payload) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(payload, "payload");
        List<Integer> coords = payload.sampleCoords();
        if (coords.size() % 3 != 0) {
            throw new IllegalArgumentException("sampleCoords must be x,y,z triples");
        }
        int samples = coords.size() / 3;
        if (samples > MAX_SAMPLES) {
            throw new IllegalArgumentException("at most " + MAX_SAMPLES + " samples");
        }
        buf.writeLong(payload.projectileVisualId());
        buf.writeInt(payload.radius());
        buf.writeInt(payload.brokenSinceLast());
        buf.writeByte(samples);
        for (int coord : coords) {
            buf.writeInt(coord);
        }
    }

    public static Payload read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        long id = buf.readLong();
        int radius = buf.readInt();
        int broken = buf.readInt();
        int samples = buf.readUnsignedByte();
        if (samples > MAX_SAMPLES) {
            throw new IllegalArgumentException("at most " + MAX_SAMPLES + " samples");
        }
        List<Integer> coords = new ArrayList<>(samples * 3);
        for (int i = 0; i < samples * 3; i++) {
            coords.add(buf.readInt());
        }
        return new Payload(id, radius, broken, List.copyOf(coords));
    }

    /**
     * @param projectileVisualId the round
     * @param radius cells reached
     * @param brokenSinceLast blocks broken since last progress
     * @param sampleCoords flattened x,y,z triples, at most {@link #MAX_SAMPLES} cells
     */
    public record Payload(long projectileVisualId, int radius, int brokenSinceLast, List<Integer> sampleCoords) {
        public Payload {
            sampleCoords = List.copyOf(sampleCoords);
        }
    }
}
