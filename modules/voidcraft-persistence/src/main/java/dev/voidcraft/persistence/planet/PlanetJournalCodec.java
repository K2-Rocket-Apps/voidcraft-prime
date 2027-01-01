package dev.voidcraft.persistence.planet;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.planet.CubeFace;
import dev.voidcraft.model.planet.PlanetAddress;
import dev.voidcraft.model.planet.PlanetBinding;
import dev.voidcraft.model.planet.PlanetFrames.Motion;
import dev.voidcraft.model.planet.PlanetFrames.SurfaceMotion;
import dev.voidcraft.model.planet.PlanetFrames.VelocityPolicy;
import dev.voidcraft.model.planet.PlanetTransfer;
import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.planet.PlanetTransfer.Direction;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.planet.PlanetTransfer.JournalState;
import dev.voidcraft.model.planet.PlanetTransfer.Manifest;
import dev.voidcraft.model.planet.PlanetTransfer.Outcome;
import dev.voidcraft.model.planet.PlanetTransfer.Passenger;
import dev.voidcraft.model.planet.PlanetTransfer.PassengerKind;
import dev.voidcraft.model.planet.PlanetTransfer.Receipt;
import dev.voidcraft.model.planet.PlanetTransfer.Record;
import dev.voidcraft.model.planet.PlanetTransfer.Request;
import dev.voidcraft.model.planet.PlanetTransfer.Stage;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Schema 1, bounded lengths before allocation, SHA-256 framing. Enum ordinals in this schema are append-only. */
public final class PlanetJournalCodec {
    public static final int MAX_FILE_BYTES = 2 << 20;
    static final int MAGIC = 0x56504A31;
    static final int HEADER_BYTES = 44;

    /** Distinct from corrupt data for the startup diagnostic; neither condition may overwrite the file. */
    public static final class UnsupportedSchema extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        UnsupportedSchema() { super("unsupported planet schema"); }
    }

    public Bytes encode(JournalState state) {
        return frame(MAGIC, write(out -> {
            uuid(out, state.journal());
            out.writeLong(state.generation());
            out.writeLong(state.allocatedThrough());
            out.writeLong(state.expiredThrough());
            out.writeLong(state.clockMillis());
            out.writeBoolean(state.active().isPresent());
            if (state.active().isPresent()) {
                Bytes bundle = write(record -> record(record, state.active().orElseThrow()));
                if (bundle.size() > PlanetTransfer.MAX_BUNDLE_BYTES) {
                    throw new IllegalArgumentException("encoded active bundle exceeds 1 MiB");
                }
                bytes(out, bundle);
            }
            out.writeInt(state.receipts().size());
            for (Receipt receipt : state.receipts()) {
                id(out, receipt.id());
                string(out, receipt.requestFingerprint());
                out.writeByte(receipt.outcome().ordinal());
                out.writeLong(receipt.terminalAtMillis());
            }
        }));
    }

    public JournalState decode(Bytes encoded) {
        try (DataInputStream in = input(unframe(MAGIC, encoded, MAX_FILE_BYTES))) {
            UUID journal = uuid(in);
            long generation = in.readLong();
            long allocated = in.readLong();
            long expired = in.readLong();
            long clock = in.readLong();
            Optional<Record> active = Optional.empty();
            if (bool(in)) {
                try (DataInputStream bundle = input(bytes(in, PlanetTransfer.MAX_BUNDLE_BYTES))) {
                    active = Optional.of(record(bundle));
                    end(bundle);
                }
            }
            int count = count(in, PlanetTransfer.MAX_RECEIPTS);
            List<Receipt> receipts = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                receipts.add(new Receipt(id(in), string(in), enumeration(in, Outcome.values()), in.readLong()));
            }
            end(in);
            return new JournalState(journal, generation, allocated, expired, clock, active, receipts);
        } catch (IOException | ArithmeticException bad) {
            throw new IllegalArgumentException("invalid planet journal", bad);
        }
    }

    /** Canonical fingerprint of the original request, independent of later stage/checkpoint changes. */
    public String fingerprint(Request request) {
        return HexFormat.of().formatHex(hash(write(out -> request(out, request)).copy()));
    }

    static Bytes frame(int magic, Bytes payload) {
        return frame(magic, 1, payload);
    }

    static Bytes frame(int magic, int schema, Bytes payload) {
        if (payload.size() > MAX_FILE_BYTES - HEADER_BYTES) {
            throw new IllegalArgumentException("planet file exceeds size limit");
        }
        return write(out -> {
            out.writeInt(magic);
            out.writeInt(schema);
            out.writeInt(payload.size());
            out.write(hash(payload.copy()));
            out.write(payload.copy());
        });
    }

    static Bytes unframe(int magic, Bytes file, int maxBytes) {
        return unframe(magic, 1, file, maxBytes);
    }

    static Bytes unframe(int magic, int schema, Bytes file, int maxBytes) {
        if (file.size() < HEADER_BYTES || file.size() > maxBytes) {
            throw new IllegalArgumentException("invalid planet file length");
        }
        ByteBuffer in = ByteBuffer.wrap(file.copy());
        if (in.getInt() != magic) { throw new IllegalArgumentException("wrong planet file type"); }
        if (in.getInt() != schema) { throw new UnsupportedSchema(); }
        int length = in.getInt();
        if (length != in.remaining() - 32) { throw new IllegalArgumentException("planet file length mismatch"); }
        byte[] digest = new byte[32];
        in.get(digest);
        byte[] payload = new byte[length];
        in.get(payload);
        if (!MessageDigest.isEqual(digest, hash(payload))) {
            throw new IllegalArgumentException("planet file checksum mismatch");
        }
        return new Bytes(payload);
    }

    private static byte[] hash(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError("Java requires SHA-256", impossible);
        }
    }

    @FunctionalInterface interface Encoder { void write(DataOutputStream out) throws IOException; }

    static Bytes write(Encoder encoder) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            encoder.write(out);
        } catch (IOException badText) {
            throw new IllegalArgumentException("cannot encode planet record", badText);
        }
        return new Bytes(bytes.toByteArray());
    }

    static DataInputStream input(Bytes bytes) { return new DataInputStream(new ByteArrayInputStream(bytes.copy())); }
    static void end(DataInputStream in) throws IOException {
        if (in.read() != -1) { throw new IllegalArgumentException("trailing planet record bytes"); }
    }

    static int count(DataInputStream in, int limit) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > limit || count > in.available()) {
            throw new IllegalArgumentException("planet field length/count exceeds available bounds");
        }
        return count;
    }

    static boolean bool(DataInputStream in) throws IOException {
        int value = in.readUnsignedByte();
        if (value > 1) { throw new IllegalArgumentException("invalid planet boolean"); }
        return value == 1;
    }

    private static <T> T enumeration(DataInputStream in, T[] values) throws IOException {
        int ordinal = in.readUnsignedByte();
        if (ordinal >= values.length) { throw new IllegalArgumentException("unknown planet enum value"); }
        return values[ordinal];
    }

    static void bytes(DataOutputStream out, Bytes bytes) throws IOException {
        out.writeInt(bytes.size());
        out.write(bytes.copy());
    }

    static Bytes bytes(DataInputStream in, int limit) throws IOException {
        int size = count(in, limit);
        return new Bytes(in.readNBytes(size));
    }

    static void string(DataOutputStream out, String value) throws IOException {
        ByteBuffer encoded = StandardCharsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                .encode(CharBuffer.wrap(value));
        if (encoded.remaining() > 1_024) { throw new IllegalArgumentException("planet string exceeds limit"); }
        byte[] text = new byte[encoded.remaining()];
        encoded.get(text);
        bytes(out, new Bytes(text));
    }

    static String string(DataInputStream in) throws IOException {
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes(in, 1_024).copy())).toString();
    }

    private static void uuid(DataOutputStream out, UUID id) throws IOException {
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
    }
    private static UUID uuid(DataInputStream in) throws IOException { return new UUID(in.readLong(), in.readLong()); }
    private static void id(DataOutputStream out, Id id) throws IOException {
        uuid(out, id.journal());
        out.writeLong(id.sequence());
    }
    private static Id id(DataInputStream in) throws IOException { return new Id(uuid(in), in.readLong()); }
    private static void key(DataOutputStream out, CelestialKey key) throws IOException {
        string(out, key.namespace());
        string(out, key.path());
    }
    private static CelestialKey key(DataInputStream in) throws IOException {
        return new CelestialKey(string(in), string(in));
    }
    private static void dimension(DataOutputStream out, DimensionKey dimension) throws IOException {
        string(out, dimension.namespace());
        string(out, dimension.path());
    }
    private static DimensionKey dimension(DataInputStream in) throws IOException {
        return new DimensionKey(string(in), string(in));
    }

    static void binding(DataOutputStream out, PlanetBinding binding) throws IOException {
        key(out, binding.body());
        out.writeInt(binding.revision());
        dimension(out, binding.surface());
        out.writeDouble(binding.radiusMetres());
        out.writeDouble(binding.atmosphereMetres());
        out.writeLong(binding.homeX());
        out.writeLong(binding.homeZ());
    }
    static PlanetBinding binding(DataInputStream in) throws IOException {
        return new PlanetBinding(key(in), in.readInt(), dimension(in), in.readDouble(), in.readDouble(),
                in.readLong(), in.readLong());
    }
    private static void vector(DataOutputStream out, double x, double y, double z) throws IOException {
        out.writeDouble(x);
        out.writeDouble(y);
        out.writeDouble(z);
    }
    private static WorldVector vector(DataInputStream in) throws IOException {
        return new WorldVector(in.readDouble(), in.readDouble(), in.readDouble());
    }
    private static ModelPoint anchor(DataInputStream in) throws IOException {
        return new ModelPoint(in.readDouble(), in.readDouble(), in.readDouble());
    }
    private static void rotation(DataOutputStream out, Rotation q) throws IOException {
        out.writeDouble(q.x()); out.writeDouble(q.y()); out.writeDouble(q.z()); out.writeDouble(q.w());
    }
    private static Rotation rotation(DataInputStream in) throws IOException {
        return new Rotation(in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble());
    }
    private static void motion(DataOutputStream out, Motion motion) throws IOException {
        ShipFrame frame = motion.frame();
        dimension(out, frame.dimension());
        vector(out, frame.modelAnchor().x(), frame.modelAnchor().y(), frame.modelAnchor().z());
        vector(out, frame.worldAnchor().x(), frame.worldAnchor().y(), frame.worldAnchor().z());
        rotation(out, frame.rotation());
        out.writeDouble(frame.scale());
        vector(out, motion.linearVelocity().x(), motion.linearVelocity().y(), motion.linearVelocity().z());
        vector(out, motion.angularVelocity().x(), motion.angularVelocity().y(), motion.angularVelocity().z());
    }
    private static Motion motion(DataInputStream in) throws IOException {
        ShipFrame frame = new ShipFrame(dimension(in), anchor(in),
                new WorldPoint(in.readDouble(), in.readDouble(), in.readDouble()), rotation(in), in.readDouble());
        return new Motion(frame, vector(in), vector(in));
    }
    private static void surface(DataOutputStream out, SurfaceMotion surface) throws IOException {
        PlanetAddress address = surface.address();
        key(out, address.body()); out.writeInt(address.revision()); out.writeByte(address.face().ordinal());
        out.writeDouble(address.u()); out.writeDouble(address.v()); out.writeDouble(surface.height());
        vector(out, surface.modelAnchor().x(), surface.modelAnchor().y(), surface.modelAnchor().z());
        rotation(out, surface.rotation());
        vector(out, surface.linearVelocity().x(), surface.linearVelocity().y(), surface.linearVelocity().z());
        vector(out, surface.angularVelocity().x(), surface.angularVelocity().y(), surface.angularVelocity().z());
        out.writeByte(surface.policy().ordinal());
    }
    private static SurfaceMotion surface(DataInputStream in) throws IOException {
        PlanetAddress address = new PlanetAddress(key(in), in.readInt(), enumeration(in, CubeFace.values()),
                in.readDouble(), in.readDouble());
        return new SurfaceMotion(address, in.readDouble(), anchor(in), rotation(in), vector(in), vector(in),
                enumeration(in, VelocityPolicy.values()));
    }
    private static void handle(DataOutputStream out, ShipHandle handle) throws IOException {
        out.writeLong(handle.ship().value()); out.writeLong(handle.epoch().value());
    }
    private static ShipHandle handle(DataInputStream in) throws IOException {
        return new ShipHandle(new ShipKey(in.readLong()), new ShipEpoch(in.readLong()));
    }
    private static void request(DataOutputStream out, Request request) throws IOException {
        id(out, request.id()); handle(out, request.expected()); string(out, request.adapterBinding());
        binding(out, request.binding()); out.writeByte(request.direction().ordinal());
        motion(out, request.source()); motion(out, request.destination()); surface(out, request.relative());
        out.writeLong(request.bodyTick());
    }
    private static Request request(DataInputStream in) throws IOException {
        return new Request(id(in), handle(in), string(in), binding(in), enumeration(in, Direction.values()),
                motion(in), motion(in), surface(in), in.readLong());
    }
    private void record(DataOutputStream out, Record record) throws IOException {
        Manifest manifest = record.manifest();
        if (!fingerprint(manifest.request()).equals(manifest.requestFingerprint())) {
            throw new IllegalArgumentException("manifest request fingerprint mismatch");
        }
        request(out, manifest.request()); string(out, manifest.requestFingerprint()); handle(out, manifest.fenced());
        out.writeInt(manifest.hullBlocks()); out.writeInt(manifest.occupiedColumns());
        string(out, manifest.hullFingerprint()); out.writeInt(manifest.passengers().size());
        for (Passenger passenger : manifest.passengers()) {
            uuid(out, passenger.id()); out.writeByte(passenger.kind().ordinal());
            vector(out, passenger.localPosition().x(), passenger.localPosition().y(), passenger.localPosition().z());
            out.writeBoolean(passenger.seat().isPresent());
            if (passenger.seat().isPresent()) { string(out, passenger.seat().orElseThrow()); }
        }
        out.writeInt(manifest.checkpoints().size());
        for (Checkpoint checkpoint : manifest.checkpoints()) {
            string(out, checkpoint.participant()); out.writeLong(checkpoint.generation());
            string(out, checkpoint.provenance()); bytes(out, checkpoint.payload());
        }
        out.writeByte(record.stage().ordinal()); out.writeBoolean(record.storagePending());
        out.writeLong(record.updatedAtMillis());
    }
    private Record record(DataInputStream in) throws IOException {
        Request request = request(in);
        String requestFingerprint = string(in);
        ShipHandle fenced = handle(in);
        int blocks = in.readInt(); int columns = in.readInt(); String hullFingerprint = string(in);
        int passengers = count(in, PlanetTransfer.MAX_PASSENGERS);
        List<Passenger> roster = new ArrayList<>(passengers);
        for (int i = 0; i < passengers; i++) {
            roster.add(new Passenger(uuid(in), enumeration(in, PassengerKind.values()), anchor(in),
                    bool(in) ? Optional.of(string(in)) : Optional.empty()));
        }
        int checkpointCount = count(in, PlanetTransfer.MAX_CHECKPOINTS);
        List<Checkpoint> checkpoints = new ArrayList<>(checkpointCount);
        for (int i = 0; i < checkpointCount; i++) {
            checkpoints.add(new Checkpoint(string(in), in.readLong(), string(in),
                    bytes(in, PlanetTransfer.MAX_BUNDLE_BYTES)));
        }
        Manifest manifest = new Manifest(request, requestFingerprint, fenced, blocks, columns, hullFingerprint,
                roster, checkpoints);
        if (!fingerprint(request).equals(requestFingerprint)) {
            throw new IllegalArgumentException("manifest request fingerprint mismatch");
        }
        return new Record(manifest, enumeration(in, Stage.values()), bool(in), in.readLong());
    }
}
