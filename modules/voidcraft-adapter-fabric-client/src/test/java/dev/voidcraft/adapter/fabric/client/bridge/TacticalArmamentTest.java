package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.sensor.TacticalWeaponClass;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.weapon.WeaponKind;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TacticalArmamentTest {
    @Test
    void onlyCellsNamedInBothListsAcquireAFamily() {
        var beam = new DisclosedValue.Vector(1, 2, 3, 1);
        var array = new DisclosedValue.Vector(1, 2, 4, 1);
        var other = new DisclosedValue.Vector(1, 2, 5, 1);
        var report = new ContactProjection(new ContactToken(7), ContactState.TRACKED,
                ScanTier.DEEP, Confidence.FULL, 0, Provenance.OWN_SENSORS, Set.of(CommandDomain.WEAPONS), List.of(
                        new DisclosedField(KnowledgeField.WEAPON_CLASS, TacticalWeaponClass.band(WeaponKind.BEAM)),
                        new DisclosedField(KnowledgeField.WEAPON_CLASS,
                                TacticalWeaponClass.band(WeaponKind.PHASER_ARRAY)),
                        new DisclosedField(KnowledgeField.WEAPON_MOUNT_CELLS, beam),
                        new DisclosedField(KnowledgeField.WEAPON_MOUNT_CELLS, array)));
        var parts = List.of(new TargetDesk.Part(0, SubsystemClass.WEAPON, 100, array),
                new TargetDesk.Part(1, SubsystemClass.WEAPON, 0, beam),
                new TargetDesk.Part(2, SubsystemClass.WEAPON, 75, other));
        assertEquals(Map.of(TacticalArmament.Row.BEAMS, new TacticalArmament.Count(1, 0),
                TacticalArmament.Row.PHASERS, new TacticalArmament.Count(1, 1),
                TacticalArmament.Row.GUN_MOUNTS, new TacticalArmament.Count(1, 1)),
                TacticalArmament.count(report, parts));
        assertEquals(Map.of(), TacticalArmament.count(null, parts));
    }
}
