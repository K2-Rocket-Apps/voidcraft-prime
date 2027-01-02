package dev.voidcraft.domain.projectile;

import dev.voidcraft.domain.ship.ShieldFieldLookup;
import dev.voidcraft.domain.ship.ShipSegmentSweep;
import dev.voidcraft.model.weapon.EntityImpactPort;
import dev.voidcraft.model.damage.BodyInterception;
import dev.voidcraft.model.damage.PersonnelEffect;
import dev.voidcraft.model.shield.ShieldHitSource;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.OpenCells;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.damage.QueuedDamage;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.weapon.FlakTuning;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Resolves one flak burst into ordinary {@code DamageKind.BLAST} requests on the shared
 * {@link DamageEngine} (Issue #716). It is not a damage simulator: it only decides <em>which ships</em>
 * a burst reaches and <em>how much of the shell's energy</em> each is offered. Shields, polarization,
 * armour, crew, protection and destruction are the damage engine's, exactly as for a torpedo.
 *
 * <p><b>Bounded.</b> One locator query for the burst's box, at most {@link FlakTuning#MAX_BURST_TARGETS}
 * ships damaged, at most {@link #MAX_SEARCHED_SHIPS} searched (nearest anchors first), and for each
 * one cube search of at most {@code (2r + 1)^3} cells (1,331 for the
 * capital radius of 5), run once per burst, never per tick.
 *
 * <p><b>Conserving.</b> A ship the shell actually met takes weight 1 at its contact point; every other
 * ship whose solid cell lies inside the burst radius takes {@link FlakTuning#weight} of the distance to
 * its nearest such cell, anchored there, with the burst point as both the request's origin (so its
 * shield is tested along the fragments' path) and its blast centre (so hull sampling stays inside the
 * real explosion). A ground burst's terrain is one more weight-1 participant. {@link FlakTuning#shares}
 * splits the shell energy across them so the sum never exceeds it.
 *
 * <p><b>No duplicate damage.</b> Each ship is offered at most one request per burst, and the caller
 * removes the shell from the registry before calling, so a burst cannot be resolved twice.
 */
@CalledOn(ThreadRole.GAME)
final class FlakBurstResolver {

    /** Grows the locator box past the burst radius so a hull whose cell edge just reaches it is found. */
    private static final double BOX_MARGIN_METRES = 1.0;

    /** How many nearby ships one burst cube-searches at most: twice the targets it may damage. */
    static final int MAX_SEARCHED_SHIPS = 2 * FlakTuning.MAX_BURST_TARGETS;

    private final ShipLocatorPort locator;
    private final ShipStatePort shipState;
    private final ShipBlockPort blocks;
    private final DamageEngine damage;
    private final int attackerFrequency;
    private long cellsSampled;
    private EntityImpactPort people = EntityImpactPort.none();
    private ShieldFieldLookup fields;

    void useEntities(EntityImpactPort port, ShieldFieldLookup lookup) {
        people = Objects.requireNonNull(port, "port");
        fields = Objects.requireNonNull(lookup, "lookup");
    }

    FlakBurstResolver(ShipLocatorPort locator, ShipStatePort shipState, ShipBlockPort blocks, DamageEngine damage,
            int attackerFrequency) {
        this.locator = Objects.requireNonNull(locator, "locator");
        this.shipState = Objects.requireNonNull(shipState, "shipState");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.damage = Objects.requireNonNull(damage, "damage");
        this.attackerFrequency = attackerFrequency;
    }

    /**
     * The ship a shell physically met, where, and from where it came.
     *
     * @param ship the struck ship
     * @param impact the contact point (a hull cell's centre, or the field strike point)
     * @param approachFrom the swept segment's start, so the shield boundary classifies the real entry
     */
    record Struck(ShipHandle ship, WorldPoint impact, WorldPoint approachFrom) {
        Struck {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(impact, "impact");
            Objects.requireNonNull(approachFrom, "approachFrom");
        }
    }

    /**
     * What a burst submitted.
     *
     * @param results each ship request's submission outcome
     * @param hits the event view of every participant, including a terrain share
     * @param terrainEnergy the energy the world-block share was given; 0 when there was none
     */
    record Resolution(List<DamageResult<QueuedDamage>> results, List<FlakBurstEvent.Hit> hits,
            int terrainEnergy, int personnelEnergy) {
    }

    /** One participant before shares are cut. */
    private record Participant(Optional<ShipHandle> ship, WorldPoint anchor, double distance, boolean direct) {
    }

    /** How many cells this resolver has sampled; for the bounded-work tests. */
    long cellsSampled() {
        return cellsSampled;
    }

    /**
     * @param dimension where the shell burst
     * @param shell the shell, already removed from the registry
     * @param grade its class
     * @param centre the authoritative burst point
     * @param struck the ship the shell met, if any
     * @param terrain whether the burst is on a world block (gives terrain one share)
     * @param ownerEligible whether the firing ship itself may be splashed: an armed shell obeys the
     *     same self-damage rule a torpedo does
     * @param causeRef the shell's cause reference
     * @return what was submitted
     */
    Resolution resolve(DimensionKey dimension, ProjectileState shell, ComponentGrade grade, WorldPoint centre,
            Optional<Struck> struck, boolean terrain, boolean ownerEligible, String causeRef) {
        FlakTuning tuning = FlakTuning.of(grade);
        List<Participant> ships = new ArrayList<>();
        struck.ifPresent(hit -> ships.add(new Participant(Optional.of(hit.ship()), hit.impact(), 0.0, true)));
        ShipKey owner = shell.ownerShip();
        ShipResult<List<ShipHandle>> near = locator.shipsIntersecting(
                WorldAabb.around(dimension, centre, tuning.burstRadiusCells() + BOX_MARGIN_METRES));
        if (near.isAvailable()) {
            // Nearest ship anchors first, ties by key, and at most MAX_SEARCHED_SHIPS of them: a burst in
            // a crowded fleet still does a bounded number of cube searches.
            List<ShipHandle> candidates = new ArrayList<>(near.orElseThrow());
            candidates.sort(Comparator.comparingDouble((ShipHandle handle) -> anchorDistance(handle, centre))
                    .thenComparingLong(handle -> handle.ship().value()));
            int searched = 0;
            for (ShipHandle candidate : candidates) {
                if (searched >= MAX_SEARCHED_SHIPS) {
                    break;
                }
                if (struck.isPresent() && struck.orElseThrow().ship().ship().equals(candidate.ship())) {
                    continue;
                }
                if (!ownerEligible && candidate.ship().equals(owner)) {
                    continue;
                }
                searched++;
                nearestSolid(candidate, centre, tuning.burstRadiusCells())
                        .ifPresent(ships::add);
            }
        }
        // The struck ship sorts first (distance 0); the rest nearest first, ties by ship key.
        ships.sort(Comparator.comparingDouble(Participant::distance)
                .thenComparing(p -> !p.direct())
                .thenComparingLong(p -> p.ship().orElseThrow().ship().value()));
        List<Participant> chosen =
                new ArrayList<>(ships.subList(0, Math.min(ships.size(), FlakTuning.MAX_BURST_TARGETS)));
        if (terrain) {
            chosen.add(new Participant(Optional.empty(), centre, 0.0, true));
        }
        // Ground bursts already pass the terrain share through Minecraft exposure.
        // Hull crews participate in their vessel's damage plan. Group a free target's
        // surface and body together so they cannot draw two shares of one shell.
        var free = new java.util.LinkedHashMap<Long, List<EntityImpactPort.BodyHit>>();
        var screened = new java.util.HashMap<dev.voidcraft.model.ship.ShipKey, java.util.Set<java.util.UUID>>();
        if (people != EntityImpactPort.none()) {
            var barriers = new java.util.HashMap<Long, Optional<dev.voidcraft.model.ship.ShipKey>>();
            for (var hit : people.splash(dimension, centre, tuning.burstRadiusCells(), shell.provenance())) {
                long id = hit.body().id();
                var barrier = barriers.computeIfAbsent(id, ignored -> ShipSegmentSweep.blastBarrier(
                        locator, shipState, blocks, fields, dimension, centre, hit.ownerPoint()));
                if (barrier.isPresent()) {
                    var ids = screened.computeIfAbsent(barrier.get(), ignored -> new java.util.HashSet<>());
                    people.persistentActor(dimension, id).ifPresent(ids::add);
                    continue;
                }
                if (terrain || !free.containsKey(id)
                        && chosen.size() + free.size() >= FlakTuning.MAX_BURST_TARGETS) continue;
                free.computeIfAbsent(id, ignored -> new ArrayList<>()).add(hit);
            }
        }
        if (chosen.isEmpty() && free.isEmpty()) {
            return new Resolution(List.of(), List.of(), 0, 0);
        }
        double[] weights = new double[chosen.size() + free.size()];
        int slot = chosen.size();
        for (var group : free.values()) {
            weights[slot++] = tuning.weight(group.get(0).body().entry() * tuning.burstRadiusCells());
        }
        for (int i = 0; i < chosen.size(); i++) {
            weights[i] = chosen.get(i).direct() ? 1.0 : tuning.weight(chosen.get(i).distance());
        }
        int energy = Math.min(shell.tuning().warhead().energy(), MaterialProfile.MAX_ENERGY);
        int[] shares = FlakTuning.shares(energy, weights);
        List<DamageResult<QueuedDamage>> results = new ArrayList<>();
        List<FlakBurstEvent.Hit> hits = new ArrayList<>();
        int terrainEnergy = 0;
        for (int i = 0; i < chosen.size(); i++) {
            Participant participant = chosen.get(i);
            if (shares[i] <= 0) {
                continue;
            }
            if (participant.ship().isEmpty()) {
                terrainEnergy = shares[i];
                hits.add(new FlakBurstEvent.Hit(Optional.empty(), participant.anchor(), shares[i], true, true));
                continue;
            }
            ShipHandle handle = participant.ship().orElseThrow();
            Optional<Long> frameVersion = damage.boundFrameVersion(handle);
            if (frameVersion.isEmpty()) {
                // Exactly the torpedo fuse's rule: no bound frame this tick, nothing submitted.
                continue;
            }
            WorldPoint origin = participant.direct()
                    ? struck.orElseThrow().approachFrom()
                    : centre;
            Optional<WorldPoint> blastCentre = participant.direct() ? Optional.empty() : Optional.of(centre);
            DamageRequest request = new DamageRequest(
                    handle,
                    frameVersion.orElseThrow(),
                    participant.anchor(),
                    origin,
                    Optional.empty(),
                    shares[i],
                    attackerFrequency,
                    DamageKind.BLAST,
                    DamageIngress.PRIMARY,
                    tuning.burstRadiusCells(),
                    0,
                    causeRef,
                    damage.mintRequestSequence(handle),
                    shell.provenance(),
                    blastCentre)
                    .withShieldSource(ShieldHitSource.FLAK)
                    .withBlastCrew(screened.getOrDefault(handle.ship(), java.util.Set.of()));
            results.add(damage.submit(DamageOrigin.SERVER, request));
            hits.add(new FlakBurstEvent.Hit(Optional.of(handle.ship()), participant.anchor(), shares[i],
                    participant.direct(), false));
        }
        int paid = 0;
        slot = chosen.size();
        for (var group : free.values()) {
            int share = shares[slot++];
            if (share <= 0) continue;
            var result = BodyInterception.distribute(share, group.stream()
                    .map(EntityImpactPort.BodyHit::body).toList(), 1.0, contact -> people.commit(dimension,
                            contact, PersonnelEffect.LETHAL, centre, shell.provenance(), true, false));
            paid += share - result.remaining();
        }
        return new Resolution(List.copyOf(results), List.copyOf(hits), terrainEnergy, paid);
    }

    /**
     * The nearest solid cell of one ship inside the burst radius, by a bounded cube search in the ship's
     * own frame.
     */
    private Optional<Participant> nearestSolid(ShipHandle handle, WorldPoint centre, int radius) {
        ShipResult<ShipFrame> frameResult = shipState.frameOf(handle);
        if (!frameResult.isAvailable() || !frameResult.orElseThrow().isUnitScale()) {
            return Optional.empty();
        }
        ShipFrame frame = frameResult.orElseThrow();
        ModelPoint local = frame.toModel(centre);
        BlockCell middle = local.containingCell();
        BlockCell best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockCell cell = middle.offset(dx, dy, dz);
                    ModelPoint cellCentre = cell.centreInModel();
                    double distance = Math.sqrt(square(cellCentre.x() - local.x())
                            + square(cellCentre.y() - local.y()) + square(cellCentre.z() - local.z()));
                    if (distance > radius || distance >= bestDistance) {
                        continue;
                    }
                    cellsSampled++;
                    ShipResult<BlockSample> sample;
                    try {
                        sample = blocks.sample(handle, cell);
                    } catch (IllegalArgumentException outOfBlockIndexRange) {
                        continue;
                    }
                    if (sample.isAvailable() && OpenCells.holdsBlock(sample.orElseThrow())) {
                        best = cell;
                        bestDistance = distance;
                    }
                }
            }
        }
        if (best == null) {
            return Optional.empty();
        }
        return Optional.of(new Participant(Optional.of(handle), frame.toWorld(best.centreInModel()),
                bestDistance, false));
    }

    private double anchorDistance(ShipHandle handle, WorldPoint centre) {
        ShipResult<ShipFrame> frame = shipState.frameOf(handle);
        return frame.isAvailable() ? frame.orElseThrow().worldAnchor().distanceTo(centre) : Double.POSITIVE_INFINITY;
    }

    private static double square(double value) {
        return value * value;
    }
}
