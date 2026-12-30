package dev.voidcraft.contract.tactical;

import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSelector;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.FireOutcome;
import dev.voidcraft.model.firecontrol.FireRefusal;
import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.firecontrol.SalvoCount;
import dev.voidcraft.model.firecontrol.SalvoResult;
import dev.voidcraft.model.firecontrol.WeaponBank;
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

    /**
     * The format version this build writes, and the only one it reads. Version 2 (Issue #272,
     * ADR-0071) is version 1's results followed by the seat's last bank fire, when it has one.
     */
    public static final int VERSION = 2;
    // The optional named strike uses the same validated row as a single press, before the bank totals.
    private static final int WITH_IMPACT = 3;

    /**
     * Bytes a salvo takes before its bank rows: sequence, selector kind and argument, refusal, row
     * count.
     */
    public static final int SALVO_HEADER_BYTES = 8 + 1 + 2 + 1 + 1;

    /** Bytes one salvo bank row takes: the bank's index, then one count per {@link SalvoCount}. */
    public static final int SALVO_ROW_BYTES = 1 + SalvoCount.values().length;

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
            boolean impact = projection.bankImpact().isPresent();
            out.writeInt(impact ? WITH_IMPACT : VERSION);
            int singles = projection.results().size();
            out.writeByte(singles);
            for (int i = 0; i < singles + (impact ? 1 : 0); i++) {
                FireResult result = i == singles ? projection.bankImpact().orElseThrow() : projection.results().get(i);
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
            out.writeBoolean(projection.salvo().isPresent());
            if (projection.salvo().isPresent()) {
                writeSalvo(out, projection.salvo().get());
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
            int version = in.readInt();
            boolean impact = version == WITH_IMPACT;
            if (version != VERSION && !impact) {
                throw new IllegalArgumentException("unsupported fire result version");
            }
            int count = in.readUnsignedByte();
            if (count > FireResultProjection.MAXIMUM_RESULTS) {
                throw new IllegalArgumentException("result count is outside the permitted range");
            }
            List<FireResult> results = new ArrayList<>(count);
            for (int index = 0; index < count + (impact ? 1 : 0); index++) {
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
            Optional<SalvoResult> salvo = readFlag(in) ? Optional.of(readSalvo(in)) : Optional.empty();
            if (in.read() != -1) {
                throw new IllegalArgumentException("payload carries trailing bytes");
            }
            Optional<FireResult> strike = impact ? Optional.of(results.remove(count)) : Optional.empty();
            return new FireResultProjection(results, salvo, strike);
        } catch (IOException | IllegalArgumentException failure) {
            throw new MalformedFireResultException("fire result is not decodable", failure);
        }
    }

    private static void writeSalvo(DataOutputStream out, SalvoResult salvo) throws IOException {
        out.writeLong(salvo.sequence());
        BankSelector selector = salvo.selector().orElse(null);
        if (selector == null) {
            out.writeByte(0);
            out.writeShort(0);
        } else if (selector instanceof BankSelector.AllBearing) {
            out.writeByte(1);
            out.writeShort(0);
        } else if (selector instanceof BankSelector.Family family) {
            out.writeByte(2);
            out.writeShort(family.family().ordinal());
        } else if (selector instanceof BankSelector.Bank bank) {
            out.writeByte(3);
            out.writeShort(bank.bank().index());
        } else {
            BankSelector.Mount mount = (BankSelector.Mount) selector;
            out.writeByte(4);
            out.writeShort(mount.mount().ordinal() << 8 | mount.slot());
        }
        out.writeByte(salvo.refused().map(value -> value.ordinal() + 1).orElse(0));
        out.writeByte(salvo.banks().size());
        for (SalvoResult.Bank row : salvo.banks()) {
            out.writeByte(row.bank().index());
            for (int count : row.counts()) {
                out.writeByte(count);
            }
        }
    }

    private static SalvoResult readSalvo(DataInputStream in) throws IOException {
        long sequence = in.readLong();
        int kind = in.readUnsignedByte();
        int argument = in.readUnsignedShort();
        Optional<BankSelector> selector = switch (kind) {
            case 0 -> {
                if (argument != 0) {
                    throw new IllegalArgumentException("an unknown selector carries no argument");
                }
                yield Optional.empty();
            }
            case 1 -> {
                if (argument != 0) {
                    throw new IllegalArgumentException("all-bearing carries no argument");
                }
                yield Optional.of(BankSelector.ALL_BEARING);
            }
            case 2 -> Optional.of(new BankSelector.Family(constant(BankFamily.values(), argument)));
            case 3 -> Optional.of(new BankSelector.Bank(WeaponBank.ofIndex(argument)));
            case 4 -> Optional.of(new BankSelector.Mount(
                    constant(FireMount.values(), argument >>> 8), argument & 0xFF));
            default -> throw new IllegalArgumentException("unknown selector kind");
        };
        Optional<FireRefusal> refused = optionalConstant(FireRefusal.values(), in.readUnsignedByte());
        int rows = in.readUnsignedByte();
        if (rows > WeaponBank.COUNT) {
            throw new IllegalArgumentException("salvo row count is outside the permitted range");
        }
        List<SalvoResult.Bank> banks = new ArrayList<>(rows);
        for (int row = 0; row < rows; row++) {
            WeaponBank bank = WeaponBank.ofIndex(in.readUnsignedByte());
            List<Integer> counts = new ArrayList<>(SalvoCount.values().length);
            for (int count = 0; count < SalvoCount.values().length; count++) {
                counts.add(in.readUnsignedByte());
            }
            banks.add(new SalvoResult.Bank(bank, counts));
        }
        return new SalvoResult(sequence, selector, refused, banks);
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
