package dev.voidcraft.persistence.hull;

import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;

/** Only data local to the deck goes here. The enclosing package identifies the ship. */
public final class ShipRiders {

    private static final Pattern TYPE = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    private ShipRiders() {
    }

    public enum Side {
        CHUNK, SHIP
    }

    public record Rider(UUID id, long crossing, String type, ModelPoint position, ModelVector velocity,
            ModelVector spin, Optional<UUID> vehicle, List<UUID> passengers, Optional<UUID> leash,
            Optional<UUID> target, Bytes tag, OptionalInt entityId) {

        public Rider {
            Objects.requireNonNull(id);
            Objects.requireNonNull(position);
            Objects.requireNonNull(velocity);
            Objects.requireNonNull(spin);
            Objects.requireNonNull(vehicle);
            Objects.requireNonNull(leash);
            Objects.requireNonNull(target);
            Objects.requireNonNull(tag);
            Objects.requireNonNull(entityId);
            passengers = List.copyOf(passengers);
            if (crossing < 0 || !TYPE.matcher(type).matches() || passengers.contains(id)
                    || passengers.stream().distinct().count() != passengers.size()
                    || vehicle.filter(v -> v.equals(id)).isPresent()) {
                throw new IllegalArgumentException("invalid ship rider " + id);
            }
        }

        /** Only a continuous move in the running server keeps the entity number. */
        public Rider offset(ModelVector shift) {
            return new Rider(id, crossing, type, position.plus(shift), velocity, spin, vehicle, passengers,
                    leash, target, tag, entityId);
        }

        public Rider withoutRuntimeId() {
            return new Rider(id, crossing, type, position, velocity, spin, vehicle, passengers, leash, target,
                    tag, OptionalInt.empty());
        }
    }

    public static Map<UUID, Long> crossings(Collection<Rider> riders) {
        var numbers = new TreeMap<UUID, Long>();
        for (var rider : riders) {
            if (numbers.put(rider.id(), rider.crossing()) != null) {
                throw new IllegalArgumentException("duplicate rider " + rider.id());
            }
        }
        return Map.copyOf(numbers);
    }

    /** Resolve before spawning either copy, including when only the index of a sleeping ship is available. */
    public static Map<UUID, Side> resolve(Map<UUID, Long> chunk, Map<UUID, Long> ship) throws IOException {
        var owners = new TreeMap<UUID, Side>();
        for (var entry : chunk.entrySet()) {
            if (entry.getValue() < 0) {
                throw new IOException("invalid chunk crossing " + entry.getKey());
            }
            owners.put(entry.getKey(), Side.CHUNK);
        }
        for (var entry : ship.entrySet()) {
            var id = entry.getKey();
            long at = entry.getValue();
            long ashore = chunk.getOrDefault(id, -1L);
            if (at < 0 || at == ashore) {
                throw new IOException("ambiguous rider crossing " + id);
            }
            if (at > ashore) {
                owners.put(id, Side.SHIP);
            }
        }
        return Map.copyOf(owners);
    }

    public static ShipPackage.Part encode(Collection<Rider> riders) throws IOException {
        var ordered = new TreeMap<UUID, Rider>();
        for (var rider : riders) {
            if (ordered.put(rider.id(), rider) != null) {
                throw new IllegalArgumentException("duplicate rider " + rider.id());
            }
        }
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        out.writeInt(ordered.size());
        for (var rider : ordered.values()) {
            uuid(out, rider.id());
            out.writeLong(rider.crossing());
            out.writeUTF(rider.type());
            out.writeDouble(rider.position().x());
            out.writeDouble(rider.position().y());
            out.writeDouble(rider.position().z());
            vector(out, rider.velocity());
            vector(out, rider.spin());
            optional(out, rider.vehicle());
            out.writeInt(rider.passengers().size());
            for (UUID id : rider.passengers()) {
                uuid(out, id);
            }
            optional(out, rider.leash());
            optional(out, rider.target());
            out.writeInt(rider.tag().size());
            out.write(rider.tag().copy());
        }
        return new ShipPackage.Part(1, true, bytes.toByteArray());
    }

    public static List<Rider> decode(ShipPackage.Part part) throws IOException {
        if (part.version() != 1 || !part.required()) {
            throw new IOException("unsupported rider data");
        }
        var in = new DataInputStream(new ByteArrayInputStream(part.bytes()));
        int count = in.readInt();
        // Even a rider with no name, links or tag needs a UUID, a crossing and nine doubles.
        if (count < 0 || count > in.available() / 96) {
            throw new IOException("invalid rider count");
        }
        var riders = new ArrayList<Rider>();
        try {
            for (int i = 0; i < count; i++) {
                var id = uuid(in);
                if (i > 0 && id.compareTo(riders.get(i - 1).id()) <= 0) {
                    throw new IOException("duplicate or unsorted rider " + id);
                }
                long crossing = in.readLong();
                String type = in.readUTF();
                var position = new ModelPoint(in.readDouble(), in.readDouble(), in.readDouble());
                var velocity = vector(in);
                var spin = vector(in);
                var vehicle = optional(in);
                int size = in.readInt();
                if (size < 0 || size > in.available() / 16) {
                    throw new IOException("invalid passenger count");
                }
                var passengers = new ArrayList<UUID>();
                for (int p = 0; p < size; p++) {
                    passengers.add(uuid(in));
                }
                var leash = optional(in);
                var target = optional(in);
                int length = in.readInt();
                if (length < 0 || length > in.available()) {
                    throw new IOException("invalid rider tag length");
                }
                riders.add(new Rider(id, crossing, type, position, velocity, spin, vehicle, passengers, leash,
                        target, new Bytes(in.readNBytes(length)), OptionalInt.empty()));
            }
        } catch (IllegalArgumentException invalid) {
            throw new IOException("invalid rider record", invalid);
        }
        if (in.read() != -1) {
            throw new IOException("trailing rider data");
        }
        return List.copyOf(riders);
    }

    private static void vector(DataOutputStream out, ModelVector vector) throws IOException {
        out.writeDouble(vector.x());
        out.writeDouble(vector.y());
        out.writeDouble(vector.z());
    }

    private static ModelVector vector(DataInputStream in) throws IOException {
        return new ModelVector(in.readDouble(), in.readDouble(), in.readDouble());
    }

    private static void uuid(DataOutputStream out, UUID id) throws IOException {
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
    }

    private static UUID uuid(DataInputStream in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }

    private static void optional(DataOutputStream out, Optional<UUID> id) throws IOException {
        out.writeBoolean(id.isPresent());
        if (id.isPresent()) {
            uuid(out, id.orElseThrow());
        }
    }

    private static Optional<UUID> optional(DataInputStream in) throws IOException {
        return ShipHeaderCodec.flag(in) ? Optional.of(uuid(in)) : Optional.empty();
    }
}
