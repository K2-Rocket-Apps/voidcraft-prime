package dev.voidcraft.application.transporter;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.damage.DamageClaim;
import dev.voidcraft.application.damage.DamageClaimRegistry;
import dev.voidcraft.application.damage.UnclaimedShips;
import dev.voidcraft.domain.match.MatchSides;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0152 D7: who is friendly for a transport. */
class ClaimTransportAffiliationTest {

    private static final ShipKey A = new ShipKey(1);
    private static final ShipKey B = new ShipKey(2);
    private static final ShipKey C = new ShipKey(3);

    @Test
    @DisplayName("unclaimed ships: everyone under open, nobody under protected; a ship is always her own friend")
    void unclaimed() {
        DamageClaimRegistry none = new DamageClaimRegistry();
        assertTrue(new ClaimTransportAffiliation(MatchSides.NONE, () -> none, UnclaimedShips.OPEN).friendly(A, B));
        assertFalse(new ClaimTransportAffiliation(MatchSides.NONE, () -> none, UnclaimedShips.PROTECTED)
                .friendly(A, B));
        assertTrue(new ClaimTransportAffiliation(MatchSides.NONE, () -> none, UnclaimedShips.PROTECTED)
                .friendly(A, A));
    }

    @Test
    @DisplayName("claimed ships: friendly when the other's owner is her owner or ally; a claimed and an unclaimed not")
    void claimed() {
        ActorKey alice = new ActorKey(10);
        ActorKey bob = new ActorKey(11);
        ActorKey eve = new ActorKey(12);
        DamageClaimRegistry claims = new DamageClaimRegistry();
        claims.replace(Map.of(A, new DamageClaim(alice, Set.of(bob)), B, new DamageClaim(bob, Set.of()),
                C, new DamageClaim(eve, Set.of())));
        ClaimTransportAffiliation rule = new ClaimTransportAffiliation(MatchSides.NONE, () -> claims,
                UnclaimedShips.OPEN);
        assertTrue(rule.friendly(A, B), "B's owner is A's ally");
        assertFalse(rule.friendly(A, C));
        assertFalse(rule.friendly(A, new ShipKey(99)), "an unclaimed ship is not a claimed one's friend");
    }
}
