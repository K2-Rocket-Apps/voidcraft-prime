package dev.voidcraft.contract.hullfield;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.hullfield.BreachFieldPhase;
import dev.voidcraft.model.hullfield.HullFieldBand;
import dev.voidcraft.model.hullfield.HullFieldReport;
import dev.voidcraft.model.hullfield.SectionState;
import dev.voidcraft.model.hullfield.StealthMode;
import dev.voidcraft.model.hullfield.StealthPhase;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.transporter.InhibitorMode;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * The byte forms of ADR-0148's five channels, strict both ways: a version byte, every enum by ordinal and checked,
 * every count against its cap, and no trailing bytes. Each payload has a byte ceiling the encoder refuses to exceed
 * and the decoder refuses to read past, so a crafted packet can neither grow a client's memory nor be half-read.
 *
 * <ul>
 *   <li>{@code voidcraft:hull_field_state}: {@link HullFieldStateProjection}, at most {@link #STATE_BYTES};</li>
 *   <li>{@code voidcraft:hull_field_event}: {@link HullFieldEventProjection}, at most {@link #EVENT_BYTES};</li>
 *   <li>{@code voidcraft:stealth_list}: {@link StealthListProjection}, at most {@link #STEALTH_BYTES};</li>
 *   <li>{@code voidcraft:ship_occupancy}: {@link OccupancyProjection}, at most {@link #OCCUPANCY_BYTES};</li>
 *   <li>{@code voidcraft:defense_view}: the Defense console's {@link HullFieldReport}, at most
 *       {@link #REPORT_BYTES}.</li>
 * </ul>
 */
public final class HullFieldWire {

    /**
     * The wire version of every payload here: 2 adds the transport inhibitors to the Defense console's report; 3
     * (ADR-0174) carries a field's cell count as a short, for the 384-cell fields of the classes above capital.
     */
    public static final int VERSION = 3;

    /**
     * The most bytes one ship's state may take: 32 field headers, {@link HullFieldStateProjection#MAX_TOTAL_FIELD_CELLS}
     * cells at 13 bytes and 63 emitters fit with room to spare.
     */
    public static final int STATE_BYTES = 32_768;

    /** The most bytes one event may take. */
    public static final int EVENT_BYTES = 64;

    /** The most bytes one stealth list may take. */
    public static final int STEALTH_BYTES = 8_192;

    /** The most bytes one occupancy answer may take. */
    public static final int OCCUPANCY_BYTES = 128;

    /** The most bytes one console report may take. */
    public static final int REPORT_BYTES = 16_384;

    /** The most warnings a report carries, and their longest length. */
    public static final int MAX_WARNINGS = 8;

    /** The longest warning or fault text carried. */
    public static final int MAX_TEXT = 160;

    private HullFieldWire() {
    }

    // ------------------------------------------------------------------ state

    /**
     * @param state one ship's state for one client
     * @return its bytes
     */
    public static byte[] encodeState(HullFieldStateProjection state) {
        Objects.requireNonNull(state, "state");
        return write(STATE_BYTES, out -> {
            out.writeLong(state.engineId());
            out.writeByte(state.mode().ordinal());
            out.writeByte(state.phase().ordinal());
            out.writeInt(state.phaseAge());
            out.writeInt(state.phaseTicks());
            out.writeBoolean(state.polarized());
            out.writeBoolean(state.detail().isPresent());
            if (state.detail().isEmpty()) {
                return;
            }
            HullFieldStateProjection.Detail detail = state.detail().orElseThrow();
            out.writeByte(detail.sections().size());
            for (Map.Entry<ShieldRegion, HullFieldStateProjection.Section> entry : sorted(detail.sections())) {
                out.writeByte(entry.getKey().ordinal());
                out.writeByte(entry.getValue().state().ordinal());
                out.writeByte(entry.getValue().band().ordinal());
            }
            out.writeByte(detail.emitters().size());
            for (HullFieldStateProjection.Emitter emitter : detail.emitters()) {
                writeCell(out, emitter.cell());
                out.writeByte(emitter.grade().ordinal());
                out.writeBoolean(emitter.online());
                out.writeInt(emitter.activationAge());
                out.writeByte(emitter.radius());
            }
            out.writeByte(detail.fields().size());
            for (HullFieldStateProjection.Field field : detail.fields()) {
                out.writeInt(field.id());
                out.writeLong(field.nonce());
                out.writeByte(field.phase().ordinal());
                out.writeByte(field.band().ordinal());
                writeCell(out, field.emitter());
                writeCell(out, field.arrival());
                out.writeInt(field.formAge());
                out.writeByte(field.formTicks());
                out.writeByte(field.projectionTicks());
                out.writeShort(field.cells().size());
                for (Map.Entry<BlockCell, Integer> cell : field.cells().entrySet()) {
                    writeCell(out, cell.getKey());
                    out.writeByte(cell.getValue());
                }
            }
        });
    }

    /**
     * @param data bytes from {@link #encodeState}
     * @return the state
     * @throws MalformedHullFieldPayloadException the bytes are not a valid state
     */
    public static HullFieldStateProjection decodeState(byte[] data) {
        return read(data, STATE_BYTES, "state", in -> {
            long engineId = in.readLong();
            StealthMode mode = ordinal(StealthMode.values(), in.readUnsignedByte(), "mode");
            StealthPhase phase = ordinal(StealthPhase.values(), in.readUnsignedByte(), "phase");
            int phaseAge = in.readInt();
            int phaseTicks = in.readInt();
            boolean polarized = in.readBoolean();
            if (!in.readBoolean()) {
                return new HullFieldStateProjection(engineId, mode, phase, phaseAge, phaseTicks, polarized,
                        Optional.empty());
            }
            int sectionCount = in.readUnsignedByte();
            if (sectionCount > ShieldRegion.values().length) {
                throw new IllegalArgumentException("too many sections");
            }
            Map<ShieldRegion, HullFieldStateProjection.Section> sections = new EnumMap<>(ShieldRegion.class);
            for (int i = 0; i < sectionCount; i++) {
                ShieldRegion region = ordinal(ShieldRegion.values(), in.readUnsignedByte(), "region");
                if (sections.put(region, new HullFieldStateProjection.Section(
                        ordinal(SectionState.values(), in.readUnsignedByte(), "section state"),
                        ordinal(HullFieldBand.values(), in.readUnsignedByte(), "band"))) != null) {
                    throw new IllegalArgumentException("a section repeated");
                }
            }
            int emitterCount = count(in, HullFieldStateProjection.MAX_EMITTERS, "emitters");
            List<HullFieldStateProjection.Emitter> emitters = new ArrayList<>(emitterCount);
            for (int i = 0; i < emitterCount; i++) {
                emitters.add(new HullFieldStateProjection.Emitter(readCell(in),
                        ordinal(ComponentGrade.values(), in.readUnsignedByte(), "grade"), in.readBoolean(),
                        in.readInt(), in.readUnsignedByte()));
            }
            int fieldCount = count(in, HullFieldStateProjection.MAX_FIELDS, "fields");
            List<HullFieldStateProjection.Field> fields = new ArrayList<>(fieldCount);
            for (int i = 0; i < fieldCount; i++) {
                int id = in.readInt();
                long nonce = in.readLong();
                BreachFieldPhase fieldPhase = ordinal(BreachFieldPhase.values(), in.readUnsignedByte(), "field phase");
                HullFieldBand band = ordinal(HullFieldBand.values(), in.readUnsignedByte(), "band");
                BlockCell emitter = readCell(in);
                BlockCell arrival = readCell(in);
                int formAge = in.readInt();
                int formTicks = in.readUnsignedByte();
                int projectionTicks = in.readUnsignedByte();
                int cellCount = in.readUnsignedShort();
                if (cellCount > HullFieldStateProjection.MAX_FIELD_CELLS) {
                    throw new IllegalArgumentException("too many cells");
                }
                Map<BlockCell, Integer> cells = new LinkedHashMap<>();
                for (int c = 0; c < cellCount; c++) {
                    if (cells.put(readCell(in), in.readUnsignedByte()) != null) {
                        throw new IllegalArgumentException("a cell repeated");
                    }
                }
                fields.add(new HullFieldStateProjection.Field(id, nonce, fieldPhase, band, emitter, arrival, formAge,
                        formTicks, projectionTicks, cells));
            }
            return new HullFieldStateProjection(engineId, mode, phase, phaseAge, phaseTicks, polarized,
                    Optional.of(new HullFieldStateProjection.Detail(sections, emitters, fields)));
        });
    }

    // ------------------------------------------------------------------ event

    /**
     * @param event one moment
     * @return its bytes
     */
    public static byte[] encodeEvent(HullFieldEventProjection event) {
        Objects.requireNonNull(event, "event");
        return write(EVENT_BYTES, out -> {
            out.writeLong(event.engineId());
            out.writeByte(event.kind().ordinal());
            out.writeFloat((float) event.point().x());
            out.writeFloat((float) event.point().y());
            out.writeFloat((float) event.point().z());
            out.writeInt(event.cluster());
            out.writeInt(event.amount());
            out.writeByte(event.band().ordinal());
            out.writeByte(event.section().map(region -> region.ordinal() + 1).orElse(0));
        });
    }

    /**
     * @param data bytes from {@link #encodeEvent}
     * @return the moment
     * @throws MalformedHullFieldPayloadException the bytes are not a valid event
     */
    public static HullFieldEventProjection decodeEvent(byte[] data) {
        return read(data, EVENT_BYTES, "event", in -> {
            long engineId = in.readLong();
            HullFieldEventProjection.Kind kind =
                    ordinal(HullFieldEventProjection.Kind.values(), in.readUnsignedByte(), "kind");
            float x = in.readFloat();
            float y = in.readFloat();
            float z = in.readFloat();
            if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) {
                throw new IllegalArgumentException("point is not finite");
            }
            int cluster = in.readInt();
            int amount = in.readInt();
            HullFieldBand band = ordinal(HullFieldBand.values(), in.readUnsignedByte(), "band");
            int region = in.readUnsignedByte();
            Optional<ShieldRegion> section = region == 0 ? Optional.empty()
                    : Optional.of(ordinal(ShieldRegion.values(), region - 1, "region"));
            return new HullFieldEventProjection(engineId, kind, new ModelPoint(x, y, z), cluster, amount, band,
                    section);
        });
    }

    // ------------------------------------------------------------------ stealth list

    /**
     * @param list one dimension's stealthed ships
     * @return its bytes
     */
    public static byte[] encodeStealth(StealthListProjection list) {
        Objects.requireNonNull(list, "list");
        return write(STEALTH_BYTES, out -> {
            out.writeShort(list.entries().size());
            for (StealthListProjection.Entry entry : list.entries()) {
                out.writeLong(entry.engineId());
                out.writeByte(entry.mode().ordinal());
                out.writeByte(entry.phase().ordinal());
                out.writeInt(entry.phaseAge());
                out.writeInt(entry.phaseTicks());
            }
        });
    }

    /**
     * @param data bytes from {@link #encodeStealth}
     * @return the list
     * @throws MalformedHullFieldPayloadException the bytes are not a valid list
     */
    public static StealthListProjection decodeStealth(byte[] data) {
        return read(data, STEALTH_BYTES, "stealth list", in -> {
            int size = in.readUnsignedShort();
            if (size > StealthListProjection.MAX_ENTRIES) {
                throw new IllegalArgumentException("too many entries");
            }
            List<StealthListProjection.Entry> entries = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                entries.add(new StealthListProjection.Entry(in.readLong(),
                        ordinal(StealthMode.values(), in.readUnsignedByte(), "mode"),
                        ordinal(StealthPhase.values(), in.readUnsignedByte(), "phase"), in.readInt(), in.readInt()));
            }
            return new StealthListProjection(entries);
        });
    }

    // ------------------------------------------------------------------ occupancy

    /**
     * @param occupancy one player's answer
     * @return its bytes
     */
    public static byte[] encodeOccupancy(OccupancyProjection occupancy) {
        Objects.requireNonNull(occupancy, "occupancy");
        return write(OCCUPANCY_BYTES, out -> {
            out.writeBoolean(occupancy.aboard().isPresent());
            if (occupancy.aboard().isPresent()) {
                out.writeLong(occupancy.aboard().getAsLong());
            }
            out.writeByte(occupancy.outline().size());
            for (long ship : occupancy.outline()) {
                out.writeLong(ship);
            }
        });
    }

    /**
     * @param data bytes from {@link #encodeOccupancy}
     * @return the answer
     * @throws MalformedHullFieldPayloadException the bytes are not a valid answer
     */
    public static OccupancyProjection decodeOccupancy(byte[] data) {
        return read(data, OCCUPANCY_BYTES, "occupancy", in -> {
            OptionalLong aboard = in.readBoolean() ? OptionalLong.of(in.readLong()) : OptionalLong.empty();
            int size = count(in, OccupancyProjection.MAX_OUTLINE, "outline");
            List<Long> outline = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                outline.add(in.readLong());
            }
            return new OccupancyProjection(aboard, outline);
        });
    }

    // ------------------------------------------------------------------ console report

    /**
     * @param report one ship's console report; its ship key is not sent
     * @return its bytes
     */
    public static byte[] encodeReport(HullFieldReport report) {
        Objects.requireNonNull(report, "report");
        return write(REPORT_BYTES, out -> {
            out.writeBoolean(report.polarized());
            out.writeByte(report.powerLevel());
            out.writeByte(report.sections().size());
            for (Map.Entry<ShieldRegion, HullFieldReport.Section> entry : sorted(report.sections())) {
                HullFieldReport.Section section = entry.getValue();
                out.writeByte(entry.getKey().ordinal());
                out.writeByte(section.state().ordinal());
                out.writeInt(section.charge());
                out.writeInt(section.capacity());
                out.writeFloat((float) section.regenPerTick());
                out.writeBoolean(section.paused());
                out.writeInt(section.coveredCells());
                out.writeInt(section.exteriorCells());
            }
            List<HullFieldReport.Emitter> emitters = capped(report.emitters(), HullFieldStateProjection.MAX_EMITTERS);
            out.writeByte(emitters.size());
            for (HullFieldReport.Emitter emitter : emitters) {
                writeCell(out, emitter.cell());
                out.writeByte(emitter.grade().ordinal());
                out.writeBoolean(emitter.online());
                out.writeShort(clampShort(emitter.heat()));
                out.writeBoolean(emitter.tripped());
                out.writeInt(emitter.demandWatts());
                out.writeInt(emitter.servedWatts());
                out.writeInt(emitter.coveredCells());
                out.writeByte(Math.min(255, emitter.fields()));
            }
            List<HullFieldReport.Device> devices = capped(report.devices(), 16);
            out.writeByte(devices.size());
            for (HullFieldReport.Device device : devices) {
                writeCell(out, device.cell());
                out.writeByte(device.grade().ordinal());
                out.writeBoolean(device.online());
                out.writeShort(clampShort(device.heat()));
                out.writeBoolean(device.tripped());
                out.writeInt(device.demandWatts());
                out.writeInt(device.servedWatts());
            }
            List<HullFieldReport.Field> fields = capped(report.fields(), HullFieldStateProjection.MAX_FIELDS);
            out.writeByte(fields.size());
            for (HullFieldReport.Field field : fields) {
                out.writeInt(field.id());
                out.writeByte(field.phase().ordinal());
                out.writeShort(Math.min(field.cells(), Short.MAX_VALUE));
                out.writeInt(field.integrity());
                out.writeInt(field.maxIntegrity());
                out.writeInt(field.recoverInTicks());
                writeCell(out, field.emitter());
                writeText(out, field.lastFault());
            }
            HullFieldReport.Stealth stealth = report.stealth();
            out.writeByte(stealth.mode().ordinal());
            out.writeByte(stealth.phase().ordinal());
            out.writeShort(clampShort(stealth.progressPermille()));
            out.writeShort(clampShort(stealth.loadPermille()));
            out.writeShort(clampShort(stealth.stabilityPermille()));
            out.writeShort(clampShort(stealth.concealmentPermille()));
            out.writeDouble(stealth.ratingNewtons());
            out.writeBoolean(stealth.weaponsLocked());
            writeText(out, stealth.lastFault());
            out.writeInt(report.demandWatts());
            out.writeInt(report.servedWatts());
            out.writeInt(report.shellCells());
            out.writeBoolean(report.shellScanning());
            List<String> warnings = capped(report.warnings(), MAX_WARNINGS);
            out.writeByte(warnings.size());
            for (String warning : warnings) {
                writeText(out, warning);
            }
            out.writeByte(report.inhibitors().size());
            for (HullFieldReport.Inhibitor inhibitor : report.inhibitors()) {
                writeCell(out, inhibitor.cell());
                out.writeByte(inhibitor.grade().ordinal());
                out.writeByte(inhibitor.mode().ordinal());
                out.writeBoolean(inhibitor.working());
                out.writeShort(clampShort(inhibitor.rooms()));
            }
        });
    }

    /**
     * @param data bytes from {@link #encodeReport}
     * @param ship the ship the receiving console is bound to, which the bytes do not carry
     * @return the report
     * @throws MalformedHullFieldPayloadException the bytes are not a valid report
     */
    /**
     * Decodes the report sent to the player at a Defense Console, which is always about the ship that console stands
     * on: the client never needs her key, and must never name one (client code cannot reach ship keys), so a stand-in
     * key is supplied here.
     *
     * @param data the bytes
     * @return the report
     * @throws MalformedHullFieldPayloadException when the bytes are not a valid report
     */
    public static HullFieldReport decodeSeatReport(byte[] data) {
        return decodeReport(data, SEAT_SHIP);
    }

    /** The key a seat report is decoded under: no ship's, and never sent. */
    private static final ShipKey SEAT_SHIP = new ShipKey(Long.MAX_VALUE);

    public static HullFieldReport decodeReport(byte[] data, ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        return read(data, REPORT_BYTES, "report", in -> {
            boolean polarized = in.readBoolean();
            int level = in.readUnsignedByte();
            if (level < 1 || level > 4) {
                throw new IllegalArgumentException("power level out of range");
            }
            int sectionCount = in.readUnsignedByte();
            if (sectionCount > ShieldRegion.values().length) {
                throw new IllegalArgumentException("too many sections");
            }
            Map<ShieldRegion, HullFieldReport.Section> sections = new EnumMap<>(ShieldRegion.class);
            for (int i = 0; i < sectionCount; i++) {
                ShieldRegion region = ordinal(ShieldRegion.values(), in.readUnsignedByte(), "region");
                HullFieldReport.Section section = new HullFieldReport.Section(
                        ordinal(SectionState.values(), in.readUnsignedByte(), "state"), in.readInt(), in.readInt(),
                        finite(in.readFloat()), in.readBoolean(), in.readInt(), in.readInt());
                if (sections.put(region, section) != null) {
                    throw new IllegalArgumentException("a section repeated");
                }
            }
            int emitterCount = count(in, HullFieldStateProjection.MAX_EMITTERS, "emitters");
            List<HullFieldReport.Emitter> emitters = new ArrayList<>();
            for (int i = 0; i < emitterCount; i++) {
                emitters.add(new HullFieldReport.Emitter(readCell(in),
                        ordinal(ComponentGrade.values(), in.readUnsignedByte(), "grade"), in.readBoolean(),
                        in.readShort(), in.readBoolean(), in.readInt(), in.readInt(), in.readInt(),
                        in.readUnsignedByte()));
            }
            int deviceCount = count(in, 16, "devices");
            List<HullFieldReport.Device> devices = new ArrayList<>();
            for (int i = 0; i < deviceCount; i++) {
                devices.add(new HullFieldReport.Device(readCell(in),
                        ordinal(ComponentGrade.values(), in.readUnsignedByte(), "grade"), in.readBoolean(),
                        in.readShort(), in.readBoolean(), in.readInt(), in.readInt()));
            }
            int fieldCount = count(in, HullFieldStateProjection.MAX_FIELDS, "fields");
            List<HullFieldReport.Field> fields = new ArrayList<>();
            for (int i = 0; i < fieldCount; i++) {
                fields.add(new HullFieldReport.Field(in.readInt(),
                        ordinal(BreachFieldPhase.values(), in.readUnsignedByte(), "field phase"), in.readShort(),
                        in.readInt(), in.readInt(), in.readInt(), readCell(in), readText(in)));
            }
            HullFieldReport.Stealth stealth = new HullFieldReport.Stealth(
                    ordinal(StealthMode.values(), in.readUnsignedByte(), "mode"),
                    ordinal(StealthPhase.values(), in.readUnsignedByte(), "phase"), in.readShort(), in.readShort(),
                    in.readShort(), in.readShort(), finite(in.readDouble()), in.readBoolean(), readText(in));
            int demand = in.readInt();
            int served = in.readInt();
            int shellCells = in.readInt();
            boolean scanning = in.readBoolean();
            int warningCount = count(in, MAX_WARNINGS, "warnings");
            List<String> warnings = new ArrayList<>();
            for (int i = 0; i < warningCount; i++) {
                warnings.add(readText(in));
            }
            int inhibitorCount = count(in, HullFieldReport.MAX_INHIBITORS, "inhibitors");
            List<HullFieldReport.Inhibitor> inhibitors = new ArrayList<>();
            for (int i = 0; i < inhibitorCount; i++) {
                BlockCell cell = readCell(in);
                ComponentGrade grade = ordinal(ComponentGrade.values(), in.readUnsignedByte(), "inhibitor class");
                InhibitorMode mode = ordinal(InhibitorMode.values(), in.readUnsignedByte(), "inhibitor mode");
                inhibitors.add(new HullFieldReport.Inhibitor(cell, grade, mode, in.readBoolean(), in.readShort()));
            }
            return new HullFieldReport(ship, polarized, level, sections, emitters, devices, fields,
                    stealth, demand, served, shellCells, scanning, warnings, inhibitors);
        });
    }

    // ------------------------------------------------------------------ helpers

    @FunctionalInterface
    private interface Writer {
        void write(DataOutputStream out) throws IOException;
    }

    @FunctionalInterface
    private interface Reader<T> {
        T read(DataInputStream in) throws IOException;
    }

    private static byte[] write(int ceiling, Writer body) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(256);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            body.write(out);
        } catch (IOException cannotHappen) {
            throw new UncheckedIOException(cannotHappen);
        }
        byte[] encoded = bytes.toByteArray();
        if (encoded.length > ceiling) {
            throw new IllegalArgumentException("payload takes " + encoded.length + " bytes, over " + ceiling);
        }
        return encoded;
    }

    private static <T> T read(byte[] data, int ceiling, String what, Reader<T> body) {
        Objects.requireNonNull(data, "data");
        if (data.length > ceiling) {
            throw new MalformedHullFieldPayloadException(what + " is over its size limit");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            int version = in.readUnsignedByte();
            if (version != VERSION) {
                throw new IllegalArgumentException("unsupported version");
            }
            T value = body.read(in);
            if (in.available() != 0) {
                throw new IllegalArgumentException("trailing bytes");
            }
            return value;
        } catch (IOException | IllegalArgumentException failure) {
            throw new MalformedHullFieldPayloadException(what + " is not decodable: " + failure.getMessage());
        }
    }

    private static <E> E ordinal(E[] values, int ordinal, String what) {
        if (ordinal < 0 || ordinal >= values.length) {
            throw new IllegalArgumentException("unknown " + what);
        }
        return values[ordinal];
    }

    private static int count(DataInputStream in, int cap, String what) throws IOException {
        int count = in.readUnsignedByte();
        if (count > cap) {
            throw new IllegalArgumentException("too many " + what);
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

    private static void writeText(DataOutputStream out, String text) throws IOException {
        String bounded = text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT) : text;
        out.writeUTF(bounded);
    }

    private static String readText(DataInputStream in) throws IOException {
        String text = in.readUTF();
        if (text.length() > MAX_TEXT) {
            throw new IllegalArgumentException("text too long");
        }
        return text;
    }

    private static float finite(float value) {
        if (!Float.isFinite(value)) {
            throw new IllegalArgumentException("value is not finite");
        }
        return value;
    }

    private static double finite(double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("value is not finite");
        }
        return value;
    }

    private static int clampShort(int value) {
        return Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, value));
    }

    private static <T> List<T> capped(List<T> list, int cap) {
        return list.size() <= cap ? list : list.subList(0, cap);
    }

    private static <V> List<Map.Entry<ShieldRegion, V>> sorted(Map<ShieldRegion, V> map) {
        List<Map.Entry<ShieldRegion, V>> entries = new ArrayList<>(map.entrySet());
        entries.sort(Map.Entry.comparingByKey());
        return entries;
    }
}
