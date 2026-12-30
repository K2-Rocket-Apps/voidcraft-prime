package dev.voidcraft.contract.scenario;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Objects;

/**
 * {@code voidcraft:scenario_caption}'s bytes: version, title and line as modified UTF-8, warning, hold ticks.
 */
public final class ScenarioCaptionCodec {

    /** The wire version. */
    public static final int VERSION = 1;

    /** The most one caption takes: both strings at three bytes a character. */
    public static final int MAX_BYTES = 1 + 2 + 3 * ScenarioCaption.TITLE_LIMIT + 2 + 3 * ScenarioCaption.LINE_LIMIT
            + 1 + 2;

    /**
     * @param caption a caption
     * @return its bytes
     */
    public byte[] encode(ScenarioCaption caption) {
        Objects.requireNonNull(caption, "caption");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            out.writeUTF(caption.title());
            out.writeUTF(caption.line());
            out.writeBoolean(caption.warning());
            out.writeShort(caption.holdTicks());
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return bytes.toByteArray();
    }

    /**
     * @param bytes what {@link #encode} made
     * @return the caption
     * @throws IllegalArgumentException when they are not one caption of this version
     */
    public ScenarioCaption decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length > MAX_BYTES) {
            throw new IllegalArgumentException("a scenario caption is at most " + MAX_BYTES + " bytes");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int version = in.readUnsignedByte();
            if (version != VERSION) {
                throw new IllegalArgumentException("scenario caption version " + version + ", not " + VERSION);
            }
            String title = in.readUTF();
            String line = in.readUTF();
            int warning = in.readUnsignedByte();
            if (warning > 1) {
                throw new IllegalArgumentException("invalid scenario caption warning flag");
            }
            int hold = in.readUnsignedShort();
            if (in.available() != 0) {
                throw new IllegalArgumentException("trailing scenario caption bytes");
            }
            return new ScenarioCaption(title, line, warning == 1, hold);
        } catch (IOException truncated) {
            throw new IllegalArgumentException("truncated scenario caption", truncated);
        }
    }
}
