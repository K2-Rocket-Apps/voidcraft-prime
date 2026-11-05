package dev.voidcraft.model.transporter;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Objects;

/**
 * The operator's hologram camera, client to server on {@code voidcraft:transporter_camera} (ADR-0152 Amendment 6), so
 * the in-world projection can mirror it for bystanders. It decides nothing: the server only relays it, clamped.
 *
 * @param mode the mode drawn
 * @param yaw the turn about the vertical, radians
 * @param pitch the tilt, radians, within 85 degrees of level
 * @param zoom the zoom, 0.4 to 12
 * @param deck the Cutaway deck, lowest 0, or -1 for none
 */
public record TransporterCameraReport(TransporterHoloMode mode, float yaw, float pitch, float zoom, int deck) {

    /** The wire version. */
    public static final int VERSION = 1;
    /** The most bytes a report may take. */
    public static final int MAX_BYTES = 32;
    /** The highest deck a report may name. */
    public static final int MAX_DECK = 63;

    private static final float PITCH_LIMIT = (float) Math.toRadians(85.0);

    public TransporterCameraReport {
        Objects.requireNonNull(mode, "mode");
        if (!Float.isFinite(yaw) || !Float.isFinite(pitch) || !Float.isFinite(zoom)) {
            throw new IllegalArgumentException("a camera report must be finite");
        }
        yaw = (float) Math.IEEEremainder(yaw, 2 * Math.PI);
        pitch = Math.max(-PITCH_LIMIT, Math.min(PITCH_LIMIT, pitch));
        zoom = Math.max(0.4f, Math.min(12f, zoom));
        if (deck < -1 || deck > MAX_DECK) {
            throw new IllegalArgumentException("deck out of range: " + deck);
        }
    }

    /** The view a console opens with. */
    public static final TransporterCameraReport DEFAULT = new TransporterCameraReport(TransporterHoloMode.TECHNICAL,
            0.75f, 0.45f, 1.0f, -1);

    /** @return the report's bytes */
    public byte[] encode() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            out.writeByte(mode.ordinal());
            out.writeFloat(yaw);
            out.writeFloat(pitch);
            out.writeFloat(zoom);
            out.writeByte(deck);
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return bytes.toByteArray();
    }

    /**
     * @param bytes a report's bytes, from a client
     * @return the report
     * @throws IllegalArgumentException when the bytes are not a report this version reads
     */
    public static TransporterCameraReport decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length > MAX_BYTES) {
            throw new IllegalArgumentException("a camera report is at most " + MAX_BYTES + " bytes");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int version = in.readByte();
            if (version != VERSION) {
                throw new IllegalArgumentException("unknown camera report version " + version);
            }
            int mode = in.readByte();
            TransporterHoloMode[] modes = TransporterHoloMode.values();
            if (mode < 0 || mode >= modes.length) {
                throw new IllegalArgumentException("mode out of range: " + mode);
            }
            TransporterCameraReport report = new TransporterCameraReport(modes[mode], in.readFloat(), in.readFloat(),
                    in.readFloat(), in.readByte());
            if (in.available() != 0) {
                throw new IllegalArgumentException("trailing bytes after a camera report");
            }
            return report;
        } catch (IOException truncated) {
            throw new IllegalArgumentException("truncated camera report", truncated);
        }
    }
}
