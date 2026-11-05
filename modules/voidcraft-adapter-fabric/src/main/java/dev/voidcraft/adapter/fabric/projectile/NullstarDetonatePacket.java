package dev.voidcraft.adapter.fabric.projectile;

import java.util.Objects;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * Nullstar detonation flash: key, grade, world point and forward, server to client (ADR-0151).
 */
public final class NullstarDetonatePacket {

    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "nullstar_detonate");

    /** key(8) + grade(1) + point(24) + forward(24) = 57. */
    public static final int ENCODED_BYTES = 57;

    private NullstarDetonatePacket() {
    }

    public static void write(FriendlyByteBuf buf, Payload payload) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(payload, "payload");
        buf.writeLong(payload.projectileVisualId());
        buf.writeByte(payload.gradeWireCode());
        buf.writeDouble(payload.worldX());
        buf.writeDouble(payload.worldY());
        buf.writeDouble(payload.worldZ());
        buf.writeDouble(payload.forwardX());
        buf.writeDouble(payload.forwardY());
        buf.writeDouble(payload.forwardZ());
    }

    public static Payload read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        return new Payload(
                buf.readLong(),
                buf.readByte(),
                buf.readDouble(),
                buf.readDouble(),
                buf.readDouble(),
                buf.readDouble(),
                buf.readDouble(),
                buf.readDouble());
    }

    /**
     * @param projectileVisualId the round's {@code ProjectileKey} value
     * @param gradeWireCode {@code ComponentGrade.wireCode()}
     * @param worldX impact x
     * @param worldY impact y
     * @param worldZ impact z
     * @param forwardX unit forward x
     * @param forwardY unit forward y
     * @param forwardZ unit forward z
     */
    public record Payload(
            long projectileVisualId,
            byte gradeWireCode,
            double worldX,
            double worldY,
            double worldZ,
            double forwardX,
            double forwardY,
            double forwardZ) {
    }
}
