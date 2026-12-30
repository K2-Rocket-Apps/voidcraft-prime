package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TacticalAspectTest {
    private static final Set<CommandDomain> GUNS = Set.of(CommandDomain.WEAPONS);

    @Test
    void classifiesTheFacingBankFromTheObserverInLocalSpace() {
        var box = new SurveyRegion.Partition(new ModelPoint(1000, 500, 300), new ModelVector(20, 5, 50));
        assertEquals(Optional.of(ShieldRegion.PORT), box.toward(new ModelPoint(1200, 500, 700)));
        assertEquals(Optional.of(ShieldRegion.AFT), box.toward(new ModelPoint(1000, 500, -300)));
        assertEquals(Optional.of(ShieldRegion.DORSAL), box.toward(new ModelPoint(1030, 550, 340)));
        assertEquals(Optional.of(ShieldRegion.FORWARD), box.toward(new ModelPoint(1040, 500, 400)));
        assertTrue(box.toward(box.centre()).isEmpty());
    }

    @Test
    void aspectRequiresADeepTacticalReadingOfTheShieldBank() {
        assertEquals(List.of(new DisclosedValue.Bucket(2, 6)), observe(ScanTier.DEEP, GUNS, true));
        assertTrue(observe(ScanTier.BETTER, GUNS, true).isEmpty());
        assertTrue(observe(ScanTier.DEEP, GUNS, false).isEmpty());
        assertTrue(observe(ScanTier.DEEP, Set.of(CommandDomain.SENSORS), true).isEmpty());
        assertTrue(observe(ScanTier.DEEP, Set.of(CommandDomain.SENSORS, CommandDomain.WEAPONS), true).isEmpty());
    }

    @Test
    void aGunnerCannotInheritAnotherSeatsAspect() {
        var ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, DecayPolicy.DEFAULT);
        var source = SensorFixtures.tactical(1L);
        var owner = ledger.register(ObserverContext.seated(source.id(), new dev.voidcraft.model.actor.ActorKey(1L),
                SensorFixtures.OWN_SHIP, StationRoles.TACTICAL, 500L,
                dev.voidcraft.model.station.StationPermissions.standard(), SharePolicy.ALLIANCE));
        var crew = ledger.register(SensorFixtures.tactical(2L));
        var ally = ledger.register(SensorFixtures.observer(3L, SensorFixtures.ALLIED_SHIP,
                StationRoles.TACTICAL, 500L));
        var now = new TickStamp(1);
        var key = SensorFixtures.TARGET;
        ledger.observe(source.id(), Observation.genuine(key, ScanTier.DEEP, Confidence.FULL,
                SensorFixtures.estimate(), Provenance.OWN_SENSORS, fields(ScanTier.DEEP, GUNS, true), now));
        ledger.share(now, 64);
        assertTrue(owner.of(key).orElseThrow().believed().stream()
                .anyMatch(field -> field.field() == KnowledgeField.SHIELD_ASPECT));
        for (var receiver : List.of(crew, ally)) {
            assertTrue(receiver.of(key).orElseThrow().believed().stream()
                    .noneMatch(field -> field.field() == KnowledgeField.SHIELD_ASPECT));
        }
    }

    private static List<DisclosedValue> observe(ScanTier tier, Set<CommandDomain> grants, boolean raised) {
        return fields(tier, grants, raised).stream()
                .filter(field -> field.field() == KnowledgeField.SHIELD_ASPECT).map(BelievedField::value).toList();
    }

    private static List<BelievedField> fields(ScanTier tier, Set<CommandDomain> grants, boolean raised) {
        var hull = SensorFixtures.truth();
        var builder = ShipTruth.of(hull.ship(), hull.position(), hull.velocity(), hull.sizeMetres());
        if (raised) {
            builder.raisedFace(ShieldRegion.PORT, 900);
        }
        var geometry = new ObservationGeometry(400, 25, false, Optional.empty(), Optional.of(ShieldRegion.PORT));
        return TruthReduction.reduce(builder.build(), SensorFixtures.estimate(), geometry, tier, grants);
    }
}
