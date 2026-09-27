package dev.voidcraft.contract.sensor;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Objects;

/**
 * The bridge tactical picture's wire format: a version, whether the bridge is manned, and the
 * picture as {@link ScienceProjectionCodec}'s own bytes, length-prefixed.
 *
 * <p>The picture is not reserialized here, for the reason {@link ScienceProjectionCodec} embeds
 * {@link ContactPayloadCodec}: the one codec that already enforces the contact disclosure boundary
 * stays the only one that does, so the screen's copy of a contact cannot be encoded any other way
 * than the seat's own. Decoding is strict: an unknown version, a length outside the cap, trailing
 * bytes or a picture that breaks {@link TacticalPictureProjection}'s own rules are refused.
 */
public final class TacticalPictureCodec {

    /** The format version this build writes, and the only one it reads. */
    public static final int VERSION = 1;

    /** The largest embedded picture: the Science report packet's own ceiling. */
    public static final int MAXIMUM_PICTURE_BYTES = 16 * 1024;

    private final ScienceProjectionCodec science = new ScienceProjectionCodec();

    /**
     * @param projection the picture
     * @return its bytes
     * @throws IllegalArgumentException when the picture exceeds {@link #MAXIMUM_PICTURE_BYTES}
     */
    public byte[] encode(TacticalPictureProjection projection) {
        Objects.requireNonNull(projection, "projection");
        byte[] picture = science.encode(projection.picture());
        if (picture.length > MAXIMUM_PICTURE_BYTES) {
            throw new IllegalArgumentException("tactical picture exceeds its byte budget");
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(picture.length + 9);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(VERSION);
            out.writeBoolean(projection.manned());
            out.writeInt(picture.length);
            out.write(picture);
        } catch (IOException cannotHappen) {
            throw new UncheckedIOException(cannotHappen);
        }
        return bytes.toByteArray();
    }

    /**
     * @param data bytes from {@link #encode}
     * @return the picture
     * @throws MalformedScienceProjectionException the bytes are not a valid picture
     */
    public TacticalPictureProjection decode(byte[] data) {
        Objects.requireNonNull(data, "data");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            int version = in.readInt();
            if (version != VERSION) {
                throw new IllegalArgumentException("unsupported tactical picture version " + version);
            }
            boolean manned = in.readBoolean();
            int length = in.readInt();
            if (length < 0 || length > MAXIMUM_PICTURE_BYTES) {
                throw new IllegalArgumentException("picture length is outside the permitted range, got " + length);
            }
            byte[] picture = in.readNBytes(length);
            if (picture.length != length || in.read() != -1) {
                throw new IllegalArgumentException("picture section does not match its declared length");
            }
            return new TacticalPictureProjection(manned, science.decode(picture));
        } catch (IOException | IllegalArgumentException failure) {
            throw new MalformedScienceProjectionException("tactical picture is not decodable", failure);
        }
    }
}
