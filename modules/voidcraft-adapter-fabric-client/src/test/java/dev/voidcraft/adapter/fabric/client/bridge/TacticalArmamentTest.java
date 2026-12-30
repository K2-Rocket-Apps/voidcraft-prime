package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
        var tube = new DisclosedValue.Vector(5, 6, 7, 1);
        var magazine = new DisclosedValue.Vector(5, 6, 8, 1);
        var report = new ContactProjection(new ContactToken(7), ContactState.TRACKED,
                ScanTier.DEEP, Confidence.FULL, 0, Provenance.OWN_SENSORS, Set.of(CommandDomain.WEAPONS), List.of(
                        new DisclosedField(KnowledgeField.WEAPON_CLASS, TacticalWeaponClass.band(WeaponKind.BEAM)),
                        new DisclosedField(KnowledgeField.WEAPON_CLASS,
                                TacticalWeaponClass.band(WeaponKind.PHASER_ARRAY)),
                        new DisclosedField(KnowledgeField.WEAPON_MOUNT_CELLS, beam),
                        new DisclosedField(KnowledgeField.WEAPON_MOUNT_CELLS, array),
                        new DisclosedField(KnowledgeField.WEAPON_MOUNT_CELLS, tube)));
        var parts = List.of(new TargetDesk.Part(0, SubsystemClass.WEAPON, 100, array),
                new TargetDesk.Part(1, SubsystemClass.WEAPON, 0, beam),
                new TargetDesk.Part(2, SubsystemClass.WEAPON, 75, other),
                new TargetDesk.Part(3, SubsystemClass.LAUNCHER, 100, magazine),
                new TargetDesk.Part(4, SubsystemClass.LAUNCHER, 100, tube));
        assertEquals(Map.of(TacticalArmament.Row.BEAMS, new TacticalArmament.Count(1, 0),
                TacticalArmament.Row.PHASERS, new TacticalArmament.Count(1, 1),
                TacticalArmament.Row.GUN_MOUNTS, new TacticalArmament.Count(1, 1),
                TacticalArmament.Row.TORPEDO_TUBES, new TacticalArmament.Count(1, 1)),
                TacticalArmament.count(report, parts));
        assertEquals(Map.of(), TacticalArmament.count(null, parts));
        var lights = TacticalArmament.from(report);
        assertFalse(lights.illuminated(parts.get(3)));
        assertTrue(lights.illuminated(parts.get(4)));
        assertTrue(lights.illuminated(parts.get(2)));
        assertFalse(TacticalArmament.from(null).illuminated(parts.get(4)));
        assertEquals(118, lights.size(parts.get(0)));
    }

    @Test
    void sizeFollowsTheDisclosedMountCellAndNeverAnAmbiguousSpinalReading() {
        var cell = new DisclosedValue.Vector(20, 4, 99, 1);
        var gun = new TargetDesk.Part(6, SubsystemClass.WEAPON, 100, cell);
        var spinal = new DisclosedField(KnowledgeField.WEAPON_CLASS, TacticalWeaponClass.band(WeaponKind.SPINAL));
        var position = new DisclosedField(KnowledgeField.WEAPON_MOUNT_CELLS, cell);
        var token = new ContactToken(1);
        var grants = Set.of(CommandDomain.WEAPONS);
        var report = new ContactProjection(token, ContactState.TRACKED, ScanTier.DEEP, Confidence.FULL, 0,
                Provenance.OWN_SENSORS, grants, List.of(spinal, position));
        var ambiguous = new ContactProjection(token, ContactState.TRACKED, ScanTier.DEEP, Confidence.FULL, 0,
                Provenance.OWN_SENSORS, grants, List.of(spinal, position, position));
        assertEquals(150, TacticalArmament.from(report).size(gun));
        assertEquals(118, TacticalArmament.from(ambiguous).size(gun));
        assertEquals(118, TacticalArmament.from(null).size(gun));
    }
}
