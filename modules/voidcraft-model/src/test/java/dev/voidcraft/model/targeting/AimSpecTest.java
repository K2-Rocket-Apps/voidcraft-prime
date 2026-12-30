package dev.voidcraft.model.targeting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.sensor.SubsystemClass;
import java.util.EnumSet;
import java.util.OptionalInt;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Plan section 3.1: the aim a seat lays its guns on, chosen by the crew. */
class AimSpecTest {
    @Test
    void selectionsAboveSixtyFourNeverAliasEarlierPartsAndSurvivePolicyChanges() {
        var bits = new java.util.BitSet();
        for (int index : new int[] {5, 63, 64, 81, 127, 130, 143}) {
            bits.set(index);
        }
        var aim = AimSpec.Salvo.selection(901, bits, null);
        var spread = aim.withPolicy(AimSpec.Salvo.DESTROY | AimSpec.Salvo.SPREAD);
        assertEquals(bits, spread.selectedSet());
        assertTrue(spread.destroy() && spread.spread());
        for (int i = 0; i < 180; i++) {
            assertEquals(bits.get(i), spread.matches(i, SubsystemClass.PROPULSION));
        }
        bits.set(144);
        assertThrows(IllegalArgumentException.class, () -> AimSpec.Salvo.selection(901, bits, null));
    }


    @Test
    void bridgeGroupsSeparateEnginesFromThrustAndBreakersFromWires() {
        var power = AimSpec.Salvo.panel(TargetGroup.POWER, null);
        var thrust = AimSpec.Salvo.panel(TargetGroup.EWAR, power);
        var engines = AimSpec.Salvo.panel(TargetGroup.PROPULSION, null);
        assertEquals(power, AimSpec.decode(5, power.argument()));
        assertTrue(power.matches(17, SubsystemClass.POWER, TargetGroup.Function.BREAKER));
        assertFalse(power.matches(18, SubsystemClass.POWER));
        assertTrue(thrust.matches(29, SubsystemClass.PROPULSION, TargetGroup.Function.THRUST));
        assertFalse(thrust.matches(30, SubsystemClass.PROPULSION));
        assertFalse(engines.matches(29, SubsystemClass.PROPULSION, TargetGroup.Function.THRUST));
        assertTrue(engines.matches(30, SubsystemClass.PROPULSION));
        assertThrows(IllegalArgumentException.class, () -> AimSpec.decode(5, 0x20030000));
    }

    @Test
    void fullSelectionCannotBeReconstructedFromTheCompactEchoAlone() {
        long picks = Long.MIN_VALUE | 1L << 42 | 1L << 16 | 1;
        var order = AimSpec.Salvo.selection(1023, picks, null);
        assertEquals(picks, order.selectedBits());
        assertEquals(1023, order.mapVersion());
        assertEquals(0, order.parts());
        assertTrue(order.mixed());
        assertFalse(order.whole());
        assertTrue(order.matches(63, SubsystemClass.WEAPON));
        assertFalse(order.matches(31, SubsystemClass.WEAPON));
        assertFalse(new AimSpec.Salvo(order.argument()).matches(0, SubsystemClass.WEAPON));
        assertThrows(IllegalArgumentException.class, () -> new AimSpec.Salvo(order.argument(), picks ^ 1));
        assertThrows(IllegalArgumentException.class, () -> new AimSpec.Salvo(1, picks));
    }

    @Test
    void mappedPicksKeepAllPolicyBitsAndNeverWrapOntoABusOrPrimaryPart() {
        for (int page = 1; page <= 3; page++) {
            for (int version : new int[] {1, 255, 256, 1023}) {
                var order = AimSpec.Salvo.mapped(page, version, 0x8001, true, true);
                assertEquals(order, AimSpec.decode(5, order.argument()));
                assertEquals(page, order.mapPage());
                assertEquals(version, order.mapVersion());
                assertTrue(order.destroy() && order.spread());
                assertFalse(order.whole());
                assertEquals(0, order.parts());
                assertEquals(0, order.networkIndex());
                for (int i = 0; i < 64; i++) {
                    assertEquals(i == page * 16 || i == page * 16 + 15, order.matches(i, SubsystemClass.WEAPON));
                }
            }
        }
        assertThrows(IllegalArgumentException.class, () -> AimSpec.Salvo.mapped(4, 1, 1, false, false));
        assertThrows(IllegalArgumentException.class, () -> AimSpec.decode(5, 0x14000001));
    }

    @Test
    void salvoKeepsTheWholeSetAndRejectsEmptyOrOversizedOrders() {
        AimSpec order = AimSpec.decode(5, 0x03058001);
        assertEquals(0x03058001, order.argument());
        assertThrows(IllegalArgumentException.class, () -> AimSpec.decode(5, 0));
        assertThrows(IllegalArgumentException.class, () -> AimSpec.decode(5, 0x001f0000));
        assertThrows(IllegalArgumentException.class, () -> AimSpec.decode(5, 0x04000001));
        assertThrows(IllegalArgumentException.class, () -> AimSpec.decode(5, -1));
    }

    @Test
    @DisplayName("an old designation's subsystem index reads as a SUBSYSTEM aim, none as CENTRE")
    void anOldDesignationKeepsItsMeaning() {
        assertEquals(AimSpec.centre(), AimSpec.fromLegacy(OptionalInt.empty()));
        assertEquals(new AimSpec.Subsystem(4), AimSpec.fromLegacy(OptionalInt.of(4)));
        assertEquals(OptionalInt.of(4), new AimSpec.Subsystem(4).legacyIndex());
        assertEquals(OptionalInt.empty(), new AimSpec.SystemClass(TargetSystem.SHIELDS).legacyIndex());
    }

    @Test
    @DisplayName("a negative index names nothing")
    void aNegativeIndexIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new AimSpec.Subsystem(-1));
    }

    @Test
    @DisplayName("each aim travels as a kind and one argument, and comes back the same")
    void everyAimRoundTripsThroughItsWireForm() {
        for (AimSpec aim : AimSpec.examples()) {
            assertEquals(aim, AimSpec.decode(aim.kind(), aim.argument()));
        }
        for (HullArea area : HullArea.values()) {
            AimSpec aim = new AimSpec.Area(area);
            assertEquals(aim, AimSpec.decode(aim.kind(), aim.argument()));
        }
        for (TargetSystem system : TargetSystem.values()) {
            AimSpec aim = new AimSpec.SystemClass(system);
            assertEquals(aim, AimSpec.decode(aim.kind(), aim.argument()));
        }
    }

    @Test
    @DisplayName("a kind or argument the server does not know is refused, not guessed")
    void anUnknownWireFormIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> AimSpec.decode(99, 0));
        assertThrows(IllegalArgumentException.class, () -> AimSpec.decode(AimSpec.KIND_AREA, 6));
        assertThrows(IllegalArgumentException.class, () -> AimSpec.decode(AimSpec.KIND_SYSTEM, 5));
        assertThrows(IllegalArgumentException.class, () -> AimSpec.decode(AimSpec.KIND_CENTRE, 1));
    }

    @Test
    @DisplayName("the five core systems are the families the owner named, and conduit is none of them")
    void theCoreSystemsCoverWhatTheyName() {
        assertEquals(EnumSet.of(SubsystemClass.WEAPON, SubsystemClass.LAUNCHER), TargetSystem.WEAPONS.classes());
        assertEquals(Set.of(SubsystemClass.SHIELD_EMITTER), TargetSystem.SHIELDS.classes());
        assertEquals(Set.of(SubsystemClass.PROPULSION), TargetSystem.PROPULSION.classes());
        assertFalse(TargetSystem.POWER.covers(SubsystemClass.POWER));
        assertEquals(Set.of(SubsystemClass.valueOf("POWER_PLANT"), SubsystemClass.valueOf("POWER_STORAGE")),
                TargetSystem.POWER.classes());
        assertEquals(Set.of(SubsystemClass.SENSOR), TargetSystem.SENSORS.classes());
        for (TargetSystem system : TargetSystem.values()) {
            assertFalse(system.classes().contains(SubsystemClass.DOOR));
            assertFalse(system.classes().contains(SubsystemClass.OTHER));
        }
    }

    @Test
    @DisplayName("the six areas are ADR-0155's sixths: thirds of her length, each lower then upper")
    void theAreasAreTheLifeSignSixths() {
        assertEquals(6, HullArea.values().length);
        for (HullArea area : HullArea.values()) {
            assertEquals(area, HullArea.of(area.third(), area.upper()));
            assertEquals(area.ordinal(), area.third() * 2 + (area.upper() ? 1 : 0));
        }
        assertTrue(HullArea.MIDSHIPS_UPPER.upper());
        assertEquals(1, HullArea.MIDSHIPS_UPPER.third());
    }
}
