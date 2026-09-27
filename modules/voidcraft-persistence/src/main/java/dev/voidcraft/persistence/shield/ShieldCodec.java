package dev.voidcraft.persistence.shield;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldInteriorPolicy;
import dev.voidcraft.model.shield.ShieldOutsidePolicy;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.zip.CRC32;

/**
 * Versioned Voidcraft bytes for one ship's shield bank.
 *
 * <p>Outer frame matches identity and components: 8-byte CRC-32, 4-byte schema version, then the
 * body. A newer version is refused. Version 1 is Issue #20's base state; version 2 appends the
 * Issue #21 power stocks per region; version 3 appends the Issue #22 frequency commands
 * (commanded target, oscillation phase, reinforcement). A version-1 or version-2 file loads with
 * those commands cold: target locked to the stored frequency, no phase, no reinforcement — the
 * same migration shape version 2 used for the power stocks. Version 4 appends the crew's bubble
 * colour (ADR-0063 D13) after the regions, as the colour's {@link ShieldColour#wireId()}; a
 * version-1, -2 or -3 file loads as {@link ShieldColour#DEFAULT}, and an id this build does not know
 * is corrupt data rather than a guess. Version 5 changes no byte of the layout: it marks a bank
 * written after ADR-0062 corrected {@link ShieldRegion}'s handedness, when {@code PORT} became the
 * {@code +X} face and {@code STARBOARD} the {@code -X} one. A version-1 to -4 file stored its
 * {@code +X} face in the {@code STARBOARD} slot, so on load its two side faces, and their places in
 * the tie order, are swapped: every face keeps the charge, emitters and settings it had on the same
 * side of the hull.
 */
public final class ShieldCodec {

    /** The schema version this build writes, and the newest one it will read. */
    static final int CURRENT_VERSION = 5;

    /** ADR-0063 D13's bubble-colour schema, written with the old handedness. */
    static final int VERSION_COLOUR = 4;

    /** Issue #20's base schema, readable with cold power stocks and cold frequency commands. */
    static final int VERSION_BASE = 1;

    /** Issue #21's power-stocks schema, readable with cold Issue #22 frequency commands. */
    static final int VERSION_POWER = 2;

    /** Issue #22's frequency-commands schema, readable with the default bubble colour. */
    static final int VERSION_FREQUENCY = 3;

    private static final int CHECKSUM_BYTES = Long.BYTES;

    /**
     * Encodes one bank at {@link #CURRENT_VERSION}.
     *
     * @param snapshot the bank
     * @return framed checksummed bytes
     */
    public byte[] encode(ShieldBankSnapshot snapshot) {
        return frame(CURRENT_VERSION, encodeBody(snapshot));
    }

    /**
     * Decodes bytes previously produced by {@link #encode(ShieldBankSnapshot)}.
     *
     * @param data the framed bytes
     * @return the bank
     */
    public ShieldBankSnapshot decode(byte[] data) {
        DecodedBody decoded = decodeFramed(data);
        if (decoded.version() < VERSION_BASE || decoded.version() > CURRENT_VERSION) {
            throw new UnsupportedShieldSchemaException(
                    "unsupported shield schema " + decoded.version());
        }
        try {
            return decodeBody(decoded.body(), decoded.version());
        } catch (EOFException truncated) {
            throw new CorruptShieldDataException("shield data is truncated", truncated);
        } catch (IOException failed) {
            throw new CorruptShieldDataException("failed to read shield data", failed);
        } catch (IllegalArgumentException malformed) {
            throw new CorruptShieldDataException("shield data is malformed", malformed);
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

    private static byte[] encodeBody(ShieldBankSnapshot snapshot) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeLong(snapshot.ship().value());
            out.writeLong(snapshot.revision());
            ShieldFieldGeometry geometry = snapshot.geometry();
            out.writeDouble(geometry.origin().x());
            out.writeDouble(geometry.origin().y());
            out.writeDouble(geometry.origin().z());
            out.writeDouble(geometry.halfExtents().x());
            out.writeDouble(geometry.halfExtents().y());
            out.writeDouble(geometry.halfExtents().z());
            out.writeDouble(geometry.surfaceEpsilonMetres());
            out.writeDouble(geometry.maxNormalizedDistance());
            out.writeInt(geometry.interiorPolicy().ordinal());
            out.writeInt(geometry.outsidePolicy().ordinal());
            for (ShieldRegion region : geometry.tieOrder()) {
                out.writeInt(region.ordinal());
            }
            for (ShieldRegion region : ShieldRegion.values()) {
                ShieldRegionState state = snapshot.region(region);
                out.writeDouble(state.capacity());
                out.writeDouble(state.charge());
                out.writeBoolean(state.enabled());
                out.writeBoolean(state.collapsed());
                out.writeDouble(state.frequency());
                out.writeInt(state.emitters().size());
                for (ComponentKey emitter : state.emitters()) {
                    out.writeLong(emitter.value());
                }
                out.writeInt(state.heat());
                out.writeInt(state.overcharge());
                out.writeInt(state.overchargeStress());
                out.writeInt(state.tripTicksRemaining());
                out.writeInt(state.recoveryTicksRemaining());
                out.writeInt(state.overchargeTargetPermille());
                out.writeInt(state.targetFrequencyDeciGhz());
                out.writeInt(state.modulationPhaseTicks());
                out.writeInt(state.reinforcementPermille());
            }
            out.writeInt(snapshot.colour().wireId());
        } catch (IOException e) {
            throw new AssertionError("writing to a ByteArrayOutputStream cannot fail", e);
        }
        return body.toByteArray();
    }

    private static ShieldBankSnapshot decodeBody(byte[] body, int version) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(body));
        ShipKey ship = new ShipKey(in.readLong());
        long revision = in.readLong();
        ModelPoint origin = new ModelPoint(in.readDouble(), in.readDouble(), in.readDouble());
        ModelVector halfExtents = new ModelVector(in.readDouble(), in.readDouble(), in.readDouble());
        double epsilon = in.readDouble();
        double maxNorm = in.readDouble();
        ShieldInteriorPolicy interior = ordinal(ShieldInteriorPolicy.values(), in.readInt(), "interior");
        ShieldOutsidePolicy outside = ordinal(ShieldOutsidePolicy.values(), in.readInt(), "outside");
        boolean mirrored = version < CURRENT_VERSION;
        List<ShieldRegion> tieOrder = new ArrayList<>(ShieldRegion.values().length);
        for (int i = 0; i < ShieldRegion.values().length; i++) {
            ShieldRegion stored = ordinal(ShieldRegion.values(), in.readInt(), "tie");
            tieOrder.add(mirrored ? sideSwapped(stored) : stored);
        }
        ShieldFieldGeometry geometry = new ShieldFieldGeometry(
                origin, halfExtents, epsilon, maxNorm, interior, outside, tieOrder);
        EnumMap<ShieldRegion, ShieldRegionState> regions = new EnumMap<>(ShieldRegion.class);
        for (ShieldRegion slot : ShieldRegion.values()) {
            // The face this slot's state belongs to on the hull, which an older file names the other side.
            ShieldRegion region = mirrored ? sideSwapped(slot) : slot;
            double capacity = in.readDouble();
            double charge = in.readDouble();
            boolean enabled = in.readBoolean();
            boolean collapsed = in.readBoolean();
            double frequency = in.readDouble();
            int emitterCount = in.readInt();
            if (emitterCount < 0 || emitterCount > 4_096) {
                throw new CorruptShieldDataException("emitter count out of range: " + emitterCount);
            }
            List<ComponentKey> emitters = new ArrayList<>(emitterCount);
            for (int i = 0; i < emitterCount; i++) {
                emitters.add(new ComponentKey(in.readLong()));
            }
            if (version == VERSION_BASE) {
                regions.put(region, new ShieldRegionState(
                        region, capacity, charge, enabled, collapsed, frequency, emitters));
            } else if (version == VERSION_POWER) {
                int heat = in.readInt();
                int overcharge = in.readInt();
                int stress = in.readInt();
                int trip = in.readInt();
                int recovery = in.readInt();
                int target = in.readInt();
                regions.put(region, new ShieldRegionState(
                        region, capacity, charge, enabled, collapsed, frequency, emitters,
                        heat, overcharge, stress, trip, recovery, target));
            } else {
                int heat = in.readInt();
                int overcharge = in.readInt();
                int stress = in.readInt();
                int trip = in.readInt();
                int recovery = in.readInt();
                int target = in.readInt();
                int frequencyTargetDeciGhz = in.readInt();
                int modulationPhaseTicks = in.readInt();
                int reinforcementPermille = in.readInt();
                regions.put(region, new ShieldRegionState(
                        region, capacity, charge, enabled, collapsed, frequency, emitters,
                        heat, overcharge, stress, trip, recovery, target,
                        frequencyTargetDeciGhz, modulationPhaseTicks, reinforcementPermille));
            }
        }
        ShieldColour colour = version >= VERSION_COLOUR ? colour(in.readInt()) : ShieldColour.DEFAULT;
        if (in.available() != 0) {
            throw new CorruptShieldDataException("shield body has trailing bytes");
        }
        return new ShieldBankSnapshot(ship, revision, geometry, regions, colour);
    }

    /**
     * The face a pre-version-5 file's slot now names: port and starboard change places, every other
     * face is itself.
     */
    static ShieldRegion sideSwapped(ShieldRegion stored) {
        return switch (stored) {
            case PORT -> ShieldRegion.STARBOARD;
            case STARBOARD -> ShieldRegion.PORT;
            default -> stored;
        };
    }

    private static ShieldColour colour(int wireId) {
        return ShieldColour.fromWire(wireId).orElseThrow(
                () -> new CorruptShieldDataException("unknown shield colour id " + wireId));
    }

    private static <T> T ordinal(T[] values, int ordinal, String name) {
        if (ordinal < 0 || ordinal >= values.length) {
            throw new CorruptShieldDataException("unknown " + name + " ordinal " + ordinal);
        }
        return values[ordinal];
    }

    private DecodedBody decodeFramed(byte[] data) {
        if (data.length < CHECKSUM_BYTES + Integer.BYTES) {
            throw new CorruptShieldDataException(
                    "shield data too short to hold a header: " + data.length + " bytes");
        }
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
            long expected = in.readLong();
            byte[] payload = in.readAllBytes();
            CRC32 checksum = new CRC32();
            checksum.update(payload);
            if (checksum.getValue() != expected) {
                throw new CorruptShieldDataException("shield checksum mismatch");
            }
            DataInputStream payloadIn = new DataInputStream(new ByteArrayInputStream(payload));
            int version = payloadIn.readInt();
            byte[] body = payloadIn.readAllBytes();
            return new DecodedBody(version, body);
        } catch (EOFException truncated) {
            throw new CorruptShieldDataException("shield data is truncated", truncated);
        } catch (IOException failed) {
            throw new CorruptShieldDataException("failed to read shield data", failed);
        }
    }

    private record DecodedBody(int version, byte[] body) {
    }
}
