package dev.voidcraft.model.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.shield.ShieldHitSource;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** A request names what made it for presentation only; every older overload means OTHER. */
class DamageRequestShieldSourceTest {

    private static DamageRequest ray() {
        return new DamageRequest(new ShipHandle(new ShipKey(7L), new ShipEpoch(1L)), 3L,
                new WorldPoint(1, 2, 3), new WorldPoint(0, 2, 3), Optional.empty(), 250, 500,
                DamageKind.RAY, DamageIngress.PRIMARY, 0, 32, "weapon:test", 9L);
    }

    @Test
    void everyOverloadWithoutASourceMeansOther() {
        assertEquals(ShieldHitSource.OTHER, ray().shieldSource());
    }

    @Test
    void withShieldSourceChangesOnlyTheSource() {
        DamageRequest plain = ray();
        DamageRequest beam = plain.withShieldSource(ShieldHitSource.BEAM);
        assertEquals(ShieldHitSource.BEAM, beam.shieldSource());
        assertEquals(plain, beam.withShieldSource(ShieldHitSource.OTHER));
        assertThrows(NullPointerException.class, () -> plain.withShieldSource(null));
    }
}
