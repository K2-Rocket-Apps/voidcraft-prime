package dev.voidcraft.contract.space;

import dev.voidcraft.model.celestial.BodyPresentation;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.celestial.LodPolicy;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.celestial.SpaceLod;
import dev.voidcraft.model.celestial.SurfaceCategory;
import dev.voidcraft.model.space.WorldVector;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The sky's wire format (ADR-0025 D6, D8): a version, whether the observer has a sky, and a
 * bounded list of directions and apparent sizes.
 *
 * <p><b>Nothing positional is on the wire.</b> Each body is a key, a kind, a unit direction, an
 * angular radius, a level of detail and an appearance — exactly {@link CelestialProjection}'s components — so a
 * client can draw the sky and cannot recover where anything is. The format has no field a later
 * change could quietly fill with a coordinate.
 *
 * <p><b>Directions and apparent sizes travel as floats.</b> A float unit vector is good to about
 * 6e-8 rad, far below a pixel, and the decoder renormalises it in double so the result satisfies
 * {@link CelestialProjection#UNIT_TOLERANCE}. The level of detail is sent as its own byte, so a
 * client never has to recompute it from the angle. And an exact double angle would be a position
 * leak: with a body radius the client knows, {@code R / tan(angle)} is the body's distance to the
 * metre, which is exactly the field {@link CelestialProjection} declines to carry. A float still
 * discloses range to about one part in ten million; ADR-0025 records that apparent size is a range
 * cue by nature, and that limiting it further is a disclosure decision for navigation, not a
 * rounding detail here.
 *
 * <p>Decoding is strict: an unknown version, a count over {@link LodPolicy#MAX_PROJECTED_BODIES},
 * an over-long key, an unknown ordinal, a direction that is not near unit length, truncation, and
 * trailing bytes are all refused.
 */
public final class SkyProjectionCodec {

    /**
     * The format version this build writes, and the only one it reads. Version 2 appended one
     * appearance byte to each body (ADR-0109 D5); a version 1 sky is refused rather than misread,
     * since the extra byte would shift every field after it. Version 3 has the same layout and new
     * ordinals (the {@code SIMULATED} level of detail, the derelict kind and two appearances, slice 2): a
     * version 2 reader would refuse a whole sky on an unknown ordinal, with a misleading message and only
     * when something is realized nearby, so the version says it up front instead. A version 2 sky is refused
     * for its version. Version 4 is the same layout again with the ordinals of slice 3 (the anomaly and vessel kinds
     * and the ion current and hull looks), for the same reason: a version 3 sky is refused for its version.
     * Version 5 appends a presence byte to each body and, for a star, planet or moon, its {@link BodyPresentation}
     * (ADR-0126 D2): surface, atmosphere, ring, spin and the direction to its star, never a position.
     */
    public static final int VERSION = 5;

    /**
     * One presentation's bytes: category, spin axis, angle, rate, the sunward flag and direction, depth rank,
     * atmosphere colour, density and thickness, cloud cover, ring edges and colour.
     */
    public static final int PRESENTATION_BYTES = 1 + 12 + 4 + 4 + 1 + 12 + 1 + 3 + 1 + 1 + 1 + 1 + 1 + 3;

    /** The longest namespace or path, in characters: {@link CelestialKey}'s replicable cap. */
    public static final int MAX_KEY_PART_CHARS = CelestialKey.MAX_REPLICABLE_PART_CHARS;

    /** version, available, revision, truncated, count. */
    public static final int HEADER_BYTES = 1 + 1 + 8 + 4 + 2;

    /** The largest a body can encode to: two capped key parts, kind, direction, angle, level, appearance. */
    public static final int MAX_BODY_BYTES = 2 + MAX_KEY_PART_CHARS + 2 + MAX_KEY_PART_CHARS + 1 + 12 + 4 + 1 + 1 + 1
            + PRESENTATION_BYTES;

    /** The largest payload this codec writes or reads: the absolute body cap at the longest keys. */
    public static final int MAX_ENCODED_BYTES = HEADER_BYTES + LodPolicy.MAX_PROJECTED_BODIES * MAX_BODY_BYTES;

    /** How far a decoded float direction may be from unit length before it is refused. */
    private static final double DECODED_UNIT_SLACK = 1.0e-5;

    private static final CelestialKind[] KINDS = CelestialKind.values();
    private static final SpaceLod[] LODS = SpaceLod.values();
    private static final SkyAppearance[] APPEARANCES = SkyAppearance.values();
    private static final SurfaceCategory[] CATEGORIES = SurfaceCategory.values();

    /**
     * @param body one projected body
     * @return how many bytes it occupies on the wire
     */
    public static int bodyBytes(CelestialProjection body) {
        return 2 + body.key().namespace().length() + 2 + body.key().path().length() + 1 + 12 + 4 + 1 + 1 + 1
                + (body.presentation().isPresent() ? PRESENTATION_BYTES : 0);
    }

    /**
     * @param sky the projection
     * @return how many bytes {@link #encode} produces for it, without encoding it
     */
    public static int encodedBytes(SkyProjection sky) {
        if (!sky.available()) {
            return 2;
        }
        int bytes = HEADER_BYTES;
        for (CelestialProjection body : sky.bodies()) {
            bytes += bodyBytes(body);
        }
        return bytes;
    }

    /**
     * @param sky the projection
     * @return its bytes
     * @throws IllegalArgumentException when the sky has more bodies than the absolute cap, or a key
     *     part is longer than {@link #MAX_KEY_PART_CHARS} or not ASCII
     */
    public byte[] encode(SkyProjection sky) {
        Objects.requireNonNull(sky, "sky");
        if (sky.bodies().size() > LodPolicy.MAX_PROJECTED_BODIES) {
            throw new IllegalArgumentException("sky carries more bodies than the projection cap");
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(
                sky.available() ? HEADER_BYTES + sky.bodies().size() * 48 : 2);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            out.writeBoolean(sky.available());
            if (!sky.available()) {
                return bytes.toByteArray();
            }
            out.writeLong(sky.revision());
            out.writeInt(sky.truncated());
            out.writeShort(sky.bodies().size());
            for (CelestialProjection body : sky.bodies()) {
                writeKeyPart(out, body.key().namespace());
                writeKeyPart(out, body.key().path());
                out.writeByte(body.kind().ordinal());
                out.writeFloat((float) body.direction().x());
                out.writeFloat((float) body.direction().y());
                out.writeFloat((float) body.direction().z());
                out.writeFloat((float) body.angularRadiusRadians());
                out.writeByte(body.lod().ordinal());
                out.writeByte(body.appearance().ordinal());
                out.writeBoolean(body.presentation().isPresent());
                if (body.presentation().isPresent()) {
                    writePresentation(out, body.presentation().get());
                }
            }
        } catch (IOException cannotHappen) {
            throw new UncheckedIOException(cannotHappen);
        }
        return bytes.toByteArray();
    }

    /**
     * @param data bytes from {@link #encode}
     * @return the projection
     * @throws MalformedSkyProjectionException the bytes are not a valid sky
     */
    public SkyProjection decode(byte[] data) {
        Objects.requireNonNull(data, "data");
        if (data.length > MAX_ENCODED_BYTES) {
            throw new MalformedSkyProjectionException("sky payload exceeds its byte ceiling");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            int version = in.readUnsignedByte();
            if (version != VERSION) {
                throw new MalformedSkyProjectionException("unsupported sky version");
            }
            if (!in.readBoolean()) {
                requireEnd(in);
                return SkyProjection.omitted();
            }
            long revision = in.readLong();
            int truncated = in.readInt();
            int count = in.readUnsignedShort();
            if (count > LodPolicy.MAX_PROJECTED_BODIES) {
                throw new MalformedSkyProjectionException("sky body count is over the projection cap");
            }
            List<CelestialProjection> bodies = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                CelestialKey key = new CelestialKey(readKeyPart(in), readKeyPart(in));
                int kind = in.readUnsignedByte();
                if (kind >= KINDS.length) {
                    throw new MalformedSkyProjectionException("unknown celestial kind ordinal");
                }
                double x = in.readFloat();
                double y = in.readFloat();
                double z = in.readFloat();
                double length = Math.sqrt(x * x + y * y + z * z);
                if (!(Math.abs(length - 1.0) <= DECODED_UNIT_SLACK)) {
                    throw new MalformedSkyProjectionException("sky direction is not a unit vector");
                }
                double angle = in.readFloat();
                int lod = in.readUnsignedByte();
                if (lod >= LODS.length) {
                    throw new MalformedSkyProjectionException("unknown level-of-detail ordinal");
                }
                int appearance = in.readUnsignedByte();
                if (appearance >= APPEARANCES.length) {
                    throw new MalformedSkyProjectionException("unknown appearance ordinal");
                }
                Optional<BodyPresentation> presentation = in.readBoolean()
                        ? Optional.of(readPresentation(in)) : Optional.empty();
                bodies.add(new CelestialProjection(key, KINDS[kind],
                        new WorldVector(x / length, y / length, z / length), angle, LODS[lod],
                        APPEARANCES[appearance], presentation));
            }
            requireEnd(in);
            return new SkyProjection(true, revision, bodies, truncated);
        } catch (IOException | IllegalArgumentException failure) {
            throw new MalformedSkyProjectionException("sky projection is not decodable", failure);
        }
    }

    private static void writePresentation(DataOutputStream out, BodyPresentation presentation) throws IOException {
        out.writeByte(presentation.category().ordinal());
        writeUnit(out, presentation.spinAxis());
        out.writeFloat((float) presentation.spinAngleRadians());
        out.writeFloat((float) presentation.spinRadiansPerTick());
        out.writeBoolean(presentation.sunward().isPresent());
        writeUnit(out, presentation.sunward().orElse(new WorldVector(0.0, 1.0, 0.0)));
        out.writeByte(presentation.depthRank());
        writeRgb(out, presentation.atmosphereRgb());
        out.writeByte(presentation.atmosphereDensity());
        out.writeByte(presentation.atmosphereThickness());
        out.writeByte(presentation.cloudCover());
        out.writeByte(presentation.ringInner());
        out.writeByte(presentation.ringOuter());
        writeRgb(out, presentation.ringRgb());
    }

    private static BodyPresentation readPresentation(DataInputStream in) throws IOException {
        int category = in.readUnsignedByte();
        if (category >= CATEGORIES.length) {
            throw new MalformedSkyProjectionException("unknown surface category ordinal");
        }
        WorldVector axis = readUnit(in);
        double angle = in.readFloat();
        double rate = in.readFloat();
        boolean hasSunward = in.readBoolean();
        WorldVector sunward = readUnit(in);
        int rank = in.readUnsignedByte();
        int atmosphere = readRgb(in);
        int density = in.readUnsignedByte();
        int thickness = in.readUnsignedByte();
        int clouds = in.readUnsignedByte();
        int ringInner = in.readUnsignedByte();
        int ringOuter = in.readUnsignedByte();
        int ring = readRgb(in);
        // A float angle can round up to exactly 2π; the record wants [0, 2π).
        double wrapped = angle >= 2.0 * Math.PI || angle < 0.0 ? 0.0 : angle;
        return new BodyPresentation(CATEGORIES[category], axis, wrapped, rate,
                hasSunward ? Optional.of(sunward) : Optional.empty(), rank, atmosphere, density, thickness, clouds,
                ringInner, ringOuter, ring);
    }

    private static void writeUnit(DataOutputStream out, WorldVector unit) throws IOException {
        out.writeFloat((float) unit.x());
        out.writeFloat((float) unit.y());
        out.writeFloat((float) unit.z());
    }

    private static WorldVector readUnit(DataInputStream in) throws IOException {
        double x = in.readFloat();
        double y = in.readFloat();
        double z = in.readFloat();
        double length = Math.sqrt(x * x + y * y + z * z);
        if (!(Math.abs(length - 1.0) <= DECODED_UNIT_SLACK)) {
            throw new MalformedSkyProjectionException("presentation direction is not a unit vector");
        }
        return new WorldVector(x / length, y / length, z / length);
    }

    private static void writeRgb(DataOutputStream out, int rgb) throws IOException {
        out.writeByte((rgb >> 16) & 0xFF);
        out.writeByte((rgb >> 8) & 0xFF);
        out.writeByte(rgb & 0xFF);
    }

    private static int readRgb(DataInputStream in) throws IOException {
        return (in.readUnsignedByte() << 16) | (in.readUnsignedByte() << 8) | in.readUnsignedByte();
    }

    private static void writeKeyPart(DataOutputStream out, String part) throws IOException {
        byte[] ascii = part.getBytes(StandardCharsets.US_ASCII);
        if (part.length() > MAX_KEY_PART_CHARS
                || !new String(ascii, StandardCharsets.US_ASCII).equals(part)) {
            throw new IllegalArgumentException("celestial key part is too long or not ASCII");
        }
        out.writeShort(ascii.length);
        out.write(ascii);
    }

    private static String readKeyPart(DataInputStream in) throws IOException {
        int length = in.readUnsignedShort();
        if (length > MAX_KEY_PART_CHARS) {
            throw new MalformedSkyProjectionException("celestial key part is over its length cap");
        }
        byte[] ascii = in.readNBytes(length);
        if (ascii.length != length) {
            throw new MalformedSkyProjectionException("celestial key part is truncated");
        }
        for (byte b : ascii) {
            if (b < 0) {
                throw new MalformedSkyProjectionException("celestial key part is not ASCII");
            }
        }
        return new String(ascii, StandardCharsets.US_ASCII);
    }

    private static void requireEnd(DataInputStream in) throws IOException {
        if (in.read() != -1) {
            throw new MalformedSkyProjectionException("sky payload has trailing bytes");
        }
    }
}
