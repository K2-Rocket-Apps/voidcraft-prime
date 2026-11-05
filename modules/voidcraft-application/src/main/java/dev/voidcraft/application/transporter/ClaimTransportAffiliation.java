package dev.voidcraft.application.transporter;

import dev.voidcraft.application.damage.DamageClaim;
import dev.voidcraft.application.damage.DamageClaimRegistry;
import dev.voidcraft.application.damage.UnclaimedShips;
import dev.voidcraft.domain.match.MatchSides;
import dev.voidcraft.domain.transporter.TransportAffiliation;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * ADR-0152 D7's one affiliation rule. A ship on a match side is friendly to her own side alone. Outside a match, a ship
 * a server damage claim names is friendly to a ship whose claim owner is her owner or one of her allies; a ship no
 * claim names is friendly to everyone under {@code -Dvoidcraft.damage.unclaimed=open} (the default) and to nobody
 * under {@code protected}.
 */
public final class ClaimTransportAffiliation implements TransportAffiliation {

    private final MatchSides sides;
    private final Supplier<DamageClaimRegistry> claims;
    private final UnclaimedShips unclaimed;

    /**
     * @param sides the match sides, empty outside a match
     * @param claims the server's damage claims, read each time
     * @param unclaimed the operator's setting for a ship no claim names
     */
    public ClaimTransportAffiliation(MatchSides sides, Supplier<DamageClaimRegistry> claims, UnclaimedShips unclaimed) {
        this.sides = Objects.requireNonNull(sides, "sides");
        this.claims = Objects.requireNonNull(claims, "claims");
        this.unclaimed = Objects.requireNonNull(unclaimed, "unclaimed");
    }

    @Override
    public boolean friendly(ShipKey from, ShipKey to) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (from.equals(to)) {
            return true;
        }
        var fromSide = sides.sideOf(from);
        var toSide = sides.sideOf(to);
        if (fromSide.isPresent() || toSide.isPresent()) {
            return fromSide.isPresent() && fromSide.equals(toSide);
        }
        DamageClaimRegistry registry = claims.get();
        Optional<DamageClaim> fromClaim = registry.claimOf(from);
        Optional<DamageClaim> toClaim = registry.claimOf(to);
        if (fromClaim.isEmpty() || toClaim.isEmpty()) {
            return fromClaim.isEmpty() && toClaim.isEmpty() && unclaimed == UnclaimedShips.OPEN;
        }
        return fromClaim.orElseThrow().entitles(toClaim.orElseThrow().owner());
    }
}
