package dev.voidcraft.persistence.planet;

import dev.voidcraft.model.planet.PlanetBinding;
import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.space.DimensionKey;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;

/** First-creation-only frozen maps. Blocking initialization/administration, never part of a per-tick transfer. */
public final class PlanetBindingStore {
    public static final int MAX_BINDINGS = 64;
    private static final int MAGIC = 0x56504231;
    private static final int MAX_BYTES = 256 << 10;
    private final DurablePlanetFile file;
    private List<PlanetBinding> bindings;
    private Optional<Bytes> predecessor;
    private boolean failed;

    public PlanetBindingStore(Path file) {
        this(file, new DurablePlanetFile.NioOperations());
    }

    PlanetBindingStore(Path file, DurablePlanetFile.NioOperations operations) {
        this.file = new DurablePlanetFile(file, operations);
        try {
            predecessor = this.file.read(MAX_BYTES);
            bindings = predecessor.isPresent() ? decode(predecessor.orElseThrow()) : List.of();
        } catch (IOException failure) {
            throw new UncheckedIOException("planet bindings unreadable; admission disabled", failure);
        }
    }

    public List<PlanetBinding> bindings() { return bindings; }

    /** An existing revision wins over changed presentation/spawn inputs, but must still fit today's border. */
    public PlanetBinding create(PlanetBinding proposed, double minX, double minZ, double maxX, double maxZ) {
        if (failed) { throw new IllegalStateException("planet binding durability is unresolved"); }
        for (PlanetBinding existing : bindings) {
            if (existing.body().equals(proposed.body())) {
                if (existing.revision() != proposed.revision() || !existing.surface().equals(proposed.surface())) {
                    throw new IllegalArgumentException("changing a frozen planet binding requires a migration");
                }
                existing.requireWithinBorder(minX, minZ, maxX, maxZ);
                return existing;
            }
        }
        proposed.requireWithinBorder(minX, minZ, maxX, maxZ);
        if (bindings.size() >= MAX_BINDINGS) { throw new IllegalArgumentException("planet binding capacity reached"); }
        for (PlanetBinding existing : bindings) {
            if (existing.surface().equals(proposed.surface())) {
                throw new IllegalArgumentException("each planet requires its own surface dimension");
            }
        }
        List<PlanetBinding> next = new ArrayList<>(bindings);
        next.add(proposed);
        Bytes encoded = PlanetJournalCodec.frame(MAGIC, PlanetJournalCodec.write(out -> {
            out.writeInt(next.size());
            for (PlanetBinding binding : next) { PlanetJournalCodec.binding(out, binding); }
        }));
        if (encoded.size() > MAX_BYTES) { throw new IllegalArgumentException("planet bindings exceed size limit"); }
        try {
            file.compareAndWrite(predecessor, encoded, MAX_BYTES);
            predecessor = Optional.of(encoded);
            bindings = List.copyOf(next);
            return proposed;
        } catch (IOException | RuntimeException failure) {
            failed = true; // Rename may already have happened. Never make another decision from the older snapshot.
            throw new IllegalStateException("planet binding durability unavailable; admission disabled", failure);
        }
    }

    private static List<PlanetBinding> decode(Bytes encoded) {
        try (DataInputStream in = PlanetJournalCodec.input(PlanetJournalCodec.unframe(MAGIC, encoded, MAX_BYTES))) {
            int count = PlanetJournalCodec.count(in, MAX_BINDINGS);
            List<PlanetBinding> bindings = new ArrayList<>(count);
            HashSet<CelestialKey> bodies = new HashSet<>();
            HashSet<DimensionKey> dimensions = new HashSet<>();
            for (int i = 0; i < count; i++) {
                PlanetBinding binding = PlanetJournalCodec.binding(in);
                binding.requireWithinBorder(-30_000_000, -30_000_000, 30_000_000, 30_000_000);
                if (!bodies.add(binding.body()) || !dimensions.add(binding.surface())) {
                    throw new IllegalArgumentException("duplicate or overlapping planet bindings");
                }
                bindings.add(binding);
            }
            PlanetJournalCodec.end(in);
            return List.copyOf(bindings);
        } catch (IOException malformed) {
            throw new IllegalArgumentException("invalid planet bindings; admission disabled", malformed);
        }
    }
}
