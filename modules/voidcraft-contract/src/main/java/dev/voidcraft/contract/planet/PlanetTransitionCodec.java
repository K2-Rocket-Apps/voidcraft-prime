package dev.voidcraft.contract.planet;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.planet.PlanetRegion;
import dev.voidcraft.model.planet.PlanetTransition;
import dev.voidcraft.model.planet.PlanetTransition.Intent;
import dev.voidcraft.model.planet.PlanetTransition.Phase;
import dev.voidcraft.model.planet.PlanetTransition.Progress;
import dev.voidcraft.model.planet.PlanetTransition.Refusal;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Issue #41, ADR-0170 D7: the versioned, strict wire form of one crew-facing planet transition progress record. It
 * names the body by its stable key and the stage by name; it carries no coordinate, dimension, ship identity or
 * other crew, so a record reaching the wrong player would disclose only that a crossing exists.
 */
public final class PlanetTransitionCodec {
    /** Version 2 (ADR-0181) appends the interception telemetry; version 1 records, which carry none, still decode. */
    public static final int VERSION = 2;
    static final int VERSION_1 = 1;
    public static final int MAX_KEY_PART = 64;
    /** Version, request, two key parts, five small enums or counts, the counters and the detail, framed. */
    public static final int MAX_BYTES = 1 + 8 + 2 * (2 + 3 * MAX_KEY_PART) + 5 + 4 + 4
            + 2 + 3 * Progress.MAX_DETAIL + 1 + 1 + 5 * 8;

    public byte[] encode(Progress progress) {
        Objects.requireNonNull(progress, "progress");
        var bytes = new ByteArrayOutputStream(64);
        try (var out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            out.writeLong(progress.request());
            text(out, progress.body().namespace(), MAX_KEY_PART);
            text(out, progress.body().path(), MAX_KEY_PART);
            out.writeByte(progress.intent().ordinal());
            out.writeByte(progress.phase().ordinal());
            out.writeByte(progress.refusal().ordinal());
            out.writeByte(progress.queuePosition());
            out.writeByte(progress.region().ordinal());
            out.writeInt(progress.done());
            out.writeInt(progress.total());
            text(out, progress.detail(), Progress.MAX_DETAIL);
            out.writeBoolean(progress.approach().isPresent());
            if (progress.approach().isPresent()) {
                PlanetTransition.Approach approach = progress.approach().orElseThrow();
                out.writeByte(approach.status().ordinal());
                out.writeDouble(approach.distanceMetres());
                out.writeDouble(approach.closingMetresPerSecond());
                out.writeDouble(approach.relativeSpeedMetresPerSecond());
                out.writeDouble(approach.etaSeconds());
                out.writeDouble(approach.accelerationMetresPerSecondSquared());
            }
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        byte[] encoded = bytes.toByteArray();
        if (encoded.length > MAX_BYTES) { throw new IllegalArgumentException("planet progress exceeds its budget"); }
        return encoded;
    }

    public Progress decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length > MAX_BYTES) { throw new IllegalArgumentException("planet progress exceeds its budget"); }
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int version = in.readUnsignedByte();
            if (version != VERSION && version != VERSION_1) {
                throw new IllegalArgumentException("unsupported planet progress version");
            }
            long request = in.readLong();
            CelestialKey body = new CelestialKey(text(in, MAX_KEY_PART), text(in, MAX_KEY_PART));
            Intent intent = of(Intent.values(), in.readUnsignedByte());
            Phase phase = of(Phase.values(), in.readUnsignedByte());
            Refusal refusal = of(Refusal.values(), in.readUnsignedByte());
            int queue = in.readUnsignedByte();
            PlanetRegion region = of(PlanetRegion.values(), in.readUnsignedByte());
            int done = in.readInt();
            int total = in.readInt();
            String detail = text(in, Progress.MAX_DETAIL);
            java.util.Optional<PlanetTransition.Approach> approach = java.util.Optional.empty();
            int present = version == VERSION ? in.readUnsignedByte() : 0;
            if (present > 1) { throw new IllegalArgumentException("invalid approach presence"); }
            if (present == 1) {
                approach = java.util.Optional.of(new PlanetTransition.Approach(
                        of(PlanetTransition.ApproachStatus.values(), in.readUnsignedByte()), in.readDouble(),
                        in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble()));
            }
            if (in.available() != 0) { throw new IllegalArgumentException("trailing planet progress bytes"); }
            if (queue > PlanetTransition.MAX_QUEUED) { throw new IllegalArgumentException("queue position too large"); }
            return new Progress(request, body, intent, phase, refusal, queue, done, total, region, detail, approach);
        } catch (IOException truncated) {
            throw new IllegalArgumentException("truncated planet progress", truncated);
        }
    }

    private static <E extends Enum<E>> E of(E[] values, int ordinal) {
        if (ordinal >= values.length) { throw new IllegalArgumentException("unknown enumeration value " + ordinal); }
        return values[ordinal];
    }

    private static void text(DataOutputStream out, String value, int maxChars) throws IOException {
        if (value.length() > maxChars) { throw new IllegalArgumentException("text exceeds " + maxChars); }
        byte[] utf8 = value.getBytes(StandardCharsets.UTF_8);
        out.writeShort(utf8.length);
        out.write(utf8);
    }

    private static String text(DataInputStream in, int maxChars) throws IOException {
        int length = in.readUnsignedShort();
        if (length > 3 * maxChars) { throw new IllegalArgumentException("text too long"); }
        byte[] utf8 = in.readNBytes(length);
        if (utf8.length != length) { throw new IOException("truncated text"); }
        String value;
        try {
            value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(utf8)).toString();
        } catch (CharacterCodingException malformed) {
            throw new IllegalArgumentException("malformed text", malformed);
        }
        if (value.length() > maxChars) { throw new IllegalArgumentException("text exceeds " + maxChars); }
        return value;
    }
}
