package dev.voidcraft.model.damage;

import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldHitSource;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.Optional;

/**
 * Server-authored production damage request. It names neither shield outcomes nor affected cells.
 *
 * <p>The attacker frequency is a server-known weapon stimulus, never sensor information sent to a
 * client. A primary request carries its physical origin; the shared shield boundary decides
 * whether that origin crosses inward before any hull damage resolves. A blast may separately
 * declare its detonation centre, so the field is tested against the path to the target while hull
 * sampling remains within the explosion's actual radius. The internal-secondary
 * value is minted only from a committed source cell by the damage engine; public submitters cannot
 * use it to choose a shield-bypass verdict. An internal ray suffix is likewise engine-only.
 *
 * <p>A blast may also name one {@link BlastShell} of its ball: the plan then samples only that band, so a producer
 * spending a large budget as consecutive pulses can reach the whole ball instead of re-sampling its nearest
 * {@code maxScanCellsPerHit} cells every time. Empty is the whole ball, as every blast was before. A banded blast is
 * part of an explosion attached to its target: its centre, origin and heading are kept in her own space when it is
 * queued and re-projected through her frame however late it resolves. A whole-ball blast's centre and origin stay the
 * world facts they were (a TNT charge or a flak burst does not move with the ship it damages).
 *
 * <p>{@code shieldSource} names what made the request (a beam, a torpedo, a flak burst), set by the
 * producer from the weapon or munition kind it already holds (ADR-0063's 2026-12-28 amendment). It is
 * presentation provenance only: the shield impact it causes carries it to clients so a hit can look
 * like what struck, and no damage, shield or protection rule reads it. Every overload without it means
 * {@link ShieldHitSource#OTHER}.
 *
 * <p>{@code carryCentre} is where a torpedo's or missile's own path meets the struck ship's hull behind the charged
 * face it went off on (ADR-0108 Amendment 2, the owner's rule of 2026-12-31). It decides nothing by itself: the damage
 * engine uses it as the blast centre only when that very impact collapses the face and leaves energy over, so what is
 * left goes off at the hull instead of at the bubble's skin. Only a primary whole-ball blast that names no centre of
 * its own may carry one. Every overload without it carries none.
 */
public record DamageRequest(
        ShipHandle ship,
        long frameVersion,
        WorldPoint impact,
        WorldPoint origin,
        Optional<WorldVector> incoming,
        int energy,
        int attackerFrequencyDeciGhz,
        DamageKind kind,
        DamageIngress ingress,
        int blastRadiusCells,
        int maxTravelCells,
        String causeRef,
        long sequence,
        Optional<DamageProvenance> provenance,
        Optional<WorldPoint> blastCentre,
        Optional<BlastShell> blastShell,
        ShieldHitSource shieldSource,
        Optional<WorldPoint> rayEntry,
        Optional<java.util.Set<java.util.UUID>> blastCrew,
        int rayContactsLeft,
        Optional<WorldPoint> carryCentre) {

    /** Original constructor for callers whose mutation anchor is the entry. */
    public DamageRequest(ShipHandle ship, long frameVersion, WorldPoint impact, WorldPoint origin,
            Optional<WorldVector> incoming, int energy, int attackerFrequencyDeciGhz, DamageKind kind,
            DamageIngress ingress, int blastRadiusCells, int maxTravelCells, String causeRef, long sequence,
            Optional<DamageProvenance> provenance, Optional<WorldPoint> blastCentre, Optional<BlastShell> blastShell,
            ShieldHitSource shieldSource) {
        this(ship, frameVersion, impact, origin, incoming, energy, attackerFrequencyDeciGhz, kind, ingress,
                blastRadiusCells, maxTravelCells, causeRef, sequence, provenance, blastCentre, blastShell,
                shieldSource, Optional.empty(), Optional.empty(), PersonnelCombatTuning.MAX_BODIES_PER_SHOT);
    }

    /** A request that carries no hull point behind a face: every request before ADR-0108 Amendment 2. */
    public DamageRequest(ShipHandle ship, long frameVersion, WorldPoint impact, WorldPoint origin,
            Optional<WorldVector> incoming, int energy, int attackerFrequencyDeciGhz, DamageKind kind,
            DamageIngress ingress, int blastRadiusCells, int maxTravelCells, String causeRef, long sequence,
            Optional<DamageProvenance> provenance, Optional<WorldPoint> blastCentre, Optional<BlastShell> blastShell,
            ShieldHitSource shieldSource, Optional<WorldPoint> rayEntry,
            Optional<java.util.Set<java.util.UUID>> blastCrew, int rayContactsLeft) {
        this(ship, frameVersion, impact, origin, incoming, energy, attackerFrequencyDeciGhz, kind, ingress,
                blastRadiusCells, maxTravelCells, causeRef, sequence, provenance, blastCentre, blastShell,
                shieldSource, rayEntry, blastCrew, rayContactsLeft, Optional.empty());
    }

    public DamageRequest {
        int limit = PersonnelCombatTuning.MAX_BODIES_PER_SHOT;
        if (rayContactsLeft < 0 || rayContactsLeft > limit
                || rayContactsLeft != limit && ingress != DamageIngress.INTERNAL_RAY_SUFFIX) {
            throw new IllegalArgumentException("invalid remaining ray contacts");
        }
        blastCrew = blastCrew.map(java.util.Set::copyOf);
        if (blastCrew.isPresent() && blastCrew.get().size() > PersonnelCombatTuning.MAX_BODIES_PER_SHOT) {
            throw new IllegalArgumentException("Too many occupants in a split blast");
        }
        if (blastCrew.isPresent() && kind != DamageKind.BLAST) {
            throw new IllegalArgumentException("Only a split blast names the crew allocated to this hull");
        }
        Objects.requireNonNull(rayEntry, "rayEntry");
        if (rayEntry.isPresent() && kind != DamageKind.RAY) {
            throw new IllegalArgumentException("Only a ray has a separate surface crossing");
        }
        Objects.requireNonNull(shieldSource, "shieldSource");
        Objects.requireNonNull(carryCentre, "carryCentre");
        if (kind == DamageKind.CONTACT) {
            throw new IllegalArgumentException("CONTACT requires the server contact-plan ingress");
        }
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(impact, "impact");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(incoming, "incoming");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(ingress, "ingress");
        Objects.requireNonNull(causeRef, "causeRef");
        Objects.requireNonNull(provenance, "provenance");
        Objects.requireNonNull(blastCentre, "blastCentre");
        if (provenance.flatMap(DamageProvenance::contact).isPresent()
                && ingress != DamageIngress.INTERNAL_SECONDARY) {
            throw new IllegalArgumentException("only an internal secondary can carry collision provenance");
        }
        if (!kind.enumeratesVolume() && blastCentre.isPresent()) {
            throw new IllegalArgumentException("only a blast may declare a separate blast centre");
        }
        Objects.requireNonNull(blastShell, "blastShell");
        if (blastShell.isPresent() && (!kind.enumeratesVolume()
                || !blastShell.orElseThrow().fitsRadius(blastRadiusCells))) {
            throw new IllegalArgumentException("a blast shell must belong to a blast and lie inside its radius");
        }
        if (frameVersion <= 0L) {
            throw new IllegalArgumentException("frame version must be positive");
        }
        if (energy < 0 || energy > MaterialProfile.MAX_ENERGY) {
            throw new IllegalArgumentException(
                    "energy must be 0.." + MaterialProfile.MAX_ENERGY + ", got " + energy);
        }
        if (attackerFrequencyDeciGhz < ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ
                || attackerFrequencyDeciGhz
                        > ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ) {
            throw new IllegalArgumentException("attacker frequency is outside 1.0..100.0 GHz");
        }
        if (blastRadiusCells < 0 || blastRadiusCells > DamageConfig.RADIUS_CEILING) {
            throw new IllegalArgumentException("blast radius is outside the configured ceiling");
        }
        if (kind.enumeratesVolume()) {
            if (blastRadiusCells < 1 || maxTravelCells != 0) {
                throw new IllegalArgumentException(
                        "a blast needs a positive radius and no ray travel range");
            }
        } else if (blastRadiusCells != 0
                || maxTravelCells < 1
                || maxTravelCells > DamageConfig.SCAN_CEILING) {
            throw new IllegalArgumentException(
                    "a ray needs radius 0 and travel range 1.." + DamageConfig.SCAN_CEILING);
        }
        if (ingress == DamageIngress.INTERNAL_RAY_SUFFIX && (kind != DamageKind.RAY || incoming.isEmpty())) {
            throw new IllegalArgumentException("a continued ray requires a direction");
        }
        if (ingress == DamageIngress.INTERNAL_SECONDARY
                && kind != DamageKind.SECONDARY_BLAST) {
            throw new IllegalArgumentException(
                    "only a secondary blast may use the internal ingress");
        }
        if ((kind == DamageKind.ENVIRONMENT) != (ingress == DamageIngress.ENVIRONMENT)) {
            throw new IllegalArgumentException(
                    "environmental heat uses the environmental kind and ingress together");
        }
        if ((ingress == DamageIngress.PRIMED_TNT
                || ingress == DamageIngress.PRIMED_TNT_SHIELD_CONTACT)
                && (kind != DamageKind.BLAST || blastCentre.isEmpty())) {
            throw new IllegalArgumentException(
                    "primed TNT requires a direct blast with its physical detonation centre");
        }
        if (causeRef.isBlank() || causeRef.length() > 256) {
            throw new IllegalArgumentException("cause reference must contain 1..256 characters");
        }
        if (sequence <= 0L) {
            throw new IllegalArgumentException("request sequence must be positive");
        }
        if (carryCentre.isPresent() && (kind != DamageKind.BLAST || ingress != DamageIngress.PRIMARY
                || blastCentre.isPresent() || blastShell.isPresent())) {
            throw new IllegalArgumentException(
                    "only a round's primary whole-ball blast may carry a hull point behind the face");
        }
    }

    /**
     * This request, carrying where its round's path meets the hull behind the face it struck.
     *
     * @param centre that hull cell's centre, world space, through the struck ship's live frame
     * @return the same request with that carry centre
     */
    public DamageRequest withCarryCentre(WorldPoint centre) {
        Objects.requireNonNull(centre, "centre");
        return new DamageRequest(ship, frameVersion, impact, origin, incoming, energy, attackerFrequencyDeciGhz,
                kind, ingress, blastRadiusCells, maxTravelCells, causeRef, sequence, provenance, blastCentre,
                blastShell, shieldSource, rayEntry, blastCrew, rayContactsLeft, Optional.of(centre));
    }

    /** @return the same request carrying no hull point */
    public DamageRequest withoutCarryCentre() {
        return new DamageRequest(ship, frameVersion, impact, origin, incoming, energy, attackerFrequencyDeciGhz,
                kind, ingress, blastRadiusCells, maxTravelCells, causeRef, sequence, provenance, blastCentre,
                blastShell, shieldSource, rayEntry, blastCrew, rayContactsLeft, Optional.empty());
    }

    /** A request with no named shield source: {@link ShieldHitSource#OTHER}. */
    public DamageRequest(
            ShipHandle ship, long frameVersion, WorldPoint impact, WorldPoint origin,
            Optional<WorldVector> incoming,
            int energy, int attackerFrequencyDeciGhz, DamageKind kind, DamageIngress ingress,
            int blastRadiusCells, int maxTravelCells, String causeRef, long sequence,
            Optional<DamageProvenance> provenance, Optional<WorldPoint> blastCentre,
            Optional<BlastShell> blastShell) {
        this(ship, frameVersion, impact, origin, incoming, energy, attackerFrequencyDeciGhz,
                kind, ingress, blastRadiusCells, maxTravelCells, causeRef, sequence,
                provenance, blastCentre, blastShell, ShieldHitSource.OTHER);
    }

    /**
     * This request, naming what made it.
     *
     * @param source the weapon or munition behind it
     * @return the same request with that shield source
     */
    public DamageRequest withShieldSource(ShieldHitSource source) {
        return new DamageRequest(ship, frameVersion, impact, origin, incoming, energy, attackerFrequencyDeciGhz,
                kind, ingress, blastRadiusCells, maxTravelCells, causeRef, sequence, provenance, blastCentre,
                blastShell, source, rayEntry, blastCrew, rayContactsLeft, carryCentre);
    }

    /** Restrict a split explosion to the occupants physically screened by this hull at contact. */
    public DamageRequest withBlastCrew(java.util.Set<java.util.UUID> ids) {
        return new DamageRequest(ship, frameVersion, impact, origin, incoming, energy, attackerFrequencyDeciGhz,
                kind, ingress, blastRadiusCells, maxTravelCells, causeRef, sequence, provenance, blastCentre,
                blastShell, shieldSource, rayEntry, Optional.of(ids), rayContactsLeft, carryCentre);
    }

    /** Keep the physical ray crossing distinct from the robust inset used for voxel mutation. */
    public DamageRequest withRayEntry(WorldPoint point) {
        return new DamageRequest(ship, frameVersion, impact, origin, incoming, energy, attackerFrequencyDeciGhz,
                kind, ingress, blastRadiusCells, maxTravelCells, causeRef, sequence, provenance, blastCentre,
                blastShell, shieldSource, Optional.of(point), blastCrew, rayContactsLeft, carryCentre);
    }

    /** A deferred impact moves with its target while the incoming ray keeps its world heading. */
    public WorldPoint rayStart(WorldPoint anchor) {
        if (rayEntry.isEmpty()) return anchor;
        WorldPoint entry = rayEntry.orElseThrow();
        return new WorldPoint(anchor.x() + (entry.x() - impact.x()), anchor.y() + (entry.y() - impact.y()),
                anchor.z() + (entry.z() - impact.z()));
    }

    /** A request over the whole of its blast's ball: every request before blast shells. */
    public DamageRequest(
            ShipHandle ship, long frameVersion, WorldPoint impact, WorldPoint origin,
            Optional<WorldVector> incoming,
            int energy, int attackerFrequencyDeciGhz, DamageKind kind, DamageIngress ingress,
            int blastRadiusCells, int maxTravelCells, String causeRef, long sequence,
            Optional<DamageProvenance> provenance, Optional<WorldPoint> blastCentre) {
        this(ship, frameVersion, impact, origin, incoming, energy, attackerFrequencyDeciGhz,
                kind, ingress, blastRadiusCells, maxTravelCells, causeRef, sequence,
                provenance, blastCentre, Optional.empty());
    }

    /** Preserves the original impact-centred blast contract for existing producers. */
    public DamageRequest(
            ShipHandle ship, long frameVersion, WorldPoint impact, WorldPoint origin,
            Optional<WorldVector> incoming,
            int energy, int attackerFrequencyDeciGhz, DamageKind kind, DamageIngress ingress,
            int blastRadiusCells, int maxTravelCells, String causeRef, long sequence,
            Optional<DamageProvenance> provenance) {
        this(ship, frameVersion, impact, origin, incoming, energy, attackerFrequencyDeciGhz,
                kind, ingress, blastRadiusCells, maxTravelCells, causeRef, sequence,
                provenance, Optional.empty());
    }

    /** Primary request convenience overload for callers with no attacker provenance. */
    public DamageRequest(
            ShipHandle ship, long frameVersion, WorldPoint impact, WorldPoint origin,
            Optional<WorldVector> incoming,
            int energy, int attackerFrequencyDeciGhz, DamageKind kind, DamageIngress ingress,
            int blastRadiusCells, int maxTravelCells, String causeRef, long sequence) {
        this(ship, frameVersion, impact, origin, incoming, energy, attackerFrequencyDeciGhz,
                kind, ingress, blastRadiusCells, maxTravelCells, causeRef, sequence,
                Optional.empty(), Optional.empty());
    }
}
