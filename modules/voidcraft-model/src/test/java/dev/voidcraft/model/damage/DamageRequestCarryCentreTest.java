package dev.voidcraft.model.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.shield.ShieldHitSource;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * ADR-0108 Amendment 2: a round that met a charged face may carry where its path meets the hull behind it, which the
 * damage engine uses only if that impact collapses the face. Only a round's primary blast may carry one.
 */
class DamageRequestCarryCentreTest {

    private static final ShipHandle SHIP = new ShipHandle(new ShipKey(7L), new ShipEpoch(1L));
    private static final WorldPoint HULL = new WorldPoint(99.5, 0.5, 0.5);

    private static DamageRequest torpedo() {
        return new DamageRequest(SHIP, 3L, new WorldPoint(95, 0.5, 0.5), new WorldPoint(90, 0.5, 0.5),
                Optional.empty(), 2000, 500, DamageKind.BLAST, DamageIngress.PRIMARY, 4, 0, "projectile:1", 9L,
                Optional.empty()).withShieldSource(ShieldHitSource.TORPEDO);
    }

    @Test
    void everyOlderOverloadCarriesNothing() {
        assertEquals(Optional.empty(), torpedo().carryCentre());
    }

    @Test
    void withCarryCentreChangesOnlyTheCarryCentre() {
        DamageRequest plain = torpedo();
        DamageRequest carried = plain.withCarryCentre(HULL);
        assertEquals(Optional.of(HULL), carried.carryCentre());
        assertEquals(plain.withShieldSource(ShieldHitSource.TORPEDO), carried.withoutCarryCentre());
        assertEquals(ShieldHitSource.TORPEDO, carried.withShieldSource(ShieldHitSource.TORPEDO).shieldSource());
        assertEquals(Optional.of(HULL), carried.withShieldSource(ShieldHitSource.MISSILE).carryCentre(),
                "naming the source keeps the carry centre");
        assertThrows(NullPointerException.class, () -> plain.withCarryCentre(null));
    }

    @Test
    void onlyAPrimaryWholeBallBlastMayCarryOne() {
        DamageRequest ray = new DamageRequest(SHIP, 3L, new WorldPoint(95, 0.5, 0.5), new WorldPoint(90, 0.5, 0.5),
                Optional.empty(), 250, 500, DamageKind.RAY, DamageIngress.PRIMARY, 0, 32, "weapon:test", 9L);
        assertThrows(IllegalArgumentException.class, () -> ray.withCarryCentre(HULL), "a beam carries nothing");
        DamageRequest tnt = new DamageRequest(SHIP, 3L, new WorldPoint(95, 0.5, 0.5), new WorldPoint(90, 0.5, 0.5),
                Optional.empty(), 64, 500, DamageKind.BLAST, DamageIngress.PRIMED_TNT, 4, 0, "minecraft:tnt", 9L,
                Optional.empty(), Optional.of(new WorldPoint(90, 0.5, 0.5)));
        assertThrows(IllegalArgumentException.class, () -> tnt.withCarryCentre(HULL), "nor does TNT");
        DamageRequest centred = new DamageRequest(SHIP, 3L, new WorldPoint(95, 0.5, 0.5),
                new WorldPoint(90, 0.5, 0.5), Optional.empty(), 2000, 500, DamageKind.BLAST, DamageIngress.PRIMARY, 4,
                0, "projectile:1", 9L, Optional.empty(), Optional.of(new WorldPoint(94, 0.5, 0.5)));
        assertThrows(IllegalArgumentException.class, () -> centred.withCarryCentre(HULL),
                "nor a blast that already names its own centre");
        DamageRequest banded = new DamageRequest(SHIP, 3L, new WorldPoint(95, 0.5, 0.5),
                new WorldPoint(90, 0.5, 0.5), Optional.empty(), 2000, 500, DamageKind.BLAST, DamageIngress.PRIMARY, 4,
                0, "nullstar:1", 9L, Optional.empty(), Optional.of(new WorldPoint(94, 0.5, 0.5)),
                Optional.of(new BlastShell(0, 4)));
        assertThrows(IllegalArgumentException.class, () -> banded.withCarryCentre(HULL), "nor a Nullstar band");
        assertTrue(torpedo().withCarryCentre(HULL).carryCentre().isPresent());
    }
}
