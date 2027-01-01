package dev.voidcraft.persistence.hull;

import dev.voidcraft.model.hull.FrozenSection;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;

/** The independent block, appearance and block entity streams all use the same sparse section framing. */
public final class ShipSections {

    private ShipSections() {
    }

    public static ShipPackage.Part encode(Map<Integer, byte[]> sections) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        out.writeInt(sections.size());
        for (var entry : new TreeMap<>(sections).entrySet()) {
            int number = entry.getKey();
            if (number < 0 || number >= FrozenSection.SECTIONS) {
                throw new IllegalArgumentException("invalid ship section " + number);
            }
            byte[] data = entry.getValue();
            out.writeInt(number);
            out.writeInt(data.length);
            out.write(ShipPackageCodec.digest(data));
            out.write(data);
        }
        return new ShipPackage.Part(1, true, bytes.toByteArray());
    }

    public static Map<Integer, byte[]> decode(ShipPackage.Part part) throws IOException {
        var sections = new TreeMap<Integer, byte[]>();
        visit(part.bytes(), (number, payload, hash) -> sections.put(number, payload));
        return sections;
    }

    public static Map<Integer, String> hashes(ShipPackage.Part part) throws IOException {
        var hashes = new TreeMap<Integer, String>();
        visit(part.bytes(), (number, payload, hash) -> hashes.put(number, HexFormat.of().formatHex(hash)));
        return hashes;
    }

    static void verify(byte[] bytes) throws IOException {
        visit(bytes, (number, payload, hash) -> { });
    }

    interface Visitor {
        void section(int number, byte[] payload, byte[] hash) throws IOException;
    }

    static void visit(byte[] bytes, Visitor visitor) throws IOException {
        var in = new DataInputStream(new ByteArrayInputStream(bytes));
        int count = in.readInt();
        if (count < 0 || count > FrozenSection.SECTIONS || count > in.available() / 40) {
            throw new IOException("invalid ship section count");
        }
        int previous = -1;
        for (int i = 0; i < count; i++) {
            int number = in.readInt();
            int size = in.readInt();
            if (number <= previous || number >= FrozenSection.SECTIONS || size < 0 || size > in.available() - 32) {
                throw new IOException("invalid ship section " + number);
            }
            previous = number;
            byte[] hash = new byte[32];
            in.readFully(hash);
            byte[] payload = new byte[size];
            in.readFully(payload);
            if (!MessageDigest.isEqual(hash, ShipPackageCodec.digest(payload))) {
                throw new IOException("damaged ship section " + number);
            }
            visitor.section(number, payload, hash);
        }
        if (in.read() != -1) {
            throw new IOException("trailing ship section bytes");
        }
    }
}
