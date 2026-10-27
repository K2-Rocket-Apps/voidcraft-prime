package dev.voidcraft.contract.computer;

import dev.voidcraft.model.computer.ComputerAvailability;
import dev.voidcraft.model.computer.LumenToolKind;
import dev.voidcraft.model.computer.LumenToolStatus;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The strict codec for {@code voidcraft:lumen_request} and {@code voidcraft:lumen_reply} (ADR-0136 D7).
 *
 * <p>A version byte, then a kind byte, then the record's fields. Every length is checked against its bound before
 * anything is allocated, every enum ordinal is range-checked, text must be valid UTF-8, records re-validate on
 * construction, and trailing bytes are refused. Every failure is an {@link IllegalArgumentException}: a malformed
 * packet is dropped by name, never repaired.
 */
public final class LumenCodec {

    /**
     * The wire version: 2 since ADR-0141 (the computer's identity, console states, no link); 3 since ADR-0142 adds
     * {@code ComputerAvailability.MATCH}, which an older peer would read as out of range.
     */
    public static final int VERSION = 3;

    /** The largest serverbound packet. */
    public static final int MAX_REQUEST_BYTES = 4_096;

    /** The largest clientbound packet. */
    public static final int MAX_REPLY_BYTES = 196_608;

    /** The longest tool description on the wire, in UTF-8 bytes. */
    static final int MAX_DESCRIPTION_BYTES = 2_800;

    /** The longest schema or result body on the wire, in UTF-8 bytes. */
    static final int MAX_JSON_BYTES = 65_536;

    /** The longest role id or unavailable reason, in UTF-8 bytes. */
    static final int MAX_SHORT_BYTES = 512;

    private static final int REQUEST_SUBSCRIBE = 0;
    private static final int REQUEST_CATALOG = 1;
    private static final int REQUEST_CALL = 2;
    private static final int REQUEST_CANCEL = 3;

    private static final int REPLY_STATUS = 0;
    private static final int REPLY_CATALOG = 1;
    private static final int REPLY_RESULT = 2;
    private static final int REPLY_ANNOUNCEMENT = 3;

    private LumenCodec() {
    }

    /**
     * Encodes one request.
     *
     * @param request the request
     * @return its bytes
     */
    public static byte[] encode(LumenRequest request) {
        Objects.requireNonNull(request, "request");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            if (request instanceof LumenRequest.Subscribe subscribe) {
                out.writeByte(REQUEST_SUBSCRIBE);
                out.writeBoolean(subscribe.on());
            } else if (request instanceof LumenRequest.Catalog catalog) {
                out.writeByte(REQUEST_CATALOG);
                out.writeInt(catalog.requestId());
            } else if (request instanceof LumenRequest.Call call) {
                out.writeByte(REQUEST_CALL);
                out.writeInt(call.requestId());
                text(out, call.tool(), LumenRequest.MAX_TOOL_CHARS);
                text(out, call.argumentsJson(), LumenRequest.MAX_ARGUMENT_BYTES);
                out.writeLong(call.computer());
            } else if (request instanceof LumenRequest.Cancel cancel) {
                out.writeByte(REQUEST_CANCEL);
                out.writeInt(cancel.requestId());
            }
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return checked(bytes.toByteArray(), MAX_REQUEST_BYTES);
    }

    /**
     * Decodes one request.
     *
     * @param bytes the packet's bytes
     * @return the request
     * @throws IllegalArgumentException for anything but exactly one well-formed request
     */
    public static LumenRequest decodeRequest(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length > MAX_REQUEST_BYTES) {
            throw new IllegalArgumentException("request too large");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            version(in);
            int kind = in.readUnsignedByte();
            LumenRequest request = switch (kind) {
                case REQUEST_SUBSCRIBE -> new LumenRequest.Subscribe(bool(in));
                case REQUEST_CATALOG -> new LumenRequest.Catalog(in.readInt());
                case REQUEST_CALL -> new LumenRequest.Call(in.readInt(), text(in, LumenRequest.MAX_TOOL_CHARS),
                        text(in, LumenRequest.MAX_ARGUMENT_BYTES), in.readLong());
                case REQUEST_CANCEL -> new LumenRequest.Cancel(in.readInt());
                default -> throw new IllegalArgumentException("unknown request kind " + kind);
            };
            end(in);
            return request;
        } catch (IOException truncated) {
            throw new IllegalArgumentException("truncated request", truncated);
        }
    }

    /**
     * Encodes one reply.
     *
     * @param reply the reply
     * @return its bytes
     * @throws IllegalArgumentException when a field exceeds its wire bound
     */
    public static byte[] encode(LumenReply reply) {
        Objects.requireNonNull(reply, "reply");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            if (reply instanceof LumenReply.Status status) {
                out.writeByte(REPLY_STATUS);
                view(out, status.view());
            } else if (reply instanceof LumenReply.Catalog catalog) {
                out.writeByte(REPLY_CATALOG);
                out.writeInt(catalog.requestId());
                view(out, catalog.view());
                text(out, catalog.seatRole(), MAX_SHORT_BYTES);
                out.writeByte(catalog.tools().size());
                for (LumenToolEntry tool : catalog.tools()) {
                    text(out, tool.name(), LumenRequest.MAX_TOOL_CHARS);
                    text(out, tool.description(), MAX_DESCRIPTION_BYTES);
                    out.writeByte(tool.kind().ordinal());
                    out.writeBoolean(tool.available());
                    text(out, tool.unavailableReason(), MAX_SHORT_BYTES);
                    text(out, tool.parametersJson(), MAX_JSON_BYTES);
                }
                out.writeByte(catalog.consoles().size());
                for (LumenConsole console : catalog.consoles()) {
                    text(out, console.console(), LumenConsole.MAX_WORD_CHARS);
                    text(out, console.state(), LumenConsole.MAX_WORD_CHARS);
                    text(out, console.holder(), LumenConsole.MAX_HOLDER_BYTES);
                }
            } else if (reply instanceof LumenReply.Result result) {
                out.writeByte(REPLY_RESULT);
                out.writeInt(result.requestId());
                text(out, result.tool(), LumenRequest.MAX_TOOL_CHARS);
                out.writeByte(result.status().ordinal());
                text(out, result.bodyJson(), MAX_JSON_BYTES);
            } else if (reply instanceof LumenReply.Announcement announcement) {
                out.writeByte(REPLY_ANNOUNCEMENT);
                text(out, announcement.speaker(), LumenReply.MAX_SPEAKER_BYTES);
                text(out, announcement.text(), LumenReply.MAX_ANNOUNCEMENT_BYTES);
            }
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return checked(bytes.toByteArray(), MAX_REPLY_BYTES);
    }

    /**
     * Decodes one reply.
     *
     * @param bytes the packet's bytes
     * @return the reply
     * @throws IllegalArgumentException for anything but exactly one well-formed reply
     */
    public static LumenReply decodeReply(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length > MAX_REPLY_BYTES) {
            throw new IllegalArgumentException("reply too large");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            version(in);
            int kind = in.readUnsignedByte();
            LumenReply reply = switch (kind) {
                case REPLY_STATUS -> new LumenReply.Status(view(in));
                case REPLY_CATALOG -> catalog(in);
                case REPLY_RESULT -> new LumenReply.Result(in.readInt(), text(in, LumenRequest.MAX_TOOL_CHARS),
                        ordinal(in, LumenToolStatus.values()), text(in, MAX_JSON_BYTES));
                case REPLY_ANNOUNCEMENT -> new LumenReply.Announcement(text(in, LumenReply.MAX_SPEAKER_BYTES),
                        text(in, LumenReply.MAX_ANNOUNCEMENT_BYTES));
                default -> throw new IllegalArgumentException("unknown reply kind " + kind);
            };
            end(in);
            return reply;
        } catch (IOException truncated) {
            throw new IllegalArgumentException("truncated reply", truncated);
        }
    }

    private static LumenReply.Catalog catalog(DataInputStream in) throws IOException {
        int requestId = in.readInt();
        ComputerView view = view(in);
        String role = text(in, MAX_SHORT_BYTES);
        int count = in.readUnsignedByte();
        if (count > LumenReply.MAX_TOOLS) {
            throw new IllegalArgumentException("too many tools");
        }
        List<LumenToolEntry> tools = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            tools.add(new LumenToolEntry(text(in, LumenRequest.MAX_TOOL_CHARS), text(in, MAX_DESCRIPTION_BYTES),
                    ordinal(in, LumenToolKind.values()), bool(in), text(in, MAX_SHORT_BYTES),
                    text(in, MAX_JSON_BYTES)));
        }
        int consoleCount = in.readUnsignedByte();
        if (consoleCount > LumenConsole.MAX_CONSOLES) {
            throw new IllegalArgumentException("too many consoles");
        }
        List<LumenConsole> consoles = new ArrayList<>(consoleCount);
        for (int i = 0; i < consoleCount; i++) {
            consoles.add(new LumenConsole(text(in, LumenConsole.MAX_WORD_CHARS), text(in, LumenConsole.MAX_WORD_CHARS),
                    text(in, LumenConsole.MAX_HOLDER_BYTES)));
        }
        return new LumenReply.Catalog(requestId, view, role, tools, consoles);
    }

    private static void view(DataOutputStream out, ComputerView view) throws IOException {
        out.writeBoolean(view.aboard());
        out.writeByte(view.availability().ordinal());
        out.writeByte(view.cores());
        out.writeByte(view.inService());
        out.writeByte(view.served());
        out.writeShort(view.healthPermille());
        out.writeLong(view.computer());
        text(out, view.shipName(), ComputerView.MAX_SHIP_NAME_BYTES);
    }

    private static ComputerView view(DataInputStream in) throws IOException {
        return new ComputerView(bool(in), ordinal(in, ComputerAvailability.values()), in.readUnsignedByte(),
                in.readUnsignedByte(), in.readUnsignedByte(), in.readUnsignedShort(), in.readLong(),
                text(in, ComputerView.MAX_SHIP_NAME_BYTES));
    }

    private static void text(DataOutputStream out, String text, int maxBytes) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > maxBytes) {
            throw new IllegalArgumentException("text exceeds its wire bound of " + maxBytes + " bytes");
        }
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static String text(DataInputStream in, int maxBytes) throws IOException {
        int length = in.readInt();
        if (length < 0 || length > maxBytes || length > in.available()) {
            throw new IllegalArgumentException("text length out of range");
        }
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException malformed) {
            throw new IllegalArgumentException("text is not valid UTF-8", malformed);
        }
    }

    private static boolean bool(DataInputStream in) throws IOException {
        int value = in.readUnsignedByte();
        if (value > 1) {
            throw new IllegalArgumentException("boolean out of range");
        }
        return value == 1;
    }

    private static <E extends Enum<E>> E ordinal(DataInputStream in, E[] values) throws IOException {
        int ordinal = in.readUnsignedByte();
        if (ordinal >= values.length) {
            throw new IllegalArgumentException("enum ordinal out of range");
        }
        return values[ordinal];
    }

    private static void version(DataInputStream in) throws IOException {
        int version = in.readUnsignedByte();
        if (version != VERSION) {
            throw new IllegalArgumentException("unsupported lumen wire version " + version);
        }
    }

    private static void end(DataInputStream in) throws IOException {
        if (in.available() > 0) {
            throw new IllegalArgumentException("trailing bytes");
        }
    }

    private static byte[] checked(byte[] bytes, int max) {
        if (bytes.length > max) {
            throw new IllegalArgumentException("encoded message exceeds " + max + " bytes");
        }
        return bytes;
    }
}
