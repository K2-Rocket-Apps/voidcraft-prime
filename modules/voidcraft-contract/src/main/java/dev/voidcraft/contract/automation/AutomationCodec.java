package dev.voidcraft.contract.automation;

import dev.voidcraft.model.automation.AutomationAction;
import dev.voidcraft.model.automation.AutomationActionKind;
import dev.voidcraft.model.automation.AutomationComparison;
import dev.voidcraft.model.automation.AutomationCondition;
import dev.voidcraft.model.automation.AutomationConditionKind;
import dev.voidcraft.model.automation.AutomationEdit;
import dev.voidcraft.model.automation.AutomationLimits;
import dev.voidcraft.model.automation.AutomationRule;
import dev.voidcraft.model.automation.AutomationRuleSet;
import dev.voidcraft.model.automation.AutomationRuleState;
import dev.voidcraft.model.automation.AutomationSwitch;
import dev.voidcraft.model.automation.AutomationTrigger;
import dev.voidcraft.model.automation.AutomationTriggerKind;
import dev.voidcraft.model.automation.AutomationValue;
import dev.voidcraft.model.automation.ShipAutomationSwitches;
import dev.voidcraft.model.space.BlockCell;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The bytes of ADR-0147's automation: a crew-made rule, a rule set, a console's edit and a console's view.
 *
 * <p>In a saved rule set every enum is written by its constant's <em>name</em>, never its ordinal, and every
 * argument that names an enum's constant is written by that constant's label: a constant added later cannot change
 * what a saved file means. On the wire, where both ends run one build and {@link #WIRE_VERSION} is checked, enums and
 * arguments ride as numbers, which keeps a full ship's view inside {@link #MAX_VIEW_BYTES}.
 *
 * <p>Every list is bounded by the model's own limits before it is allocated, and every record is rebuilt through its
 * own constructor, so a decoded rule is one the model would have admitted. Every failure surfaces as an
 * {@link IllegalArgumentException}.
 */
public final class AutomationCodec {

    /** The edit and view format this build writes, and the only one it reads. */
    public static final int WIRE_VERSION = 1;
    /** The largest edit a client may send. */
    public static final int MAX_EDIT_BYTES = 4096;
    /** The largest view the server sends one seat. */
    public static final int MAX_VIEW_BYTES = 12_288;

    // -----------------------------------------------------------------
    // Rules and rule sets
    // -----------------------------------------------------------------

    /**
     * @param out where to write
     * @param set a ship's rule set
     * @throws IOException when the sink fails
     */
    public static void writeRuleSet(DataOutput out, AutomationRuleSet set) throws IOException {
        out.writeLong(set.revision());
        writeSwitches(out, set.switches());
        out.writeByte(set.rules().size());
        for (AutomationRule rule : set.rules()) {
            writeRule(out, rule);
        }
    }

    /**
     * @param in where to read
     * @return the rule set
     * @throws IOException when the source fails or ends early
     */
    public static AutomationRuleSet readRuleSet(DataInput in) throws IOException {
        long revision = in.readLong();
        ShipAutomationSwitches switches = readSwitches(in);
        int count = bounded(in.readUnsignedByte(), AutomationLimits.MAX_RULES, "rules");
        List<AutomationRule> rules = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            rules.add(readRule(in));
        }
        return new AutomationRuleSet(revision, rules, switches);
    }

    /**
     * @param out where to write
     * @param rule a rule
     * @throws IOException when the sink fails
     */
    public static void writeRule(DataOutput out, AutomationRule rule) throws IOException {
        writeRule(out, rule, true);
    }

    private static void writeRule(DataOutput out, AutomationRule rule, boolean byName) throws IOException {
        out.writeInt(rule.id());
        out.writeUTF(rule.name());
        out.writeUTF(rule.group());
        out.writeBoolean(rule.enabled());
        writeEnum(out, rule.trigger().kind(), byName);
        writeValue(out, byName, rule.trigger().kind().value(), rule.trigger().argument());
        out.writeBoolean(rule.matchAll());
        out.writeByte(rule.conditions().size());
        for (AutomationCondition condition : rule.conditions()) {
            writeEnum(out, condition.kind(), byName);
            writeEnum(out, condition.comparison(), byName);
            writeValue(out, byName, condition.kind().value(), condition.value());
        }
        out.writeByte(rule.actions().size());
        for (AutomationAction action : rule.actions()) {
            writeAction(out, action, byName);
        }
        out.writeShort(rule.cooldownSeconds());
    }

    /**
     * @param in where to read
     * @return the rule
     * @throws IOException when the source fails or ends early
     */
    public static AutomationRule readRule(DataInput in) throws IOException {
        return readRule(in, true);
    }

    private static AutomationRule readRule(DataInput in, boolean byName) throws IOException {
        int id = in.readInt();
        String name = in.readUTF();
        String group = in.readUTF();
        boolean enabled = in.readBoolean();
        AutomationTriggerKind triggerKind = readEnum(in, AutomationTriggerKind.class, byName);
        AutomationTrigger trigger = new AutomationTrigger(triggerKind, readValue(in, byName, triggerKind.value()));
        boolean matchAll = in.readBoolean();
        int conditionCount = bounded(in.readUnsignedByte(), AutomationLimits.MAX_CONDITIONS, "conditions");
        List<AutomationCondition> conditions = new ArrayList<>(conditionCount);
        for (int index = 0; index < conditionCount; index++) {
            AutomationConditionKind kind = readEnum(in, AutomationConditionKind.class, byName);
            AutomationComparison comparison = readEnum(in, AutomationComparison.class, byName);
            conditions.add(new AutomationCondition(kind, comparison, readValue(in, byName, kind.value())));
        }
        int actionCount = bounded(in.readUnsignedByte(), AutomationLimits.MAX_ACTIONS, "actions");
        List<AutomationAction> actions = new ArrayList<>(actionCount);
        for (int index = 0; index < actionCount; index++) {
            actions.add(readAction(in, byName));
        }
        int cooldown = in.readUnsignedShort();
        return new AutomationRule(id, name, group, enabled, trigger, matchAll, conditions, actions, cooldown);
    }

    private static void writeAction(DataOutput out, AutomationAction action, boolean byName) throws IOException {
        writeEnum(out, action.kind(), byName);
        writeValue(out, byName, action.kind().first(), action.first());
        writeValue(out, byName, action.kind().second(), action.second());
        out.writeBoolean(action.cell().isPresent());
        if (action.cell().isPresent()) {
            writeCell(out, action.cell().orElseThrow());
        }
    }

    private static AutomationAction readAction(DataInput in, boolean byName) throws IOException {
        AutomationActionKind kind = readEnum(in, AutomationActionKind.class, byName);
        int first = readValue(in, byName, kind.first());
        int second = readValue(in, byName, kind.second());
        Optional<BlockCell> cell = in.readBoolean() ? Optional.of(readCell(in)) : Optional.empty();
        return new AutomationAction(kind, first, second, cell);
    }

    /** The switches set away from their default, by name (ADR-0187 D18: before it, the ones turned off). */
    private static void writeSwitches(DataOutput out, ShipAutomationSwitches switches) throws IOException {
        out.writeByte(switches.changed().size());
        for (AutomationSwitch changed : switches.changed()) {
            out.writeUTF(changed.name());
        }
    }

    private static ShipAutomationSwitches readSwitches(DataInput in) throws IOException {
        int count = bounded(in.readUnsignedByte(), AutomationSwitch.values().length, "switches");
        Set<AutomationSwitch> changed = EnumSet.noneOf(AutomationSwitch.class);
        for (int index = 0; index < count; index++) {
            changed.add(constant(AutomationSwitch.class, in.readUTF()));
        }
        return new ShipAutomationSwitches(changed);
    }

    // -----------------------------------------------------------------
    // Edits
    // -----------------------------------------------------------------

    /**
     * @param edit a console's edit
     * @return its bytes
     */
    public static byte[] encodeEdit(AutomationEdit edit) {
        byte[] bytes = write(out -> {
            out.writeByte(WIRE_VERSION);
            if (edit instanceof AutomationEdit.SaveRule save) {
                out.writeByte(0);
                out.writeLong(save.expectedRevision());
                writeRule(out, save.rule(), false);
            } else if (edit instanceof AutomationEdit.DeleteRule delete) {
                out.writeByte(1);
                out.writeLong(delete.expectedRevision());
                out.writeInt(delete.id());
            } else if (edit instanceof AutomationEdit.MoveRule move) {
                out.writeByte(2);
                out.writeLong(move.expectedRevision());
                out.writeInt(move.id());
                out.writeByte(move.delta());
            } else if (edit instanceof AutomationEdit.EnableRule enable) {
                out.writeByte(3);
                out.writeInt(enable.id());
                out.writeBoolean(enable.enabled());
            } else if (edit instanceof AutomationEdit.RunRule run) {
                out.writeByte(4);
                out.writeInt(run.id());
            } else if (edit instanceof AutomationEdit.RunAction action) {
                out.writeByte(6);
                writeAction(out, action.action(), false);
            } else if (edit instanceof AutomationEdit.SetSwitch set) {
                out.writeByte(5);
                out.writeUTF(set.which().name());
                out.writeBoolean(set.on());
            } else {
                throw new IllegalArgumentException("unknown edit " + edit);
            }
        });
        if (bytes.length > MAX_EDIT_BYTES) {
            throw new IllegalArgumentException("edit is " + bytes.length + " bytes, over " + MAX_EDIT_BYTES);
        }
        return bytes;
    }

    /**
     * @param bytes an edit's bytes, from an untrusted client
     * @return the edit
     * @throws IllegalArgumentException when the bytes are not one well-formed edit
     */
    public static AutomationEdit decodeEdit(byte[] bytes) {
        if (bytes.length > MAX_EDIT_BYTES) {
            throw new IllegalArgumentException("edit over its size");
        }
        return read(bytes, in -> {
            requireVersion(in.readUnsignedByte());
            int tag = in.readUnsignedByte();
            return switch (tag) {
                case 0 -> new AutomationEdit.SaveRule(in.readLong(), readRule(in, false));
                case 1 -> new AutomationEdit.DeleteRule(in.readLong(), in.readInt());
                case 2 -> new AutomationEdit.MoveRule(in.readLong(), in.readInt(), in.readByte());
                case 3 -> new AutomationEdit.EnableRule(in.readInt(), in.readBoolean());
                case 4 -> new AutomationEdit.RunRule(in.readInt());
                case 5 -> new AutomationEdit.SetSwitch(constant(AutomationSwitch.class, in.readUTF()),
                        in.readBoolean());
                case 6 -> new AutomationEdit.RunAction(readAction(in, false));
                default -> throw new IllegalArgumentException("unknown edit tag " + tag);
            };
        });
    }

    // -----------------------------------------------------------------
    // Views
    // -----------------------------------------------------------------

    /**
     * Encodes a view, dropping the journal and then the picker cells if it would exceed {@link #MAX_VIEW_BYTES}.
     *
     * @param view the view
     * @return its bytes
     * @throws IllegalArgumentException when even the rules alone exceed the limit
     */
    public static byte[] encodeView(AutomationConsoleView view) {
        byte[] bytes = writeView(view);
        if (bytes.length > MAX_VIEW_BYTES) {
            view = new AutomationConsoleView(view.revision(), view.tick(), view.suspended(), view.switches(),
                    view.systems(), view.rules(), List.of(), view.cells());
            bytes = writeView(view);
        }
        if (bytes.length > MAX_VIEW_BYTES) {
            view = new AutomationConsoleView(view.revision(), view.tick(), view.suspended(), view.switches(),
                    view.systems(), view.rules(), List.of(), List.of());
            bytes = writeView(view);
        }
        if (bytes.length > MAX_VIEW_BYTES) {
            throw new IllegalArgumentException("automation view is " + bytes.length + " bytes");
        }
        return bytes;
    }

    private static byte[] writeView(AutomationConsoleView view) {
        return write(out -> {
            out.writeByte(WIRE_VERSION);
            out.writeLong(view.revision());
            out.writeLong(view.tick());
            out.writeBoolean(view.suspended());
            out.writeByte(view.switches().size());
            for (AutomationConsoleView.SwitchRow row : view.switches()) {
                out.writeUTF(row.which().name());
                out.writeBoolean(row.on());
            }
            out.writeByte(view.systems().size());
            for (AutomationConsoleView.SystemRow row : view.systems()) {
                out.writeUTF(AutomationConsoleView.clip(row.name()));
                out.writeUTF(row.lamp().name());
                out.writeUTF(row.state());
                out.writeUTF(row.detail());
            }
            out.writeByte(view.rules().size());
            for (AutomationConsoleView.RuleRow row : view.rules()) {
                writeRule(out, row.rule(), false);
                out.writeUTF(row.state().name());
                out.writeUTF(row.reason());
                out.writeLong(row.lastFiredTick());
                out.writeInt(row.firings());
            }
            out.writeByte(view.journal().size());
            for (String line : view.journal()) {
                out.writeUTF(AutomationConsoleView.clip(line));
            }
            out.writeByte(view.cells().size());
            for (AutomationConsoleView.CellRow row : view.cells()) {
                out.writeUTF(row.kind().name());
                writeCell(out, row.cell());
            }
        });
    }

    /**
     * @param bytes a view's bytes, from the server
     * @return the view
     * @throws IllegalArgumentException when the bytes are not one well-formed view
     */
    public static AutomationConsoleView decodeView(byte[] bytes) {
        if (bytes.length > MAX_VIEW_BYTES) {
            throw new IllegalArgumentException("view over its size");
        }
        return read(bytes, in -> {
            requireVersion(in.readUnsignedByte());
            long revision = in.readLong();
            long tick = in.readLong();
            boolean suspended = in.readBoolean();
            int switchCount = bounded(in.readUnsignedByte(), AutomationSwitch.values().length, "switches");
            List<AutomationConsoleView.SwitchRow> switches = new ArrayList<>(switchCount);
            for (int index = 0; index < switchCount; index++) {
                switches.add(new AutomationConsoleView.SwitchRow(constant(AutomationSwitch.class, in.readUTF()),
                        in.readBoolean()));
            }
            int systemCount = bounded(in.readUnsignedByte(), AutomationConsoleView.MAX_SYSTEMS, "systems");
            List<AutomationConsoleView.SystemRow> systems = new ArrayList<>(systemCount);
            for (int index = 0; index < systemCount; index++) {
                systems.add(new AutomationConsoleView.SystemRow(in.readUTF(),
                        constant(AutomationConsoleView.Lamp.class, in.readUTF()), in.readUTF(), in.readUTF()));
            }
            int ruleCount = bounded(in.readUnsignedByte(), AutomationLimits.MAX_RULES, "rules");
            List<AutomationConsoleView.RuleRow> rules = new ArrayList<>(ruleCount);
            for (int index = 0; index < ruleCount; index++) {
                rules.add(new AutomationConsoleView.RuleRow(readRule(in, false),
                        constant(AutomationRuleState.class, in.readUTF()), in.readUTF(), in.readLong(),
                        in.readInt()));
            }
            int journalCount = bounded(in.readUnsignedByte(), AutomationConsoleView.MAX_JOURNAL, "journal");
            List<String> journal = new ArrayList<>(journalCount);
            for (int index = 0; index < journalCount; index++) {
                journal.add(AutomationConsoleView.clip(in.readUTF()));
            }
            int cellCount = bounded(in.readUnsignedByte(), AutomationConsoleView.MAX_CELLS, "cells");
            List<AutomationConsoleView.CellRow> cells = new ArrayList<>(cellCount);
            for (int index = 0; index < cellCount; index++) {
                cells.add(new AutomationConsoleView.CellRow(constant(AutomationActionKind.class, in.readUTF()),
                        readCell(in)));
            }
            return new AutomationConsoleView(revision, tick, suspended, switches, systems, rules, journal, cells);
        });
    }

    // -----------------------------------------------------------------

    private static void writeValue(DataOutput out, boolean byName, AutomationValue type, int value)
            throws IOException {
        if (type == AutomationValue.NONE) {
            return;
        }
        if (byName && type.named()) {
            out.writeUTF(type.label(value));
        } else {
            out.writeShort(value);
        }
    }

    private static int readValue(DataInput in, boolean byName, AutomationValue type) throws IOException {
        if (type == AutomationValue.NONE) {
            return 0;
        }
        if (byName && type.named()) {
            String label = in.readUTF();
            return type.parse(label).orElseThrow(() -> new IllegalArgumentException(
                    "no " + type + " is called '" + label + "'"));
        }
        return in.readShort();
    }

    private static void writeEnum(DataOutput out, Enum<?> constant, boolean byName) throws IOException {
        if (byName) {
            out.writeUTF(constant.name());
        } else {
            out.writeByte(constant.ordinal());
        }
    }

    private static <E extends Enum<E>> E readEnum(DataInput in, Class<E> type, boolean byName) throws IOException {
        if (byName) {
            return constant(type, in.readUTF());
        }
        int ordinal = in.readUnsignedByte();
        E[] constants = type.getEnumConstants();
        if (ordinal >= constants.length) {
            throw new IllegalArgumentException("no " + type.getSimpleName() + " number " + ordinal);
        }
        return constants[ordinal];
    }

    private static void writeCell(DataOutput out, BlockCell cell) throws IOException {
        out.writeInt(cell.x());
        out.writeInt(cell.y());
        out.writeInt(cell.z());
    }

    private static BlockCell readCell(DataInput in) throws IOException {
        return new BlockCell(in.readInt(), in.readInt(), in.readInt());
    }

    private static <E extends Enum<E>> E constant(Class<E> type, String name) {
        try {
            return Enum.valueOf(type, name);
        } catch (IllegalArgumentException unknown) {
            throw new IllegalArgumentException("no " + type.getSimpleName() + " is called '" + name + "'");
        }
    }

    private static int bounded(int count, int max, String what) {
        if (count > max) {
            throw new IllegalArgumentException(what + " count " + count + " over " + max);
        }
        return count;
    }

    private static void requireVersion(int version) {
        if (version != WIRE_VERSION) {
            throw new IllegalArgumentException("unsupported automation format " + version);
        }
    }

    @FunctionalInterface
    private interface Writer {
        void write(DataOutputStream out) throws IOException;
    }

    @FunctionalInterface
    private interface Reader<T> {
        T read(DataInputStream in) throws IOException;
    }

    private static byte[] write(Writer writer) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            writer.write(out);
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return bytes.toByteArray();
    }

    private static <T> T read(byte[] bytes, Reader<T> reader) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            T value = reader.read(in);
            if (in.available() > 0) {
                throw new IllegalArgumentException("payload carries trailing bytes");
            }
            return value;
        } catch (EOFException truncated) {
            throw new IllegalArgumentException("payload ends early", truncated);
        } catch (IOException malformed) {
            throw new IllegalArgumentException("payload is malformed", malformed);
        }
    }

    private AutomationCodec() {
    }
}
