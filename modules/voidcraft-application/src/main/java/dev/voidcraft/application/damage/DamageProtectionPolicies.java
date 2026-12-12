package dev.voidcraft.application.damage;

import dev.voidcraft.domain.match.MatchSides;
import dev.voidcraft.domain.match.SideId;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.damage.ProtectionVerdict;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.Objects;
import java.util.Optional;

/** Production protection composition while no authoritative claim provider is registered. */
public final class DamageProtectionPolicies {

    public static final String UNCONFIGURED_REASON = "PROTECTION_UNCONFIGURED";
    public static final String UNKNOWN_ATTACKER_REASON = "ATTACKER_UNKNOWN";
    public static final String UNKNOWN_CLAIM_REASON = "CLAIM_UNKNOWN";
    public static final String CLAIM_DENIED_REASON = "CLAIM_DENIED";
    /** A match ship hit by a ship or crew member of her own side (Issue #314, ADR-0123 D4). */
    public static final String FRIENDLY_FIRE_REASON = "FRIENDLY_FIRE";
    /** A match ship hit by something no match side owns: a ship outside the match, or nobody's crew. */
    public static final String NOT_IN_MATCH_REASON = "NOT_IN_MATCH";
    /** A collision whose source names no other body, or names the damaged ship itself (Issue #670). */
    public static final String COLLISION_SOURCE_INVALID_REASON = "COLLISION_SOURCE_INVALID";
    /** A protected ship struck by another ship that drove the contact while she did not (Issue #670). */
    public static final String COLLISION_NOT_RESPONSIBLE_REASON = "COLLISION_NOT_RESPONSIBLE";
    /** A match ship rammed while the server has switched ramming damage off in matches (Issue #670). */
    public static final String COLLISION_RAMMING_OFF_REASON = "COLLISION_RAMMING_OFF";

    /** Who owns a ship, for the collision policy's "same owner" rule (Issue #670, ADR-0178). */
    @FunctionalInterface
    public interface ShipOwners {
        /** Nobody owns any ship. */
        ShipOwners NONE = ship -> Optional.empty();

        /**
         * @param ship a ship
         * @return her survival owner's identity, if she has one
         */
        Optional<java.util.UUID> ownerOf(dev.voidcraft.model.ship.ShipKey ship);
    }

    /** Which ships' tractor beams hold a ship, for the collision policy's tow rule (Issue #670, ADR-0178). */
    @FunctionalInterface
    public interface ShipTugs {
        /** No ship is held by anybody. */
        ShipTugs NONE = ship -> java.util.Set.of();

        /**
         * @param ship a ship
         * @return every other ship whose beam holds her
         */
        java.util.Set<dev.voidcraft.model.ship.ShipKey> tugsOf(dev.voidcraft.model.ship.ShipKey ship);
    }

    private DamageProtectionPolicies() {
    }

    /** Fails closed until a server-authoritative claim/protection adapter replaces this policy. */
    public static ProtectionPolicy productionDefault() {
        return ProtectionPolicy.denyAll(UNCONFIGURED_REASON);
    }

    /** Evaluates current server claims, never a verdict nominated by the shot's caller. */
    public static ProtectionPolicy configured(DamageClaimRegistry claims) {
        return configured(claims, new ScopedDamageClaims());
    }

    /**
     * Evaluates the server's claim file and, for a ship the file does not claim, any claim trusted
     * server state scoped to a ship it created.
     *
     * <p>The file always speaks first: a scoped claim can only answer for a ship the operator has
     * said nothing about, so it never widens who may hit an operator's ship. A scoped ship is
     * judged even while the file is missing, because the scope that created the ship is the only
     * authority that has ever existed for it.
     *
     * @param claims the operator's configured claims
     * @param scoped claims server state registered for ships it created
     * @return the policy
     */
    public static ProtectionPolicy configured(DamageClaimRegistry claims, ScopedDamageClaims scoped) {
        return configured(claims, scoped, UnclaimedShips.PROTECTED);
    }

    /**
     * As {@link #configured(DamageClaimRegistry, ScopedDamageClaims)}, with the operator's choice
     * for a ship neither the file nor any scope claims (ADR-0067 D6). A claim, where one exists,
     * always decides; {@link UnclaimedShips#OPEN} changes only the answer for a ship nobody claims,
     * from a refusal to "any attributed attacker may hit it".
     *
     * @param claims the operator's configured claims
     * @param scoped claims server state registered for ships it created
     * @param unclaimed what an unclaimed ship answers
     * @return the policy
     */
    public static ProtectionPolicy configured(
            DamageClaimRegistry claims, ScopedDamageClaims scoped, UnclaimedShips unclaimed) {
        return configured(claims, scoped, unclaimed, MatchSides.NONE);
    }

    /**
     * As {@link #configured(DamageClaimRegistry, ScopedDamageClaims, UnclaimedShips)}, with a match's sides as the
     * claim on every ship a match owns (Issue #314, ADR-0120 D5, ADR-0123 D4).
     *
     * <p>The operator's file still speaks first. For a match ship it does not name, the side decides, before any
     * scoped claim and whatever {@code unclaimed} says: a hit whose source ship is on the other side, or, with no
     * source ship, whose actor crews a ship of the other side, is allowed; one from her own side is refused as
     * {@link #FRIENDLY_FIRE_REASON}; one from a ship no match owns, or from an actor who crews no match ship, is
     * refused as {@link #NOT_IN_MATCH_REASON}. The source ship is the shooter when the hit names one, because a
     * station seat and a server seat both act for the ship they sit on.
     *
     * @param claims the operator's configured claims
     * @param scoped claims server state registered for ships it created
     * @param unclaimed what an unclaimed ship answers
     * @param sides the side of every match ship and the crew of each
     * @return the policy
     */
    public static ProtectionPolicy configured(
            DamageClaimRegistry claims, ScopedDamageClaims scoped, UnclaimedShips unclaimed, MatchSides sides) {
        return configured(claims, scoped, unclaimed, sides, () -> ShipOwners.NONE, true);
    }

    /**
     * As {@link #configured(DamageClaimRegistry, ScopedDamageClaims, UnclaimedShips, MatchSides)}, with the collision
     * policy of Issue #670 (ADR-0178) deciding contact damage; see {@link #contact}.
     *
     * @param claims the operator's configured claims
     * @param scoped claims server state registered for ships it created
     * @param unclaimed what an unclaimed ship answers
     * @param sides the side of every match ship and the crew of each
     * @param owners who owns each ship, read at each decision
     * @param matchRamming whether a ram between opposing match ships damages them
     * @return the policy
     */
    public static ProtectionPolicy configured(DamageClaimRegistry claims, ScopedDamageClaims scoped,
            UnclaimedShips unclaimed, MatchSides sides, java.util.function.Supplier<ShipOwners> owners,
            boolean matchRamming) {
        return configured(claims, scoped, unclaimed, sides, owners, () -> ShipTugs.NONE, matchRamming);
    }

    /**
     * As above, with the tractor beams holding each ship: a held ship's own motion is her tug's (ADR-0178 D5).
     *
     * @param claims the operator's configured claims
     * @param scoped claims server state registered for ships it created
     * @param unclaimed what an unclaimed ship answers
     * @param sides the side of every match ship and the crew of each
     * @param owners who owns each ship, read at each decision
     * @param tugs which ships hold each ship with a tractor beam, read at each decision
     * @param matchRamming whether a ram between opposing match ships damages them
     * @return the policy
     */
    public static ProtectionPolicy configured(DamageClaimRegistry claims, ScopedDamageClaims scoped,
            UnclaimedShips unclaimed, MatchSides sides, java.util.function.Supplier<ShipOwners> owners,
            java.util.function.Supplier<ShipTugs> tugs, boolean matchRamming) {
        Objects.requireNonNull(owners, "owners");
        Objects.requireNonNull(tugs, "tugs");
        Objects.requireNonNull(claims, "claims");
        Objects.requireNonNull(scoped, "scoped");
        Objects.requireNonNull(unclaimed, "unclaimed");
        Objects.requireNonNull(sides, "sides");
        return new ProtectionPolicy() {
            @Override
            public ProtectionVerdict evaluate(DamageHit hit) {
                var snapshot = claims.snapshot();
                var claim = snapshot.configured() ? snapshot.claims().get(hit.ship().ship()) : null;
                if (claim == null) {
                    Optional<SideId> victimSide = sides.sideOf(hit.ship().ship());
                    if (victimSide.isPresent()) {
                        return bySide(victimSide.orElseThrow(), hit.provenance(), sides);
                    }
                    claim = scoped.claimOf(hit.ship().ship()).orElse(null);
                    if (claim == null && !snapshot.configured() && unclaimed == UnclaimedShips.PROTECTED) {
                        return ProtectionVerdict.deny(UNCONFIGURED_REASON);
                    }
                }
                if (hit.provenance().isEmpty()) {
                    return ProtectionVerdict.deny(UNKNOWN_ATTACKER_REASON);
                }
                if (claim == null) {
                    return unclaimed == UnclaimedShips.OPEN
                            ? ProtectionVerdict.ALLOW
                            : ProtectionVerdict.deny(UNKNOWN_CLAIM_REASON);
                }
                return claim.entitles(hit.provenance().orElseThrow().actor())
                        ? ProtectionVerdict.ALLOW
                        : ProtectionVerdict.deny(CLAIM_DENIED_REASON);
            }

            @Override
            public ProtectionVerdict evaluateContact(ShipHandle target, DamageProvenance provenance) {
                return contact(target, provenance, claims, scoped, unclaimed, sides, owners.get(), tugs.get(),
                        matchRamming);
            }
        };
    }

    /**
     * The collision policy (Issue #670, ADR-0178), decided only from server state: the witnessed other body, the
     * measured responsibility, claims, match sides and owners.
     *
     * <ol>
     * <li>No other body, or the damaged ship herself: refused ({@link #COLLISION_SOURCE_INVALID_REASON}).</li>
     * <li>Terrain: allowed. A ship is always responsible for flying into the ground, unless another ship's tractor
     * beam holds her: then her tug's side decides in a match, and outside one she is judged as not responsible.</li>
     * <li>A match ship: the other must be a match ship ({@link #NOT_IN_MATCH_REASON}), ramming must be on
     * ({@link #COLLISION_RAMMING_OFF_REASON}), and of the other side ({@link #FRIENDLY_FIRE_REASON}).</li>
     * <li>A ship outside the match struck by a match ship: refused ({@link #NOT_IN_MATCH_REASON}).</li>
     * <li>The damaged ship drove the contact (alone or head-on) and no other ship's beam holds her: allowed. Her own
     * ram crushes her; a towed ship's motion is her tug's.</li>
     * <li>Both ships have the same survival owner: allowed.</li>
     * <li>The damaged ship is protected (claimed by the file or a scope, owned, or unclaimed while unclaimed ships
     * are protected) and did not drive the contact: refused ({@link #COLLISION_NOT_RESPONSIBLE_REASON}). An
     * unmeasured responsibility counts as "did not drive it", so the policy fails closed.</li>
     * <li>Otherwise allowed.</li>
     * </ol>
     */
    static ProtectionVerdict contact(ShipHandle target, DamageProvenance provenance, DamageClaimRegistry claims,
            ScopedDamageClaims scoped, UnclaimedShips unclaimed, MatchSides sides, ShipOwners owners,
            ShipTugs tugs, boolean matchRamming) {
        Objects.requireNonNull(target, "target");
        var source = provenance.contact();
        if (source.isEmpty() || source.orElseThrow().otherShip().map(ShipHandle::ship)
                .filter(target.ship()::equals).isPresent()) {
            return ProtectionVerdict.deny(COLLISION_SOURCE_INVALID_REASON);
        }
        var contact = source.orElseThrow();
        Optional<java.util.UUID> owner = owners.ownerOf(target.ship());
        // ADR-0178 D5: a ship held by another ship's beam is moved by her tug. Her own motion is the tug's, so she
        // is not responsible for it, unless her own owner holds her.
        var heldBy = new java.util.TreeSet<>(java.util.Comparator.comparingLong(
                dev.voidcraft.model.ship.ShipKey::value));
        heldBy.addAll(tugs.tugsOf(target.ship()));
        contact.otherShip().ifPresent(otherShip -> heldBy.remove(otherShip.ship()));
        heldBy.remove(target.ship());
        if (owner.isPresent()) {
            heldBy.removeIf(tug -> owner.equals(owners.ownerOf(tug)));
        }
        boolean towed = !heldBy.isEmpty();
        if (contact.otherShip().isEmpty()) {
            if (!towed) {
                return ProtectionVerdict.ALLOW;
            }
            var tug = heldBy.first();
            Optional<SideId> victimSide = sides.sideOf(target.ship());
            if (victimSide.isPresent()) {
                Optional<SideId> tugSide = sides.sideOf(tug);
                return tugSide.isEmpty() ? ProtectionVerdict.deny(NOT_IN_MATCH_REASON)
                        : tugSide.orElseThrow().equals(victimSide.orElseThrow())
                                ? ProtectionVerdict.deny(FRIENDLY_FIRE_REASON) : ProtectionVerdict.ALLOW;
            }
            return protectedShip(target, claims, scoped, unclaimed, owner)
                    ? ProtectionVerdict.deny(COLLISION_NOT_RESPONSIBLE_REASON) : ProtectionVerdict.ALLOW;
        }
        var other = contact.otherShip().orElseThrow().ship();
        Optional<SideId> victimSide = sides.sideOf(target.ship());
        Optional<SideId> otherSide = sides.sideOf(other);
        if (victimSide.isPresent()) {
            if (otherSide.isEmpty()) {
                return ProtectionVerdict.deny(NOT_IN_MATCH_REASON);
            }
            if (!matchRamming) {
                return ProtectionVerdict.deny(COLLISION_RAMMING_OFF_REASON);
            }
            return otherSide.orElseThrow().equals(victimSide.orElseThrow())
                    ? ProtectionVerdict.deny(FRIENDLY_FIRE_REASON)
                    : ProtectionVerdict.ALLOW;
        }
        if (otherSide.isPresent()) {
            return ProtectionVerdict.deny(NOT_IN_MATCH_REASON);
        }
        if (!towed && contact.responsibility().targetResponsible()) {
            return ProtectionVerdict.ALLOW;
        }
        if (owner.isPresent() && owner.equals(owners.ownerOf(other))) {
            return ProtectionVerdict.ALLOW;
        }
        return protectedShip(target, claims, scoped, unclaimed, owner)
                ? ProtectionVerdict.deny(COLLISION_NOT_RESPONSIBLE_REASON) : ProtectionVerdict.ALLOW;
    }

    private static boolean protectedShip(ShipHandle target, DamageClaimRegistry claims, ScopedDamageClaims scoped,
            UnclaimedShips unclaimed, Optional<java.util.UUID> owner) {
        var snapshot = claims.snapshot();
        return (snapshot.configured() && snapshot.claims().containsKey(target.ship()))
                || scoped.claimOf(target.ship()).isPresent()
                || owner.isPresent()
                || unclaimed == UnclaimedShips.PROTECTED;
    }

    /** A match ship's claim: her side decides who may hit her. */
    private static ProtectionVerdict bySide(SideId victim, Optional<DamageProvenance> provenance, MatchSides sides) {
        if (provenance.isEmpty()) {
            return ProtectionVerdict.deny(UNKNOWN_ATTACKER_REASON);
        }
        DamageProvenance shooter = provenance.orElseThrow();
        Optional<SideId> attacker = shooter.sourceShip().isPresent()
                ? sides.sideOf(shooter.sourceShip().orElseThrow())
                : sides.sideOfCrew(shooter.actor());
        if (attacker.isEmpty()) {
            return ProtectionVerdict.deny(NOT_IN_MATCH_REASON);
        }
        return attacker.orElseThrow().equals(victim)
                ? ProtectionVerdict.deny(FRIENDLY_FIRE_REASON)
                : ProtectionVerdict.ALLOW;
    }
}
