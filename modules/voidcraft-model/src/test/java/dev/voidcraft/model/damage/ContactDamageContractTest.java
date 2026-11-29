package dev.voidcraft.model.damage;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ContactDamageContractTest {
    private static final ShipHandle SHIP = new ShipHandle(new ShipKey(663), ShipEpoch.INITIAL);

    @Test
    void contactIsNeitherGeometryAndMayProposeAReactiveSecondary() {
        assertFalse(DamageKind.CONTACT.enumeratesVolume());
        assertTrue(DamageKind.CONTACT.mayProposeSecondary());
        assertFalse(DamageKind.SECONDARY_BLAST.mayProposeSecondary());
    }

    @Test
    void weaponIngressRefusesContactByName() {
        var request = assertThrows(IllegalArgumentException.class, () -> new DamageRequest(SHIP, 1,
                WorldPoint.ORIGIN, WorldPoint.ORIGIN, Optional.empty(), 10, 10, DamageKind.CONTACT,
                DamageIngress.PRIMARY, 0, 1, "collision:ce-1-1:1", 1));
        assertTrue(request.getMessage().contains("CONTACT"));
        var hit = assertThrows(IllegalArgumentException.class, () -> new DamageHit(SHIP, 1,
                WorldPoint.ORIGIN, Optional.empty(), 10, 0, 0, DamageKind.CONTACT, 0, 1, "collision:ce-1-1:1", 1));
        assertTrue(hit.getMessage().contains("CONTACT"));
    }

    @Test
    void aContactPlanCannotWearAWeaponPlanSchema() {
        var account = new EnergyAccount(5, 0, 0, 5, 0, 5, 0, 0);
        var split = new SplitObservation(PartitionVerdict.CONNECTED, 0, 1);
        assertThrows(IllegalArgumentException.class, () -> new DamagePlan(2, SHIP, 1, 1, DamageKind.CONTACT,
                "collision:ce-1-1:1", List.of(), List.of(), List.of(), List.of(), account, split,
                List.of(), List.of(), false));
    }
}
