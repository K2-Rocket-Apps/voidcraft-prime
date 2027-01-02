package dev.voidcraft.application.damage;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShieldFieldLookup;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShipSegmentSweep;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldClassifier;
import dev.voidcraft.model.block.OpenCells;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldAabb;
import java.util.Comparator;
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
 * <p>One explosion produces at most one request per affected ship. Ordinary explosions group only
 * the source engine's affected-block list. For primed TNT, the source list can omit resistant ship
 * blocks, so a small Ship API query and a four-metre local scan also admit nearby occupied cells.
 *
 * <h2>Where it hit</h2>
 *
 * <p>The source engine's list is not a list of blocks. It holds every cell a ray crossed with
 * strength left, and the air a ray crosses is in it: a ship's list is mostly the empty cells of her
 * claim. The impact is therefore the nearest listed cell that <em>holds a block</em>, which is what
 * the engine would have destroyed. Taking the nearest listed cell, as this class once did, picked
 * the explosion's own empty cell whenever its origin lay inside the ship's claim. That put the
 * impact at the origin, so the segment the shield boundary tests was a few centimetres long and never
 * reached the field: an explosion just outside a shielded hull bypassed the shield.
 *
 * <p>For ordinary explosions, a ship none of whose listed cells holds a block is untouched. TNT
 * and world warheads also test the fitted shield shell itself: a blast can reach a capital field
 * while every hull block is much farther than its radius. Such a blast spends shield charge and
 * publishes the real impact without inventing any hull damage.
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
    private final ShipBlockPort blocks;
    private final DamageTickDriver damage;
    private final ShieldFieldLookup fields;

    /** Direct explosions sample resistant hull cells and live shield shells omitted from vanilla's list. */
    public enum SourceKind {
        OTHER,
        PRIMED_TNT,
        WORLD_WARHEAD
    }

    /** Native energy and attacker of an armed round that detonated at a world block. */
    public record BlastOverride(int energy, Optional<DamageProvenance> provenance, int paid,
            boolean hullsAllocated, Map<ShipKey, java.util.Set<java.util.UUID>> crew) {
        public BlastOverride(int energy, Optional<DamageProvenance> provenance, int paid, boolean hullsAllocated) {
            this(energy, provenance, paid, hullsAllocated, Map.of());
        }

        public BlastOverride(int energy, Optional<DamageProvenance> provenance) {
            this(energy, provenance, 0, false);
        }

        public int remaining() {
            return energy - paid;
        }

        public BlastOverride spend(int amount) {
            if (amount < 0 || amount > remaining()) throw new IllegalArgumentException("Unfunded blast");
            return new BlastOverride(energy, provenance, paid + amount, hullsAllocated, crew);
        }

        /** Vanilla adds one HP even at zero exposure. A native budget only funds physical exposure. */
        public int exposed(double distance, double radius, double visible) {
            if (!(radius > 0) || distance < 0 || !(visible > 0) || distance >= 2 * radius) return 0;
            double impact = (1 - distance / (2 * radius)) * Math.min(1, visible);
            return offered(impact * (impact + 1) / 2);
        }

        public int offered(double fraction) {
            if (!Double.isFinite(fraction) || fraction <= 0) return 0;
            return Math.min(remaining(), (int) Math.ceil(energy * Math.min(1, fraction)));
        }

        /** Record the only ship eligible to spend on this player. Free players are paid immediately. */
        public BlastOverride screen(ShipKey ship, java.util.UUID player) {
            if (hullsAllocated) return this;
            var owners = new java.util.HashMap<>(crew);
            var ids = new java.util.HashSet<>(owners.getOrDefault(ship, java.util.Set.of()));
            if (ids.size() >= dev.voidcraft.model.damage.PersonnelCombatTuning.MAX_BODIES_PER_SHOT) return this;
            ids.add(player);
            owners.put(ship, java.util.Set.copyOf(ids));
            return new BlastOverride(energy, provenance, paid, false, owners);
        }

        public BlastOverride {
            crew = crew.entrySet().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
                    Map.Entry::getKey, entry -> java.util.Set.copyOf(entry.getValue())));
            Objects.requireNonNull(provenance, "provenance");
            if (energy < 1 || energy > MaterialProfile.MAX_ENERGY || paid < 0 || paid > energy) {
                throw new IllegalArgumentException("blast energy is outside the damage limit");
            }
        }
    }

    /** The first charged field reached by a moving primed TNT, and its physical detonation point. */
    public record TntContact(ShipKey ship, WorldPoint detonation, boolean submitted) {
        public TntContact {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(detonation, "detonation");
        }
    }

    public ExternalExplosionIngress(
            ShipLocatorPort locator, ShipStatePort state, ShipBlockPort blocks, DamageTickDriver damage) {
        this(locator, state, blocks, damage, ShieldFieldLookup.none());
    }

    public ExternalExplosionIngress(
            ShipLocatorPort locator, ShipStatePort state, ShipBlockPort blocks,
            DamageTickDriver damage, ShieldFieldLookup fields) {
        this.locator = Objects.requireNonNull(locator, "locator");
        this.state = Objects.requireNonNull(state, "state");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.damage = Objects.requireNonNull(damage, "damage");
        this.fields = Objects.requireNonNull(fields, "fields");
    }

    /** Native warheads reach a hull's occupants through its queued blast, never a second direct exposure. */
    public Optional<ShipKey> vesselBetween(DimensionKey dimension, WorldPoint from, WorldPoint to) {
        return ShipSegmentSweep.blastBarrier(locator, state, blocks, fields, dimension, from, to);
    }

    /**
     * Detects a TNT's swept entry before vanilla's fuse has elapsed. A holding field is a physical
     * contact surface: one request is submitted here and the caller detonates vanilla TNT at the
     * returned shell point. The resulting vanilla explosion must exclude this ship from a second
     * request, while retaining its ordinary-world effects and any other ship it reaches.
     */
    public Optional<TntContact> contactPrimedTnt(
            DimensionKey dimension, WorldPoint from, WorldPoint to) {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Optional<ShipSegmentSweep.FieldContact> entered = ShipSegmentSweep.firstField(
                locator, state, fields, dimension, from, to, ignored -> true);
        if (entered.isEmpty()) {
            return Optional.empty();
        }
        ShipSegmentSweep.FieldContact contact = entered.orElseThrow();
        WorldPoint detonation = pointAlong(from, to, contact.entry());
        Optional<Long> frameVersion = damage.boundFrameVersion(contact.ship());
        if (frameVersion.isEmpty()) {
            return Optional.of(new TntContact(contact.ship().ship(), detonation, false));
        }
        DamageRequest request = new DamageRequest(
                contact.ship(), frameVersion.orElseThrow(), contact.strikePoint(from, to), from,
                Optional.empty(), REFERENCE_ENERGY,
                ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ, DamageKind.BLAST,
                DamageIngress.PRIMED_TNT_SHIELD_CONTACT, (int) REFERENCE_RADIUS, 0,
                "minecraft:primed_tnt:shield_contact", damage.mintRequestSequence(contact.ship()),
                Optional.of(DamageProvenance.environment()), Optional.of(detonation));
        return Optional.of(new TntContact(contact.ship().ship(), detonation,
                damage.submit(DamageOrigin.SERVER, request).isAvailable()));
    }

    private static WorldPoint pointAlong(WorldPoint from, WorldPoint to, double fraction) {
        return new WorldPoint(
                from.x() + (to.x() - from.x()) * fraction,
                from.y() + (to.y() - from.y()) * fraction,
                from.z() + (to.z() - from.z()) * fraction);
    }

    /**
     * Suppresses direct source-engine mutation for affected ship blocks and queues their
     * authoritative replacement requests.
     *
     * <p>A request that cannot be submitted remains suppressed deliberately. Falling back to a
     * source engine's direct block mutation on a transient frame, queue, or lifecycle refusal
     * would be an unobservable shield bypass. Nothing retries a refused submission: the blast is
     * lost to that ship, which is why the count is returned ({@link IngressResult#refusedShipCount})
     * and the Fabric bridge reports a refusal at {@code WARN} rather than only under diagnostics.
     *
     * <p>A block-centred explosion on a ship (a charged respawn anchor, a bed outside the
     * overworld) is run by the source engine at the block's position in the ship's own space. Its
     * origin is read through that ship's frame first, so the shield boundary and the impact cell
     * see where the blast really is.
     *
     * @param dimension explosion dimension
     * @param sourceOrigin the source engine's explosion origin: world space, or a ship's own space for a
     *     block-centred explosion on that ship
     * @param radius source-engine explosion radius in blocks
     * @param affectedStoredBlocks mutable stored-block positions selected by the source engine
     * @return bounded admission accounting for diagnostics and tests
     */
    public IngressResult intercept(
            DimensionKey dimension,
            WorldPoint sourceOrigin,
            float radius,
            List<BlockCell> affectedStoredBlocks) {
        return intercept(dimension, sourceOrigin, radius, affectedStoredBlocks,
                SourceKind.OTHER, Optional.empty());
    }

    public IngressResult intercept(
            DimensionKey dimension,
            WorldPoint sourceOrigin,
            float radius,
            List<BlockCell> affectedStoredBlocks,
            SourceKind source,
            Optional<ShipKey> alreadyCharged) {
        return intercept(dimension, sourceOrigin, radius, affectedStoredBlocks, source,
                alreadyCharged, Optional.empty());
    }

    public IngressResult intercept(
            DimensionKey dimension,
            WorldPoint sourceOrigin,
            float radius,
            List<BlockCell> affectedStoredBlocks,
            SourceKind source,
            Optional<ShipKey> alreadyCharged,
            Optional<BlastOverride> blastOverride) {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(sourceOrigin, "origin");
        Objects.requireNonNull(affectedStoredBlocks, "affectedStoredBlocks");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(alreadyCharged, "alreadyCharged");
        Objects.requireNonNull(blastOverride, "blastOverride");
        if ((source == SourceKind.WORLD_WARHEAD) != blastOverride.isPresent()) {
            throw new IllegalArgumentException("a world warhead carries exactly one blast override");
        }
        WorldPoint origin = worldOriginOf(dimension, sourceOrigin);

        // One pass. The list is the source engine's, and a large explosion's can hold every cell of a
        // capital hull's skin it reached: removing entries one at a time from the middle of an
        // ArrayList would cost a shift of the tail for each, quadratic in the very case this
        // ingress exists to scale. removeIf also leaves the list untouched if the locator throws.
        // Every ship-owned entry leaves the list, empty cells included: the engine would also put
        // fire into them, and none of it may reach a hull except through the damage pipeline.
        Map<ShipKey, ShipTargets> targets = new java.util.TreeMap<>(SHIP_ORDER);
        // A pre-split terrain share must still remove ship cells from the vanilla destruction list.
        boolean hullsAllocated = blastOverride.filter(BlastOverride::hullsAllocated).isPresent();
        int listed = affectedStoredBlocks.size();
        affectedStoredBlocks.removeIf(placement -> {
            Optional<ShipBlockSite> owned = locator.shipOwningPlacedBlock(dimension, placement);
            if (owned.isEmpty()) {
                return false;
            }
            if (hullsAllocated) return true;
            ShipBlockSite site = owned.get();
            ShipTargets target = targets.computeIfAbsent(
                    site.ship().ship(), ignored -> new ShipTargets(site.ship(), origin, state));
            if (source != SourceKind.OTHER) {
                target.offerWithin(site.cell(), blocks, radius);
            } else {
                target.offer(site.cell(), blocks);
            }
            return true;
        });
        int protectedBlocks = listed - affectedStoredBlocks.size();
        if (hullsAllocated) {
            return new IngressResult(protectedBlocks, 0, 0, 0, blastOverride.orElseThrow().remaining());
        }

        if (source != SourceKind.OTHER) {
            sampleNearbyDirectBlastHull(dimension, origin, radius, targets);
            sampleNearbyShieldShells(dimension, origin, radius, targets);
        }

        int submitted = 0;
        int refused = 0;
        int unoccupied = 0;
        int blastRadius = radiusCells(radius);
        int energy = blastOverride.map(BlastOverride::remaining).orElseGet(() -> energy(radius));
        Optional<DamageProvenance> provenance = source == SourceKind.WORLD_WARHEAD
                ? blastOverride.orElseThrow().provenance()
                : Optional.of(DamageProvenance.environment());
        // A native projectile has one budget. Vanilla TNT retains its per-ship balance.
        int participants = blastOverride.isEmpty() ? 0 : (int) targets.values().stream()
                .filter(t -> t.frame().isPresent() && (t.nearestOccupied() != null || t.shellImpact() != null))
                .filter(t -> !alreadyCharged.equals(Optional.of(t.ship().ship())))
                .filter(t -> damage.boundFrameVersion(t.ship()).isPresent()).count();
        int left = energy;
        for (ShipTargets target : targets.values()) {
            if (alreadyCharged.equals(Optional.of(target.ship().ship()))) {
                continue;
            }
            Optional<Long> frameVersion = damage.boundFrameVersion(target.ship());
            if (target.frame().isEmpty() || frameVersion.isEmpty()) {
                refused++;
                continue;
            }
            if (target.nearestOccupied() == null && target.shellImpact() == null) {
                unoccupied++;
                continue;
            }
            int allocated = energy;
            if (blastOverride.isPresent()) {
                if (left == 0 || participants == 0) break;
                allocated = 1 + (left - 1) / participants--;
                left -= allocated;
            }
            WorldPoint impact = target.nearestOccupied() == null
                    ? target.shellImpact()
                    : target.frame().orElseThrow().toWorld(target.nearestOccupied().centreInModel());
            DamageRequest request = new DamageRequest(
                    target.ship(),
                    frameVersion.get(),
                    impact,
                    origin,
                    Optional.empty(),
                    allocated,
                    ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ,
                    DamageKind.BLAST,
                    source == SourceKind.PRIMED_TNT ? DamageIngress.PRIMED_TNT : DamageIngress.PRIMARY,
                    blastRadius,
                    0,
                    blastOverride.isPresent() ? "voidcraft:terrain_warhead" : "minecraft:explosion",
                    damage.mintRequestSequence(target.ship()),
                    provenance,
                    source == SourceKind.OTHER ? Optional.empty() : Optional.of(origin));
            if (blastOverride.isPresent()) {
                request = request.withBlastCrew(blastOverride.get().crew().getOrDefault(
                        target.ship().ship(), java.util.Set.of()));
            }
            if (damage.submit(DamageOrigin.SERVER, request).isAvailable()) {
                submitted++;
            } else {
                refused++;
            }
        }
        return new IngressResult(protectedBlocks, submitted, refused, unoccupied, energy);
    }

    /**
     * A blast just outside a field can reach its shell while its four-metre radius remains far
     * from the hull. Vanilla lists no ship blocks in that case, so the field needs its own
     * bounded candidate query. A ship already reached through occupied hull cells still receives
     * one request: the hull contact takes precedence, and its ordinary boundary plan sees the
     * same outside origin.
     */
    private void sampleNearbyShieldShells(
            DimensionKey dimension, WorldPoint origin, float radius, Map<ShipKey, ShipTargets> targets) {
        if (!Float.isFinite(radius) || radius <= 0.0F) {
            return;
        }
        WorldAabb reach = WorldAabb.around(dimension, origin, radius);
        List<ShipHandle> candidates = fields.candidates(reach)
                .orElseGet(() -> List.copyOf(locator.activeShips()));
        for (ShipHandle handle : candidates) {
            Optional<ShieldFieldLookup.Field> field = fields.fieldOf(handle.ship());
            if (field.isEmpty()) {
                continue;
            }
            ShipTargets target = targets.get(handle.ship());
            if (target == null) {
                target = new ShipTargets(handle, origin, state);
            }
            if (target.frame().isEmpty() || target.nearestOccupied() != null) {
                continue;
            }
            ShieldBubbleShape bubble = ShieldBubbleShape.around(field.orElseThrow().geometry());
            Optional<ModelPoint> nearest = bubble.nearestSurfaceFromExterior(target.originInShip);
            if (nearest.isEmpty() || nearest.orElseThrow().minus(target.originInShip).length() > radius) {
                continue;
            }
            ModelPoint shell = nearest.orElseThrow();
            var region = ShieldClassifier.classifyLocalPoint(field.orElseThrow().geometry(), shell);
            if (region.isEmpty() || !field.orElseThrow().holding().contains(region.orElseThrow())) {
                continue;
            }
            // Move half a metre inward from the shell so the damage planner unambiguously
            // classifies an exterior-to-interior crossing, including on a very large bubble.
            var inward = bubble.centre().minus(shell);
            ModelPoint inside = shell.plus(inward.scaled(0.5 / inward.length()));
            target.shellImpact = target.frame().orElseThrow().toWorld(inside);
            targets.putIfAbsent(handle.ship(), target);
        }
    }

    /**
     * TNT and terrain warheads can omit blast-resistant hull cells from Minecraft's affected
     * list. Inspect only nearby ship extents through the Ship API, capped at the shipped heavy
     * torpedo's six-cell radius so the local scan stays bounded.
     */
    private void sampleNearbyDirectBlastHull(
            DimensionKey dimension, WorldPoint origin, float radius, Map<ShipKey, ShipTargets> targets) {
        if (!Float.isFinite(radius) || radius <= 0.0F || radius > 6.0F) {
            return;
        }
        var candidates = locator.shipsIntersecting(WorldAabb.around(dimension, origin, radius + 1.0));
        if (!candidates.isAvailable()) {
            return;
        }
        for (ShipHandle handle : candidates.orElseThrow()) {
            ShipTargets target = targets.computeIfAbsent(
                    handle.ship(), ignored -> new ShipTargets(handle, origin, state));
            if (target.frame().isEmpty()) {
                continue;
            }
            var extent = blocks.extentOf(handle);
            if (!extent.isAvailable()) {
                continue;
            }
            var hull = extent.orElseThrow();
            ModelPoint local = target.originInShip;
            int minX = Math.max(hull.min().x(), (int) Math.floor(local.x() - radius));
            int minY = Math.max(hull.min().y(), (int) Math.floor(local.y() - radius));
            int minZ = Math.max(hull.min().z(), (int) Math.floor(local.z() - radius));
            int maxX = Math.min(hull.max().x(), (int) Math.floor(local.x() + radius));
            int maxY = Math.min(hull.max().y(), (int) Math.floor(local.y() + radius));
            int maxZ = Math.min(hull.max().z(), (int) Math.floor(local.z() + radius));
            for (int x = minX; x <= maxX; x++) {
                for (int y = minY; y <= maxY; y++) {
                    for (int z = minZ; z <= maxZ; z++) {
                        target.offerWithin(new BlockCell(x, y, z), blocks, radius);
                    }
                }
            }
        }
    }

    /**
     * The explosion's place in the world. The source engine runs a block-centred explosion at the
     * block's own coordinates, which for a ship's block are in her space; a point that lies in a
     * ship's space is converted through that ship's frame. A world point is never in a ship's
     * space, so an ordinary explosion passes through unchanged.
     */
    private WorldPoint worldOriginOf(DimensionKey dimension, WorldPoint origin) {
        BlockCell cell = new BlockCell(
                (int) Math.floor(origin.x()), (int) Math.floor(origin.y()), (int) Math.floor(origin.z()));
        Optional<ShipBlockSite> owned = locator.shipOwningPlacedBlock(dimension, cell);
        if (owned.isEmpty()) {
            return origin;
        }
        Optional<ShipFrame> frame = state.frameOf(owned.get().ship()).value();
        if (frame.isEmpty()) {
            return origin;
        }
        return frame.get().toWorld(new ModelPoint(origin.x(), origin.y(), origin.z()));
    }

    /**
     * Stable, bounded accounting without exposing individual protected ship cells to clients.
     *
     * @param protectedBlockCount ship cells removed from the source engine's mutation list
     * @param submittedShipCount ships whose damage request was accepted
     * @param refusedShipCount ships whose request could not be submitted; their cells stay protected
     * @param unoccupiedShipCount ships the explosion reached but whose listed cells held no block,
     *     so there was nothing to damage and nothing to intercept
     * @param blastEnergy the energy each request carried, which is the explosion's alone
     */
    public record IngressResult(
            int protectedBlockCount,
            int submittedShipCount,
            int refusedShipCount,
            int unoccupiedShipCount,
            int blastEnergy) {

        public IngressResult {
            if (protectedBlockCount < 0 || submittedShipCount < 0 || refusedShipCount < 0
                    || unoccupiedShipCount < 0 || blastEnergy < 0) {
                throw new IllegalArgumentException("ingress counts must not be negative");
            }
        }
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

    /**
     * One ship's share of an explosion: the nearest listed cell that holds a block, found as the
     * list streams past.
     *
     * <p>Distances are taken in the ship's own space against the origin converted once, so a cell
     * costs no allocation. A cell is read from the block port only when it is nearer than the best
     * occupied cell found so far. That is a handful of reads when the list runs nearest-first, and
     * up to one per listed cell when it runs farthest-first or holds no block at all; a list of any
     * order costs at most the source engine's own pass over it.
     */
    private static final class ShipTargets {

        private final ShipHandle ship;
        private final Optional<ShipFrame> frame;
        private final ModelPoint originInShip;
        private BlockCell nearestOccupied;
        private WorldPoint shellImpact;
        private double nearestDistanceSquared = Double.POSITIVE_INFINITY;

        ShipTargets(ShipHandle ship, WorldPoint origin, ShipStatePort state) {
            this.ship = Objects.requireNonNull(ship, "ship");
            this.frame = state.frameOf(ship).value();
            ModelPoint local = null;
            if (frame.isPresent()) {
                try {
                    local = frame.get().toModel(origin);
                } catch (IllegalArgumentException outOfRange) {
                    // An origin so far from the ship that it leaves the block index range reaches
                    // none of her; it is refused like a ship whose frame cannot be read.
                    local = null;
                }
            }
            this.originInShip = local;
        }

        ShipHandle ship() {
            return ship;
        }

        /** The ship's frame, or empty when it, or the origin in it, cannot be read. */
        Optional<ShipFrame> frame() {
            return originInShip == null ? Optional.empty() : frame;
        }

        /** The nearest listed cell holding a block, or null when none of the listed cells does. */
        BlockCell nearestOccupied() {
            return nearestOccupied;
        }

        WorldPoint shellImpact() {
            return shellImpact;
        }

        void offer(BlockCell cell, ShipBlockPort blocks) {
            if (originInShip == null) {
                return;
            }
            double dx = cell.x() + 0.5 - originInShip.x();
            double dy = cell.y() + 0.5 - originInShip.y();
            double dz = cell.z() + 0.5 - originInShip.z();
            double distanceSquared = dx * dx + dy * dy + dz * dz;
            boolean nearer = distanceSquared < nearestDistanceSquared
                    || (distanceSquared == nearestDistanceSquared && CELL_ORDER.compare(cell, nearestOccupied) < 0);
            if (nearer && holdsABlock(blocks, cell)) {
                nearestOccupied = cell;
                nearestDistanceSquared = distanceSquared;
            }
        }

        void offerWithin(BlockCell cell, ShipBlockPort blocks, float radius) {
            if (originInShip == null) {
                return;
            }
            double dx = Math.max(0.0, Math.abs(cell.x() + 0.5 - originInShip.x()) - 0.5);
            double dy = Math.max(0.0, Math.abs(cell.y() + 0.5 - originInShip.y()) - 0.5);
            double dz = Math.max(0.0, Math.abs(cell.z() + 0.5 - originInShip.z()) - 0.5);
            if (dx * dx + dy * dy + dz * dz <= (double) radius * radius) {
                offer(cell, blocks);
            }
        }

        /**
         * Whether the cell holds a block the pipeline could damage. A cell the port cannot answer for
         * is taken to, so a ship whose region is not resident yet is left to the pipeline's own
         * retry and fault rather than silently dropped here.
         */
        private boolean holdsABlock(ShipBlockPort blocks, BlockCell cell) {
            var sampled = blocks.sample(ship, cell);
            if (!sampled.isAvailable()) {
                return true;
            }
            return OpenCells.holdsBlock(sampled.orElseThrow());
        }
    }
}
