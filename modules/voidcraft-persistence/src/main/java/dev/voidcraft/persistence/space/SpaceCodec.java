package dev.voidcraft.persistence.space;

import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.celestial.OrbitElements;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SpaceTransition;
import dev.voidcraft.model.space.TransitionId;
import dev.voidcraft.model.space.TransitionStage;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;

/**
 * Versioned Voidcraft bytes for the celestial registry and the transitions that were in flight.
 *
 * <p>The outer frame matches identity, components, power, and shields: an 8-byte CRC-32, a 4-byte
 * schema version, then the body. A newer version is refused rather than guessed at. Version 1 is
 * the registry alone; version 2 appends the in-flight transitions, and a version-1 file loads with
 * none — which is correct, because a build that could not write transitions could not have left
 * one half-finished either.
 *
 * <p><b>Enum ordinals are written, so those enums are append-only.</b> {@link CelestialKind} and
 * {@link TransitionStage} both say so in their own javadoc; reordering either would silently
 * reinterpret every saved world.
 *
 * <p><b>Registry coordinates are written as {@code long} metres</b>, which is the whole reason
 * {@link CelestialPoint} is integral: the file round-trips bit-for-bit, and two servers loading it
 * agree exactly rather than to within a rounding.
 */
public final class SpaceCodec {

    /** The schema version this build writes, and the newest it will read. */
    static final int CURRENT_VERSION = 2;

    /** The registry-only schema, readable with no in-flight transitions. */
    static final int VERSION_REGISTRY_ONLY = 1;

    private static final int CHECKSUM_BYTES = Long.BYTES;

    /**
     * Encodes a snapshot at {@link #CURRENT_VERSION}.
     *
     * @param snapshot the registry and in-flight transitions
     * @return framed checksummed bytes
     */
    public byte[] encode(SpaceSnapshot snapshot) {
        return frame(CURRENT_VERSION, encodeBody(snapshot));
    }

    /**
     * Decodes bytes previously produced by {@link #encode(SpaceSnapshot)}.
     *
     * @param data the framed bytes
     * @return the snapshot
     */
    public SpaceSnapshot decode(byte[] data) {
        DecodedBody decoded = decodeFramed(data);
        if (decoded.version() != CURRENT_VERSION
                && decoded.version() != VERSION_REGISTRY_ONLY) {
            throw new UnsupportedSpaceSchemaException(
                    "unsupported space schema " + decoded.version() + ", this build reads "
                            + CURRENT_VERSION);
        }
        try {
            return decodeBody(decoded.body(), decoded.version());
        } catch (EOFException truncated) {
            throw new CorruptSpaceDataException("space data is truncated", truncated);
        } catch (IOException failed) {
            throw new CorruptSpaceDataException("failed to read space data", failed);
        } catch (IllegalArgumentException malformed) {
            throw new CorruptSpaceDataException("space data is malformed", malformed);
        }
    }

    static byte[] frame(int version, byte[] body) {
        ByteArrayOutputStream payloadBytes = new ByteArrayOutputStream();
        try (DataOutputStream payloadOut = new DataOutputStream(payloadBytes)) {
            payloadOut.writeInt(version);
            payloadOut.write(body);
        } catch (IOException e) {
            throw new AssertionError("writing to a ByteArrayOutputStream cannot fail", e);
        }
        byte[] payload = payloadBytes.toByteArray();
        CRC32 checksum = new CRC32();
        checksum.update(payload);
        ByteArrayOutputStream framed = new ByteArrayOutputStream();
        try (DataOutputStream framedOut = new DataOutputStream(framed)) {
            framedOut.writeLong(checksum.getValue());
            framedOut.write(payload);
        } catch (IOException e) {
            throw new AssertionError("writing to a ByteArrayOutputStream cannot fail", e);
        }
        return framed.toByteArray();
    }

    private static byte[] encodeBody(SpaceSnapshot snapshot) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeLong(snapshot.layoutSpanMetres());
            out.writeInt(snapshot.layoutMaxIndexMagnitude());

            out.writeInt(snapshot.systems().size());
            for (SystemDescriptor system : snapshot.systems()) {
                writeKey(out, system.key());
                writePoint(out, system.origin());
                writeSector(out, system.anchorSector());
                out.writeLong(system.metresPerWorldMetre());
            }

            out.writeInt(snapshot.bodies().size());
            for (CelestialBody celestialBody : snapshot.bodies()) {
                writeKey(out, celestialBody.key());
                out.writeInt(celestialBody.kind().ordinal());
                writeKey(out, celestialBody.system());
                out.writeLong(celestialBody.radiusMetres());
                out.writeBoolean(celestialBody.isAnchored());
                if (celestialBody.isAnchored()) {
                    writePoint(out, celestialBody.fixedPosition().orElseThrow());
                } else {
                    OrbitElements orbit = celestialBody.orbit().orElseThrow();
                    writeKey(out, orbit.parent());
                    out.writeLong(orbit.radiusMetres());
                    out.writeLong(orbit.periodTicks());
                    out.writeLong(orbit.phaseTicksAtEpoch());
                    out.writeInt(orbit.inclinationMilliradians());
                    out.writeInt(orbit.ascendingNodeMilliradians());
                }
            }

            out.writeInt(snapshot.transitions().size());
            for (SpaceTransition transition : snapshot.transitions()) {
                out.writeLong(transition.id().value());
                out.writeLong(transition.ship().value());
                writeSector(out, transition.from());
                writeSector(out, transition.to());
                out.writeDouble(transition.arrival().x());
                out.writeDouble(transition.arrival().y());
                out.writeDouble(transition.arrival().z());
                out.writeInt(transition.stage().ordinal());
                out.writeLong(transition.stagedAt().tick());
            }
        } catch (IOException e) {
            throw new AssertionError("writing to a ByteArrayOutputStream cannot fail", e);
        }
        return body.toByteArray();
    }

    private static SpaceSnapshot decodeBody(byte[] body, int version) throws IOException {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(body))) {
            long span = in.readLong();
            int magnitude = in.readInt();

            int systemCount = readCount(in, "systems");
            List<SystemDescriptor> systems = new ArrayList<>(systemCount);
            for (int index = 0; index < systemCount; index++) {
                systems.add(new SystemDescriptor(
                        readKey(in), readPoint(in), readSector(in), in.readLong()));
            }

            int bodyCount = readCount(in, "bodies");
            List<CelestialBody> bodies = new ArrayList<>(bodyCount);
            for (int index = 0; index < bodyCount; index++) {
                CelestialKey key = readKey(in);
                CelestialKind kind = readEnum(CelestialKind.values(), in.readInt(), "kind");
                CelestialKey system = readKey(in);
                long radius = in.readLong();
                boolean anchored = in.readBoolean();
                if (anchored) {
                    bodies.add(CelestialBody.anchored(key, kind, system, readPoint(in), radius));
                } else {
                    OrbitElements orbit = new OrbitElements(
                            readKey(in), in.readLong(), in.readLong(), in.readLong(),
                            in.readInt(), in.readInt());
                    bodies.add(CelestialBody.orbiting(key, kind, system, orbit, radius));
                }
            }

            List<SpaceTransition> transitions = new ArrayList<>();
            if (version >= CURRENT_VERSION) {
                int transitionCount = readCount(in, "transitions");
                for (int index = 0; index < transitionCount; index++) {
                    TransitionId id = new TransitionId(in.readLong());
                    ShipKey ship = new ShipKey(in.readLong());
                    SectorIndex from = readSector(in);
                    SectorIndex to = readSector(in);
                    WorldPoint arrival =
                            new WorldPoint(in.readDouble(), in.readDouble(), in.readDouble());
                    TransitionStage stage =
                            readEnum(TransitionStage.values(), in.readInt(), "stage");
                    transitions.add(new SpaceTransition(
                            id, ship, from, to, arrival, stage, new TickStamp(in.readLong())));
                }
            }
            if (in.read() != -1) {
                throw new CorruptSpaceDataException("space data has trailing bytes");
            }
            return new SpaceSnapshot(span, magnitude, systems, bodies, transitions);
        }
    }

    private static void writeKey(DataOutputStream out, CelestialKey key) throws IOException {
        out.writeUTF(key.namespace());
        out.writeUTF(key.path());
    }

    private static CelestialKey readKey(DataInputStream in) throws IOException {
        return new CelestialKey(in.readUTF(), in.readUTF());
    }

    private static void writePoint(DataOutputStream out, CelestialPoint point) throws IOException {
        out.writeLong(point.x());
        out.writeLong(point.y());
        out.writeLong(point.z());
    }

    private static CelestialPoint readPoint(DataInputStream in) throws IOException {
        return new CelestialPoint(in.readLong(), in.readLong(), in.readLong());
    }

    private static void writeSector(DataOutputStream out, SectorIndex sector) throws IOException {
        out.writeInt(sector.x());
        out.writeInt(sector.y());
        out.writeInt(sector.z());
    }

    private static SectorIndex readSector(DataInputStream in) throws IOException {
        return new SectorIndex(in.readInt(), in.readInt(), in.readInt());
    }

    /**
     * Reads a collection length and refuses a negative or absurd one before allocating for it.
     *
     * <p>A corrupt four bytes read as a length is how a file turns into an
     * {@code OutOfMemoryError} instead of an exception naming the file.
     */
    private static int readCount(DataInputStream in, String what) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > 1_000_000) {
            throw new CorruptSpaceDataException(
                    "space data declares " + count + " " + what);
        }
        return count;
    }

    private static <E extends Enum<E>> E readEnum(E[] values, int ordinal, String what) {
        if (ordinal < 0 || ordinal >= values.length) {
            throw new CorruptSpaceDataException(
                    "space data has an unknown " + what + " ordinal " + ordinal);
        }
        return values[ordinal];
    }

    private static DecodedBody decodeFramed(byte[] data) {
        if (data.length < CHECKSUM_BYTES + Integer.BYTES) {
            throw new CorruptSpaceDataException("space data is too short to be framed");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            long expected = in.readLong();
            byte[] payload = new byte[data.length - CHECKSUM_BYTES];
            in.readFully(payload);
            CRC32 checksum = new CRC32();
            checksum.update(payload);
            if (checksum.getValue() != expected) {
                throw new CorruptSpaceDataException("space data checksum mismatch");
            }
            try (DataInputStream payloadIn =
                    new DataInputStream(new ByteArrayInputStream(payload))) {
                int version = payloadIn.readInt();
                byte[] body = new byte[payload.length - Integer.BYTES];
                payloadIn.readFully(body);
                return new DecodedBody(version, body);
            }
        } catch (IOException e) {
            throw new CorruptSpaceDataException("failed to read framed space data", e);
        }
    }

    private record DecodedBody(int version, byte[] body) {
    }

    /**
     * Encodes a snapshot at the version-1 schema, for the migration test.
     *
     * <p>Package-private on purpose: production never writes an old version, and a test that
     * hand-rolled the old bytes would be asserting against its own copy of the format rather than
     * against the format.
     *
     * @param snapshot the snapshot; its transitions are not written
     * @return framed version-1 bytes
     */
    static byte[] encodeVersionOne(SpaceSnapshot snapshot) {
        // The version-1 body is the version-2 body without its trailing transition section, and an
        // empty section is exactly the four bytes that encode a zero count. Building it by
        // truncation rather than by a second writer means the two versions cannot drift apart.
        SpaceSnapshot registryOnly = new SpaceSnapshot(
                snapshot.layoutSpanMetres(), snapshot.layoutMaxIndexMagnitude(),
                snapshot.systems(), snapshot.bodies(), List.of());
        byte[] withEmptyTail = encodeBody(registryOnly);
        byte[] trimmed = new byte[withEmptyTail.length - Integer.BYTES];
        System.arraycopy(withEmptyTail, 0, trimmed, 0, trimmed.length);
        return frame(VERSION_REGISTRY_ONLY, trimmed);
    }
}
