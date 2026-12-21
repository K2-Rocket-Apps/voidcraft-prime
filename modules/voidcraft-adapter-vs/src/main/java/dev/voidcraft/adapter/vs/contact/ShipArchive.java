package dev.voidcraft.adapter.vs.contact;

import dev.voidcraft.adapter.vs.contact.ContactMaterial.Cell;
import dev.voidcraft.adapter.vs.contact.ShipContact.Residual;
import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.zip.CRC32C;
import java.util.zip.CheckedInputStream;
import java.util.zip.CheckedOutputStream;

/**
 * Worker-only codec for a retired pair. Each file describes one server-owned
 * episode and its original bindings. Reading it grants no permission to edit
 * blocks, rebind an epoch, deliver a second impulse or spend energy again.
 */
public final class ShipArchive {
    private static final int MAGIC = 0x56435031; // VCP1

    private ShipArchive() { }

    public record Key(long generation, long ordinal, DimensionKey dimension, ShipHandle left, ShipHandle right) {
        public Key {
            Objects.requireNonNull(dimension);
            if (generation <= 0 || ordinal <= 0 || left.ship().equals(right.ship()))
                throw new IllegalArgumentException("invalid episode or duplicate ship");
        }
    }

    private record Position(int side, int x, int y, int z) {
        Position(Cell cell) { this(cell.side(), cell.x(), cell.y(), cell.z()); }
    }

    private record Failure(Cell cell, long step) { }

    /** All original positions, including those with zero remaining resistance. */
    public static final class Image {
        private final List<List<Residual>> stock;
        private final List<Failure> failures;
        private final int applied;
        private final Key key;
        private final ShipContact.History[] histories = new ShipContact.History[2];

        private Image(Key key, List<List<Residual>> stock, List<Failure> failures, int applied) {
            this.key = key;
            this.stock = stock;
            this.failures = failures;
            this.applied = applied;
        }

        /**
         * Worker only. The server must first establish the current episode. A history cannot be
         * used until the builder has matched every surviving coordinate, state, price and shape.
         */
        public synchronized ShipContact.History history(ShipHandle handle) {
            if (issued() != applied) throw new IllegalStateException("unconfirmed material failure");
            int side;
            if (key.left().equals(handle)) side = 0;
            else if (key.right().equals(handle)) side = 1;
            else throw new IllegalArgumentException("unknown hull or changed epoch");
            if (histories[side] == null) histories[side] = ShipContact.History.fromArchive(stock.get(side));
            return histories[side];
        }

        public int applied() { return applied; }
        public int issued() { return failures.size(); }
        public int count(int side) { return stock.get(side).size(); }
        public Residual at(int side, int index) { return stock.get(side).get(index); }
        public Cell failure(int index) { return failures.get(index).cell(); }
        public long failedAt(int index) { return failures.get(index).step(); }
    }

    /** Caller provides a buffered staging stream and owns durable replacement and close. */
    public static void write(OutputStream target, Key key, ShipContact.Snapshot image) throws IOException {
        var sum = new CRC32C();
        var out = new DataOutputStream(new CheckedOutputStream(target, sum));
        out.writeInt(MAGIC);
        out.writeLong(key.generation());
        out.writeLong(key.ordinal());
        out.writeUTF(key.dimension().namespace());
        out.writeUTF(key.dimension().path());
        for (var ship : List.of(key.left(), key.right())) {
            out.writeLong(ship.ship().value());
            out.writeLong(ship.epoch().value());
        }
        out.writeInt(image.count(0));
        out.writeInt(image.count(1));
        out.writeInt(image.issued());
        out.writeInt(image.applied());
        for (int side = 0; side < 2; side++)
            for (int i = 0; i < image.count(side); i++) writeCell(out, image.at(side, i));
        for (int i = 0; i < image.issued(); i++) {
            var cell = image.failure(i);
            out.writeLong(image.failedAt(i));
            out.writeByte(cell.side());
            out.writeInt(cell.x());
            out.writeInt(cell.y());
            out.writeInt(cell.z());
        }
        out.writeInt((int) sum.getValue());
        out.flush();
    }

    private static void writeCell(DataOutputStream out, Residual r) throws IOException {
        var c = r.cell();
        out.writeInt(c.x());
        out.writeInt(c.y());
        out.writeInt(c.z());
        out.writeUTF(c.state());
        out.writeLong(c.cost());
        out.writeDouble(c.resistance().slip());
        out.writeBoolean(c.protectedTerrain());
        var b = c.shape();
        out.writeDouble(b.minX());
        out.writeDouble(b.minY());
        out.writeDouble(b.minZ());
        out.writeDouble(b.maxX());
        out.writeDouble(b.maxY());
        out.writeDouble(b.maxZ());
        out.writeDouble(r.remaining());
        out.writeDouble(r.width());
        out.writeDouble(r.height());
        out.writeDouble(r.depth());
        out.writeDouble(r.dx());
        out.writeDouble(r.dy());
        out.writeDouble(r.dz());
    }

    private static ShipHandle ship(DataInputStream in) throws IOException {
        return new ShipHandle(new ShipKey(in.readLong()), new ShipEpoch(in.readLong()));
    }

    /** Use the expected identity and capacity from the server's episode record, never from the input. */
    public static Image read(InputStream source, Key expected, int capacity) throws IOException {
        var sum = new CRC32C();
        var in = new DataInputStream(new CheckedInputStream(source, sum));
        try {
            if (in.readInt() != MAGIC) throw new IOException("unknown contact archive");
            var key = new Key(in.readLong(), in.readLong(), new DimensionKey(in.readUTF(), in.readUTF()),
                    ship(in), ship(in));
            if (!key.equals(expected)) throw new IOException("wrong contact binding");
            int a = in.readInt(), b = in.readInt(), issued = in.readInt(), applied = in.readInt();
            if (a <= 0 || b <= 0 || (long) a + b > capacity || applied < 0 || applied > issued || issued > a + b)
                throw new IOException("invalid stock or receipt counts");
            var stock = List.of(new ArrayList<Residual>(), new ArrayList<Residual>());
            var cells = new HashMap<Position, Residual>();
            int removed = 0;
            for (int side = 0; side < 2; side++) {
                for (int i = 0; i < (side == 0 ? a : b); i++) {
                    var row = readCell(in, side);
                    var cell = row.cell();
                    if (cells.put(new Position(cell), row) != null) throw new IOException("duplicate cell");
                    stock.get(side).add(row);
                    if (row.remaining() == 0) removed++;
                }
            }
            if (removed != issued) throw new IOException("unaccounted material failure");
            var failures = new ArrayList<Failure>();
            long previous = 0;
            for (int i = 0; i < issued; i++) {
                long step = in.readLong();
                var at = new Position(in.readUnsignedByte(), in.readInt(), in.readInt(), in.readInt());
                var row = cells.remove(at);
                if (step <= 0 || step < previous || row == null || row.remaining() != 0)
                    throw new IOException("invalid receipt");
                previous = step;
                failures.add(new Failure(row.cell(), step));
            }
            int checksum = (int) sum.getValue();
            if (in.readInt() != checksum || in.read() != -1) throw new IOException("corrupt contact archive");
            return new Image(key, List.copyOf(stock), failures, applied);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("invalid contact archive", invalid);
        }
    }

    private static Residual readCell(DataInputStream in, int side) throws IOException {
        int x = in.readInt(), y = in.readInt(), z = in.readInt();
        var state = in.readUTF();
        var resistance = new ContactMaterial.Resistance(in.readLong(), in.readDouble());
        boolean fixed = in.readBoolean();
        var box = new BlockCollisionBox(in.readDouble(), in.readDouble(), in.readDouble(),
                in.readDouble(), in.readDouble(), in.readDouble());
        var cell = new Cell(side, x, y, z, state, resistance, fixed, box);
        var r = new Residual(cell, in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble(),
                in.readDouble(), in.readDouble(), in.readDouble());
        if (!(r.remaining() >= 0 && r.remaining() <= cell.cost()) || state.isEmpty()
                || !inside(cell, 0, r.width(), r.dx()) || !inside(cell, 1, r.height(), r.dy())
                || !inside(cell, 2, r.depth(), r.dz())) throw new IOException("invalid residual");
        return r;
    }

    private static boolean inside(Cell cell, int axis, double width, double centre) {
        return width > 0 && width + 2 * Math.abs(centre - cell.shift(axis)) <= cell.width(axis) + 1e-10;
    }
}
