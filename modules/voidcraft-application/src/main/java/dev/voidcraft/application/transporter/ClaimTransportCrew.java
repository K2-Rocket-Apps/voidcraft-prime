package dev.voidcraft.application.transporter;

import dev.voidcraft.application.damage.DamageClaim;
import dev.voidcraft.application.damage.DamageClaimRegistry;
import dev.voidcraft.application.damage.UnclaimedShips;
import dev.voidcraft.domain.match.MatchSides;
import dev.voidcraft.domain.transporter.TransportCrew;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Who is a ship's crew (ADR-0152 Amendment 8), by the rules her damage claim already sets: during a match, a player
 * crewing a ship of her side; else her claim's owner and allies; an unclaimed ship is everyone's only while unclaimed
 * ships are open.
 */
public final class ClaimTransportCrew implements TransportCrew {

    private final MatchSides sides;
    private final Supplier<DamageClaimRegistry> claims;
    private final UnclaimedShips unclaimed;

    /**
     * @param sides the match sides
     * @param claims the damage claims
     * @param unclaimed whether unclaimed ships are open
     */
    public ClaimTransportCrew(MatchSides sides, Supplier<DamageClaimRegistry> claims, UnclaimedShips unclaimed) {
        this.sides = Objects.requireNonNull(sides, "sides");
        this.claims = Objects.requireNonNull(claims, "claims");
        this.unclaimed = Objects.requireNonNull(unclaimed, "unclaimed");
    }

    @Override
    public boolean crew(UUID player, ShipKey ship) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(ship, "ship");
        ActorKey actor = ActorKeys.fromUuid(player);
        var side = sides.sideOf(ship);
        if (side.isPresent()) {
            Optional<ShipKey> crewed = sides.crewShipOf(actor);
            return crewed.isPresent() && side.equals(sides.sideOf(crewed.get()));
        }
        Optional<DamageClaim> claim = claims.get().claimOf(ship);
        return claim.isPresent() ? claim.get().entitles(actor) : unclaimed == UnclaimedShips.OPEN;
    }

    @Override
    public boolean namedCrew(UUID player, ShipKey ship) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(ship, "ship");
        return (sides.sideOf(ship).isPresent() || claims.get().claimOf(ship).isPresent()) && crew(player, ship);
    }
}
