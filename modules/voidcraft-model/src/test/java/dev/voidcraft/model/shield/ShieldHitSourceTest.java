package dev.voidcraft.model.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.weapon.WeaponKind;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The source is a wire format: its order and ids are pinned, and an id a reader does not know is OTHER. */
class ShieldHitSourceTest {

    @Test
    void theOrderAndTheWireIdsArePinned() {
        assertEquals(List.of(ShieldHitSource.OTHER, ShieldHitSource.BEAM, ShieldHitSource.PHASER,
                ShieldHitSource.SPINAL, ShieldHitSource.TORPEDO, ShieldHitSource.MISSILE, ShieldHitSource.NULLSTAR,
                ShieldHitSource.FLAK, ShieldHitSource.COLLISION), List.of(ShieldHitSource.values()));
        for (ShieldHitSource source : ShieldHitSource.values()) {
            assertEquals(source.ordinal(), source.wireId(), source.name());
            assertEquals(source, ShieldHitSource.fromWireId(source.wireId()));
        }
    }

    @Test
    void anIdThisBuildDoesNotKnowIsOther() {
        assertEquals(ShieldHitSource.OTHER, ShieldHitSource.fromWireId(9));
        assertEquals(ShieldHitSource.OTHER, ShieldHitSource.fromWireId(200));
        assertEquals(ShieldHitSource.OTHER, ShieldHitSource.fromWireId(-1));
        // A signed byte read off the wire names the same source as its unsigned value.
        assertEquals(ShieldHitSource.FLAK, ShieldHitSource.fromWireId((byte) 7));
    }

    @Test
    void everyWeaponAndMunitionNamesItsOwnSource() {
        assertEquals(ShieldHitSource.BEAM, ShieldHitSource.of(WeaponKind.BEAM));
        assertEquals(ShieldHitSource.SPINAL, ShieldHitSource.of(WeaponKind.SPINAL));
        assertEquals(ShieldHitSource.PHASER, ShieldHitSource.of(WeaponKind.PHASER_ARRAY));
        assertEquals(ShieldHitSource.NULLSTAR, ShieldHitSource.of(WeaponKind.NULLSTAR));
        assertEquals(ShieldHitSource.FLAK, ShieldHitSource.of(WeaponKind.FLAK));
        assertEquals(ShieldHitSource.TORPEDO, ShieldHitSource.of(MunitionKind.TORPEDO));
        assertEquals(ShieldHitSource.MISSILE, ShieldHitSource.of(MunitionKind.MISSILE));
        assertEquals(ShieldHitSource.NULLSTAR, ShieldHitSource.of(MunitionKind.NULLSTAR));
        assertEquals(ShieldHitSource.FLAK, ShieldHitSource.of(MunitionKind.FLAK));
    }

    @Test
    void aBubbleSpecWithoutASourceIsOtherAtItsIntensity() {
        ShieldBubbleSpec spec = new ShieldBubbleSpec(ShieldBubbleSpec.Kind.IMPACT, ShieldRegion.FORWARD,
                ModelPoint.ORIGIN, 0.1, 0.3, 0.7, 0.5, 0.4, 0xFFFFFFFF, 0xFF00FFFF);
        assertEquals(ShieldHitSource.OTHER, spec.source());
        assertEquals(0.7, spec.energy());
    }

    @Test
    void aBubbleSpecCarriesItsSourceAndEnergy() {
        ShieldBubbleSpec spec = new ShieldBubbleSpec(ShieldBubbleSpec.Kind.IMPACT, ShieldRegion.FORWARD,
                ModelPoint.ORIGIN, 0.1, 0.3, 0.7, 0.5, 0.4, 0xFFFFFFFF, 0xFF00FFFF, ShieldHitSource.TORPEDO, 0.58);
        assertEquals(ShieldHitSource.TORPEDO, spec.source());
        assertEquals(0.58, spec.energy());
        assertThrows(NullPointerException.class, () -> new ShieldBubbleSpec(ShieldBubbleSpec.Kind.IMPACT,
                ShieldRegion.FORWARD, ModelPoint.ORIGIN, 0.1, 0.3, 0.7, 0.5, 0.4, 0, 0, null, 0.5));
        for (double bad : new double[] {-0.01, 1.01, Double.NaN}) {
            assertThrows(IllegalArgumentException.class, () -> new ShieldBubbleSpec(ShieldBubbleSpec.Kind.IMPACT,
                    ShieldRegion.FORWARD, ModelPoint.ORIGIN, 0.1, 0.3, 0.7, 0.5, 0.4, 0, 0, ShieldHitSource.BEAM, bad));
        }
    }
}
