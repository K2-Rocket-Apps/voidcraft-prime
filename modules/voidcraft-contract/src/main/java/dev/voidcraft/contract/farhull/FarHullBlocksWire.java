package dev.voidcraft.contract.farhull;

import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.farhull.HullBlockShell;
import dev.voidcraft.model.space.BlockCell;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * The byte form of {@code voidcraft:far_hull_blocks} (ADR-0182 Amendment 2): a hull's outside blocks as block states,
 * strict both ways, version {@value #VERSION}. One message is one piece of one shell of one incarnation and revision;
 * piece 0 is the header (her bounds, the palette of states, how many sections and blocks), every other piece a
 * deflated batch of sections, each at most {@value #PIECE_BYTES} bytes. Nothing a decoder is given makes it hold more
 * than one piece's inflated batch, and anything out of range is refused whole.
 *
 * <p>A state is its block's id and its properties by the platform's own names, the facing among them as
 * {@code facing}: what the client needs to make the same {@code BlockState}, and nothing else. No block-entity data,
 * no names.
 */
public final class FarHullBlocksWire {

    /** The version every message begins with. */
    public static final int VERSION = 1;
    /** The most bytes of one piece's body. */
    public static final int PIECE_BYTES = 16_384;
    /** One message's ceiling: its fields and its body. */
    public static final int MESSAGE_BYTES = 1 + 8 + 4 + 4 + 2 + 2 + PIECE_BYTES;
    /** The most pieces a shell is sent in. */
    public static final int MAX_PIECES = 256;
    /** The most bytes a shell is sent in, every piece's body counted: 1 MiB. */
    public static final int MAX_BYTES = 1 << 20;
    /** The most kinds of block in a palette. */
    public static final int MAX_PALETTE = 1_024;
    /** The most sections a shell holds. */
    public static final int MAX_SECTIONS = 2_048;
    /** The most blocks a shell holds. */
    public static final int MAX_BLOCKS = 65_536;
    /** The most properties of one state. */
    public static final int MAX_PROPERTIES = 16;
    /** The longest block id, property name or value, in characters. */
    public static final int MAX_NAME = 128;
    /** The most sections one batch holds. */
    public static final int MAX_BATCH = 32;

    /** The most bytes a header holds before it is deflated. */
    public static final int HEADER_RAW_BYTES = 1 << 20;

    private static final String FACING = "facing";

    /** A message that cannot be what it says it is. */
    public static final class MalformedFarHullBlocksException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public MalformedFarHullBlocksException(String message) {
            super(message);
        }
    }

    /**
     * One kind of block as the client makes it.
     *
     * @param block its id, {@code namespace:path}
     * @param properties its state's properties by the platform's names, the facing as {@code facing}; sorted
     */
    public record State(String block, SortedMap<String, String> properties) {
        public State {
            Objects.requireNonNull(block, "block");
            name(block);
            if (block.indexOf(':') <= 0 || block.indexOf(':') == block.length() - 1) {
                throw new IllegalArgumentException("a block id is namespace:path: " + block);
            }
            Objects.requireNonNull(properties, "properties");
            if (properties.size() > MAX_PROPERTIES) {
                throw new IllegalArgumentException("a state has at most " + MAX_PROPERTIES + " properties");
            }
            TreeMap<String, String> copy = new TreeMap<>();
            for (Map.Entry<String, String> each : properties.entrySet()) {
                copy.put(name(each.getKey()), name(each.getValue()));
            }
            properties = Collections.unmodifiableSortedMap(copy);
        }

        private static String name(String text) {
            if (text == null || text.isEmpty() || text.length() > MAX_NAME) {
                throw new IllegalArgumentException("a name is 1 to " + MAX_NAME + " characters");
            }
            return text;
        }
    }

    /**
     * @param entry a block as a section read it
     * @return the state the client makes of it
     */
    public static State stateOf(BlockSection.Entry entry) {
        Objects.requireNonNull(entry, "entry");
        TreeMap<String, String> properties = new TreeMap<>(entry.properties().values());
        entry.facing().ifPresent(facing -> properties.put(FACING, facing.name().toLowerCase(Locale.ROOT)));
        return new State(entry.type().namespace() + ":" + entry.type().path(), properties);
    }

    /**
     * Piece 0: what the rest are of.
     *
     * @param min her bounds' lowest cell, ship-local
     * @param max her bounds' highest cell
     * @param palette the kinds of block; a cell's value {@code i + 1} is {@code palette.get(i)}
     * @param sections how many sections the other pieces hold
     * @param blocks how many blocks they hold
     */
    public record Header(BlockCell min, BlockCell max, List<State> palette, int sections, int blocks) {
        public Header {
            Objects.requireNonNull(min, "min");
            Objects.requireNonNull(max, "max");
            palette = List.copyOf(palette);
            if (max.x() < min.x() || max.y() < min.y() || max.z() < min.z()) {
                throw new IllegalArgumentException("bounds are inside out");
            }
            if (palette.isEmpty() || palette.size() > MAX_PALETTE || sections < 1 || sections > MAX_SECTIONS
                    || blocks < 1 || blocks > MAX_BLOCKS) {
                throw new IllegalArgumentException("header out of range");
            }
        }
    }

    /**
     * One section as a batch carries it.
     *
     * @param min its lowest cell, ship-local, on a multiple of 16
     * @param cells one value a cell in {@link BlockSection#index} order: 0 nothing, else a palette index plus 1
     * @param blocks how many cells are not 0
     */
    public record Cells(BlockCell min, short[] cells, int blocks) { }

    /**
     * One piece as the wire carries it.
     *
     * @param index 0 for the header, then the batches
     * @param count how many pieces the shell is in
     */
    public record Piece(long id, int incarnation, int revision, int index, int count, byte[] body) {
        public Piece {
            Objects.requireNonNull(body, "body");
            if (count < 2 || count > MAX_PIECES || index < 0 || index >= count || body.length < 1
                    || body.length > PIECE_BYTES || revision < 1) {
                throw new IllegalArgumentException("piece out of range");
            }
        }
    }

    private FarHullBlocksWire() {
    }

    // ------------------------------------------------------------------ encoding

    /**
     * Her shell's bodies: the header's, then each batch's.
     *
     * @param shell her shell
     * @return the bodies, in order
     * @throws IllegalArgumentException when she is over a cap; the message says which
     */
    public static List<byte[]> bodies(HullBlockShell shell) {
        Objects.requireNonNull(shell, "shell");
        if (shell.sections().isEmpty() || shell.palette().isEmpty()) {
            throw new IllegalArgumentException("her shell holds no block");
        }
        if (shell.palette().size() > MAX_PALETTE) {
            throw new IllegalArgumentException("her shell holds " + shell.palette().size() + " kinds of block, over "
                    + MAX_PALETTE);
        }
        if (shell.sections().size() > MAX_SECTIONS || shell.blocks() > MAX_BLOCKS) {
            throw new IllegalArgumentException("her shell is " + shell.blocks() + " blocks in "
                    + shell.sections().size() + " sections, over " + MAX_BLOCKS + " or " + MAX_SECTIONS);
        }
        List<State> palette = new ArrayList<>(shell.palette().size());
        for (BlockSection.Entry entry : shell.palette()) {
            palette.add(stateOf(entry));
        }
        Header header = new Header(shell.bounds().min(), shell.bounds().max(), palette, shell.sections().size(),
                shell.blocks());
        List<byte[]> bodies = new ArrayList<>();
        byte[] plain = raw(out -> writeHeader(out, header));
        if (plain.length > HEADER_RAW_BYTES) {
            throw new IllegalArgumentException("her palette takes " + plain.length + " bytes, over "
                    + HEADER_RAW_BYTES);
        }
        byte[] head = deflate(plain);
        if (head.length > PIECE_BYTES) {
            throw new IllegalArgumentException("her palette takes " + head.length + " bytes, over " + PIECE_BYTES);
        }
        bodies.add(head);
        int width = width(palette.size());
        List<HullBlockShell.Section> sections = shell.sections();
        for (int from = 0; from < sections.size(); from += MAX_BATCH) {
            batch(sections.subList(from, Math.min(sections.size(), from + MAX_BATCH)), width, bodies);
        }
        long total = 0;
        for (byte[] body : bodies) {
            total += body.length;
        }
        if (total > MAX_BYTES || bodies.size() > MAX_PIECES) {
            throw new IllegalArgumentException("her shell is " + total + " bytes in " + bodies.size()
                    + " pieces, over " + MAX_BYTES + " or " + MAX_PIECES);
        }
        return List.copyOf(bodies);
    }

    /** Deflates a run of sections, halving it until each batch fits a piece. */
    private static void batch(List<HullBlockShell.Section> run, int width, List<byte[]> bodies) {
        byte[] body = deflate(raw(out -> {
            out.writeShort(run.size());
            for (HullBlockShell.Section section : run) {
                out.writeInt(Math.floorDiv(section.min().x(), BlockSection.EDGE));
                out.writeInt(Math.floorDiv(section.min().y(), BlockSection.EDGE));
                out.writeInt(Math.floorDiv(section.min().z(), BlockSection.EDGE));
                short[] cells = section.cells();
                for (short cell : cells) {
                    if (width == 1) {
                        out.writeByte(cell);
                    } else {
                        out.writeShort(cell);
                    }
                }
            }
        }));
        if (body.length <= PIECE_BYTES) {
            bodies.add(body);
        } else if (run.size() > 1) {
            batch(run.subList(0, run.size() / 2), width, bodies);
            batch(run.subList(run.size() / 2, run.size()), width, bodies);
        } else {
            throw new IllegalArgumentException("one section takes " + body.length + " bytes, over " + PIECE_BYTES);
        }
    }

    private static int width(int palette) {
        return palette < 256 ? 1 : 2;
    }

    private static void writeHeader(DataOutputStream out, Header header) throws IOException {
        out.writeInt(header.min().x());
        out.writeInt(header.min().y());
        out.writeInt(header.min().z());
        out.writeInt(header.max().x());
        out.writeInt(header.max().y());
        out.writeInt(header.max().z());
        out.writeShort(header.palette().size());
        for (State state : header.palette()) {
            out.writeUTF(state.block());
            out.writeByte(state.properties().size());
            for (Map.Entry<String, String> each : state.properties().entrySet()) {
                out.writeUTF(each.getKey());
                out.writeUTF(each.getValue());
            }
        }
        out.writeInt(header.sections());
        out.writeInt(header.blocks());
    }

    /**
     * The messages a shell's bodies are sent in.
     *
     * @param id her engine id
     * @param incarnation her incarnation
     * @param revision her shell's revision, 1 and up
     * @param bodies {@link #bodies}
     * @return one message a piece, the header first
     */
    public static List<byte[]> messages(long id, int incarnation, int revision, List<byte[]> bodies) {
        Objects.requireNonNull(bodies, "bodies");
        List<byte[]> messages = new ArrayList<>(bodies.size());
        for (int index = 0; index < bodies.size(); index++) {
            Piece piece = new Piece(id, incarnation, revision, index, bodies.size(), bodies.get(index));
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(piece.body().length + 21);
            try (DataOutputStream out = new DataOutputStream(bytes)) {
                out.writeByte(VERSION);
                out.writeLong(piece.id());
                out.writeInt(piece.incarnation());
                out.writeInt(piece.revision());
                out.writeShort(piece.index());
                out.writeShort(piece.count());
                out.write(piece.body());
            } catch (IOException cannotHappen) {
                throw new UncheckedIOException(cannotHappen);
            }
            messages.add(bytes.toByteArray());
        }
        return List.copyOf(messages);
    }

    // ------------------------------------------------------------------ decoding

    /** @return one piece; its body is read by {@link #decodeHeader} or {@link #decodeSections} */
    public static Piece decodePiece(byte[] message) {
        Objects.requireNonNull(message, "message");
        if (message.length > MESSAGE_BYTES) {
            throw new MalformedFarHullBlocksException("message is over its size limit");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(message))) {
            if (in.readUnsignedByte() != VERSION) {
                throw new IllegalArgumentException("unsupported version");
            }
            long id = in.readLong();
            int incarnation = in.readInt();
            int revision = in.readInt();
            int index = in.readUnsignedShort();
            int count = in.readUnsignedShort();
            byte[] body = in.readAllBytes();
            return new Piece(id, incarnation, revision, index, count, body);
        } catch (IOException | IllegalArgumentException failure) {
            throw new MalformedFarHullBlocksException("far hull blocks piece is not decodable: "
                    + failure.getMessage());
        }
    }

    /** @return the header a piece 0's body holds */
    public static Header decodeHeader(byte[] body) {
        byte[] raw = inflate(body, headerCeiling());
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(raw))) {
            BlockCell min = new BlockCell(in.readInt(), in.readInt(), in.readInt());
            BlockCell max = new BlockCell(in.readInt(), in.readInt(), in.readInt());
            int size = in.readUnsignedShort();
            if (size < 1 || size > MAX_PALETTE) {
                throw new IllegalArgumentException("palette out of range");
            }
            List<State> palette = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                String block = in.readUTF();
                int properties = in.readUnsignedByte();
                if (properties > MAX_PROPERTIES) {
                    throw new IllegalArgumentException("too many properties");
                }
                TreeMap<String, String> values = new TreeMap<>();
                for (int p = 0; p < properties; p++) {
                    String name = in.readUTF();
                    if (values.put(name, in.readUTF()) != null) {
                        throw new IllegalArgumentException("a property twice");
                    }
                }
                palette.add(new State(block, values));
            }
            Header header = new Header(min, max, palette, in.readInt(), in.readInt());
            if (in.available() != 0) {
                throw new IllegalArgumentException("trailing bytes");
            }
            return header;
        } catch (IOException | IllegalArgumentException failure) {
            throw new MalformedFarHullBlocksException("far hull blocks header is not decodable: "
                    + failure.getMessage());
        }
    }

    private static int headerCeiling() {
        return HEADER_RAW_BYTES;
    }

    /**
     * @param body a batch piece's body
     * @param header the shell's header
     * @return its sections, each inside her bounds and every value inside her palette
     */
    public static List<Cells> decodeSections(byte[] body, Header header) {
        Objects.requireNonNull(header, "header");
        int width = width(header.palette().size());
        byte[] raw = inflate(body, 2 + MAX_BATCH * (12 + BlockSection.CELLS * width));
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(raw))) {
            int count = in.readUnsignedShort();
            if (count < 1 || count > MAX_BATCH) {
                throw new IllegalArgumentException("batch out of range");
            }
            List<Cells> sections = new ArrayList<>(count);
            for (int s = 0; s < count; s++) {
                BlockCell min = new BlockCell(in.readInt() * BlockSection.EDGE, in.readInt() * BlockSection.EDGE,
                        in.readInt() * BlockSection.EDGE);
                if (min.x() + BlockSection.EDGE <= header.min().x() || min.x() > header.max().x()
                        || min.y() + BlockSection.EDGE <= header.min().y() || min.y() > header.max().y()
                        || min.z() + BlockSection.EDGE <= header.min().z() || min.z() > header.max().z()) {
                    throw new IllegalArgumentException("a section outside her bounds");
                }
                short[] cells = new short[BlockSection.CELLS];
                int blocks = 0;
                for (int i = 0; i < cells.length; i++) {
                    int value = width == 1 ? in.readUnsignedByte() : in.readUnsignedShort();
                    if (value > header.palette().size()) {
                        throw new IllegalArgumentException("a value outside her palette");
                    }
                    cells[i] = (short) value;
                    if (value != 0) {
                        blocks++;
                    }
                }
                if (blocks == 0) {
                    throw new IllegalArgumentException("an empty section");
                }
                sections.add(new Cells(min, cells, blocks));
            }
            if (in.available() != 0) {
                throw new IllegalArgumentException("trailing bytes");
            }
            return List.copyOf(sections);
        } catch (IOException | IllegalArgumentException failure) {
            throw new MalformedFarHullBlocksException("far hull blocks batch is not decodable: "
                    + failure.getMessage());
        }
    }

    // ------------------------------------------------------------------ plumbing

    private interface Writer {
        void write(DataOutputStream out) throws IOException;
    }

    private static byte[] raw(Writer writer) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(4096);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            writer.write(out);
        } catch (IOException cannotHappen) {
            throw new UncheckedIOException(cannotHappen);
        }
        return bytes.toByteArray();
    }

    private static byte[] deflate(byte[] raw) {
        Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION);
        try {
            deflater.setInput(raw);
            deflater.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(64, raw.length / 4));
            byte[] buffer = new byte[8192];
            while (!deflater.finished()) {
                out.write(buffer, 0, deflater.deflate(buffer));
            }
            return out.toByteArray();
        } finally {
            deflater.end();
        }
    }

    /** Inflates at most {@code ceiling} bytes; more, or a stream that does not end, is refused. */
    private static byte[] inflate(byte[] body, int ceiling) {
        Objects.requireNonNull(body, "body");
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(body);
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(ceiling, 65_536));
            byte[] buffer = new byte[8192];
            int total = 0;
            while (!inflater.finished()) {
                int n = inflater.inflate(buffer);
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                    throw new MalformedFarHullBlocksException("a deflated body that does not end");
                }
                total += n;
                if (total > ceiling) {
                    throw new MalformedFarHullBlocksException("a deflated body over its size limit");
                }
                out.write(buffer, 0, n);
            }
            if (inflater.getRemaining() != 0) {
                throw new MalformedFarHullBlocksException("trailing bytes after a deflated body");
            }
            return out.toByteArray();
        } catch (DataFormatException bad) {
            throw new MalformedFarHullBlocksException("a deflated body is not decodable: " + bad.getMessage());
        } finally {
            inflater.end();
        }
    }
}
