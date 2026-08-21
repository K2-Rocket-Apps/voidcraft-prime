package dev.voidcraft.application.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class DamageProtectionPoliciesTest {

    @Test
    void productionDefaultFailsClosedUntilAnAuthoritativeProviderIsComposed() {
        var verdict = DamageProtectionPolicies.productionDefault().evaluate(new DamageHit(
                new ShipHandle(new ShipKey(1L), ShipEpoch.INITIAL),
                1L,
                new WorldPoint(0.5, 0.5, 0.5),
                Optional.empty(),
                1,
                0,
                1000,
                DamageKind.RAY,
                0,
                1,
                "test:bootstrap-protection",
                1L));

        assertFalse(verdict.allowed());
        assertEquals(DamageProtectionPolicies.UNCONFIGURED_REASON, verdict.reason());
    }
}
