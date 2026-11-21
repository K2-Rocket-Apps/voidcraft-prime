package dev.voidcraft.persistence.navigation;

import dev.voidcraft.domain.navigation.NavigationKnowledge;
import dev.voidcraft.domain.navigation.RoutePlanBook;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.DisclosedFeature;
import dev.voidcraft.model.navigation.DistanceFrame;
import dev.voidcraft.model.navigation.FeatureCategory;
import dev.voidcraft.model.navigation.KnowledgeState;
import dev.voidcraft.model.navigation.LegMode;
import dev.voidcraft.model.navigation.PlanStatus;
import dev.voidcraft.model.navigation.RouteLeg;
import dev.voidcraft.model.navigation.RoutePlan;
import dev.voidcraft.model.navigation.RoutePreference;
import dev.voidcraft.model.navigation.StaleReason;
import dev.voidcraft.model.navigation.SurfaceSite;
import dev.voidcraft.model.planet.CubeFace;
import dev.voidcraft.model.planet.PlanetRegion;
import dev.voidcraft.model.ship.ShipKey;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * The bytes of {@code <world>/voidcraft/navigation/navigation.dat} (ADR-0169 D6): every ship's raised chart levels
 * and every confirmed route.
 *
 * <p>A magic number, then the schema. Every enum is written by its constant's <em>name</em>, never its ordinal, so a
 * constant added later never changes what a saved file means. A key is saved as text and never resolved here: a
 * chart entry or plan naming a place the catalog no longer has is kept as it was, and the catalog decides at boot
 * what it means (a stale plan, a dormant chart entry). Every count is bounded before it is allocated.
 */
public final class NavigationSaveCodec {

    /** The file's magic: {@code VCNV}. */
    public static final int MAGIC = 0x56434e56;

    /** The schema this build writes, and the newest it reads. */
    public static final int SCHEMA = 1;

    /** The largest file this build reads. */
    public static final int MAX_BYTES = 32 * 1024 * 1024;

    /**
     * What a file held.
     *
     * @param catalogRevision the catalog revision when it was saved, so a restart's revision never goes back
     * @param catalogFingerprint that catalog's fingerprint
     * @param charts every raised chart entry
     * @param plans every confirmed plan
     */
    public record Saved(long catalogRevision, long catalogFingerprint, List<NavigationKnowledge.Entry> charts,
            List<RoutePlanBook.Confirmed> plans) {
        public Saved {
            if (catalogRevision < 0) {
                throw new IllegalArgumentException("catalog revision must be non-negative");
            }
            charts = List.copyOf(charts);
            plans = List.copyOf(plans);
        }
    }

    /** A file written by a newer build: never read, never overwritten. */
    public static final class NewerSchemaException extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        NewerSchemaException(int schema) {
            super("navigation.dat is schema " + schema + "; this build reads up to " + SCHEMA);
        }
    }

    private NavigationSaveCodec() {
    }

    /**
     * @param saved what to write
     * @return the bytes
     * @throws IllegalArgumentException when they would be larger than {@link #MAX_BYTES}, which decode refuses
     */
    public static byte[] encode(Saved saved) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeInt(MAGIC);
            out.writeInt(SCHEMA);
            out.writeLong(saved.catalogRevision());
            out.writeLong(saved.catalogFingerprint());
            out.writeInt(saved.charts().size());
            for (NavigationKnowledge.Entry entry : saved.charts()) {
                out.writeLong(entry.ship().value());
                writeKey(out, entry.key());
                out.writeUTF(entry.level().name());
            }
            out.writeInt(saved.plans().size());
            for (RoutePlanBook.Confirmed confirmed : saved.plans()) {
                RoutePlan plan = confirmed.plan();
                out.writeLong(plan.ship().value());
                writeKey(out, plan.destination());
                out.writeUTF(plan.preference().name());
                out.writeLong(plan.catalogRevision());
                out.writeLong(plan.plannedTick());
                out.writeUTF(confirmed.status().name());
                out.writeUTF(confirmed.reason().name());
                out.writeLong(confirmed.confirmedTick());
                out.writeLong(confirmed.checkedRevision());
                out.writeByte(plan.legs().size());
                for (RouteLeg leg : plan.legs()) {
                    writeLeg(out, leg);
                }
            }
            out.flush();
            if (bytes.size() > MAX_BYTES) {
                // A file this build would refuse to read must never be written over one it can.
                throw new IllegalArgumentException("navigation.dat would be " + bytes.size() + " bytes, over "
                        + MAX_BYTES);
            }
            return bytes.toByteArray();
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /**
     * @param bytes a file's bytes
     * @return what it held
     * @throws NewerSchemaException when a newer build wrote it
     * @throws IllegalArgumentException when it is not a navigation file this build can read
     */
    public static Saved decode(byte[] bytes) {
        if (bytes.length > MAX_BYTES) {
            throw new IllegalArgumentException("navigation.dat is larger than " + MAX_BYTES + " bytes");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readInt() != MAGIC) {
                throw new IllegalArgumentException("not a navigation file");
            }
            int schema = in.readInt();
            if (schema > SCHEMA) {
                throw new NewerSchemaException(schema);
            }
            if (schema < 1) {
                throw new IllegalArgumentException("schema " + schema + " is not one any build wrote");
            }
            long catalogRevision = in.readLong();
            long catalogFingerprint = in.readLong();
            int charts = bounded(in.readInt(), NavigationKnowledge.MAX_ENTRIES, "chart entries");
            List<NavigationKnowledge.Entry> entries = new ArrayList<>(charts);
            for (int i = 0; i < charts; i++) {
                entries.add(new NavigationKnowledge.Entry(new ShipKey(in.readLong()), readKey(in),
                        ChartLevel.valueOf(in.readUTF())));
            }
            int planCount = bounded(in.readInt(), NavigationKnowledge.MAX_KNOWERS, "plans");
            List<RoutePlanBook.Confirmed> plans = new ArrayList<>(planCount);
            for (int i = 0; i < planCount; i++) {
                ShipKey ship = new ShipKey(in.readLong());
                CelestialKey destination = readKey(in);
                RoutePreference preference = RoutePreference.valueOf(in.readUTF());
                long catalogRevision = in.readLong();
                long plannedTick = in.readLong();
                PlanStatus status = PlanStatus.valueOf(in.readUTF());
                StaleReason reason = StaleReason.valueOf(in.readUTF());
                long confirmedTick = in.readLong();
                long checkedRevision = in.readLong();
                int legCount = bounded(in.readUnsignedByte(), RoutePlan.MAX_LEGS, "legs");
                List<RouteLeg> legs = new ArrayList<>(legCount);
                for (int l = 0; l < legCount; l++) {
                    legs.add(readLeg(in));
                }
                plans.add(new RoutePlanBook.Confirmed(new RoutePlan(ship, destination, preference, catalogRevision,
                        plannedTick, legs), status, reason, confirmedTick, checkedRevision));
            }
            if (in.available() > 0) {
                throw new IllegalArgumentException("trailing bytes");
            }
            return new Saved(catalogRevision, catalogFingerprint, entries, plans);
        } catch (IOException truncated) {
            throw new IllegalArgumentException("navigation.dat is truncated: " + truncated.getMessage());
        }
    }

    private static void writeLeg(DataOutputStream out, RouteLeg leg) throws IOException {
        out.writeBoolean(leg.from().isPresent());
        if (leg.from().isPresent()) {
            writeKey(out, leg.from().get());
        }
        writeKey(out, leg.to());
        out.writeUTF(leg.mode().name());
        out.writeBoolean(leg.lane().isPresent());
        if (leg.lane().isPresent()) {
            writeKey(out, leg.lane().get());
        }
        out.writeUTF(leg.frame().name());
        out.writeDouble(leg.distanceMetres());
        out.writeLong(leg.estimatedSeconds());
        out.writeBoolean(leg.estimatedEnergyJoules().isPresent());
        if (leg.estimatedEnergyJoules().isPresent()) {
            out.writeDouble(leg.estimatedEnergyJoules().getAsDouble());
        }
        out.writeBoolean(leg.warpRequired());
        out.writeUTF(leg.knowledge().name());
        out.writeByte(leg.features().size());
        for (DisclosedFeature feature : leg.features()) {
            out.writeUTF(feature.category().name());
            out.writeUTF(feature.state().name());
            out.writeUTF(feature.label());
            out.writeByte(feature.severity());
            out.writeBoolean(feature.blocking());
        }
        out.writeUTF(leg.band().map(Enum::name).orElse(""));
        out.writeBoolean(leg.site().isPresent());
        if (leg.site().isPresent()) {
            out.writeUTF(leg.site().get().face().name());
            out.writeDouble(leg.site().get().u());
            out.writeDouble(leg.site().get().v());
        }
    }

    private static RouteLeg readLeg(DataInputStream in) throws IOException {
        Optional<CelestialKey> from = in.readBoolean() ? Optional.of(readKey(in)) : Optional.empty();
        CelestialKey to = readKey(in);
        LegMode mode = LegMode.valueOf(in.readUTF());
        Optional<CelestialKey> lane = in.readBoolean() ? Optional.of(readKey(in)) : Optional.empty();
        DistanceFrame frame = DistanceFrame.valueOf(in.readUTF());
        double distance = in.readDouble();
        long seconds = in.readLong();
        OptionalDouble energy = in.readBoolean() ? OptionalDouble.of(in.readDouble()) : OptionalDouble.empty();
        boolean warp = in.readBoolean();
        ChartLevel knowledge = ChartLevel.valueOf(in.readUTF());
        int featureCount = bounded(in.readUnsignedByte(), RouteLeg.MAX_FEATURES, "features");
        List<DisclosedFeature> features = new ArrayList<>(featureCount);
        for (int i = 0; i < featureCount; i++) {
            features.add(new DisclosedFeature(FeatureCategory.valueOf(in.readUTF()),
                    KnowledgeState.valueOf(in.readUTF()), in.readUTF(), in.readUnsignedByte(), in.readBoolean()));
        }
        String band = in.readUTF();
        Optional<SurfaceSite> site = in.readBoolean()
                ? Optional.of(new SurfaceSite(CubeFace.valueOf(in.readUTF()), in.readDouble(), in.readDouble()))
                : Optional.empty();
        return new RouteLeg(from, to, mode, lane, frame, distance, seconds, energy, warp, knowledge, features,
                band.isEmpty() ? Optional.empty() : Optional.of(PlanetRegion.valueOf(band)), site);
    }

    private static void writeKey(DataOutputStream out, CelestialKey key) throws IOException {
        out.writeUTF(key.namespace());
        out.writeUTF(key.path());
    }

    private static CelestialKey readKey(DataInputStream in) throws IOException {
        return new CelestialKey(in.readUTF(), in.readUTF());
    }

    private static int bounded(int count, int max, String what) {
        if (count < 0 || count > max) {
            throw new IllegalArgumentException(what + " count " + count + " is outside [0, " + max + "]");
        }
        return count;
    }
}
