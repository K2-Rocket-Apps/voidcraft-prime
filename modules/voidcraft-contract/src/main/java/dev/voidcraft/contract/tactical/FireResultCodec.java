package dev.voidcraft.contract.tactical;

import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.FireOutcome;
import dev.voidcraft.model.firecontrol.FireRefusal;
import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.sensor.ContactToken;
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
 * The fire-result wire format: {@link FireResultProjection} to bytes and back.
 *
 * <p>Strict on {@link TacticalReadinessCodec}'s rules: the count is bounded before anything is
 * allocated, every enum arrives as a range-checked ordinal and an optional one as zero-or-ordinal-
 * plus-one, flags must be 0 or 1, trailing bytes are refused, and every record revalidates what it
 * decodes, so a result that claims a shield hit with no face — or a refusal with no reason — never
 * reaches a console. Every failure is one {@link MalformedFireResultException}.
 */
public final class FireResultCodec {

    /** The format version this build writes, and the only one it reads. */
    public static final int VERSION = 1;

    /** Bytes one result takes on the wire, fixed, which bounds a whole projection. */
    public static final int RESULT_BYTES = 40;

    /**
     * Encodes one projection.
     *
     * @param projection the projection
     * @return the bytes
     */
    public byte[] encode(FireResultProjection projection) {
        Objects.requireNonNull(projection, "projection");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(VERSION);
            out.writeByte(projection.results().size());
            for (FireResult result : projection.results()) {
                out.writeLong(result.sequence());
                out.writeByte(result.mount().ordinal());
                out.writeByte(result.slot());
                out.writeByte(result.outcome().ordinal());
                out.writeByte(result.refusal().map(value -> value.ordinal() + 1).orElse(0));
                out.writeShort(result.cooldownSeconds());
                out.writeByte(result.relation().ordinal());
                out.writeLong(result.contact().map(ContactToken::value).orElse(0L));
                out.writeByte(result.face().map(value -> value.ordinal() + 1).orElse(0));
                out.writeShort(result.absorbed());
                out.writeBoolean(result.faceCollapsed());
                out.writeShort(result.blocksDamaged());
                out.writeShort(result.blocksDestroyed());
                out.writeShort(result.componentsHit());
                out.writeByte(result.mountFacing().map(value -> value.ordinal() + 1).orElse(0));
                out.writeShort(result.offAxisDegrees() + 1);
                out.writeShort(result.rangeMetres() + 1);
                out.writeShort(result.maxRangeMetres());
            }
        } catch (IOException cannotHappen) {
            throw new UncheckedIOException(cannotHappen);
        }
        return bytes.toByteArray();
    }

    /**
     * Decodes one projection.
     *
     * @param data bytes from {@link #encode}
     * @return the projection
     * @throws MalformedFireResultException the bytes are not a valid projection
     */
    public FireResultProjection decode(byte[] data) {
        Objects.requireNonNull(data, "data");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            if (in.readInt() != VERSION) {
                throw new IllegalArgumentException("unsupported fire result version");
            }
            int count = in.readUnsignedByte();
            if (count > FireResultProjection.MAXIMUM_RESULTS) {
                throw new IllegalArgumentException("result count is outside the permitted range");
            }
            List<FireResult> results = new ArrayList<>(count);
            for (int index = 0; index < count; index++) {
                long sequence = in.readLong();
                FireMount mount = constant(FireMount.values(), in.readUnsignedByte());
                int slot = in.readUnsignedByte();
                FireOutcome outcome = constant(FireOutcome.values(), in.readUnsignedByte());
                Optional<FireRefusal> refusal = optionalConstant(FireRefusal.values(), in.readUnsignedByte());
                int cooldown = in.readUnsignedShort();
                FireTargetRelation relation = constant(FireTargetRelation.values(), in.readUnsignedByte());
                long token = in.readLong();
                Optional<ShieldRegion> face = optionalConstant(ShieldRegion.values(), in.readUnsignedByte());
                int absorbed = in.readUnsignedShort();
                boolean collapsed = readFlag(in);
                int damaged = in.readUnsignedShort();
                int destroyed = in.readUnsignedShort();
                int components = in.readUnsignedShort();
                Optional<ShieldRegion> facing = optionalConstant(ShieldRegion.values(), in.readUnsignedByte());
                int offAxis = in.readUnsignedShort() - 1;
                int range = in.readUnsignedShort() - 1;
                int maxRange = in.readUnsignedShort();
                results.add(new FireResult(sequence, mount, slot, outcome, refusal, cooldown, relation,
                        token == 0L ? Optional.empty() : Optional.of(new ContactToken(token)),
                        face, absorbed, collapsed, damaged, destroyed, components, facing, offAxis, range, maxRange));
            }
            if (in.read() != -1) {
                throw new IllegalArgumentException("payload carries trailing bytes");
            }
            return new FireResultProjection(results);
        } catch (IOException | IllegalArgumentException failure) {
            throw new MalformedFireResultException("fire result is not decodable", failure);
        }
    }

    private static boolean readFlag(DataInputStream in) throws IOException {
        int flag = in.readUnsignedByte();
        if (flag > 1) {
            throw new IllegalArgumentException("a flag must be zero or one");
        }
        return flag == 1;
    }

    private static <T> T constant(T[] values, int ordinal) {
        if (ordinal >= values.length) {
            throw new IllegalArgumentException("unknown ordinal");
        }
        return values[ordinal];
    }

    private static <T> Optional<T> optionalConstant(T[] values, int encoded) {
        return encoded == 0 ? Optional.empty() : Optional.of(constant(values, encoded - 1));
    }
}
