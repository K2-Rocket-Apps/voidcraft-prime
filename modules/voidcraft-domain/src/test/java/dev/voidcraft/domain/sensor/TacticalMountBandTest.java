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
    void tubeIsListedAfterGunsButItsMagazineIsNotAMount() {
        var hull = SensorFixtures.truth();
        var truth = ShipTruth.of(hull.ship(), hull.position(), hull.velocity(), hull.sizeMetres())
                .subsystem(11, 12, 13, false).subsystem(14, 15, 16, true)
                .vector(KnowledgeField.WEAPON_MOUNT_CELLS, 21, 22, 23).build();
        var fields = TruthReduction.reduce(truth, SensorFixtures.estimate(), SensorFixtures.geometry(),
                ScanTier.DEEP, Set.of(CommandDomain.WEAPONS));
        assertEquals(List.of(new DisclosedValue.Vector(21, 22, 23, 1), new DisclosedValue.Vector(14, 15, 16, 1)),
                fields.stream().filter(f -> f.field() == KnowledgeField.WEAPON_MOUNT_CELLS)
                        .map(BelievedField::value).toList());
        var conn = TruthReduction.reduce(truth, SensorFixtures.estimate(), SensorFixtures.geometry(),
                ScanTier.DEEP, Set.of(CommandDomain.WEAPONS, CommandDomain.SENSORS));
        assertEquals(1, conn.stream().filter(f -> f.field() == KnowledgeField.WEAPON_MOUNT_CELLS).count());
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
