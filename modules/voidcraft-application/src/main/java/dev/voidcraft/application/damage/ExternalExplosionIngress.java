package dev.voidcraft.application.damage;

import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.MaterialProfile;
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
 * rule as beams and projectiles. An origin outside the field crosses it and the face absorbs what
 * it can; whatever the face cannot hold, or all of it once the face has collapsed or is off, reaches
 * the hull. An origin inside the field is not a shield event at all.
 *
 * <p>One explosion produces at most one request per affected ship. The source engine has already
 * bounded its affected-block list; this class only groups that existing list and chooses the
 * nearest listed hull cell in a stable order. It neither scans a hull nor expands a world-space
 * query.
 *
 * <h2>What an explosion is worth</h2>
 *
 * <p>The request's energy is the explosion's own, and it is not capped. A blast reaches a ball, so
 * what it can do grows with the ball's volume: the energy is {@link #REFERENCE_ENERGY} scaled by
 * the cube of the radius over {@link #REFERENCE_RADIUS}. A vanilla TNT (radius four) is the
 * catalog's own volatile-ordnance blast (radius four, 64 energy), so a primed TNT and a TNT block
 * that cooks off in a hull are the same explosion. A charged creeper (radius six) is 216, about one
 * beam shot (250); radius sixteen is 4,096, a spinal shot (4,000); a custom creeper of radius 30 is
 * 27,000, eleven cells of a capital hull's armour (2,368 a cell). The scale stops
 * only at the largest energy one hit may carry ({@link MaterialProfile#MAX_ENERGY}).
 *
 * <p>Energy is what scales; the ball is only how the plan samples the hull. The pipeline spends
 * the energy nearest-first over at most {@code maxScanCellsPerHit} cells and changes at most the
 * tier's single-plan unit budget, so one explosion remains one bounded plan per ship however large
 * it is, and a plan that ran out of budget says so ({@code truncated}) instead of being quietly
 * smaller.
 */
public final class ExternalExplosionIngress {

    /** The radius of a vanilla TNT blast, which every other explosion is scaled from. */
    static final float REFERENCE_RADIUS = 4.0F;

    /**
     * What a {@link #REFERENCE_RADIUS} blast is worth: the energy of the secondary blast the
     * damage catalog gives {@code minecraft:tnt} (radius four, energy 64).
     */
    static final int REFERENCE_ENERGY = 64;

    /** What a degenerate (non-finite or non-positive) radius is worth: the smallest blast. */
    static final int MINIMUM_ENERGY = 1;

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

        // One pass. The list is the source engine's, and a large explosion's can hold every cell of a
        // capital hull's skin it reached: removing entries one at a time from the middle of an
        // ArrayList would cost a shift of the tail for each, quadratic in the very case this
        // ingress exists to scale. removeIf also leaves the list untouched if the locator throws.
        Map<ShipKey, ShipTargets> targets = new java.util.TreeMap<>(SHIP_ORDER);
        int listed = affectedStoredBlocks.size();
        affectedStoredBlocks.removeIf(placement -> {
            Optional<ShipBlockSite> owned = locator.shipOwningPlacedBlock(dimension, placement);
            if (owned.isEmpty()) {
                return false;
            }
            ShipBlockSite site = owned.get();
            targets.computeIfAbsent(site.ship().ship(), ignored -> new ShipTargets(site.ship()))
                    .cells().add(site.cell());
            return true;
        });
        int protectedBlocks = listed - affectedStoredBlocks.size();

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
        return new IngressResult(protectedBlocks, submitted, refused, energy);
    }

    /**
     * Stable, bounded accounting without exposing individual protected ship cells to clients.
     *
     * @param protectedBlockCount ship cells removed from the source engine's mutation list
     * @param submittedShipCount ships whose damage request was accepted
     * @param refusedShipCount ships whose request could not be submitted; their cells stay protected
     * @param blastEnergy the energy each request carried, which is the explosion's alone
     */
    public record IngressResult(
            int protectedBlockCount, int submittedShipCount, int refusedShipCount, int blastEnergy) {

        public IngressResult {
            if (protectedBlockCount < 0 || submittedShipCount < 0 || refusedShipCount < 0
                    || blastEnergy < 0) {
                throw new IllegalArgumentException("ingress counts must not be negative");
            }
        }
    }

    /** The listed cell nearest the origin, the lowest cell on a tie, in one pass over the list. */
    private static BlockCell nearestCell(List<BlockCell> cells, ShipFrame frame, WorldPoint origin) {
        BlockCell nearest = null;
        double nearestDistance = Double.POSITIVE_INFINITY;
        for (BlockCell cell : cells) {
            double distance = frame.toWorld(cell.centreInModel()).distanceTo(origin);
            if (nearest == null
                    || distance < nearestDistance
                    || (distance == nearestDistance && CELL_ORDER.compare(cell, nearest) < 0)) {
                nearest = cell;
                nearestDistance = distance;
            }
        }
        if (nearest == null) {
            throw new IllegalArgumentException("ship explosion target has no cells");
        }
        return nearest;
    }

    /**
     * How far the plan samples the hull: the radius rounded up, within the pipeline's ceiling.
     *
     * <p>The ball is the sampling geometry, not the explosion's reach in energy. The pipeline
     * refuses a ball past {@link DamageConfig#RADIUS_CEILING}, and with its sampling budget it
     * reads only the nearest cells of the ball in any case, so a blast of any size is sampled the
     * same way and what grows with it is {@link #energy}.
     */
    private static int radiusCells(float radius) {
        if (!Float.isFinite(radius) || radius <= 0.0F) {
            return 1;
        }
        return Math.max(1, Math.min(DamageConfig.RADIUS_CEILING, (int) Math.ceil(radius)));
    }

    /**
     * What an explosion of this radius is worth: {@link #REFERENCE_ENERGY} for every cube of
     * {@link #REFERENCE_RADIUS}, up to the most one hit may carry.
     */
    static int energy(float radius) {
        if (!Float.isFinite(radius) || radius <= 0.0F) {
            return MINIMUM_ENERGY;
        }
        double ratio = (double) radius / REFERENCE_RADIUS;
        double scaled = REFERENCE_ENERGY * ratio * ratio * ratio;
        return (int) Math.max(MINIMUM_ENERGY, Math.min(MaterialProfile.MAX_ENERGY, Math.round(scaled)));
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
