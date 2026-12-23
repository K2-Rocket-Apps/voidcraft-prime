package dev.voidcraft.contract.environment;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The byte forms of {@code voidcraft:environment_look} and {@code voidcraft:environment_crew} (issue #1055), strict
 * both ways: a version byte, counts no larger than their ceilings, every number in range and finite, no trailing
 * bytes.
 *
 * <p>A {@link ShipLook} is what everyone near a ship may see of her environment: how hot each face of her plating is,
 * the plasma sheath on the side she is driving into air, and the cells of her plating an environmental strike has
 * scorched. A {@link CrewLook} is sent only to the person it is about: the dose rate reaching them and the flare in
 * their sky. Nothing here is gameplay; every value is derived from committed server state.
 */
public final class EnvironmentLookWire {

    /** The wire version. */
    public static final int VERSION = 1;
    /** The most ships one look packet carries. */
    public static final int MAX_SHIPS = 16;
    /** The most scorched cells one ship's look carries. */
    public static final int MAX_SCORCH = 1_024;
    /** The ceiling of one look packet's bytes. */
    public static final int LOOK_BYTES = 2 + MAX_SHIPS * (8 + 2 * 7 + 2 + 12 + 1 + 4 + 2 + MAX_SCORCH * 12);
    /** The bytes of one crew packet. */
    public static final int CREW_BYTES = 1 + 4 + 1 + 4 + 2 + 12 + 4;
    /** The hottest face a look reports, degrees Celsius. */
    public static final int MAX_CELSIUS = 5_000;

    private EnvironmentLookWire() {
    }

    /**
     * One ship's look.
     *
     * @param engineId the client-facing ship id
     * @param hullCelsius her hull
     * @param faceCelsius each face's plating, in {@code ShieldRegion} order: forward, aft, port, starboard, dorsal,
     *     ventral
     * @param plasmaPermille the re-entry sheath's strength, 0 to 1000
     * @param plasmaX ship-local direction she is driving into, unit or zero
     * @param plasmaY as {@code plasmaX}
     * @param plasmaZ as {@code plasmaX}
     * @param scorchVersion which scorch list this is; a client keeps its last list while the version is unchanged
     * @param scorch the scorched cells, {x, y, z} each, ship-local; empty when {@code withScorch} is false
     * @param withScorch whether this look carries the scorch list (only when it changed for this player)
     */
    public record ShipLook(long engineId, int hullCelsius, int[] faceCelsius, int plasmaPermille, float plasmaX,
            float plasmaY, float plasmaZ, int scorchVersion, int[] scorch, boolean withScorch) {

        public ShipLook {
            Objects.requireNonNull(faceCelsius, "faceCelsius");
            Objects.requireNonNull(scorch, "scorch");
            faceCelsius = faceCelsius.clone();
            scorch = scorch.clone();
            if (faceCelsius.length != 6) {
                throw new IllegalArgumentException("six faces, got " + faceCelsius.length);
            }
            requireCelsius(hullCelsius);
            for (int celsius : faceCelsius) {
                requireCelsius(celsius);
            }
            if (plasmaPermille < 0 || plasmaPermille > 1_000) {
                throw new IllegalArgumentException("plasma must be 0..1000, got " + plasmaPermille);
            }
            if (!Float.isFinite(plasmaX) || !Float.isFinite(plasmaY) || !Float.isFinite(plasmaZ)
                    || Math.abs(plasmaX) > 1.001f || Math.abs(plasmaY) > 1.001f || Math.abs(plasmaZ) > 1.001f) {
                throw new IllegalArgumentException("plasma direction must be a unit vector or zero");
            }
            if (scorch.length % 3 != 0 || scorch.length / 3 > MAX_SCORCH || (!withScorch && scorch.length > 0)) {
                throw new IllegalArgumentException("scorch carries at most " + MAX_SCORCH + " cells");
            }
        }

        /** @return the number of scorched cells carried */
        public int scorchCount() {
            return scorch.length / 3;
        }

        @Override
        public int[] faceCelsius() {
            return faceCelsius.clone();
        }

        @Override
        public int[] scorch() {
            return scorch.clone();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof ShipLook look && engineId == look.engineId && hullCelsius == look.hullCelsius
                    && java.util.Arrays.equals(faceCelsius, look.faceCelsius) && plasmaPermille == look.plasmaPermille
                    && plasmaX == look.plasmaX && plasmaY == look.plasmaY && plasmaZ == look.plasmaZ
                    && scorchVersion == look.scorchVersion && java.util.Arrays.equals(scorch, look.scorch)
                    && withScorch == look.withScorch;
        }

        @Override
        public int hashCode() {
            return Objects.hash(engineId, hullCelsius, java.util.Arrays.hashCode(faceCelsius), plasmaPermille,
                    scorchVersion, java.util.Arrays.hashCode(scorch), withScorch);
        }

        @Override
        public String toString() {
            return "ShipLook[ship=" + engineId + " hull=" + hullCelsius + " faces="
                    + java.util.Arrays.toString(faceCelsius) + " plasma=" + plasmaPermille + " scorch="
                    + (withScorch ? scorchCount() + "@" + scorchVersion : "unchanged@" + scorchVersion) + "]";
        }
    }

    /**
     * What reaches one person.
     *
     * @param doseRateNanoGrayPerSecond the rate reaching them now
     * @param flareStage 0 quiet, 1 warned, 2 erupting
     * @param flareTicks ticks until the eruption, or until it ends
     * @param flarePeakPermille how strong the eruption is now, 0 to 1000
     * @param sunX world direction from them to the brightest star, unit or zero
     * @param sunY as {@code sunX}
     * @param sunZ as {@code sunX}
     * @param solarMultiples sunlight where they are, solar constants
     */
    public record CrewLook(int doseRateNanoGrayPerSecond, int flareStage, int flareTicks, int flarePeakPermille,
            float sunX, float sunY, float sunZ, float solarMultiples) {

        /** Nothing reaching them. */
        public static final CrewLook NONE = new CrewLook(0, 0, 0, 0, 0f, 0f, 0f, 0f);

        public CrewLook {
            if (doseRateNanoGrayPerSecond < 0 || flareStage < 0 || flareStage > 2 || flareTicks < 0
                    || flarePeakPermille < 0 || flarePeakPermille > 1_000) {
                throw new IllegalArgumentException("crew look out of range");
            }
            if (!Float.isFinite(sunX) || !Float.isFinite(sunY) || !Float.isFinite(sunZ)
                    || !Float.isFinite(solarMultiples) || solarMultiples < 0f) {
                throw new IllegalArgumentException("crew look must be finite");
            }
        }
    }

    /**
     * @param looks 1 to {@link #MAX_SHIPS} ships
     * @return their bytes
     */
    public static byte[] encodeLooks(List<ShipLook> looks) {
        Objects.requireNonNull(looks, "looks");
        if (looks.isEmpty() || looks.size() > MAX_SHIPS) {
            throw new IllegalArgumentException("a look packet holds 1 to " + MAX_SHIPS + " ships");
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(64 * looks.size());
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            out.writeByte(looks.size());
            for (ShipLook look : looks) {
                out.writeLong(look.engineId());
                out.writeShort(look.hullCelsius);
                for (int celsius : look.faceCelsius) {
                    out.writeShort(celsius);
                }
                out.writeShort(look.plasmaPermille());
                out.writeFloat(look.plasmaX());
                out.writeFloat(look.plasmaY());
                out.writeFloat(look.plasmaZ());
                out.writeBoolean(look.withScorch());
                out.writeInt(look.scorchVersion());
                if (look.withScorch()) {
                    out.writeShort(look.scorchCount());
                    for (int value : look.scorch) {
                        out.writeInt(value);
                    }
                }
            }
        } catch (IOException cannotHappen) {
            throw new UncheckedIOException(cannotHappen);
        }
        byte[] encoded = bytes.toByteArray();
        if (encoded.length > LOOK_BYTES) {
            throw new IllegalArgumentException("look packet takes " + encoded.length + " bytes, over " + LOOK_BYTES);
        }
        return encoded;
    }

    /**
     * @param bytes one look packet
     * @return its ships
     * @throws IllegalArgumentException when it is malformed
     */
    public static List<ShipLook> decodeLooks(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length < 2 || bytes.length > LOOK_BYTES) {
            throw new IllegalArgumentException("look packet size " + bytes.length);
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readUnsignedByte() != VERSION) {
                throw new IllegalArgumentException("unsupported environment look version");
            }
            int count = in.readUnsignedByte();
            if (count < 1 || count > MAX_SHIPS) {
                throw new IllegalArgumentException("look count " + count);
            }
            List<ShipLook> looks = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                long engineId = in.readLong();
                int hull = in.readShort();
                int[] faces = new int[6];
                for (int face = 0; face < 6; face++) {
                    faces[face] = in.readShort();
                }
                int plasma = in.readShort();
                float x = in.readFloat();
                float y = in.readFloat();
                float z = in.readFloat();
                boolean withScorch = in.readBoolean();
                int version = in.readInt();
                int[] scorch = new int[0];
                if (withScorch) {
                    int cells = in.readUnsignedShort();
                    if (cells > MAX_SCORCH) {
                        throw new IllegalArgumentException("scorch count " + cells);
                    }
                    scorch = new int[cells * 3];
                    for (int v = 0; v < scorch.length; v++) {
                        scorch[v] = in.readInt();
                    }
                }
                looks.add(new ShipLook(engineId, hull, faces, plasma, x, y, z, version, scorch, withScorch));
            }
            if (in.available() > 0) {
                throw new IllegalArgumentException("trailing bytes");
            }
            return List.copyOf(looks);
        } catch (IOException truncated) {
            throw new IllegalArgumentException("truncated environment look", truncated);
        }
    }

    /**
     * @param look what reaches one person
     * @return its bytes
     */
    public static byte[] encodeCrew(CrewLook look) {
        Objects.requireNonNull(look, "look");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(CREW_BYTES);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            out.writeInt(look.doseRateNanoGrayPerSecond());
            out.writeByte(look.flareStage());
            out.writeInt(look.flareTicks());
            out.writeShort(look.flarePeakPermille());
            out.writeFloat(look.sunX());
            out.writeFloat(look.sunY());
            out.writeFloat(look.sunZ());
            out.writeFloat(look.solarMultiples());
        } catch (IOException cannotHappen) {
            throw new UncheckedIOException(cannotHappen);
        }
        return bytes.toByteArray();
    }

    /**
     * @param bytes one crew packet
     * @return what reaches its person
     * @throws IllegalArgumentException when it is malformed
     */
    public static CrewLook decodeCrew(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length != CREW_BYTES) {
            throw new IllegalArgumentException("crew packet size " + bytes.length);
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readUnsignedByte() != VERSION) {
                throw new IllegalArgumentException("unsupported environment crew version");
            }
            return new CrewLook(in.readInt(), in.readUnsignedByte(), in.readInt(), in.readShort(), in.readFloat(),
                    in.readFloat(), in.readFloat(), in.readFloat());
        } catch (IOException truncated) {
            throw new IllegalArgumentException("truncated environment crew look", truncated);
        }
    }

    private static void requireCelsius(int celsius) {
        if (celsius < -300 || celsius > MAX_CELSIUS) {
            throw new IllegalArgumentException("celsius out of range: " + celsius);
        }
    }
}
