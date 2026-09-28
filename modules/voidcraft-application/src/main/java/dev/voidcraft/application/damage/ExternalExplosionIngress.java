package dev.voidcraft.application.damage;

import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Admits a world-engine explosion through Voidcraft's authoritative damage boundary.
 *
 * <p>The caller passes the mutable list of blocks its engine was about to mutate. Every entry that
 * belongs to an active ship is removed from that list before the engine reaches its block-mutation
 * loop. The bounded grouped request submitted here is therefore the only path by which that
 * explosion can damage the ship: it carries the actual world-space blast origin, so
 * {@link dev.voidcraft.domain.damage.DamageEngine} applies the same geometric shield crossing
 * rule as beams and projectiles.
 *
 * <p>One explosion produces at most one request per affected ship. The source engine has already
 * bounded its affected-block list; this class only groups that existing list and chooses the
 * nearest listed hull cell in a stable order. It neither scans a hull nor expands a world-space
 * query.
 */
public final class ExternalExplosionIngress {

    /** A radius-four vanilla TNT blast becomes sixteen bounded Voidcraft damage energy. */
    static final int ENERGY_PER_RADIUS_CELL = 4;

    private static final Comparator<ShipKey> SHIP_ORDER = Comparator.comparingLong(ShipKey::value);
    private static final Comparator<BlockCell> CELL_ORDER = Comparator
            .comparingInt(BlockCell::x)
            .thenComparingInt(BlockCell::y)
            .thenComparingInt(BlockCell::z);

    private final ShipLocatorPort locator;
    private final ShipStatePort state;
    private final DamageTickDriver damage;

    public ExternalExplosionIngress(
            ShipLocatorPort locator, ShipStatePort state, DamageTickDriver damage) {
        this.locator = Objects.requireNonNull(locator, "locator");
        this.state = Objects.requireNonNull(state, "state");
        this.damage = Objects.requireNonNull(damage, "damage");
    }

    /**
     * Suppresses direct source-engine mutation for affected ship blocks and queues their
     * authoritative replacement requests.
     *
     * <p>A request that cannot be submitted remains suppressed deliberately. Falling back to a
     * source engine's direct block mutation on a transient frame, queue, or lifecycle refusal
     * would be an unobservable shield bypass. The usual damage queue retry/fault semantics remain
     * the only source of a later effect.
     *
     * @param dimension explosion dimension
     * @param origin source-engine explosion origin in world space
     * @param radius source-engine explosion radius in blocks
     * @param affectedStoredBlocks mutable stored-block positions selected by the source engine
     * @return bounded admission accounting for diagnostics and tests
     */
    public IngressResult intercept(
            DimensionKey dimension,
            WorldPoint origin,
            float radius,
            List<BlockCell> affectedStoredBlocks) {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(affectedStoredBlocks, "affectedStoredBlocks");

        Map<ShipKey, ShipTargets> targets = new java.util.TreeMap<>(SHIP_ORDER);
        int protectedBlocks = 0;
        Iterator<BlockCell> iterator = affectedStoredBlocks.iterator();
        while (iterator.hasNext()) {
            BlockCell placement = iterator.next();
            Optional<ShipBlockSite> owned = locator.shipOwningPlacedBlock(dimension, placement);
            if (owned.isEmpty()) {
                continue;
            }
            iterator.remove();
            protectedBlocks++;
            ShipBlockSite site = owned.get();
            targets.computeIfAbsent(site.ship().ship(), ignored -> new ShipTargets(site.ship()))
                    .cells().add(site.cell());
        }

        int submitted = 0;
        int refused = 0;
        int blastRadius = radiusCells(radius);
        int energy = energy(radius);
        for (ShipTargets target : targets.values()) {
            Optional<ShipFrame> frame = state.frameOf(target.ship()).value();
            Optional<Long> frameVersion = damage.boundFrameVersion(target.ship());
            if (frame.isEmpty() || frameVersion.isEmpty()) {
                refused++;
                continue;
            }
            BlockCell impactCell = nearestCell(target.cells(), frame.get(), origin);
            DamageRequest request = new DamageRequest(
                    target.ship(),
                    frameVersion.get(),
                    frame.get().toWorld(impactCell.centreInModel()),
                    origin,
                    Optional.empty(),
                    energy,
                    ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ,
                    DamageKind.BLAST,
                    DamageIngress.PRIMARY,
                    blastRadius,
                    0,
                    "minecraft:explosion",
                    damage.mintRequestSequence(target.ship()),
                    Optional.of(DamageProvenance.environment()));
            if (damage.submit(DamageOrigin.SERVER, request).isAvailable()) {
                submitted++;
            } else {
                refused++;
            }
        }
        return new IngressResult(protectedBlocks, submitted, refused);
    }

    /** Stable, bounded accounting without exposing individual protected ship cells to clients. */
    public record IngressResult(int protectedBlockCount, int submittedShipCount, int refusedShipCount) {

        public IngressResult {
            if (protectedBlockCount < 0 || submittedShipCount < 0 || refusedShipCount < 0) {
                throw new IllegalArgumentException("ingress counts must not be negative");
            }
        }
    }

    private static BlockCell nearestCell(List<BlockCell> cells, ShipFrame frame, WorldPoint origin) {
        return cells.stream()
                .sorted(CELL_ORDER)
                .min(Comparator.comparingDouble(cell ->
                        frame.toWorld(cell.centreInModel()).distanceTo(origin)))
                .orElseThrow(() -> new IllegalArgumentException("ship explosion target has no cells"));
    }

    private static int radiusCells(float radius) {
        if (!Float.isFinite(radius) || radius <= 0.0F) {
            return 1;
        }
        return Math.max(1, Math.min(DamageConfig.RADIUS_CEILING, (int) Math.ceil(radius)));
    }

    private static int energy(float radius) {
        return Math.multiplyExact(radiusCells(radius), ENERGY_PER_RADIUS_CELL);
    }

    private static final class ShipTargets {

        private final ShipHandle ship;
        private final List<BlockCell> cells = new ArrayList<>();

        ShipTargets(ShipHandle ship) {
            this.ship = Objects.requireNonNull(ship, "ship");
        }

        ShipHandle ship() {
            return ship;
        }

        List<BlockCell> cells() {
            return cells;
        }
    }
}
