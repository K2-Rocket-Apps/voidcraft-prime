package dev.voidcraft.contract.bugreport;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The Bug Recorder's two wire formats (ADR-0159 D3): a serverbound {@link Control} and a clientbound batch of
 * {@link BugTraceEvent}s. Both are strict: a version byte, bounded lengths, no trailing bytes, and an
 * {@link IllegalArgumentException} for anything else, so a receiver drops a malformed packet whole.
 */
public final class BugRecorderCodec {

    /** Wire version of controls and batches carrying only legacy events. */
    public static final int VERSION = 1;
    private static final int CONTACT_BATCH_VERSION = 2;
    /** Largest control packet. */
    public static final int MAX_CONTROL_BYTES = 1024;
    /** Largest trace batch. */
    public static final int MAX_BATCH_BYTES = 32 * 1024;
    /** Most events in one batch. */
    public static final int MAX_BATCH_EVENTS = 64;
    /** Longest mark note. */
    public static final int MAX_NOTE = 256;

    private BugRecorderCodec() {
    }

    /** What a serverbound control asks. */
    public enum Op {
        /** Begin the server half; {@code value} is the scope, 0 normal, 1 detailed. */
        START,
        /** End the server half. */
        STOP,
        /** The next Voidcraft action this player sends carries client action id {@code value}. */
        ACTION,
        /** Incident {@code value} was marked; {@code text} is its note. */
        MARK
    }

    /**
     * One serverbound control.
     *
     * @param op what is asked
     * @param value the op's number
     * @param text the op's text, empty unless {@link Op#MARK}
     */
    public record Control(Op op, long value, String text) {

        public Control {
            Objects.requireNonNull(op, "op");
            Objects.requireNonNull(text, "text");
            if (text.length() > MAX_NOTE) {
                throw new IllegalArgumentException("note longer than " + MAX_NOTE);
            }
        }
    }

    /** Encodes one control. */
    public static byte[] encodeControl(Control control) {
        Objects.requireNonNull(control, "control");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            out.writeByte(control.op().ordinal());
            out.writeLong(control.value());
            writeText(out, control.text(), MAX_NOTE);
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return bytes.toByteArray();
    }

    /** Decodes one control, refusing anything malformed. */
    public static Control decodeControl(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length > MAX_CONTROL_BYTES) {
            throw new IllegalArgumentException("control of " + bytes.length + " bytes is too large");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            requireVersion(in.readUnsignedByte());
            int op = in.readUnsignedByte();
            if (op >= Op.values().length) {
                throw new IllegalArgumentException("unknown control op " + op);
            }
            long value = in.readLong();
            String text = readText(in, MAX_NOTE);
            requireEnd(in);
            return new Control(Op.values()[op], value, text);
        } catch (IOException truncated) {
            throw new IllegalArgumentException("truncated control", truncated);
        }
    }

    /** Encodes one batch; the caller keeps it within {@link #MAX_BATCH_EVENTS} and {@link #MAX_BATCH_BYTES}. */
    public static byte[] encodeBatch(List<BugTraceEvent> events) {
        Objects.requireNonNull(events, "events");
        if (events.size() > MAX_BATCH_EVENTS) {
            throw new IllegalArgumentException("at most " + MAX_BATCH_EVENTS + " events a batch");
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            boolean hasContact = events.stream().anyMatch(event -> event.kind().equals(BugTraceEvent.CONTACT_DAMAGE));
            out.writeByte(hasContact ? CONTACT_BATCH_VERSION : VERSION);
            out.writeShort(events.size());
            for (BugTraceEvent event : events) {
                writeEvent(out, event);
            }
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        byte[] encoded = bytes.toByteArray();
        if (encoded.length > MAX_BATCH_BYTES) {
            throw new IllegalArgumentException("batch of " + encoded.length + " bytes is too large");
        }
        return encoded;
    }

    /** The encoded size of one event, so a sender can fill a batch to its byte bound. */
    public static int encodedSize(BugTraceEvent event) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            writeEvent(out, event);
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return bytes.size();
    }

    /** Decodes one batch, refusing anything malformed. */
    public static List<BugTraceEvent> decodeBatch(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length > MAX_BATCH_BYTES) {
            throw new IllegalArgumentException("batch of " + bytes.length + " bytes is too large");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int version = in.readUnsignedByte();
            if (version != CONTACT_BATCH_VERSION) {
                requireVersion(version);
            }
            int count = in.readUnsignedShort();
            if (count > MAX_BATCH_EVENTS) {
                throw new IllegalArgumentException("batch of " + count + " events is too large");
            }
            List<BugTraceEvent> events = new ArrayList<>(count);
            for (int index = 0; index < count; index++) {
                String kind = readText(in, BugTraceEvent.MAX_KIND);
                if (version < CONTACT_BATCH_VERSION && kind.equals(BugTraceEvent.CONTACT_DAMAGE)) {
                    throw new IllegalArgumentException("CONTACT damage requires bug recorder batch version 2");
                }
                long tick = in.readLong();
                long action = in.readLong();
                int fields = in.readUnsignedByte();
                if (fields > BugTraceEvent.MAX_FIELDS) {
                    throw new IllegalArgumentException("event with " + fields + " fields");
                }
                Map<String, String> map = new LinkedHashMap<>();
                for (int field = 0; field < fields; field++) {
                    String key = readText(in, BugTraceEvent.MAX_KEY);
                    String value = readText(in, BugTraceEvent.MAX_VALUE);
                    if (map.put(key, value) != null) {
                        throw new IllegalArgumentException("duplicate field " + key);
                    }
                }
                events.add(new BugTraceEvent(kind, tick, action, map));
            }
            requireEnd(in);
            return List.copyOf(events);
        } catch (IOException truncated) {
            throw new IllegalArgumentException("truncated batch", truncated);
        }
    }

    private static void writeEvent(DataOutputStream out, BugTraceEvent event) throws IOException {
        writeText(out, event.kind(), BugTraceEvent.MAX_KIND);
        out.writeLong(event.serverTick());
        out.writeLong(event.actionId());
        out.writeByte(event.fields().size());
        for (Map.Entry<String, String> entry : event.fields().entrySet()) {
            writeText(out, entry.getKey(), BugTraceEvent.MAX_KEY);
            writeText(out, entry.getValue(), BugTraceEvent.MAX_VALUE);
        }
    }

    private static void writeText(DataOutputStream out, String text, int maxChars) throws IOException {
        if (text.length() > maxChars) {
            throw new IllegalArgumentException("text longer than " + maxChars);
        }
        byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
        out.writeShort(utf8.length);
        out.write(utf8);
    }

    private static String readText(DataInputStream in, int maxChars) throws IOException {
        int length = in.readUnsignedShort();
        if (length > maxChars * 4) {
            throw new IllegalArgumentException("text of " + length + " bytes is too long");
        }
        byte[] utf8 = in.readNBytes(length);
        if (utf8.length != length) {
            throw new IOException("truncated text");
        }
        String text = new String(utf8, StandardCharsets.UTF_8);
        if (text.length() > maxChars) {
            throw new IllegalArgumentException("text longer than " + maxChars);
        }
        return text;
    }

    private static void requireVersion(int version) {
        if (version != VERSION) {
            throw new IllegalArgumentException("bug recorder wire version " + version + ", expected " + VERSION);
        }
    }

    private static void requireEnd(DataInputStream in) throws IOException {
        if (in.read() != -1) {
            throw new IllegalArgumentException("trailing bytes");
        }
    }
}
