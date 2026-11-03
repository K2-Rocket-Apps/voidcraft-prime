package dev.voidcraft.persistence.hullfield;

import dev.voidcraft.model.hullfield.BreachFieldPhase;
import dev.voidcraft.model.hullfield.HullFieldSnapshot;
import dev.voidcraft.model.hullfield.PolarizationMath;
import dev.voidcraft.model.hullfield.StealthMode;
import dev.voidcraft.model.hullfield.StealthPhase;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;

/**
 * The byte format of one ship's stored hull fields (ADR-0148 D10).
 *
 * <pre>
 * magic "VCHF", u16 version, i64 ship, bool polarized, u8 power level,
 * 6 x f64 section charge (ShieldRegion order), u8 stealth mode, u8 stealth phase, i32 phase remaining,
 * bool raise shields after, i32 next field id, u16 field count, then per field:
 *   i32 id, u8 phase, i32 integrity, i32 max integrity, i32 recover remaining, u16 cell count, cells (3 x i32)
 * trailer: i64 CRC32 of everything before it
 * </pre>
 *
 * <p>Anything wrong with the bytes is refused with {@link UnreadableHullFieldFileException}: a bad magic, a
 * version newer than this build reads, a bad checksum, an out-of-range enum or value, or trailing bytes.
 */
public final class HullFieldFileCodec {

    /** The version this build writes and the newest it reads. */
    public static final int VERSION = 1;

    /** The most fields a file may hold. */
    public static final int MAX_FIELDS = 64;

    /** The most cells a field may hold. */
    public static final int MAX_CELLS = 512;

    private static final int MAGIC = 0x56434846; // "VCHF"

    /**
     * @param snapshot one ship's state
     * @return its bytes
     */
    public byte[] encode(HullFieldSnapshot snapshot) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);
            out.writeShort(VERSION);
            out.writeLong(snapshot.ship().value());
            out.writeBoolean(snapshot.polarized());
            out.writeByte(snapshot.powerLevel());
            for (ShieldRegion region : ShieldRegion.values()) {
                out.writeDouble(snapshot.charges().getOrDefault(region, 0.0));
            }
            out.writeByte(snapshot.stealthMode().ordinal());
            out.writeByte(snapshot.stealthPhase().ordinal());
            out.writeInt(snapshot.phaseRemainingTicks());
            out.writeBoolean(snapshot.raiseShieldsAfter());
            out.writeInt(snapshot.nextField());
            List<HullFieldSnapshot.Field> fields = snapshot.fields();
            if (fields.size() > MAX_FIELDS) {
                throw new IllegalArgumentException("too many fields to store: " + fields.size());
            }
            out.writeShort(fields.size());
            for (HullFieldSnapshot.Field field : fields) {
                out.writeInt(field.id());
                out.writeByte(field.phase().ordinal());
                out.writeInt(field.integrity());
                out.writeInt(field.maxIntegrity());
                out.writeInt(field.recoverRemainingTicks());
                if (field.cells().size() > MAX_CELLS) {
                    throw new IllegalArgumentException("too many cells in field " + field.id());
                }
                out.writeShort(field.cells().size());
                for (BlockCell cell : field.cells()) {
                    out.writeInt(cell.x());
                    out.writeInt(cell.y());
                    out.writeInt(cell.z());
                }
            }
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        byte[] body = bytes.toByteArray();
        CRC32 crc = new CRC32();
        crc.update(body);
        ByteArrayOutputStream framed = new ByteArrayOutputStream(body.length + 8);
        try (DataOutputStream out = new DataOutputStream(framed)) {
            out.write(body);
            out.writeLong(crc.getValue());
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return framed.toByteArray();
    }

    /**
     * @param bytes a stored file
     * @return the ship's state
     * @throws UnreadableHullFieldFileException when the bytes are wrong in any way
     */
    public HullFieldSnapshot decode(byte[] bytes) {
        if (bytes == null || bytes.length < 12) {
            throw new UnreadableHullFieldFileException("too short");
        }
        CRC32 crc = new CRC32();
        crc.update(bytes, 0, bytes.length - 8);
        long stored = 0L;
        for (int i = bytes.length - 8; i < bytes.length; i++) {
            stored = (stored << 8) | (bytes[i] & 0xFFL);
        }
        if (stored != crc.getValue()) {
            throw new UnreadableHullFieldFileException("checksum mismatch");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes, 0, bytes.length - 8))) {
            if (in.readInt() != MAGIC) {
                throw new UnreadableHullFieldFileException("not a hull field file");
            }
            int version = in.readUnsignedShort();
            if (version > VERSION || version < 1) {
                throw new UnreadableHullFieldFileException("version " + version + " is not one this build reads");
            }
            ShipKey ship = new ShipKey(in.readLong());
            boolean polarized = in.readBoolean();
            int level = in.readUnsignedByte();
            if (level < PolarizationMath.MIN_POWER_LEVEL || level > PolarizationMath.MAX_POWER_LEVEL) {
                throw new UnreadableHullFieldFileException("power level " + level);
            }
            Map<ShieldRegion, Double> charges = new EnumMap<>(ShieldRegion.class);
            for (ShieldRegion region : ShieldRegion.values()) {
                double charge = in.readDouble();
                if (!Double.isFinite(charge) || charge < 0.0) {
                    throw new UnreadableHullFieldFileException("section charge " + charge);
                }
                charges.put(region, charge);
            }
            StealthMode mode = StealthMode.ofOrdinal(in.readUnsignedByte());
            StealthPhase phase = StealthPhase.ofOrdinal(in.readUnsignedByte());
            int remaining = in.readInt();
            boolean raiseAfter = in.readBoolean();
            int nextField = in.readInt();
            int count = in.readUnsignedShort();
            if (count > MAX_FIELDS) {
                throw new UnreadableHullFieldFileException("field count " + count);
            }
            List<HullFieldSnapshot.Field> fields = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                int id = in.readInt();
                BreachFieldPhase fieldPhase = BreachFieldPhase.ofOrdinal(in.readUnsignedByte());
                int integrity = in.readInt();
                int max = in.readInt();
                int recover = in.readInt();
                int cells = in.readUnsignedShort();
                if (cells == 0 || cells > MAX_CELLS) {
                    throw new UnreadableHullFieldFileException("cell count " + cells);
                }
                List<BlockCell> list = new ArrayList<>(cells);
                for (int c = 0; c < cells; c++) {
                    list.add(new BlockCell(in.readInt(), in.readInt(), in.readInt()));
                }
                fields.add(new HullFieldSnapshot.Field(id, fieldPhase, integrity, max, recover, list));
            }
            if (in.available() != 0) {
                throw new UnreadableHullFieldFileException("trailing bytes");
            }
            return new HullFieldSnapshot(ship, polarized, level, charges, mode, phase, remaining,
                    raiseAfter, fields, nextField);
        } catch (IOException truncated) {
            throw new UnreadableHullFieldFileException("truncated: " + truncated.getMessage());
        } catch (IllegalArgumentException malformed) {
            if (malformed instanceof UnreadableHullFieldFileException refused) {
                throw refused;
            }
            throw new UnreadableHullFieldFileException(malformed.getMessage());
        }
    }
}
