package dev.voidcraft.persistence.combat;

import dev.voidcraft.model.combat.CombatCapability;
import dev.voidcraft.model.combat.CombatStatusCause;
import dev.voidcraft.model.combat.DestructionKind;
import dev.voidcraft.model.combat.EquipmentLoss;
import dev.voidcraft.model.combat.LostEquipment;
import dev.voidcraft.model.combat.ShipCombatRecord;
import dev.voidcraft.model.combat.ShipCombatStatus;
import dev.voidcraft.model.combat.StrikeProvenance;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.zip.CRC32;

/**
 * Checksum-framed, versioned bytes for one ship's {@link ShipCombatRecord} (Issue #312), in the shape
 * {@code HazardCodec} uses: a CRC32 of everything after it, a schema version, then the record.
 * Every count and string is bounded on the way out and checked on the way in, and an enum is written
 * by its ordinal with the range checked when read.
 */
public final class CombatStatusCodec {

    static final int VERSION = 1;
    private static final int MAX_STRING_BYTES = 256;

    /**
     * @param record the record
     * @return its framed bytes
     */
    public byte[] encode(ShipCombatRecord record) {
        Objects.requireNonNull(record, "record");
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeInt(VERSION);
            out.writeLong(record.ship().value());
            out.writeByte(record.status().ordinal());
            out.writeLong(record.since());
            out.writeByte(mask(record.fielded()));
            out.writeInt(record.generatorsFielded());
            out.writeInt(record.peakBlocks());
            CombatStatusCause cause = record.cause();
            out.writeByte(mask(cause.lost()));
            out.writeByte(cause.destruction().map(kind -> kind.ordinal() + 1).orElse(0));
            out.writeInt(cause.blocks());
            out.writeInt(cause.peakBlocks());
            out.writeInt(cause.equipmentOmitted());
            out.writeInt(cause.equipment().size());
            for (LostEquipment equipment : cause.equipment()) {
                out.writeLong(equipment.component().value());
                string(out, equipment.type().namespace());
                string(out, equipment.type().path());
                out.writeInt(equipment.cell().x());
                out.writeInt(equipment.cell().y());
                out.writeInt(equipment.cell().z());
                out.writeByte(equipment.capability().ordinal());
                out.writeByte(equipment.loss().ordinal());
                out.writeBoolean(equipment.struck().isPresent());
                if (equipment.struck().isPresent()) {
                    StrikeProvenance struck = equipment.struck().orElseThrow();
                    out.writeBoolean(struck.sourceShip().isPresent());
                    if (struck.sourceShip().isPresent()) {
                        out.writeLong(struck.sourceShip().orElseThrow().value());
                    }
                    string(out, struck.causeRef());
                    out.writeLong(struck.tick());
                }
            }
        } catch (IOException impossible) {
            throw new AssertionError("writing to memory cannot fail", impossible);
        }
        byte[] payload = body.toByteArray();
        CRC32 checksum = new CRC32();
        checksum.update(payload);
        ByteArrayOutputStream framed = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(framed)) {
            out.writeLong(checksum.getValue());
            out.write(payload);
        } catch (IOException impossible) {
            throw new AssertionError("writing to memory cannot fail", impossible);
        }
        return framed.toByteArray();
    }

    /**
     * @param bytes framed bytes
     * @return the record they hold
     * @throws CorruptCombatStatusDataException when they fail the checksum or do not decode
     * @throws UnsupportedCombatStatusSchemaException when they name another schema
     */
    public ShipCombatRecord decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length < Long.BYTES + Integer.BYTES) {
            throw new CorruptCombatStatusDataException("combat status data is truncated");
        }
        byte[] payload = Arrays.copyOfRange(bytes, Long.BYTES, bytes.length);
        try (DataInputStream frame = new DataInputStream(new ByteArrayInputStream(bytes))) {
            CRC32 checksum = new CRC32();
            checksum.update(payload);
            if (frame.readLong() != checksum.getValue()) {
                throw new CorruptCombatStatusDataException("combat status data failed its checksum");
            }
        } catch (IOException failed) {
            throw new CorruptCombatStatusDataException("failed to read the combat status checksum", failed);
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int version = in.readInt();
            if (version != VERSION) {
                throw new UnsupportedCombatStatusSchemaException("unsupported combat status schema " + version);
            }
            ShipKey ship = new ShipKey(in.readLong());
            ShipCombatStatus status = value(ShipCombatStatus.values(), in.readUnsignedByte());
            long since = in.readLong();
            Set<CombatCapability> fielded = capabilities(in.readUnsignedByte());
            int generatorsFielded = in.readInt();
            int peakBlocks = in.readInt();
            Set<CombatCapability> lost = capabilities(in.readUnsignedByte());
            int destruction = in.readUnsignedByte();
            Optional<DestructionKind> kind = destruction == 0 ? Optional.empty()
                    : Optional.of(value(DestructionKind.values(), destruction - 1));
            int blocks = in.readInt();
            int causePeak = in.readInt();
            int omitted = in.readInt();
            int count = in.readInt();
            if (count < 0 || count > CombatStatusCause.MAX_EQUIPMENT) {
                throw new CorruptCombatStatusDataException("combat status data claims " + count + " entries");
            }
            List<LostEquipment> equipment = new ArrayList<>(count);
            for (int index = 0; index < count; index++) {
                ComponentKey component = new ComponentKey(in.readLong());
                ComponentTypeId type = new ComponentTypeId(string(in), string(in));
                BlockCell cell = new BlockCell(in.readInt(), in.readInt(), in.readInt());
                CombatCapability capability = value(CombatCapability.values(), in.readUnsignedByte());
                EquipmentLoss loss = value(EquipmentLoss.values(), in.readUnsignedByte());
                Optional<StrikeProvenance> struck = Optional.empty();
                if (in.readBoolean()) {
                    Optional<ShipKey> source = in.readBoolean() ? Optional.of(new ShipKey(in.readLong()))
                            : Optional.empty();
                    struck = Optional.of(new StrikeProvenance(source, string(in), in.readLong()));
                }
                equipment.add(new LostEquipment(component, type, cell, capability, loss, struck));
            }
            if (in.read() != -1) {
                throw new CorruptCombatStatusDataException("combat status data has trailing bytes");
            }
            CombatStatusCause cause = new CombatStatusCause(lost, kind, blocks, causePeak, equipment, omitted);
            return new ShipCombatRecord(ship, status, since, cause, fielded, generatorsFielded, peakBlocks);
        } catch (EOFException truncated) {
            throw new CorruptCombatStatusDataException("combat status data is truncated", truncated);
        } catch (IOException failed) {
            throw new CorruptCombatStatusDataException("failed to read combat status data", failed);
        } catch (IllegalArgumentException malformed) {
            throw new CorruptCombatStatusDataException("combat status data is malformed", malformed);
        }
    }

    private static int mask(Set<CombatCapability> capabilities) {
        int mask = 0;
        for (CombatCapability capability : capabilities) {
            mask |= 1 << capability.ordinal();
        }
        return mask;
    }

    private static Set<CombatCapability> capabilities(int mask) {
        if ((mask >>> CombatCapability.values().length) != 0) {
            throw new CorruptCombatStatusDataException("combat status data names an unknown capability");
        }
        Set<CombatCapability> out = EnumSet.noneOf(CombatCapability.class);
        for (CombatCapability capability : CombatCapability.values()) {
            if ((mask & (1 << capability.ordinal())) != 0) {
                out.add(capability);
            }
        }
        return out;
    }

    private static <E extends Enum<E>> E value(E[] values, int ordinal) {
        if (ordinal < 0 || ordinal >= values.length) {
            throw new CorruptCombatStatusDataException("combat status data names unknown ordinal " + ordinal);
        }
        return values[ordinal];
    }

    private static void string(DataOutputStream out, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_STRING_BYTES) {
            throw new IllegalArgumentException("a combat status string exceeds " + MAX_STRING_BYTES + " UTF-8 bytes");
        }
        out.writeShort(bytes.length);
        out.write(bytes);
    }

    private static String string(DataInputStream in) throws IOException {
        int length = in.readUnsignedShort();
        if (length > MAX_STRING_BYTES) {
            throw new CorruptCombatStatusDataException("combat status data claims a string of " + length + " bytes");
        }
        byte[] bytes = in.readNBytes(length);
        if (bytes.length != length) {
            throw new EOFException("combat status string is truncated");
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
