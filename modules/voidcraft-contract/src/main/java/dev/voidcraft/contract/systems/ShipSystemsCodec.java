package dev.voidcraft.contract.systems;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.hullfield.BreachFieldPhase;
import dev.voidcraft.model.hullfield.HullFieldFaultCode;
import dev.voidcraft.model.hullfield.SectionState;
import dev.voidcraft.model.hullfield.StealthMode;
import dev.voidcraft.model.hullfield.StealthPhase;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The ship systems wire format: {@link ShipSystemsProjection} to bytes and back.
 *
 * <p>Strict and bounded before it is trusting, on {@code TacticalReadinessCodec}'s rules: one
 * version byte leads, every count is checked against the projection's own ceiling before anything
 * is allocated, every enum arrives as a range-checked ordinal, flags are zero or one, trailing bytes
 * are refused, and a value the wire width can carry but the record cannot hold is refused by the
 * record's own constructor. Every failure surfaces as one {@link MalformedShipSystemsException}.
 *
 * <p>Cells ride as unsigned 16-bit offsets from one origin — the smallest corner of every cell the
 * projection names — because a Valkyrien Skies hull's cells are shipyard coordinates in the tens of
 * millions while the hull itself spans a few dozen blocks. A projection spanning more than
 * {@link #MAXIMUM_SPAN} cells on any axis cannot be encoded, and is refused rather than wrapped.
 */
public final class ShipSystemsCodec {

    /**
     * The format version this build writes, and the only one it reads. Version 6 (issue #1055) carries twenty
     * environment words: what the shields, the polarized hull and the lit armour took. Version 5 (ADR-0180) appends the
     * environment. Version 4 (ADR-0174) appends each component row's class as its stable wire code, so the consoles
     * can name a supercapital or strategic part.
     */
    public static final int VERSION = 6;

    /** The largest offset from the origin one cell may sit at, on any axis. */
    public static final int MAXIMUM_SPAN = 65_535;

    private static final int FLAG_ENABLED = 1;
    private static final int FLAG_COLLAPSED = 2;
    private static final int FLAG_BREACHED = 1;
    private static final int FLAG_STARVED = 2;
    private static final int FLAG_POLARIZED = 1;
    private static final int FLAG_ONLINE = 1;
    private static final int FLAG_TRIPPED = 2;

    /**
     * Encodes one projection.
     *
     * @param projection the projection
     * @return the bytes
     * @throws IllegalArgumentException the projection spans more than {@link #MAXIMUM_SPAN} cells
     */
    public byte[] encode(ShipSystemsProjection projection) {
        Objects.requireNonNull(projection, "projection");
        BlockCell origin = originOf(projection);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            out.writeInt(origin.x());
            out.writeInt(origin.y());
            out.writeInt(origin.z());
            out.writeByte(projection.types().size());
            for (String type : projection.types()) {
                byte[] ascii = type.getBytes(StandardCharsets.US_ASCII);
                out.writeByte(ascii.length);
                out.write(ascii);
            }
            out.writeByte(projection.components().size());
            out.writeShort(projection.omittedComponents());
            for (SystemsComponentRow row : projection.components()) {
                out.writeByte(row.type());
                writeCell(out, origin, row.cell());
                out.writeShort(row.healthPermille());
                out.writeByte(row.state().ordinal());
                out.writeByte(row.power().isPresent() ? 1 : 0);
                if (row.power().isPresent()) {
                    SystemsPowerFeed feed = row.power().get();
                    out.writeInt(feed.demandWatts());
                    out.writeShort(feed.servedPermille());
                    out.writeByte(feed.shed().ordinal());
                }
                out.writeByte(row.grade().wireCode());
            }
            out.writeByte(projection.shields().size());
            for (SystemsShieldFace face : projection.shields()) {
                out.writeByte(face.region().ordinal());
                out.writeShort(face.chargePermille());
                out.writeInt(face.capacity());
                out.writeByte((face.enabled() ? FLAG_ENABLED : 0) | (face.collapsed() ? FLAG_COLLAPSED : 0));
                out.writeByte(face.emitters());
            }
            out.writeByte(projection.shieldColour().wireId());
            SystemsPowerSummary power = projection.power();
            out.writeByte(power.available() ? 1 : 0);
            if (power.available()) {
                out.writeShort(power.networks());
                out.writeShort(power.isolatedNodes());
                out.writeInt(power.generationCapacityWatts());
                out.writeInt(power.generationWatts());
                out.writeInt(power.demandWatts());
                out.writeInt(power.servedWatts());
                out.writeInt(power.storageCapacity());
                out.writeShort(power.storedPermille());
            }
            out.writeByte(projection.reactors().size());
            out.writeShort(projection.omittedReactors());
            for (SystemsReactorRow row : projection.reactors()) {
                writeCell(out, origin, row.cell());
                out.writeByte(row.mode().ordinal());
                out.writeInt(row.ceilingWatts());
                out.writeShort(row.utilizedPermille());
                out.writeShort(row.heatPermille());
                out.writeByte(row.alarm().ordinal());
            }
            out.writeByte(projection.compartments().size());
            out.writeShort(projection.omittedCompartments());
            for (SystemsCompartmentRow row : projection.compartments()) {
                out.writeLong(row.id());
                out.writeByte(row.bounds().isPresent() ? 1 : 0);
                if (row.bounds().isPresent()) {
                    writeCell(out, origin, row.bounds().get().min());
                    writeCell(out, origin, row.bounds().get().max());
                }
                out.writeInt(row.volumeCells());
                out.writeInt(row.pressurePascals());
                out.writeShort(row.oxygenPermille());
                out.writeByte((row.breached() ? FLAG_BREACHED : 0) | (row.lifeSupportStarved() ? FLAG_STARVED : 0));
            }
            out.writeByte(projection.breaches().size());
            out.writeShort(projection.omittedBreaches());
            for (BlockCell cell : projection.breaches()) {
                writeCell(out, origin, cell);
            }
            out.writeByte(projection.damage().size());
            out.writeInt(projection.damagedBlocks());
            for (SystemsHullDamage row : projection.damage()) {
                writeCell(out, origin, row.cell());
                out.writeShort(row.integrityPermille());
            }
            out.writeShort(projection.destroyedBlocks());
            out.writeByte(projection.defense().isPresent() ? 1 : 0);
            if (projection.defense().isPresent()) {
                writeDefense(out, origin, projection.defense().get());
            }
            out.writeByte(projection.environment().isPresent() ? 1 : 0);
            if (projection.environment().isPresent()) {
                for (int word : projection.environment().get().words()) {
                    out.writeShort(word);
                }
            }
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return bytes.toByteArray();
    }

    /**
     * Decodes one projection.
     *
     * @param data bytes from {@link #encode}
     * @return the projection
     * @throws MalformedShipSystemsException the bytes are not a valid projection
     */
    public ShipSystemsProjection decode(byte[] data) {
        Objects.requireNonNull(data, "data");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            if (in.readUnsignedByte() != VERSION) {
                throw new IllegalArgumentException("unsupported ship systems version");
            }
            BlockCell origin = new BlockCell(in.readInt(), in.readInt(), in.readInt());
            int typeCount = requireCount(in.readUnsignedByte(), ShipSystemsProjection.MAXIMUM_TYPES);
            List<String> types = new ArrayList<>(typeCount);
            for (int index = 0; index < typeCount; index++) {
                int length = requireCount(in.readUnsignedByte(), ShipSystemsProjection.MAXIMUM_TYPE_LENGTH);
                byte[] ascii = new byte[length];
                in.readFully(ascii);
                for (byte character : ascii) {
                    if (character < 0x21 || character > 0x7E) {
                        throw new IllegalArgumentException("a type id must be printable ASCII");
                    }
                }
                types.add(new String(ascii, StandardCharsets.US_ASCII));
            }
            int componentCount = requireCount(in.readUnsignedByte(), ShipSystemsProjection.MAXIMUM_COMPONENTS);
            int omittedComponents = in.readUnsignedShort();
            List<SystemsComponentRow> components = new ArrayList<>(componentCount);
            for (int index = 0; index < componentCount; index++) {
                int type = in.readUnsignedByte();
                BlockCell cell = readCell(in, origin);
                int health = in.readUnsignedShort();
                ComponentOperatingState state = constant(ComponentOperatingState.values(), in.readUnsignedByte());
                Optional<SystemsPowerFeed> power = Optional.empty();
                if (readFlag(in)) {
                    int demand = in.readInt();
                    int served = in.readUnsignedShort();
                    power = Optional.of(new SystemsPowerFeed(
                            demand, served, constant(PowerShedReason.values(), in.readUnsignedByte())));
                }
                int code = in.readUnsignedByte();
                ComponentGrade grade = ComponentGrade.fromWireCode(code)
                        .orElseThrow(() -> new IllegalArgumentException("unknown component class " + code));
                components.add(new SystemsComponentRow(type, cell, health, state, power, grade));
            }
            int shieldCount = requireCount(in.readUnsignedByte(), ShieldRegion.values().length);
            List<SystemsShieldFace> shields = new ArrayList<>(shieldCount);
            for (int index = 0; index < shieldCount; index++) {
                ShieldRegion region = constant(ShieldRegion.values(), in.readUnsignedByte());
                int charge = in.readUnsignedShort();
                int capacity = in.readInt();
                int flags = readFlags(in, FLAG_ENABLED | FLAG_COLLAPSED);
                shields.add(new SystemsShieldFace(
                        region, charge, capacity, (flags & FLAG_ENABLED) != 0, (flags & FLAG_COLLAPSED) != 0,
                        in.readUnsignedByte()));
            }
            ShieldColour shieldColour = ShieldColour.fromWire(in.readUnsignedByte())
                    .orElseThrow(() -> new IllegalArgumentException("unknown shield colour"));
            SystemsPowerSummary power = SystemsPowerSummary.unavailable();
            if (readFlag(in)) {
                power = new SystemsPowerSummary(
                        true,
                        in.readUnsignedShort(),
                        in.readUnsignedShort(),
                        in.readInt(),
                        in.readInt(),
                        in.readInt(),
                        in.readInt(),
                        in.readInt(),
                        in.readUnsignedShort());
            }
            int reactorCount = requireCount(in.readUnsignedByte(), ShipSystemsProjection.MAXIMUM_REACTORS);
            int omittedReactors = in.readUnsignedShort();
            List<SystemsReactorRow> reactors = new ArrayList<>(reactorCount);
            for (int index = 0; index < reactorCount; index++) {
                reactors.add(new SystemsReactorRow(
                        readCell(in, origin),
                        constant(ReactorMode.values(), in.readUnsignedByte()),
                        in.readInt(),
                        in.readUnsignedShort(),
                        in.readUnsignedShort(),
                        constant(ThermalAlarmLevel.values(), in.readUnsignedByte())));
            }
            int compartmentCount =
                    requireCount(in.readUnsignedByte(), ShipSystemsProjection.MAXIMUM_COMPARTMENTS);
            int omittedCompartments = in.readUnsignedShort();
            List<SystemsCompartmentRow> compartments = new ArrayList<>(compartmentCount);
            for (int index = 0; index < compartmentCount; index++) {
                long id = in.readLong();
                Optional<BlockRegion> bounds = Optional.empty();
                if (readFlag(in)) {
                    BlockCell min = readCell(in, origin);
                    BlockCell max = readCell(in, origin);
                    if (min.x() > max.x() || min.y() > max.y() || min.z() > max.z()) {
                        throw new IllegalArgumentException("compartment bounds are inverted");
                    }
                    bounds = Optional.of(BlockRegion.between(min, max));
                }
                int volume = in.readInt();
                int pressure = in.readInt();
                int oxygen = in.readUnsignedShort();
                int flags = readFlags(in, FLAG_BREACHED | FLAG_STARVED);
                compartments.add(new SystemsCompartmentRow(
                        id, bounds, volume, pressure, oxygen,
                        (flags & FLAG_BREACHED) != 0, (flags & FLAG_STARVED) != 0));
            }
            int breachCount = requireCount(in.readUnsignedByte(), ShipSystemsProjection.MAXIMUM_BREACHES);
            int omittedBreaches = in.readUnsignedShort();
            List<BlockCell> breaches = new ArrayList<>(breachCount);
            for (int index = 0; index < breachCount; index++) {
                breaches.add(readCell(in, origin));
            }
            int damageCount = requireCount(in.readUnsignedByte(), ShipSystemsProjection.MAXIMUM_DAMAGE);
            int damagedBlocks = in.readInt();
            List<SystemsHullDamage> damage = new ArrayList<>(damageCount);
            for (int index = 0; index < damageCount; index++) {
                damage.add(new SystemsHullDamage(readCell(in, origin), in.readUnsignedShort()));
            }
            int destroyedBlocks = in.readUnsignedShort();
            Optional<SystemsHullDefense> defense = readFlag(in) ? Optional.of(readDefense(in, origin))
                    : Optional.empty();
            Optional<SystemsEnvironment> environment = Optional.empty();
            if (readFlag(in)) {
                List<Integer> words = new ArrayList<>(SystemsEnvironment.WORDS);
                for (int i = 0; i < SystemsEnvironment.WORDS; i++) {
                    words.add((int) in.readShort());
                }
                environment = Optional.of(new SystemsEnvironment(words));
            }
            if (in.read() != -1) {
                throw new IllegalArgumentException("payload carries trailing bytes");
            }
            return new ShipSystemsProjection(
                    types, components, omittedComponents, shields, power, reactors, omittedReactors,
                    compartments, omittedCompartments, breaches, omittedBreaches, damage, damagedBlocks,
                    shieldColour, destroyedBlocks, defense, environment);
        } catch (IOException | IllegalArgumentException | ArithmeticException failure) {
            throw new MalformedShipSystemsException("ship systems projection is not decodable", failure);
        }
    }

    /** The smallest corner of every cell the projection names; the zero cell when it names none. */
    static BlockCell originOf(ShipSystemsProjection projection) {
        List<BlockCell> cells = new ArrayList<>();
        projection.components().forEach(row -> cells.add(row.cell()));
        projection.reactors().forEach(row -> cells.add(row.cell()));
        for (SystemsCompartmentRow row : projection.compartments()) {
            row.bounds().ifPresent(bounds -> {
                cells.add(bounds.min());
                cells.add(bounds.max());
            });
        }
        cells.addAll(projection.breaches());
        projection.damage().forEach(row -> cells.add(row.cell()));
        projection.defense().ifPresent(defense -> {
            defense.emitters().forEach(row -> cells.add(row.cell()));
            defense.devices().forEach(row -> cells.add(row.cell()));
            for (SystemsHullDefense.Field field : defense.fields()) {
                field.bounds().ifPresent(bounds -> {
                    cells.add(bounds.min());
                    cells.add(bounds.max());
                });
            }
        });
        if (cells.isEmpty()) {
            return new BlockCell(0, 0, 0);
        }
        int x = Integer.MAX_VALUE;
        int y = Integer.MAX_VALUE;
        int z = Integer.MAX_VALUE;
        for (BlockCell cell : cells) {
            x = Math.min(x, cell.x());
            y = Math.min(y, cell.y());
            z = Math.min(z, cell.z());
        }
        return new BlockCell(x, y, z);
    }

    /** ADR-0158: the hull's defenses, after everything ADR-0061 and ADR-0068 carry. */
    private static void writeDefense(DataOutputStream out, BlockCell origin, SystemsHullDefense defense)
            throws IOException {
        out.writeByte((defense.polarized() ? FLAG_POLARIZED : 0));
        out.writeByte(defense.powerLevel());
        for (SystemsHullDefense.Section section : defense.sections()) {
            out.writeByte(section.state().ordinal());
            out.writeShort(section.chargePermille());
            out.writeShort(section.coveragePermille());
            out.writeByte(section.paused() ? 1 : 0);
        }
        out.writeByte(defense.emitters().size());
        out.writeShort(defense.omittedEmitters());
        for (SystemsHullDefense.Emitter emitter : defense.emitters()) {
            writeCell(out, origin, emitter.cell());
            out.writeByte(emitter.grade().ordinal());
            out.writeByte((emitter.online() ? FLAG_ONLINE : 0) | (emitter.tripped() ? FLAG_TRIPPED : 0));
            out.writeShort(emitter.heatPermille());
            out.writeByte(emitter.reach());
            out.writeByte(emitter.fields());
        }
        out.writeByte(defense.devices().size());
        out.writeShort(defense.omittedDevices());
        for (SystemsHullDefense.Device device : defense.devices()) {
            writeCell(out, origin, device.cell());
            out.writeByte(device.grade().ordinal());
            out.writeByte((device.online() ? FLAG_ONLINE : 0) | (device.tripped() ? FLAG_TRIPPED : 0));
            out.writeShort(device.heatPermille());
        }
        out.writeByte(defense.fields().size());
        out.writeShort(defense.omittedFields());
        for (SystemsHullDefense.Field field : defense.fields()) {
            out.writeShort(field.id());
            out.writeByte(field.phase().ordinal());
            out.writeByte(field.cells());
            out.writeShort(field.integrityPermille());
            out.writeByte(field.recoverSeconds());
            out.writeByte(field.bounds().isPresent() ? 1 : 0);
            if (field.bounds().isPresent()) {
                writeCell(out, origin, field.bounds().get().min());
                writeCell(out, origin, field.bounds().get().max());
            }
        }
        SystemsHullDefense.Stealth stealth = defense.stealth();
        out.writeByte(stealth.mode().ordinal());
        out.writeByte(stealth.phase().ordinal());
        out.writeShort(stealth.progressPermille());
        out.writeShort(stealth.loadPermille());
        out.writeShort(stealth.stabilityPermille());
        out.writeShort(stealth.concealmentPermille());
        out.writeShort(stealth.ratingKilonewtons());
        out.writeByte(stealth.weaponsLocked() ? 1 : 0);
        // 0 for none, else the fault code's ordinal plus one.
        out.writeByte(stealth.lastFault().map(code -> code.ordinal() + 1).orElse(0));
        out.writeInt(defense.demandWatts());
        out.writeInt(defense.servedWatts());
    }

    private static SystemsHullDefense readDefense(DataInputStream in, BlockCell origin) throws IOException {
        boolean polarized = readFlags(in, FLAG_POLARIZED) != 0;
        int level = in.readUnsignedByte();
        List<SystemsHullDefense.Section> sections = new ArrayList<>(ShieldRegion.values().length);
        for (ShieldRegion region : ShieldRegion.values()) {
            SectionState state = constant(SectionState.values(), in.readUnsignedByte());
            int charge = in.readUnsignedShort();
            int coverage = in.readUnsignedShort();
            sections.add(new SystemsHullDefense.Section(region, state, charge, readFlag(in), coverage));
        }
        int emitterCount = requireCount(in.readUnsignedByte(), SystemsHullDefense.MAXIMUM_EMITTERS);
        int omittedEmitters = in.readUnsignedShort();
        List<SystemsHullDefense.Emitter> emitters = new ArrayList<>(emitterCount);
        for (int index = 0; index < emitterCount; index++) {
            BlockCell cell = readCell(in, origin);
            ComponentGrade grade = constant(ComponentGrade.values(), in.readUnsignedByte());
            int flags = readFlags(in, FLAG_ONLINE | FLAG_TRIPPED);
            emitters.add(new SystemsHullDefense.Emitter(cell, grade, (flags & FLAG_ONLINE) != 0,
                    (flags & FLAG_TRIPPED) != 0, in.readUnsignedShort(), in.readUnsignedByte(),
                    in.readUnsignedByte()));
        }
        int deviceCount = requireCount(in.readUnsignedByte(), SystemsHullDefense.MAXIMUM_DEVICES);
        int omittedDevices = in.readUnsignedShort();
        List<SystemsHullDefense.Device> devices = new ArrayList<>(deviceCount);
        for (int index = 0; index < deviceCount; index++) {
            BlockCell cell = readCell(in, origin);
            ComponentGrade grade = constant(ComponentGrade.values(), in.readUnsignedByte());
            int flags = readFlags(in, FLAG_ONLINE | FLAG_TRIPPED);
            devices.add(new SystemsHullDefense.Device(cell, grade, (flags & FLAG_ONLINE) != 0,
                    (flags & FLAG_TRIPPED) != 0, in.readUnsignedShort()));
        }
        int fieldCount = requireCount(in.readUnsignedByte(), SystemsHullDefense.MAXIMUM_FIELDS);
        int omittedFields = in.readUnsignedShort();
        List<SystemsHullDefense.Field> fields = new ArrayList<>(fieldCount);
        for (int index = 0; index < fieldCount; index++) {
            int id = in.readUnsignedShort();
            BreachFieldPhase phase = constant(BreachFieldPhase.values(), in.readUnsignedByte());
            int cells = in.readUnsignedByte();
            int integrity = in.readUnsignedShort();
            int recover = in.readUnsignedByte();
            Optional<BlockRegion> bounds = Optional.empty();
            if (readFlag(in)) {
                BlockCell min = readCell(in, origin);
                BlockCell max = readCell(in, origin);
                if (min.x() > max.x() || min.y() > max.y() || min.z() > max.z()) {
                    throw new IllegalArgumentException("field bounds are inverted");
                }
                bounds = Optional.of(BlockRegion.between(min, max));
            }
            fields.add(new SystemsHullDefense.Field(id, phase, cells, integrity, recover, bounds));
        }
        StealthMode mode = constant(StealthMode.values(), in.readUnsignedByte());
        StealthPhase phase = constant(StealthPhase.values(), in.readUnsignedByte());
        int progress = in.readUnsignedShort();
        int load = in.readUnsignedShort();
        int stability = in.readUnsignedShort();
        int concealment = in.readUnsignedShort();
        int rating = in.readUnsignedShort();
        boolean locked = readFlag(in);
        int fault = in.readUnsignedByte();
        Optional<HullFieldFaultCode> lastFault = fault == 0 ? Optional.empty()
                : Optional.of(constant(HullFieldFaultCode.values(), fault - 1));
        SystemsHullDefense.Stealth stealth = new SystemsHullDefense.Stealth(mode, phase, progress, load, stability,
                concealment, rating, locked, lastFault);
        int demand = in.readInt();
        int served = in.readInt();
        return new SystemsHullDefense(polarized, level, sections, emitters, omittedEmitters, devices, omittedDevices,
                fields, omittedFields, stealth, demand, served);
    }

    private static void writeCell(DataOutputStream out, BlockCell origin, BlockCell cell) throws IOException {
        out.writeShort(offset(cell.x(), origin.x()));
        out.writeShort(offset(cell.y(), origin.y()));
        out.writeShort(offset(cell.z(), origin.z()));
    }

    private static int offset(int value, int origin) {
        long offset = (long) value - origin;
        if (offset < 0 || offset > MAXIMUM_SPAN) {
            throw new IllegalArgumentException("ship systems projection spans more cells than the wire carries");
        }
        return (int) offset;
    }

    private static BlockCell readCell(DataInputStream in, BlockCell origin) throws IOException {
        return new BlockCell(
                Math.addExact(origin.x(), in.readUnsignedShort()),
                Math.addExact(origin.y(), in.readUnsignedShort()),
                Math.addExact(origin.z(), in.readUnsignedShort()));
    }

    private static int requireCount(int count, int cap) {
        if (count > cap) {
            throw new IllegalArgumentException("row count is outside the permitted range");
        }
        return count;
    }

    private static boolean readFlag(DataInputStream in) throws IOException {
        return readFlags(in, 1) == 1;
    }

    private static int readFlags(DataInputStream in, int permitted) throws IOException {
        int flags = in.readUnsignedByte();
        if ((flags & ~permitted) != 0) {
            throw new IllegalArgumentException("a flag byte carries an undefined bit");
        }
        return flags;
    }

    private static <T> T constant(T[] values, int ordinal) {
        if (ordinal >= values.length) {
            throw new IllegalArgumentException("unknown ordinal");
        }
        return values[ordinal];
    }
}
