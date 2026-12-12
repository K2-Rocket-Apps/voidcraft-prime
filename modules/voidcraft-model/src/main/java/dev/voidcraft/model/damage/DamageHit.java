package dev.voidcraft.model.damage;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Server-authored hit input. It names no cells and no component outcomes.
 *
 * <p>A client that submitted this record would still be refused at the command gate. The shape
 * itself cannot carry a spoofed block list: the only spatial facts are a world impact, an
 * optional incoming vector, and an optional blast radius.
 *
 * @param ship the incarnation the hit is aimed at
 * @param frameVersion the P1-bound frame this resolution must use
 * @param impact world-space impact
 * @param incoming world-space incoming vector; empty is a point hit on the impact cell
 * @param energy incoming damage energy, at least zero
 * @param shieldAbsorbCap Issue #21 stand-in: maximum this region may absorb
 * @param bypassPermille Issue #22 stand-in: thousandths that skip the shield, 0..1000
 * @param kind ray or blast
 * @param blastRadiusCells integer Euclidean radius; must be zero for a ray
 * @param maxTravelCells ray range; zero for a blast
 * @param causeRef compact provenance, 1..256 characters
 * @param sequence per-ship strictly increasing hit sequence
 * @param provenance the authoritative attacker, when one is known
 * @param fieldAbsorbCap the most a hull field takes after the shield (ADR-0148): a polarized hull
 *     section's charge or a breach field's integrity, planned before the walk
 * @param bodies living bodies on a ray's walk, sampled when the hit resolved (ADR-0149); each body's entry is its
 *     distance along the walk as a share of {@code maxTravelCells}. Always empty for a blast.
 * @param blastShell the one band of a blast's ball this hit samples; empty is the whole ball
 */
public record DamageHit(
        ShipHandle ship,
        long frameVersion,
        WorldPoint impact,
        Optional<WorldVector> incoming,
        int energy,
        int shieldAbsorbCap,
        int bypassPermille,
        DamageKind kind,
        int blastRadiusCells,
        int maxTravelCells,
        String causeRef,
        long sequence,
        Optional<DamageProvenance> provenance,
        int fieldAbsorbCap,
        List<BodyInterception.Body> bodies,
        Optional<BlastShell> blastShell) {

    public DamageHit {
        if (kind == DamageKind.CONTACT) {
            throw new IllegalArgumentException("CONTACT requires the server contact-plan ingress");
        }
        bodies = List.copyOf(Objects.requireNonNull(bodies, "bodies"));
        if (Objects.requireNonNull(kind, "kind").enumeratesVolume() && !bodies.isEmpty()) {
            throw new IllegalArgumentException("a blast carries no bodies on a walk");
        }
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(impact, "impact");
        Objects.requireNonNull(incoming, "incoming");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(causeRef, "causeRef");
        Objects.requireNonNull(provenance, "provenance");
        if (provenance.flatMap(DamageProvenance::contact).isPresent() && kind != DamageKind.SECONDARY_BLAST) {
            throw new IllegalArgumentException("only a secondary hit can carry collision provenance");
        }
        if (frameVersion <= 0L) {
            throw new IllegalArgumentException("frame version must be positive, got " + frameVersion);
        }
        if (energy < 0 || energy > MaterialProfile.MAX_ENERGY) {
            throw new IllegalArgumentException(
                    "energy must be 0.." + MaterialProfile.MAX_ENERGY + ", got " + energy);
        }
        if (shieldAbsorbCap < 0) {
            throw new IllegalArgumentException(
                    "shield absorb cap must not be negative, got " + shieldAbsorbCap);
        }
        if (bypassPermille < 0 || bypassPermille > 1000) {
            throw new IllegalArgumentException(
                    "bypass permille must be 0..1000, got " + bypassPermille);
        }
        if (blastRadiusCells < 0) {
            throw new IllegalArgumentException(
                    "blast radius must not be negative, got " + blastRadiusCells);
        }
        if (!kind.enumeratesVolume() && blastRadiusCells != 0) {
            // A ray with a radius is a malformed projectile, not a field this stage may ignore:
            // silently dropping it would let a caller believe a volume was enumerated.
            throw new IllegalArgumentException(
                    "a ray must carry radius 0, got " + blastRadiusCells);
        }
        if (kind.enumeratesVolume() && maxTravelCells != 0) {
            throw new IllegalArgumentException("a blast does not carry a ray travel range");
        }
        if (!kind.enumeratesVolume()
                && (maxTravelCells < 1 || maxTravelCells > DamageConfig.SCAN_CEILING)) {
            throw new IllegalArgumentException(
                    "ray travel range must be 1.." + DamageConfig.SCAN_CEILING);
        }
        if (causeRef.isBlank() || causeRef.length() > 256) {
            throw new IllegalArgumentException("cause reference must contain 1..256 characters");
        }
        if (sequence <= 0L) {
            throw new IllegalArgumentException("hit sequence must be positive, got " + sequence);
        }
        if (fieldAbsorbCap < 0) {
            throw new IllegalArgumentException("field absorb cap must not be negative, got " + fieldAbsorbCap);
        }
        Objects.requireNonNull(blastShell, "blastShell");
        if (blastShell.isPresent() && (!kind.enumeratesVolume()
                || !blastShell.orElseThrow().fitsRadius(blastRadiusCells))) {
            throw new IllegalArgumentException("a blast shell must belong to a blast and lie inside its radius");
        }
    }

    /** A hit over the whole of its blast's ball: every hit before blast shells. */
    public DamageHit(
            ShipHandle ship, long frameVersion, WorldPoint impact, Optional<WorldVector> incoming,
            int energy, int shieldAbsorbCap, int bypassPermille, DamageKind kind,
            int blastRadiusCells, int maxTravelCells, String causeRef, long sequence,
            Optional<DamageProvenance> provenance, int fieldAbsorbCap, List<BodyInterception.Body> bodies) {
        this(ship, frameVersion, impact, incoming, energy, shieldAbsorbCap, bypassPermille, kind,
                blastRadiusCells, maxTravelCells, causeRef, sequence, provenance, fieldAbsorbCap, bodies,
                Optional.empty());
    }

    /**
     * A hit that meets no hull field: the shape every hit had before ADR-0148.
     *
     * @param ship the incarnation the hit is aimed at
     * @param frameVersion the P1-bound frame this resolution must use
     * @param impact world-space impact
     * @param incoming world-space incoming vector
     * @param energy incoming damage energy
     * @param shieldAbsorbCap maximum the shield region may absorb
     * @param bypassPermille thousandths that skip the shield
     * @param kind ray or blast
     * @param blastRadiusCells integer Euclidean radius
     * @param maxTravelCells ray range
     * @param causeRef compact provenance
     * @param sequence per-ship strictly increasing hit sequence
     * @param provenance the authoritative attacker
     */
    /** A hit with no bodies on its walk: every hit before ADR-0149. */
    public DamageHit(
            ShipHandle ship, long frameVersion, WorldPoint impact, Optional<WorldVector> incoming,
            int energy, int shieldAbsorbCap, int bypassPermille, DamageKind kind,
            int blastRadiusCells, int maxTravelCells, String causeRef, long sequence,
            Optional<DamageProvenance> provenance, int fieldAbsorbCap) {
        this(ship, frameVersion, impact, incoming, energy, shieldAbsorbCap, bypassPermille,
                kind, blastRadiusCells, maxTravelCells, causeRef, sequence, provenance, fieldAbsorbCap, List.of());
    }

    public DamageHit(
            ShipHandle ship, long frameVersion, WorldPoint impact, Optional<WorldVector> incoming,
            int energy, int shieldAbsorbCap, int bypassPermille, DamageKind kind,
            int blastRadiusCells, int maxTravelCells, String causeRef, long sequence,
            Optional<DamageProvenance> provenance) {
        this(ship, frameVersion, impact, incoming, energy, shieldAbsorbCap, bypassPermille,
                kind, blastRadiusCells, maxTravelCells, causeRef, sequence, provenance, 0);
    }

    /** Earlier fixture shape has no authoritative attacker and remains unknown to production. */
    public DamageHit(
            ShipHandle ship, long frameVersion, WorldPoint impact, Optional<WorldVector> incoming,
            int energy, int shieldAbsorbCap, int bypassPermille, DamageKind kind,
            int blastRadiusCells, int maxTravelCells, String causeRef, long sequence) {
        this(ship, frameVersion, impact, incoming, energy, shieldAbsorbCap, bypassPermille,
                kind, blastRadiusCells, maxTravelCells, causeRef, sequence, Optional.empty());
    }

    /** Schema-1 constructor: preserves the old scan-limited, effectively unbounded ray. */
    public DamageHit(
            ShipHandle ship,
            long frameVersion,
            WorldPoint impact,
            Optional<WorldVector> incoming,
            int energy,
            int shieldAbsorbCap,
            int bypassPermille,
            DamageKind kind,
            int blastRadiusCells,
            String causeRef,
            long sequence) {
        this(
                ship,
                frameVersion,
                impact,
                incoming,
                energy,
                shieldAbsorbCap,
                bypassPermille,
                kind,
                blastRadiusCells,
                kind.enumeratesVolume() ? 0 : DamageConfig.SCAN_CEILING,
                causeRef,
                sequence,
                Optional.empty());
    }
}
