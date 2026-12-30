package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.combat.CombatStatusCause;
import dev.voidcraft.model.combat.ShipCombatRecord;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.station.CommandDomain;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TacticalHullBandTest {
    private static final Set<CommandDomain> GUNS = Set.of(CommandDomain.WEAPONS);

    private static List<DisclosedValue> observe(int blocks, int peak, ScanTier tier, Set<CommandDomain> grants) {
        var hull = SensorFixtures.truth();
        var builder = ShipTruth.of(hull.ship(), hull.position(), hull.velocity(), hull.sizeMetres());
        var counts = new CombatStatusCause(Set.of(), Optional.empty(), blocks, peak, List.of(), 0);
        new HullIntegrityTruthContributor(ship -> Optional.of(new ShipCombatRecord(ship, counts.status(),
                10, counts, Set.of(), 0, peak))).contribute(hull.ship(), ScanTier.DEEP, builder);
        return TruthReduction.reduce(builder.build(), SensorFixtures.estimate(), SensorFixtures.geometry(), tier,
                grants).stream().filter(field -> field.field() == KnowledgeField.HULL_INTEGRITY_BAND)
                .map(BelievedField::value).toList();
    }

    @Test
    void anAbsentOrUnearnedSwitchIsDifferentFromAnOffEmitterBank() {
        assertEquals(List.of(new DisclosedValue.Bucket(1, 2)), polar(Optional.of(true), ScanTier.DEEP, GUNS));
        assertEquals(List.of(new DisclosedValue.Bucket(0, 2)), polar(Optional.of(false), ScanTier.DEEP, GUNS));
        assertTrue(polar(Optional.empty(), ScanTier.DEEP, GUNS).isEmpty());
        assertTrue(polar(Optional.of(true), ScanTier.BETTER, GUNS).isEmpty());
        assertTrue(polar(Optional.of(true), ScanTier.DEEP, Set.of(CommandDomain.SENSORS)).isEmpty());
    }

    private static List<DisclosedValue> polar(Optional<Boolean> state, ScanTier tier, Set<CommandDomain> grants) {
        var hull = SensorFixtures.truth();
        var builder = ShipTruth.of(hull.ship(), hull.position(), hull.velocity(), hull.sizeMetres());
        new HullIntegrityTruthContributor(ship -> Optional.empty(), ship -> state)
                .contribute(hull.ship(), tier, builder);
        return TruthReduction.reduce(builder.build(), SensorFixtures.estimate(), SensorFixtures.geometry(), tier,
                grants).stream().filter(field -> field.field() == KnowledgeField.HULL_POLARIZATION)
                .map(BelievedField::value).toList();
    }

    @Test
    void emitsOnlyTheBandEvenAtDeep() {
        assertEquals(List.of(new DisclosedValue.Bucket(12, 16)), observe(762, 1000, ScanTier.BETTER, GUNS));
        assertEquals(List.of(new DisclosedValue.Bucket(12, 16)), observe(762, 1000, ScanTier.DEEP, GUNS));
        assertEquals(List.of(new DisclosedValue.Bucket(15, 16)), observe(1000, 1000, ScanTier.DEEP, GUNS));
    }

    @Test
    void missingOrEmptyCountIsNotAFullOrDestroyedHull() {
        assertTrue(observe(-1, -1, ScanTier.DEEP, GUNS).isEmpty());
        assertTrue(observe(0, 0, ScanTier.DEEP, GUNS).isEmpty());
    }

    @Test
    void detectionAndUnrelatedSeatsReceiveNothing() {
        assertTrue(observe(762, 1000, ScanTier.BASIC, GUNS).isEmpty());
        assertTrue(observe(762, 1000, ScanTier.DEEP, Set.of(CommandDomain.SENSORS)).isEmpty());
        assertTrue(observe(762, 1000, ScanTier.DEEP, Set.of()).isEmpty());
        assertTrue(observe(762, 1000, ScanTier.DEEP, Set.of(CommandDomain.COMMAND)).isEmpty());
        assertTrue(observe(762, 1000, ScanTier.DEEP, Set.of(CommandDomain.WEAPONS, CommandDomain.SENSORS)).isEmpty());
    }
}
