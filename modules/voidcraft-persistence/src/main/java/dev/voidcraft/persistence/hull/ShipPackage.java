package dev.voidcraft.persistence.hull;

import java.io.DataOutput;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/** Immutable bytes captured at a single tick. Each component store has an independent part and version. */
public record ShipPackage(ShipHeader header, Map<String, Part> parts) {

    public static final List<String> STORES = List.of("components", "shields", "power", "power-alloc", "reactor",
            "damage", "atmosphere", "hazards", "combat-status", "emergency-cables", "repair-tasks", "crew",
            "environment", "ownership", "hull-fields", "automation", "drone-fleets");
    public static final Set<String> SECTIONED = Set.of("blocks", "looks", "block_entities");

    /** The version a reader understands and whether a file must contain the part. */
    public record Format(int version, boolean required) {
    }

    public static final Map<String, Format> FORMATS = formats();
    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9_-]*(?:/[a-z][a-z0-9_-]*)?");

    private static Map<String, Format> formats() {
        var known = new TreeMap<String, Format>();
        for (String name : List.of("blocks", "looks", "block_entities", "ticks", "block_events", "riders",
                "attachments", "saved_data", "crew_slots", "timers", "motion", "crash", "room_water")) {
            known.put(name, new Format(1, true));
        }
        for (String name : STORES) {
            known.put("voidcraft/" + name, new Format(1, true));
        }
        for (String name : List.of("came_from", "ground_receipt", "dry_mask")) {
            known.put(name, new Format(1, false));
        }
        return Collections.unmodifiableMap(known);
    }

    /** No mutable array can leak from the sealed tick to the writer thread. */
    public record Part(int version, boolean required, byte[] bytes) {
        public Part {
            if (version < 1) {
                throw new IllegalArgumentException("invalid ship part version");
            }
            bytes = bytes.clone();
        }

        @Override
        public byte[] bytes() {
            return bytes.clone();
        }

        int size() {
            return bytes.length;
        }

        void write(DataOutput output) throws IOException {
            output.write(bytes());
        }

        void visitSections(ShipSections.Visitor visitor) throws IOException {
            ShipSections.visit(bytes, visitor);
        }

        byte[] digest() {
            return ShipPackageCodec.digest(bytes);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Part part && version == part.version && required == part.required
                    && Arrays.equals(bytes, part.bytes);
        }

        @Override
        public int hashCode() {
            return 31 * (31 * version + Boolean.hashCode(required)) + Arrays.hashCode(bytes);
        }
    }

    public ShipPackage {
        Objects.requireNonNull(header);
        parts = Collections.unmodifiableMap(new TreeMap<>(parts));
        for (var entry : parts.entrySet()) {
            String name = entry.getKey();
            Part part = Objects.requireNonNull(entry.getValue());
            check(name, part.version(), part.required(), header.build());
        }
        checkRequired(parts.keySet());
    }

    static void checkRequired(Collection<String> present) {
        for (var entry : FORMATS.entrySet()) {
            if (entry.getValue().required() && !present.contains(entry.getKey())) {
                throw new IllegalArgumentException("missing ship part " + entry.getKey());
            }
        }
    }

    static void check(String name, int version, boolean required, String build) {
        if (!NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("invalid ship part name");
        }
        var format = FORMATS.get(name);
        if (version < 1 || (required && (format == null || version != format.version()))
                || (format != null && format.required() && (!required || version != format.version()))) {
            throw new IllegalArgumentException("unsupported ship part " + name + " v" + version + " from " + build);
        }
    }

    /** A save by itself keeps opaque optional data. The first real change invalidates it. */
    public ShipPackage recapture(ShipHeader next, Map<String, Part> captured, boolean changed, Consumer<String> log) {
        if (!header.id().equals(next.id()) || !header.key().equals(next.key()) || header.number() != next.number()) {
            throw new IllegalArgumentException("cannot move saved parts to a different ship");
        }
        var updated = new TreeMap<>(captured);
        for (var entry : parts.entrySet()) {
            var known = FORMATS.get(entry.getKey());
            if (known == null || known.version() != entry.getValue().version()) {
                if (!changed) {
                    updated.put(entry.getKey(), entry.getValue());
                } else {
                    updated.remove(entry.getKey(), entry.getValue());
                    log.accept("Dropped optional part " + entry.getKey() + " after editing " + header.id());
                }
            }
        }
        return new ShipPackage(next, updated);
    }
}
