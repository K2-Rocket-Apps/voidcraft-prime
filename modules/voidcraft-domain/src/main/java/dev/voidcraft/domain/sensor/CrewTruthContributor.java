package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * What a scan tells of who is aboard (ADR-0152 Amendment 9, plan section 10.2 levels 1 and 2), from the server's own
 * count of the people aboard each ship and where in her they stand. From a classification scan, whether anyone is; from
 * a deep scan, how many, and how many in each sixth of her (her longer horizontal axis in thirds, each in an upper and
 * a lower half, in that order, bow third first along +x or +z). The disclosure matrix lets them through for the
 * SENSORS role only; a person's place and name never enter the truth.
 */
public final class CrewTruthContributor implements ShipTruthContributor {

    /** The scale the count and each region's count are banded against. */
    public static final long CREW_SCALE = 64;

    private final Function<ShipKey, List<ModelPoint>> crew;
    private final Function<ShipKey, Optional<BlockRegion>> extent;

    /**
     * @param crew where each person aboard a ship stands, in her model space
     * @param extent her block extent
     */
    public CrewTruthContributor(Function<ShipKey, List<ModelPoint>> crew,
            Function<ShipKey, Optional<BlockRegion>> extent) {
        this.crew = Objects.requireNonNull(crew, "crew");
        this.extent = Objects.requireNonNull(extent, "extent");
    }

    @Override
    public void contribute(ShipKey ship, ScanTier deepest, ShipTruth.Builder builder) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(deepest, "deepest");
        Objects.requireNonNull(builder, "builder");
        if (!deepest.atLeast(ScanTier.BETTER)) {
            return;
        }
        List<ModelPoint> aboard = crew.apply(ship);
        if (!aboard.isEmpty()) {
            builder.scalar(KnowledgeField.LIFE_SIGNS_PRESENT, 1L, 1L);
        }
        if (!deepest.atLeast(ScanTier.DEEP)) {
            return;
        }
        builder.scalar(KnowledgeField.CREW_COUNT, Math.min(aboard.size(), CREW_SCALE), CREW_SCALE);
        Optional<BlockRegion> box = extent.apply(ship);
        if (box.isEmpty()) {
            return;
        }
        for (long count : regions(aboard, box.get())) {
            builder.scalar(KnowledgeField.LIFE_SIGN_REGIONS, Math.min(count, CREW_SCALE), CREW_SCALE);
        }
    }

    /**
     * @param aboard where each person stands
     * @param box the ship's extent
     * @return six counts: third 0 lower, third 0 upper, third 1 lower, and so on
     */
    static long[] regions(List<ModelPoint> aboard, BlockRegion box) {
        long[] counts = new long[6];
        int spanX = box.max().x() - box.min().x() + 1;
        int spanZ = box.max().z() - box.min().z() + 1;
        boolean alongX = spanX >= spanZ;
        double midY = (box.min().y() + box.max().y() + 1) / 2.0;
        for (ModelPoint at : aboard) {
            double along = alongX ? (at.x() - box.min().x()) / spanX : (at.z() - box.min().z()) / spanZ;
            int third = (int) Math.max(0, Math.min(2, Math.floor(along * 3)));
            int half = at.y() >= midY ? 1 : 0;
            counts[third * 2 + half]++;
        }
        return counts;
    }
}
