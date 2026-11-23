package dev.voidcraft.persistence.repair;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairMaterialCatalog;
import dev.voidcraft.model.repair.RepairRecipe;
import dev.voidcraft.model.repair.RepairShipSnapshot;
import dev.voidcraft.model.repair.RepairTarget;
import dev.voidcraft.model.repair.RepairTaskId;
import dev.voidcraft.model.repair.RepairTaskPersistEntry;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.repair.RepairTools;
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
import java.util.List;
import java.util.Objects;
import java.util.zip.CRC32;

/**
 * Checksum-framed versioned bytes for bounded outstanding physical repair tasks.
 *
 * <p>Schema 3 (Issue #780, design spec section 9) adds each recipe's crew grade and every material it escrows. A
 * schema 2 save named one grade-blind material per task; it is read and re-costed through
 * {@link RepairMaterialCatalog}, so a capital-armour task saved before the change costs capital armour after it, and a
 * console that schema 2's narrower table filed as a hull seal becomes console work. Schema 2 never recorded a
 * component's grade, so a re-costed component task reads as STANDARD until it is reported again.
 */
public final class RepairTaskCodec {

    static final int VERSION = 3;
    static final int LEGACY_SINGLE_MATERIAL_VERSION = 2;
    static final int MAX_TASKS = 512;
    private static final int BLOCK_TARGET = 0;
    private static final int COMPONENT_TARGET = 1;
    private static final int MAX_TEXT_BYTES = 1_024;

    /** Encodes one logical ship's durable server-issued repair work. */
    public byte[] encode(RepairShipSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        if (snapshot.tasks().size() > MAX_TASKS) {
            throw new IllegalArgumentException("repair task snapshot exceeds " + MAX_TASKS + " entries");
        }
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeLong(snapshot.ship().value());
            out.writeLong(snapshot.version());
            out.writeInt(snapshot.tasks().size());
            for (RepairTaskPersistEntry task : snapshot.tasks()) {
                writeTask(out, task);
            }
        } catch (IOException impossible) {
            throw new AssertionError("writing to memory cannot fail", impossible);
        }
        return frame(body.toByteArray());
    }

    /** Decodes one complete and checksum-valid repair task snapshot. */
    public RepairShipSnapshot decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length < Long.BYTES + Integer.BYTES) {
            throw new CorruptRepairTaskDataException("repair task data is truncated");
        }
        byte[] payload = java.util.Arrays.copyOfRange(bytes, Long.BYTES, bytes.length);
        verifyChecksum(bytes, payload);
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int version = in.readInt();
            if (version != VERSION && version != LEGACY_SINGLE_MATERIAL_VERSION) {
                throw new UnsupportedRepairTaskSchemaException("unsupported repair task schema " + version);
            }
            ShipKey ship = new ShipKey(in.readLong());
            long taskVersion = in.readLong();
            int count = in.readInt();
            if (count < 0 || count > MAX_TASKS) {
                throw new CorruptRepairTaskDataException("repair task data claims " + count + " entries");
            }
            List<RepairTaskPersistEntry> tasks = new ArrayList<>(count);
            for (int index = 0; index < count; index++) {
                RepairTaskPersistEntry task = readTask(in, version);
                tasks.add(version == VERSION ? task : recost(task));
            }
            if (in.read() != -1) {
                throw new CorruptRepairTaskDataException("repair task data has trailing bytes");
            }
            return new RepairShipSnapshot(ship, taskVersion, tasks);
        } catch (EOFException truncated) {
            throw new CorruptRepairTaskDataException("repair task data is truncated", truncated);
        } catch (IOException failed) {
            throw new CorruptRepairTaskDataException("failed to read repair task data", failed);
        } catch (UnsupportedRepairTaskSchemaException unsupported) {
            throw unsupported;
        } catch (IllegalArgumentException malformed) {
            throw new CorruptRepairTaskDataException("repair task data is malformed", malformed);
        }
    }

    private static void writeTask(DataOutputStream out, RepairTaskPersistEntry task) throws IOException {
        out.writeLong(task.id().value());
        out.writeByte(task.kind().ordinal());
        if (task.target() instanceof RepairTarget.Block block) {
            out.writeByte(BLOCK_TARGET);
            writeCell(out, block.cell());
        } else {
            RepairTarget.Component component = (RepairTarget.Component) task.target();
            out.writeByte(COMPONENT_TARGET);
            writeCell(out, component.cell());
            out.writeLong(component.key().value());
            out.writeLong(component.revision().value());
        }
        writeRecipe(out, task.recipe());
        writeBlockType(out, task.replacement());
        writeText(out, task.causeRef());
    }

    private static RepairTaskPersistEntry recost(RepairTaskPersistEntry legacy) {
        RepairKind kind = legacy.kind();
        RepairRecipe base = legacy.recipe();
        if (kind == RepairKind.HULL_SEAL && legacy.target() instanceof RepairTarget.Block) {
            RepairKind owed = RepairMaterialCatalog.kindFor(legacy.replacement());
            if (owed == RepairKind.CONSOLE) {
                kind = owed;
                base = new RepairRecipe(owed, RepairTools.CONSOLE_KIT,
                        new RepairMaterial(new BlockTypeId("voidcraft", "console_parts"), 1),
                        base.requiredTicks(), BlockTypeId.AIR);
            }
        }
        RepairRecipe recipe = RepairMaterialCatalog.defaults().recipeFor(base, legacy.replacement(),
                java.util.Optional.empty());
        return new RepairTaskPersistEntry(legacy.id(), kind, legacy.target(), recipe, legacy.replacement(),
                legacy.causeRef());
    }

    private static RepairTaskPersistEntry readTask(DataInputStream in, int version) throws IOException {
        RepairTaskId id = new RepairTaskId(in.readLong());
        int kind = in.readUnsignedByte();
        if (kind >= RepairKind.values().length) {
            throw new CorruptRepairTaskDataException("repair task data names unknown kind " + kind);
        }
        int targetTag = in.readUnsignedByte();
        BlockCell cell = readCell(in);
        RepairTarget target = switch (targetTag) {
            case BLOCK_TARGET -> new RepairTarget.Block(cell);
            case COMPONENT_TARGET -> new RepairTarget.Component(
                    new ComponentKey(in.readLong()), new ComponentRevision(in.readLong()), cell);
            default -> throw new CorruptRepairTaskDataException("repair task data names unknown target " + targetTag);
        };
        RepairKind repairKind = RepairKind.values()[kind];
        RepairRecipe recipe = version == VERSION ? readRecipe(in, repairKind) : readLegacyRecipe(in, repairKind);
        BlockTypeId replacement = readBlockType(in);
        return new RepairTaskPersistEntry(id, repairKind, target, recipe, replacement, readText(in));
    }

    private static void writeRecipe(DataOutputStream out, RepairRecipe recipe) throws IOException {
        writeText(out, recipe.tool().namespace());
        writeText(out, recipe.tool().path());
        out.writeInt(recipe.requiredTicks());
        writeBlockType(out, recipe.replacement());
        out.writeByte(recipe.grade().wireCode());
        out.writeByte(recipe.materials().size());
        for (RepairMaterial material : recipe.materials()) {
            writeBlockType(out, material.type());
            out.writeInt(material.count());
        }
    }

    private static RepairRecipe readRecipe(DataInputStream in, RepairKind kind) throws IOException {
        RepairToolId tool = new RepairToolId(readText(in), readText(in));
        int requiredTicks = in.readInt();
        BlockTypeId replacement = readBlockType(in);
        int gradeCode = in.readUnsignedByte();
        ComponentGrade grade = ComponentGrade.fromWireCode(gradeCode).orElseThrow(
                () -> new CorruptRepairTaskDataException("repair task data names unknown grade " + gradeCode));
        int count = in.readUnsignedByte();
        if (count < 1 || count > RepairRecipe.MAX_MATERIALS) {
            throw new CorruptRepairTaskDataException("repair task data claims " + count + " materials");
        }
        List<RepairMaterial> materials = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            materials.add(new RepairMaterial(readBlockType(in), in.readInt()));
        }
        return new RepairRecipe(kind, tool, requiredTicks, replacement, grade, materials);
    }

    private static RepairRecipe readLegacyRecipe(DataInputStream in, RepairKind kind) throws IOException {
        RepairToolId tool = new RepairToolId(readText(in), readText(in));
        RepairMaterial material = new RepairMaterial(readBlockType(in), in.readInt());
        int requiredTicks = in.readInt();
        return new RepairRecipe(kind, tool, material, requiredTicks, readBlockType(in));
    }

    private static void writeBlockType(DataOutputStream out, BlockTypeId type) throws IOException {
        writeText(out, type.namespace());
        writeText(out, type.path());
    }

    private static BlockTypeId readBlockType(DataInputStream in) throws IOException {
        return new BlockTypeId(readText(in), readText(in));
    }

    private static void writeCell(DataOutputStream out, BlockCell cell) throws IOException {
        out.writeInt(cell.x());
        out.writeInt(cell.y());
        out.writeInt(cell.z());
    }

    private static BlockCell readCell(DataInputStream in) throws IOException {
        return new BlockCell(in.readInt(), in.readInt(), in.readInt());
    }

    private static void writeText(DataOutputStream out, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 1 || bytes.length > MAX_TEXT_BYTES) {
            throw new IllegalArgumentException("repair task text must contain 1.." + MAX_TEXT_BYTES + " UTF-8 bytes");
        }
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static String readText(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 1 || length > MAX_TEXT_BYTES) {
            throw new CorruptRepairTaskDataException("repair task data claims text length " + length);
        }
        byte[] bytes = in.readNBytes(length);
        if (bytes.length != length) {
            throw new EOFException("repair task text is truncated");
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static void verifyChecksum(byte[] bytes, byte[] payload) {
        try (DataInputStream frame = new DataInputStream(new ByteArrayInputStream(bytes))) {
            CRC32 checksum = new CRC32();
            checksum.update(payload);
            if (frame.readLong() != checksum.getValue()) {
                throw new CorruptRepairTaskDataException("repair task data failed its checksum");
            }
        } catch (IOException failed) {
            throw new CorruptRepairTaskDataException("failed to read repair task checksum", failed);
        }
    }

    private static byte[] frame(byte[] body) {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(payload)) {
            out.writeInt(VERSION);
            out.write(body);
        } catch (IOException impossible) {
            throw new AssertionError("writing to memory cannot fail", impossible);
        }
        CRC32 checksum = new CRC32();
        byte[] bytes = payload.toByteArray();
        checksum.update(bytes);
        ByteArrayOutputStream framed = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(framed)) {
            out.writeLong(checksum.getValue());
            out.write(bytes);
        } catch (IOException impossible) {
            throw new AssertionError("writing to memory cannot fail", impossible);
        }
        return framed.toByteArray();
    }
}
