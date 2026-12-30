package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.TacticalWeaponClass;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.weapon.WeaponKind;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TacticalMountBandTest {
    private static List<Optional<WeaponKind>> mounts(ScanTier tier, CommandDomain... grants) {
        var hull = SensorFixtures.truth();
        var builder = ShipTruth.of(hull.ship(), hull.position(), hull.velocity(), hull.sizeMetres());
        for (var kind : WeaponKind.values()) {
            builder.mountClass(1, 12, Optional.of(kind));
            builder.vector(KnowledgeField.WEAPON_MOUNT_CELLS, kind.ordinal(), 2, 3);
        }
        return TruthReduction.reduce(builder.build(), SensorFixtures.estimate(), SensorFixtures.geometry(), tier,
                Set.of(grants)).stream().filter(field -> field.field() == KnowledgeField.WEAPON_CLASS)
                .map(field -> TacticalWeaponClass.family(field.value())).toList();
    }

    @Test
    void tacticalClassAndCellKeepTheSameOrderUnderTheFourClassCap() {
        assertEquals(List.of(Optional.of(WeaponKind.BEAM), Optional.of(WeaponKind.SPINAL),
                Optional.of(WeaponKind.PHASER_ARRAY), Optional.of(WeaponKind.NULLSTAR)),
                mounts(ScanTier.DEEP, CommandDomain.WEAPONS));
        for (var kind : WeaponKind.values()) {
            assertEquals(Optional.of(kind), TacticalWeaponClass.family(TacticalWeaponClass.band(kind)));
        }
    }

    @Test
    void coarseAndUnrelatedReadingsCannotNameAMountFamily() {
        assertTrue(mounts(ScanTier.BETTER, CommandDomain.WEAPONS).stream().allMatch(Optional::isEmpty));
        assertTrue(mounts(ScanTier.DEEP, CommandDomain.SENSORS).stream().allMatch(Optional::isEmpty));
        assertTrue(mounts(ScanTier.DEEP, CommandDomain.COMMAND).stream().allMatch(Optional::isEmpty));
        assertTrue(mounts(ScanTier.DEEP, CommandDomain.SENSORS, CommandDomain.WEAPONS)
                .stream().allMatch(Optional::isEmpty));
        assertTrue(TacticalWeaponClass.family(new DisclosedValue.Bucket(1, 16)).isEmpty());
    }
}
