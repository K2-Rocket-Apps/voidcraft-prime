package dev.voidcraft.contract.systems;

import dev.voidcraft.model.shield.ShieldRegion;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The {@code voidcraft:crew_status} payload (ADR-0127 Amendment 3), strict both ways.
 *
 * <p>Layout: a version byte; six faces in {@link ShieldRegion} order, each a flags byte (bit 0 fitted, bit 1 enabled,
 * bit 2 collapsed) and a charge short; a power flag byte, then, if set, four watt ints and a storage short; the running
 * and total reactor counts (ints) and the hottest heat (short); the destroyed, damaged and breach counts (ints). At
 * most {@link #MAXIMUM_BYTES}. Anything else, a flag bit outside the three, a value out of range or a trailing byte, is
 * refused.
 */
public final class CrewStatusCodec {

    /** The wire version. */
    public static final int VERSION = 1;
    /** The most bytes one crew status takes: every field present. */
    public static final int MAXIMUM_BYTES = 1 + 6 * 3 + 1 + 4 * 4 + 2 + 4 + 4 + 2 + 3 * 4;

    private static final int FITTED = 1;
    private static final int ENABLED = 2;
    private static final int COLLAPSED = 4;

    /**
     * @param status a crew status
     * @return its bytes
     */
    public byte[] encode(CrewStatusProjection status) {
        Objects.requireNonNull(status, "status");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(MAXIMUM_BYTES);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            for (CrewStatusProjection.Face face : status.faces()) {
                out.writeByte((face.fitted() ? FITTED : 0) | (face.enabled() ? ENABLED : 0)
                        | (face.collapsed() ? COLLAPSED : 0));
                out.writeShort(face.chargePermille());
            }
            out.writeBoolean(status.power().isPresent());
            if (status.power().isPresent()) {
                CrewStatusProjection.Power power = status.power().get();
                out.writeInt(power.generationWatts());
                out.writeInt(power.capacityWatts());
                out.writeInt(power.demandWatts());
                out.writeInt(power.servedWatts());
                out.writeShort(power.storedPermille());
            }
            out.writeInt(status.reactorsRunning());
            out.writeInt(status.reactors());
            out.writeShort(status.hottestReactorPermille());
            out.writeInt(status.destroyedBlocks());
            out.writeInt(status.damagedBlocks());
            out.writeInt(status.breaches());
        } catch (IOException cannotHappen) {
            throw new UncheckedIOException(cannotHappen);
        }
        return bytes.toByteArray();
    }

    /**
     * @param data bytes from {@link #encode}
     * @return the crew status
     * @throws MalformedShipSystemsException the bytes are not a valid crew status
     */
    public CrewStatusProjection decode(byte[] data) {
        Objects.requireNonNull(data, "data");
        if (data.length > MAXIMUM_BYTES) {
            throw new MalformedShipSystemsException("crew status of " + data.length + " bytes is over the limit", null);
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            int version = in.readUnsignedByte();
            if (version != VERSION) {
                throw new IllegalArgumentException("unsupported crew status version " + version);
            }
            List<CrewStatusProjection.Face> faces = new ArrayList<>(ShieldRegion.values().length);
            for (ShieldRegion region : ShieldRegion.values()) {
                int flags = in.readUnsignedByte();
                if ((flags & ~(FITTED | ENABLED | COLLAPSED)) != 0) {
                    throw new IllegalArgumentException("unknown face flags " + flags);
                }
                faces.add(new CrewStatusProjection.Face(region, (flags & FITTED) != 0, (flags & ENABLED) != 0,
                        (flags & COLLAPSED) != 0, in.readUnsignedShort()));
            }
            int powerFlag = in.readUnsignedByte();
            if (powerFlag > 1) {
                throw new IllegalArgumentException("power flag " + powerFlag);
            }
            Optional<CrewStatusProjection.Power> power = powerFlag == 0 ? Optional.empty()
                    : Optional.of(new CrewStatusProjection.Power(in.readInt(), in.readInt(), in.readInt(), in.readInt(),
                            in.readUnsignedShort()));
            CrewStatusProjection status = new CrewStatusProjection(faces, power, in.readInt(), in.readInt(),
                    in.readUnsignedShort(), in.readInt(), in.readInt(), in.readInt());
            if (in.available() != 0) {
                throw new IllegalArgumentException("trailing bytes after the crew status");
            }
            return status;
        } catch (IOException | IllegalArgumentException failure) {
            throw new MalformedShipSystemsException("crew status is not decodable: " + failure.getMessage(), failure);
        }
    }
}
