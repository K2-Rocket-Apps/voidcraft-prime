package dev.voidcraft.adapter.vs;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.voidcraft.domain.ship.ShipSavedTransferPort;
import dev.voidcraft.model.planet.PlanetFrames.Motion;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;

/** Pinned VS 2.4.11 saved-format inspection, without deserializing any native engine object or starting physics. */
public final class VsSavedTransfer implements ShipSavedTransferPort {
    private static final String BINDING = "vs-2.4.11/";
    private static final int MAX_COMPRESSED = 4 << 20;
    private static final int MAX_PIPELINE = 8 << 20;
    private static final int MAX_SHIPS = 4_096;

    @Override public Inspection inspect(Path selectedWorld, String adapterBinding) {
        try {
            if (adapterBinding == null || !adapterBinding.startsWith(BINDING)) {
                throw new Refusal(Fault.UNSUPPORTED_SCHEMA, "unsupported native adapter binding");
            }
            String identity = adapterBinding.substring(BINDING.length());
            long requested = Long.parseLong(identity);
            if (requested < 0 || !Long.toString(requested).equals(identity)) {
                throw new Refusal(Fault.CONFLICT, "noncanonical native identity");
            }
            Path file = selectedWorld.resolve("data/vs_ship_data.dat");
            var attrs = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attrs.isRegularFile() || attrs.size() > MAX_COMPRESSED) {
                throw new Refusal(Fault.CAPACITY, "native save is not a bounded regular file");
            }
            byte[] compressed;
            try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                compressed = input.readNBytes(MAX_COMPRESSED + 1);
            }
            if (compressed.length > MAX_COMPRESSED) { throw new Refusal(Fault.CAPACITY, "native save grew past cap"); }
            byte[] pipeline;
            try (var input = new DataInputStream(new GZIPInputStream(new ByteArrayInputStream(compressed)))) {
                var root = NbtIo.read(input, new NbtAccounter(16L << 20));
                if (!root.contains("data", Tag.TAG_COMPOUND)
                        || !root.getCompound("data").contains("vs_pipeline", Tag.TAG_BYTE_ARRAY)) {
                    throw new Refusal(Fault.UNSUPPORTED_SCHEMA, "native save has no supported pipeline payload");
                }
                pipeline = root.getCompound("data").getByteArray("vs_pipeline");
                if (input.read() != -1) { throw new IOException("trailing native NBT payload"); }
            }
            if (pipeline.length > MAX_PIPELINE) { throw new Refusal(Fault.CAPACITY, "native pipeline exceeds cap"); }
            Optional<SavedShip> saved = decode(pipeline, requested);
            String fingerprint = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(compressed));
            return new Inspection(saved.isPresent() ? State.FOUND : State.ABSENT, saved, fingerprint, Fault.NONE,
                    saved.isPresent() ? "named saved native identity found"
                            : "named identity absent from complete save");
        } catch (Refusal refused) {
            return unknown(refused.fault, refused.getMessage());
        } catch (IOException | RuntimeException unreadable) {
            return unknown(Fault.UNREADABLE, "native save cannot establish ownership: "
                    + unreadable.getClass().getSimpleName());
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static Inspection unknown(Fault fault, String message) {
        return new Inspection(State.UNKNOWN, Optional.empty(), "", fault, message);
    }

    private static Optional<SavedShip> decode(byte[] bytes, long requested) throws IOException {
        var decoder = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try (var reader = new JsonReader(new InputStreamReader(new ByteArrayInputStream(bytes), decoder))) {
            var budget = new Budget();
            Set<String> fields = new HashSet<>();
            Set<Long> identities = new HashSet<>();
            Optional<SavedShip> selected = Optional.empty();
            String schema = null;
            boolean shipsSeen = false;
            reader.beginObject();
            while (reader.hasNext()) {
                String field = name(reader, fields);
                if (field.equals("@c")) {
                    schema = text(value(reader, budget, 1));
                } else if (field.equals("ships")) {
                    shipsSeen = true;
                    reader.beginArray();
                    while (reader.hasNext()) {
                        if (identities.size() == MAX_SHIPS) {
                            throw new Refusal(Fault.CAPACITY, "too many native ships");
                        }
                        // Retain one bounded record at a time, not the complete native ship graph.
                        JsonObject ship = object(value(reader, budget, 2));
                        long identity = integer(required(ship, "id"));
                        if (identity < 0 || !identities.add(identity)) {
                            throw new IOException("duplicate native identity");
                        }
                        if (identity == requested) { selected = Optional.of(ship(ship)); }
                    }
                    reader.endArray();
                } else {
                    value(reader, budget, 1); // Bounded syntax validation, including the tail after the selected ship.
                }
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT) { throw new IOException("trailing native JSON document"); }
            if (!".VSPipelineDataV5".equals(schema) || !shipsSeen) {
                throw new Refusal(Fault.UNSUPPORTED_SCHEMA, "unsupported native pipeline schema");
            }
            return selected;
        }
    }

    private static SavedShip ship(JsonObject ship) throws IOException {
        String encodedDimension = text(required(ship, "chunkClaimDimension"));
        String prefix = "minecraft:dimension:";
        if (!encodedDimension.startsWith(prefix)) { throw new IOException("unsupported native dimension identity"); }
        String[] dimension = encodedDimension.substring(prefix.length()).split(":", -1);
        if (dimension.length != 2) { throw new IOException("invalid native dimension"); }
        var transform = object(required(ship, "transform"));
        var world = vector(required(transform, "shipPositionInWorldCoordinates"));
        var model = vector(required(transform, "shipPositionInShipCoordinates"));
        var scale = vector(required(transform, "shipCoordinatesToWorldCoordinatesScaling"));
        if (scale.x() != 1 || scale.y() != 1 || scale.z() != 1) {
            throw new Refusal(Fault.CONFLICT, "saved transfer hull is not unit scale");
        }
        var quaternion = object(required(transform, "shipCoordinatesToWorldCoordinatesRotation"));
        var rotation = new Rotation(number(required(quaternion, "x")), number(required(quaternion, "y")),
                number(required(quaternion, "z")), number(required(quaternion, "w")));
        var frame = new ShipFrame(new DimensionKey(dimension[0], dimension[1]),
                new ModelPoint(model.x(), model.y(), model.z()), new WorldPoint(world.x(), world.y(), world.z()),
                rotation, 1);
        var bounds = object(required(ship, "shipAABB"));
        var min = new BlockCell(coordinate(bounds, "minX"), coordinate(bounds, "minY"), coordinate(bounds, "minZ"));
        var max = new BlockCell(Math.subtractExact(coordinate(bounds, "maxX"), 1),
                Math.subtractExact(coordinate(bounds, "maxY"), 1), Math.subtractExact(coordinate(bounds, "maxZ"), 1));
        if (min.x() > max.x() || min.y() > max.y() || min.z() > max.z()) {
            throw new IOException("empty or inverted native ship extent");
        }
        return new SavedShip(new Motion(frame, vector(required(ship, "velocity")), vector(required(ship, "omega"))),
                BlockRegion.between(min, max));
    }

    private static int coordinate(JsonObject object, String name) throws IOException {
        return Math.toIntExact(integer(required(object, name)));
    }

    private static WorldVector vector(JsonElement element) throws IOException {
        JsonObject object = object(element);
        return new WorldVector(number(required(object, "x")), number(required(object, "y")),
                number(required(object, "z")));
    }

    private static JsonObject object(JsonElement value) throws IOException {
        if (!value.isJsonObject()) { throw new IOException("expected native JSON object"); }
        return value.getAsJsonObject();
    }

    private static JsonElement required(JsonObject object, String name) throws IOException {
        if (!object.has(name)) { throw new IOException("missing native field " + name); }
        return object.get(name);
    }

    private static String text(JsonElement value) throws IOException {
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IOException("expected native JSON string");
        }
        return value.getAsString();
    }

    private static double number(JsonElement value) throws IOException {
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw new IOException("expected native JSON number");
        }
        double result = value.getAsDouble();
        if (!Double.isFinite(result)) { throw new IOException("nonfinite native number"); }
        return result;
    }

    private static long integer(JsonElement value) throws IOException {
        number(value);
        return value.getAsBigDecimal().longValueExact();
    }

    private static String name(JsonReader reader, Set<String> names) throws IOException {
        String name = reader.nextName();
        if (name.length() > 256 || names.size() == 256 || !names.add(name)) {
            throw new IOException("duplicate or oversized native object fields");
        }
        return name;
    }

    /** Strict bounded parsing also covers skipped fields; no unlimited skipValue or recursive library tree parse. */
    private static JsonElement value(JsonReader reader, Budget budget, int depth) throws IOException {
        if (depth > 32 || ++budget.tokens > 262_144) {
            throw new Refusal(Fault.CAPACITY, "native JSON budget exceeded");
        }
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                var result = new JsonObject();
                Set<String> names = new HashSet<>();
                reader.beginObject();
                while (reader.hasNext()) { result.add(name(reader, names), value(reader, budget, depth + 1)); }
                reader.endObject();
                yield result;
            }
            case BEGIN_ARRAY -> {
                var result = new JsonArray();
                reader.beginArray();
                while (reader.hasNext()) {
                    if (result.size() == 4_096) { throw new Refusal(Fault.CAPACITY, "native array exceeds cap"); }
                    result.add(value(reader, budget, depth + 1));
                }
                reader.endArray();
                yield result;
            }
            case STRING -> {
                String result = reader.nextString();
                if (result.length() > 4_096) { throw new Refusal(Fault.CAPACITY, "native string exceeds cap"); }
                yield new JsonPrimitive(result);
            }
            case NUMBER -> {
                String literal = reader.nextString();
                if (literal.length() > 128 || !Double.isFinite(Double.parseDouble(literal))) {
                    throw new IOException("invalid native number");
                }
                BigDecimal number = new BigDecimal(literal);
                if (Math.abs((long) number.scale()) > 1_024) { throw new IOException("native exponent exceeds cap"); }
                yield new JsonPrimitive(number);
            }
            case BOOLEAN -> new JsonPrimitive(reader.nextBoolean());
            case NULL -> { reader.nextNull(); yield JsonNull.INSTANCE; }
            default -> throw new IOException("invalid native JSON token");
        };
    }

    private static final class Budget { private int tokens; }

    private static final class Refusal extends IOException {
        private static final long serialVersionUID = 1L;
        private final Fault fault;
        private Refusal(Fault fault, String message) { super(message); this.fault = fault; }
    }
}
