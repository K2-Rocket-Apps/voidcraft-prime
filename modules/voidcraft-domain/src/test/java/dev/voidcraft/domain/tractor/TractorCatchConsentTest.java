package dev.voidcraft.domain.tractor;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Owner's question 5: v1 auto catch takes only a crew's own ships. */
class TractorCatchConsentTest {

    private static final UUID ANN = new UUID(0, 1);
    private static final UUID BOB = new UUID(0, 2);
    private static final UUID CAL = new UUID(0, 3);
    private static final ShipKey ANNS = new ShipKey(1);
    private static final ShipKey ANNS_SHUTTLE = new ShipKey(2);
    private static final ShipKey BOBS = new ShipKey(3);
    private static final ShipKey CALS = new ShipKey(4);
    private static final ShipKey SCENARIO_A = new ShipKey(5);
    private static final ShipKey SCENARIO_B = new ShipKey(6);

    @Test
    void onlyOwnShipsAreCaught() {
        Map<ShipKey, UUID> owners = Map.of(ANNS, ANN, ANNS_SHUTTLE, ANN, BOBS, BOB, CALS, CAL);
        // Bob crews Ann's ship; Cal is nobody's crew.
        Map<ShipKey, Set<UUID>> crews = Map.of(ANNS, Set.of(BOB));
        TractorCatchConsent consent = TractorCatchConsent.ofOwners(ship -> Optional.ofNullable(owners.get(ship)),
                (ship, player) -> crews.getOrDefault(ship, Set.of()).contains(player));
        assertTrue(consent.allowed(ANNS, ANNS_SHUTTLE), "the same owner");
        assertTrue(consent.allowed(ANNS, BOBS), "the target's owner crews the source");
        assertTrue(consent.allowed(BOBS, ANNS), "the source's owner crews the target");
        assertFalse(consent.allowed(ANNS, CALS), "a stranger's ship");
        assertFalse(consent.allowed(CALS, ANNS));
        assertTrue(consent.allowed(SCENARIO_A, SCENARIO_B), "two server-built ships nobody owns");
        assertFalse(consent.allowed(SCENARIO_A, ANNS), "a server ship never takes a player's");
        assertFalse(consent.allowed(ANNS, SCENARIO_A), "nor a player's a server ship");
        assertFalse(consent.allowed(ANNS, ANNS), "never herself");
        assertFalse(TractorCatchConsent.NONE.allowed(SCENARIO_A, SCENARIO_B));
    }
}
