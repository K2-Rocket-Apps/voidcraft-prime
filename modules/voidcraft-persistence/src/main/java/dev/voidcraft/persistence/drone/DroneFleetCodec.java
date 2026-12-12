package dev.voidcraft.persistence.drone;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.drone.DroneBayDesign;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.drone.DroneBaySnapshot;
import dev.voidcraft.model.drone.DroneBehavior;
import dev.voidcraft.model.drone.DroneFleetSnapshot;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.drone.DronePolicy;
import dev.voidcraft.model.drone.DroneSnapshot;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.zip.CRC32;

/**
 * Checksum-framed versioned bytes for one ship's repair drone fleet: behaviour, bay locker, bays with their
 * fabrication orders, and every drone with its hold and escrow (design spec section 9).
 *
 * <p>Enums are written by name so reordering a Java enum never changes the meaning of a save. A snapshot is
 * all-or-nothing: a bad checksum, an unknown schema, an unknown name or a record that fails its own validation
 * refuses the whole file rather than installing half a fleet.
 */
public final class DroneFleetCodec {

    static final int VERSION = 2;
    static final int MAX_ENTRIES = 256;
    private static final int MAX_TEXT_BYTES = 256;

    /** Encodes one fleet. */
    public byte[] encode(DroneFleetSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeLong(snapshot.ship().value());
            writeBehavior(out, snapshot.behavior());
            out.writeInt(snapshot.lockerCapacity());
            writeMaterials(out, snapshot.locker());
            out.writeInt(snapshot.bays().size());
            for (DroneBaySnapshot bay : snapshot.bays()) {
                writeBay(out, bay);
            }
            out.writeInt(snapshot.drones().size());
            for (DroneSnapshot drone : snapshot.drones()) {
                writeDrone(out, drone);
            }
            out.writeLong(snapshot.nextActionSequence());
        } catch (IOException impossible) {
            throw new AssertionError("writing to memory cannot fail", impossible);
        }
        return frame(body.toByteArray());
    }

    /** Decodes one complete, checksum-valid fleet. */
    public DroneFleetSnapshot decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length < Long.BYTES + Integer.BYTES) {
            throw new CorruptDroneFleetDataException("drone fleet data is truncated");
        }
        byte[] payload = Arrays.copyOfRange(bytes, Long.BYTES, bytes.length);
        verifyChecksum(bytes, payload);
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int version = in.readInt();
            if (version < 1 || version > VERSION) {
                throw new UnsupportedDroneFleetSchemaException("unsupported drone fleet schema " + version);
            }
            ShipKey ship = new ShipKey(in.readLong());
            DroneBehavior behavior = readBehavior(in);
            int capacity = in.readInt();
            List<RepairMaterial> locker = readMaterials(in);
            int bayCount = count(in);
            List<DroneBaySnapshot> bays = new ArrayList<>(bayCount);
            for (int i = 0; i < bayCount; i++) {
                bays.add(readBay(in, version));
            }
            int droneCount = count(in);
            List<DroneSnapshot> drones = new ArrayList<>(droneCount);
            for (int i = 0; i < droneCount; i++) {
                drones.add(readDrone(in));
            }
            long sequence = in.readLong();
            if (in.available() != 0) {
                throw new CorruptDroneFleetDataException("drone fleet data has trailing bytes");
            }
            return new DroneFleetSnapshot(ship, behavior, locker, capacity, bays, drones, sequence);
        } catch (IOException | IllegalArgumentException | NullPointerException failure) {
            throw new CorruptDroneFleetDataException("drone fleet data is invalid: " + failure.getMessage(), failure);
        }
    }

    private static void writeBehavior(DataOutputStream out, DroneBehavior behavior) throws IOException {
        out.writeBoolean(behavior.auto());
        writeText(out, behavior.policy().name());
        out.writeInt(behavior.tierMask());
        out.writeInt(behavior.launchWeight());
        out.writeInt(behavior.backlog());
        out.writeInt(behavior.reservePercent());
    }

    private static DroneBehavior readBehavior(DataInputStream in) throws IOException {
        boolean auto = in.readBoolean();
        DronePolicy policy = DronePolicy.valueOf(readText(in));
        return new DroneBehavior(auto, policy, in.readInt(), in.readInt(), in.readInt(), in.readInt());
    }

    private static void writeBay(DataOutputStream out, DroneBaySnapshot bay) throws IOException {
        DroneBaySite site = bay.site();
        out.writeLong(site.id().value());
        writeText(out, site.largest().name());
        writeCell(out, site.dock());
        writeCell(out, site.mouth());
        out.writeBoolean(site.powerConsumer().isPresent());
        if (site.powerConsumer().isPresent()) {
            out.writeLong(site.powerConsumer().get().value());
        }
        writeText(out, site.design().name());
        out.writeBoolean(bay.order().isPresent());
        if (bay.order().isPresent()) {
            writeText(out, bay.order().get().name());
        }
        out.writeInt(bay.orderProgressTicks());
    }

    private static DroneBaySnapshot readBay(DataInputStream in, int version) throws IOException {
        DroneBayId id = new DroneBayId(in.readLong());
        ComponentGrade largest = ComponentGrade.valueOf(readText(in));
        BlockCell dock = readCell(in);
        BlockCell mouth = readCell(in);
        Optional<ComponentKey> consumer = in.readBoolean() ? Optional.of(new ComponentKey(in.readLong()))
                : Optional.empty();
        DroneBayDesign design = version >= 2 ? DroneBayDesign.valueOf(readText(in)) : DroneBayDesign.LEGACY;
        Optional<ComponentGrade> order = in.readBoolean() ? Optional.of(ComponentGrade.valueOf(readText(in)))
                : Optional.empty();
        int progress = in.readInt();
        return new DroneBaySnapshot(new DroneBaySite(id, largest, dock, mouth, consumer, design), order, progress);
    }

    private static void writeDrone(DataOutputStream out, DroneSnapshot drone) throws IOException {
        out.writeLong(drone.id().value());
        out.writeLong(drone.bay().value());
        writeText(out, drone.grade().name());
        writeText(out, drone.designation());
        writeText(out, drone.state().name());
        out.writeInt(drone.health());
        out.writeLong(drone.battery());
        out.writeDouble(drone.pose().x());
        out.writeDouble(drone.pose().y());
        out.writeDouble(drone.pose().z());
        writeMaterials(out, drone.hold());
        writeMaterials(out, drone.escrow());
        out.writeBoolean(drone.paused());
    }

    private static DroneSnapshot readDrone(DataInputStream in) throws IOException {
        DroneId id = new DroneId(in.readLong());
        DroneBayId bay = new DroneBayId(in.readLong());
        ComponentGrade grade = ComponentGrade.valueOf(readText(in));
        String designation = readText(in);
        DroneState state = DroneState.valueOf(readText(in));
        int health = in.readInt();
        long battery = in.readLong();
        ModelPoint pose = new ModelPoint(in.readDouble(), in.readDouble(), in.readDouble());
        List<RepairMaterial> hold = readMaterials(in);
        List<RepairMaterial> escrow = readMaterials(in);
        boolean paused = in.readBoolean();
        return new DroneSnapshot(id, bay, grade, designation, state, health, battery, pose, hold, escrow, paused);
    }

    private static void writeMaterials(DataOutputStream out, List<RepairMaterial> materials) throws IOException {
        if (materials.size() > MAX_ENTRIES) {
            throw new IllegalArgumentException("drone fleet lists hold at most " + MAX_ENTRIES + " entries");
        }
        out.writeInt(materials.size());
        for (RepairMaterial material : materials) {
            writeText(out, material.type().namespace());
            writeText(out, material.type().path());
            out.writeInt(material.count());
        }
    }

    private static List<RepairMaterial> readMaterials(DataInputStream in) throws IOException {
        int count = count(in);
        List<RepairMaterial> materials = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            materials.add(new RepairMaterial(new BlockTypeId(readText(in), readText(in)), in.readInt()));
        }
        return materials;
    }

    private static int count(DataInputStream in) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > MAX_ENTRIES) {
            throw new CorruptDroneFleetDataException("drone fleet data claims " + count + " entries");
        }
        return count;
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
            throw new IllegalArgumentException("drone fleet text must contain 1.." + MAX_TEXT_BYTES + " UTF-8 bytes");
        }
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static String readText(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 1 || length > MAX_TEXT_BYTES) {
            throw new CorruptDroneFleetDataException("drone fleet data claims text length " + length);
        }
        byte[] bytes = in.readNBytes(length);
        if (bytes.length != length) {
            throw new EOFException("drone fleet text is truncated");
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static void verifyChecksum(byte[] bytes, byte[] payload) {
        try (DataInputStream frame = new DataInputStream(new ByteArrayInputStream(bytes))) {
            CRC32 checksum = new CRC32();
            checksum.update(payload);
            if (frame.readLong() != checksum.getValue()) {
                throw new CorruptDroneFleetDataException("drone fleet data failed its checksum");
            }
        } catch (IOException failed) {
            throw new CorruptDroneFleetDataException("failed to read drone fleet checksum", failed);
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
        byte[] bytes = payload.toByteArray();
        CRC32 checksum = new CRC32();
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
