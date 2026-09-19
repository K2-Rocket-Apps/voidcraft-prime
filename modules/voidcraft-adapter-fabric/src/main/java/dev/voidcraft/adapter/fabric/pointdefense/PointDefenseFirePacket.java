package dev.voidcraft.adapter.fabric.pointdefense;

import dev.voidcraft.model.pointdefense.PointDefenseTracerStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * The wire form of every point-defense mount of one ship that fired in one tick, server to client.
 *
 * <p>An <b>event</b>, like {@code WeaponFirePacket} and {@code ShieldImpactPacket}: a shot is a
 * moment, so it is sent once, to the clients that could see it, and never coalesced into a state
 * stream. It is a <b>separate channel</b> from {@code WeaponFirePacket} on purpose — ADR-0043
 * records why — and the short version is that the shapes do not fit: that packet's kind byte indexes
 * the weapon-mount families and a point-defense mount is not one; its {@code hit} flag means "the
 * ray found a solid cell" and drives hull-impact sparks and sound, where nothing here is hulled; and
 * it carries one shot per packet, where an array's mounts fire in step and a header per mount is what
 * this channel is built not to pay.
 *
 * <p><b>Committed values only.</b> Each shot carries where the mount is, where the engaged round was
 * when it fired, and whether the server committed the shot as stopping it. A client never predicts
 * which mount engaged what. It carries no component key, no target identity, no heat, no power and no
 * lock quality, and no {@code ShipKey}: what rides is the Valkyrien Skies ship id a receiving client
 * already holds for every ship it is rendering, and geometry a player watching the exchange could
 * see for themselves.
 *
 * <p><b>The encoding is built for a hull whose model space is far from the origin.</b> Valkyrien
 * Skies places shipyard blocks at coordinates like {@code -28,669,955}, so a mount's cell is three
 * full ints and cannot be packed smaller. The <i>target</i> is what can be: it is within a mount's
 * engagement range of the mount, so it rides as an offset from the mount's cell centre in three
 * signed shorts at {@link #OFFSET_STEP_METRES}, a quarter of a metre — finer than a streak's aim
 * needs, and a form in which a non-finite value or {@code 1e30} is not representable at all.
 */
public final class PointDefenseFirePacket {

    /** The server-to-client channel one ship's volley rides. */
    public static final ResourceLocation CHANNEL =
            new ResourceLocation("voidcraft", "point_defense_fire");

    /** Ship id (8) plus the shot count (1). */
    public static final int HEADER_BYTES = 9;

    /**
     * The mount's cell as three ints (12), the target's offset as three signed shorts (6), and the
     * committed outcome's ordinal as one unsigned byte (1).
     */
    public static final int BYTES_PER_SHOT = 19;

    /**
     * What Minecraft's own custom-payload framing adds to every packet on this channel, in bytes:
     * the packet id as a one-byte {@code VarInt}, then the channel as a length-prefixed string whose
     * length is itself a one-byte {@code VarInt}.
     *
     * <p>Stated, and counted by the bandwidth measurement, because a per-observer budget is spent on
     * what the connection carries rather than on what {@link #write} produces. A test pins the
     * channel-name half against the real string encoding; the packet id is taken as one byte, and
     * Minecraft's outer frame-length prefix is not counted, as in ADR-0042's own figure.
     */
    public static final int WIRE_OVERHEAD_BYTES = 2 + CHANNEL.toString().length();

    /**
     * The most shots one packet carries. The same number the domain event and the client bound
     * themselves to, taken from the one place that states it.
     */
    public static final int MAX_SHOTS = PointDefenseTracerStyle.MAX_SHOTS_PER_VOLLEY;

    /** The largest body this channel can produce, in bytes. */
    public static final int MAX_ENCODED_BYTES = HEADER_BYTES + MAX_SHOTS * BYTES_PER_SHOT;

    /** The wire's resolution on a target offset, in metres. */
    public static final double OFFSET_STEP_METRES = 0.25;

    /** The largest offset on any axis the wire can carry, in metres. */
    public static final double MAX_OFFSET_METRES = Short.MAX_VALUE * OFFSET_STEP_METRES;

    private PointDefenseFirePacket() {
    }

    /**
     * The exact encoded body size of a volley with this many shots.
     *
     * @param shotCount how many shots the payload carries
     * @return the encoded size in bytes, excluding {@link #WIRE_OVERHEAD_BYTES}
     */
    public static int encodedBytes(int shotCount) {
        if (shotCount < 0) {
            throw new IllegalArgumentException("shotCount must not be negative, got " + shotCount);
        }
        return HEADER_BYTES + shotCount * BYTES_PER_SHOT;
    }

    /**
     * What one volley with this many shots costs the connection, framing included.
     *
     * @param shotCount how many shots the payload carries
     * @return the on-the-wire size in bytes
     */
    public static int wireBytes(int shotCount) {
        return encodedBytes(shotCount) + WIRE_OVERHEAD_BYTES;
    }

    /**
     * Writes one ship's volley.
     *
     * @param buf the buffer
     * @param payload the volley
     */
    public static void write(FriendlyByteBuf buf, Payload payload) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(payload, "payload");
        buf.writeLong(payload.shipId());
        buf.writeByte(payload.shots().size());
        for (Shot shot : payload.shots()) {
            buf.writeInt(shot.cellX());
            buf.writeInt(shot.cellY());
            buf.writeInt(shot.cellZ());
            buf.writeShort(quantize(shot.offsetX()));
            buf.writeShort(quantize(shot.offsetY()));
            buf.writeShort(quantize(shot.offsetZ()));
            buf.writeByte(shot.outcomeOrdinal());
        }
    }

    /**
     * Reads one ship's volley.
     *
     * <p>Defensive throughout, because this runs on the network thread: a buffer too short to hold
     * even the header, a count past the cap, and a truncated shot are each dropped rather than
     * thrown, and any trailing bytes are drained so a malformed payload cannot be misread as the
     * next one. An outcome ordinal this build has never heard of is <em>not</em> judged here — it
     * is carried through, and the client that owns the enum decides that it names nothing it can
     * draw — exactly as {@code ProjectileEventPacket} treats a munition ordinal.
     *
     * @param buf the buffer
     * @return the volley, with any unreadable shot omitted; a payload too short to identify a ship
     *     decodes as an empty volley for ship {@code 0}, which no client is drawing
     */
    public static Payload read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        if (buf.readableBytes() < HEADER_BYTES) {
            buf.skipBytes(buf.readableBytes());
            return new Payload(0L, List.of());
        }
        long shipId = buf.readLong();
        int declared = buf.readUnsignedByte();
        int readable = Math.min(declared, MAX_SHOTS);
        List<Shot> shots = new ArrayList<>(readable);
        for (int index = 0; index < readable && buf.readableBytes() >= BYTES_PER_SHOT; index++) {
            int cellX = buf.readInt();
            int cellY = buf.readInt();
            int cellZ = buf.readInt();
            double offsetX = dequantize(buf.readShort());
            double offsetY = dequantize(buf.readShort());
            double offsetZ = dequantize(buf.readShort());
            int outcome = buf.readUnsignedByte();
            shots.add(new Shot(cellX, cellY, cellZ, offsetX, offsetY, offsetZ, outcome));
        }
        buf.skipBytes(buf.readableBytes());
        return new Payload(shipId, shots);
    }

    private static int quantize(double metres) {
        long steps = Math.round(metres / OFFSET_STEP_METRES);
        // Shot refuses an offset this far out, so reaching the clamp means a caller built one
        // another way. Clamping keeps the encoder total rather than throwing on the server thread.
        return (int) Math.max(-Short.MAX_VALUE, Math.min(Short.MAX_VALUE, steps));
    }

    /**
     * One axis of a decoded offset. {@link Short#MIN_VALUE} is the one step a {@code short} can hold
     * that {@link #MAX_OFFSET_METRES} cannot, since the range is symmetric and a short's is not, so
     * it is clamped to the step above it. The encoder never produces it; a corrupt payload would.
     */
    private static double dequantize(short steps) {
        return Math.max(-Short.MAX_VALUE, steps) * OFFSET_STEP_METRES;
    }

    /**
     * One mount's committed shot on the wire.
     *
     * @param cellX the mount's model-space cell, x; the shot is fired from the cell's centre
     * @param cellY the mount's model-space cell, y
     * @param cellZ the mount's model-space cell, z
     * @param offsetX where the engaged round was, relative to the cell centre, ship axes, x
     * @param offsetY the same, y
     * @param offsetZ the same, z
     * @param outcomeOrdinal the committed {@code InterceptOutcome}'s ordinal, an unsigned byte; one a
     *     client does not recognise names no outcome it can draw and is dropped, never thrown
     */
    public record Shot(
            int cellX, int cellY, int cellZ, double offsetX, double offsetY, double offsetZ,
            int outcomeOrdinal) {

        public Shot {
            requireWithinWire(offsetX, "offsetX");
            requireWithinWire(offsetY, "offsetY");
            requireWithinWire(offsetZ, "offsetZ");
            if (outcomeOrdinal < 0 || outcomeOrdinal > 255) {
                throw new IllegalArgumentException(
                        "outcomeOrdinal must fit an unsigned byte, got " + outcomeOrdinal);
            }
        }

        private static void requireWithinWire(double metres, String name) {
            if (!Double.isFinite(metres) || Math.abs(metres) > MAX_OFFSET_METRES) {
                throw new IllegalArgumentException(
                        name + " must be finite and within " + MAX_OFFSET_METRES + " m, got " + metres);
            }
        }
    }

    /**
     * One ship's point-defense volley on the wire.
     *
     * @param shipId the Valkyrien Skies id of the firing ship
     * @param shots the mounts that fired, never more than {@link #MAX_SHOTS}
     */
    public record Payload(long shipId, List<Shot> shots) {

        public Payload {
            Objects.requireNonNull(shots, "shots");
            if (shots.size() > MAX_SHOTS) {
                throw new IllegalArgumentException(
                        "a payload may carry at most " + MAX_SHOTS + " shots, got " + shots.size());
            }
            shots = List.copyOf(shots);
        }
    }
}
