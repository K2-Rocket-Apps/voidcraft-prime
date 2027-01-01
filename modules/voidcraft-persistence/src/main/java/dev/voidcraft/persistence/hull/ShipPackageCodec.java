package dev.voidcraft.persistence.hull;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/** A checksummed header and part directory followed by the corresponding bytes in lexical name order. */
public final class ShipPackageCodec {

    private static final int MAGIC = 0x56534850;
    private static final int FORMAT = 1;
    private static final int MAX_HEADER = 2 * 1024 * 1024;
    private static final int HASH_BYTES = 32;

    private ShipPackageCodec() {
    }

    private record Entry(String name, int version, boolean required, int size, byte[] hash) {
    }

    private record Index(ShipHeader header, List<Entry> parts) {
    }

    static byte[] digest(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException(missing);
        }
    }

    /** Part hashes detect damaged bytes. Also check that the known formats can be decoded. */
    private static void verifyPayloads(ShipPackage ship) throws IOException {
        var parts = ship.parts();
        try {
            ShipBlocks.verify(new ShipBlocks.Parts(parts.get("blocks"), parts.get("looks")));
            parts.get("block_entities").visitSections((number, payload, hash) -> { });
            ShipRiders.decode(parts.get("riders"));
        } catch (EOFException | IllegalArgumentException malformed) {
            // All declared bytes are present. A malformed section is not an interrupted staging write.
            throw new IOException("malformed ship payload for " + ship.header().id(), malformed);
        }
    }

    /** Leaves the caller's stream open at the first byte after the package. */
    public static void write(OutputStream stream, ShipPackage ship) throws IOException {
        verifyPayloads(ship);
        var buffer = new ByteArrayOutputStream();
        var directory = new DataOutputStream(buffer);
        ShipHeaderCodec.write(directory, ship.header());
        if (ship.parts().size() > 65535) {
            throw new IOException("too many ship parts");
        }
        directory.writeShort(ship.parts().size());
        for (var entry : ship.parts().entrySet()) {
            var part = entry.getValue();
            directory.writeUTF(entry.getKey());
            directory.writeInt(part.version());
            directory.writeBoolean(part.required());
            directory.writeInt(part.size());
            directory.write(part.digest());
            if (buffer.size() > MAX_HEADER) {
                throw new IOException("ship index is too large");
            }
        }
        byte[] bytes = buffer.toByteArray();
        var out = new DataOutputStream(stream);
        out.writeInt(MAGIC);
        out.writeInt(FORMAT);
        out.writeInt(bytes.length);
        out.write(digest(bytes));
        out.write(bytes);
        for (var part : ship.parts().values()) {
            part.write(out);
        }
    }

    /** Reads only the protected index. No part payload is read or allocated. */
    public static ShipHeader header(InputStream stream) throws IOException {
        return index(new DataInputStream(stream)).header();
    }

    private static Index index(DataInputStream in) throws IOException {
        if (in.readInt() != MAGIC) {
            throw new IOException("not a ship package");
        }
        int version = in.readInt();
        if (version != FORMAT) {
            throw new IOException("unsupported ship format " + version);
        }
        int size = in.readInt();
        if (size < 1 || size > MAX_HEADER) {
            throw new IOException("invalid ship header size");
        }
        byte[] hash = new byte[HASH_BYTES];
        in.readFully(hash);
        byte[] bytes = in.readNBytes(size);
        if (bytes.length != size) {
            throw new EOFException("truncated ship header");
        }
        if (!MessageDigest.isEqual(hash, digest(bytes))) {
            throw new IOException("damaged ship header");
        }
        var data = new DataInputStream(new ByteArrayInputStream(bytes));
        try {
            var header = ShipHeaderCodec.read(data);
            var entries = new ArrayList<Entry>();
            String previous = "";
            for (int n = data.readUnsignedShort(); n > 0; n--) {
                String name = data.readUTF();
                int partVersion = data.readInt();
                boolean required = ShipHeaderCodec.flag(data);
                int length = data.readInt();
                if (name.compareTo(previous) <= 0 || length < 0) {
                    throw new IOException("invalid ship part table for " + header.id());
                }
                previous = name;
                ShipPackage.check(name, partVersion, required, header.build());
                byte[] checksum = new byte[HASH_BYTES];
                data.readFully(checksum);
                entries.add(new Entry(name, partVersion, required, length, checksum));
            }
            if (data.read() != -1) {
                throw new IOException("trailing ship index bytes");
            }
            ShipPackage.checkRequired(entries.stream().map(Entry::name).toList());
            return new Index(header, entries);
        } catch (EOFException malformed) {
            throw new IOException("malformed ship part directory", malformed);
        } catch (IllegalArgumentException invalid) {
            throw new IOException(invalid.getMessage(), invalid);
        }
    }

    /** A file contains one complete package. A short or appended file is invalid. */
    public static ShipPackage read(InputStream stream) throws IOException {
        var in = new DataInputStream(stream);
        var index = index(in);
        var parts = new TreeMap<String, ShipPackage.Part>();
        for (var entry : index.parts()) {
            // Grow only for bytes actually present, never allocate an array from an untrusted length alone.
            byte[] payload = in.readNBytes(entry.size());
            if (payload.length != entry.size()) {
                throw new EOFException("truncated ship part " + entry.name());
            }
            if (!MessageDigest.isEqual(entry.hash(), digest(payload))) {
                throw new IOException("damaged ship part " + entry.name());
            }
            parts.put(entry.name(), new ShipPackage.Part(entry.version(), entry.required(), payload));
        }
        if (in.read() != -1) {
            throw new IOException("trailing ship package bytes");
        }
        var ship = new ShipPackage(index.header(), parts);
        verifyPayloads(ship);
        return ship;
    }
}
