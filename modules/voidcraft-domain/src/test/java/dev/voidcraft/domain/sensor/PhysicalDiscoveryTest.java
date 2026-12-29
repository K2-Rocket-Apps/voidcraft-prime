package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Issue #35: a deep scan resolves what is physically installed on the target, from the
 * authoritative registry and shield bank — not from a sensor-only mirror that could drift.
 */
class PhysicalDiscoveryTest {

    private static final WorldPoint ORIGIN = new WorldPoint(0, 64, 0);

    private static SweepFixtures.World analysedTarget() {
        SweepFixtures.World fixture = new SweepFixtures.World();
        SweepFixtures.surveyArray(fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
        SweepFixtures.equipTarget(fixture.registry, SweepFixtures.TARGET_SHIP);
        fixture.shields.put(
                SweepFixtures.TARGET_SHIP, SweepFixtures.shields(SweepFixtures.TARGET_SHIP));
        fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
        fixture.world.present(SweepFixtures.candidate(
                SweepFixtures.TARGET_SHIP, new WorldPoint(0, 64, -200), EmissionProfile.SILENT));
        return fixture;
    }

    private static ContactRecord scanned(SweepFixtures.World fixture, ObserverContext observer) {
        fixture.ledger.register(observer);
        fixture.run(10L, 400);
        return fixture.ledger.knowledgeOf(observer.id()).orElseThrow()
                .of(SweepFixtures.TARGET_SHIP).orElseThrow();
    }

    private static List<DisclosedValue> valuesOf(ContactRecord record, KnowledgeField field) {
        return record.believed().stream()
                .filter(believed -> believed.field() == field)
                .map(BelievedField::value)
                .toList();
    }

    @Nested
    @DisplayName("Science resolves the intelligence picture")
    class ScienceAnalysis {

        @Test
        void anAnalysisIsReachedAtAll() {
            SweepFixtures.World fixture = analysedTarget();
            assertEquals(ScanTier.DEEP, scanned(fixture, science()).tier());
        }

        @Test
        void theExactShieldFrequencyComesFromTheLiveShieldBank() {
            ContactRecord record = scanned(analysedTarget(), science());
            assertEquals(
                    List.of(new DisclosedValue.Exact(
                            Math.round(SweepFixtures.SECRET_FREQUENCY_GHZ * 10.0))),
                    valuesOf(record, KnowledgeField.SHIELD_FREQUENCY_EXACT));
        }

        @Test
        void theReactorOutputComesFromTheTargetsOwnGenerators() {
            ContactRecord record = scanned(analysedTarget(), science());
            assertEquals(
                    List.of(new DisclosedValue.Exact(SweepFixtures.SECRET_GENERATION)),
                    valuesOf(record, KnowledgeField.REACTOR_OUTPUT_EXACT));
        }

        @Test
        void theInventoryNamesEveryComponentTheScanResolved() {
            ContactRecord record = scanned(analysedTarget(), science());
            List<DisclosedValue> inventory = valuesOf(record, KnowledgeField.SUBSYSTEM_INVENTORY);
            assertEquals(5, inventory.size(), "one entry per installed component");
            assertTrue(inventory.contains(new DisclosedValue.Exact(SubsystemClass.WEAPON.ordinal())));
            assertTrue(inventory.contains(
                    new DisclosedValue.Exact(SubsystemClass.PROPULSION.ordinal())));
            assertTrue(inventory.contains(
                    new DisclosedValue.Exact(SubsystemClass.SHIELD_EMITTER.ordinal())));
            assertTrue(inventory.contains(new DisclosedValue.Exact(SubsystemClass.SENSOR.ordinal())));
            assertTrue(inventory.contains(new DisclosedValue.Exact(SubsystemClass.POWER_PLANT.ordinal())));
        }

        @Test
        void theInventoryHealthAndCellListsLineUpEntryForEntry() {
            ContactRecord record = scanned(analysedTarget(), science());
            assertEquals(
                    valuesOf(record, KnowledgeField.SUBSYSTEM_INVENTORY).size(),
                    valuesOf(record, KnowledgeField.SUBSYSTEM_HEALTH).size());
            assertEquals(
                    valuesOf(record, KnowledgeField.SUBSYSTEM_INVENTORY).size(),
                    valuesOf(record, KnowledgeField.SUBSYSTEM_CELLS).size());
        }

        @Test
        void aComponentThatIsDestroyedStopsAppearingWithoutAnyCacheBeingInvalidated() {
            SweepFixtures.World fixture = analysedTarget();
            ObserverContext science = science();
            assertEquals(5, valuesOf(
                    scanned(fixture, science), KnowledgeField.SUBSYSTEM_INVENTORY).size());

            ComponentRecord emitter = fixture.registry
                    .recordsOf(SweepFixtures.TARGET_SHIP).stream()
                    .filter(record -> record.placement().cell().equals(new BlockCell(0, 3, 0)))
                    .findFirst()
                    .orElseThrow();
            fixture.registry.remove(emitter.key(), SweepFixtures.TARGET_SHIP, emitter.revision(),
                    ComponentCause.DAMAGE, new TickStamp(500L)).orElseThrow();
            fixture.run(500L, 100);

            ContactRecord after = fixture.ledger.knowledgeOf(science.id()).orElseThrow()
                    .of(SweepFixtures.TARGET_SHIP).orElseThrow();
            assertEquals(4, valuesOf(after, KnowledgeField.SUBSYSTEM_INVENTORY).size());
        }

        @Test
        void aShipWithNoShieldBankDisclosesNoShieldFieldsAtAll() {
            SweepFixtures.World fixture = analysedTarget();
            fixture.shields.clear();
            ContactRecord record = scanned(fixture, science());
            assertTrue(valuesOf(record, KnowledgeField.SHIELD_PRESENCE).isEmpty());
            assertTrue(valuesOf(record, KnowledgeField.SHIELD_FREQUENCY_EXACT).isEmpty());
        }

        @Test
        void nothingIsInventedForASubsystemNoAuthoritativeSourceAnswers() {
            ContactRecord record = scanned(analysedTarget(), science());
            assertTrue(valuesOf(record, KnowledgeField.CARGO_MANIFEST).isEmpty(),
                    "there is no cargo system, so a manifest must not be fabricated");
            assertTrue(valuesOf(record, KnowledgeField.CREW_COUNT).isEmpty());
            assertTrue(valuesOf(record, KnowledgeField.INTERNAL_LAYOUT).isEmpty());
            assertTrue(valuesOf(record, KnowledgeField.HULL_INTEGRITY_BAND).isEmpty());
        }
    }

    @Nested
    @DisplayName("Tactical resolves mounts and weak points, and everything Science does")
    class TacticalAnalysis {

        @Test
        void tacticalLearnsWhereTheMountsAre() {
            ContactRecord record = scanned(analysedTarget(), tactical());
            assertEquals(
                    List.of(new DisclosedValue.Vector(3, 1, -2, 1)),
                    valuesOf(record, KnowledgeField.WEAPON_MOUNT_CELLS));
        }

        @Test
        void tacticalLearnsWhereTheHullIsAlreadyHurt() {
            ContactRecord record = scanned(analysedTarget(), tactical());
            List<DisclosedValue> weakness = valuesOf(record, KnowledgeField.STRUCTURAL_WEAKNESS);
            assertEquals(2, weakness.size(), "two components are damaged in the fixture");
            assertEquals(new DisclosedValue.Vector(0, 3, 0, 1), weakness.get(0),
                    "the worst-hurt component comes first");
        }

        /** ADR-0191 (plan 3.9, R1): Tactical is told everything Science is, the inventory included. */
        @Test
        void tacticalLearnsTheFrequencyAndTheInventoryAsScienceDoes() {
            ContactRecord tactical = scanned(analysedTarget(), tactical());
            ContactRecord science = scanned(analysedTarget(), science());
            for (KnowledgeField field : List.of(KnowledgeField.SHIELD_FREQUENCY_EXACT,
                    KnowledgeField.SUBSYSTEM_INVENTORY, KnowledgeField.SUBSYSTEM_CELLS,
                    KnowledgeField.REACTOR_OUTPUT_EXACT)) {
                assertEquals(valuesOf(science, field), valuesOf(tactical, field), field.name());
                assertFalse(valuesOf(tactical, field).isEmpty(), field.name());
            }
        }

        @Test
        void aPilotLearnsNoneOfIt() {
            ContactRecord record = scanned(analysedTarget(), helm());
            assertTrue(valuesOf(record, KnowledgeField.SHIELD_FREQUENCY_EXACT).isEmpty());
            assertTrue(valuesOf(record, KnowledgeField.SUBSYSTEM_CELLS).isEmpty());
        }

        @Test
        void anUndamagedHullOffersNoWeakPoints() {
            SweepFixtures.World fixture = new SweepFixtures.World();
            SweepFixtures.surveyArray(
                    fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
            intact(fixture.registry);
            fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
            fixture.world.present(SweepFixtures.candidate(SweepFixtures.TARGET_SHIP,
                    new WorldPoint(0, 64, -200), EmissionProfile.SILENT));
            ContactRecord record = scanned(fixture, tactical());
            assertTrue(valuesOf(record, KnowledgeField.STRUCTURAL_WEAKNESS).isEmpty());
        }
    }

    @Nested
    @DisplayName("a shallower scan resolves nothing physical")
    class Shallow {

        @Test
        void aClassificationLearnsThatSystemsExistButNotWhatOrWhere() {
            SweepFixtures.World fixture = analysedTarget();
            ObserverContext science = science();
            fixture.ledger.register(science);
            fixture.run(10L, 120);
            ContactRecord record = fixture.ledger.knowledgeOf(science.id()).orElseThrow()
                    .of(SweepFixtures.TARGET_SHIP).orElseThrow();
            assertEquals(ScanTier.BETTER, record.tier());
            assertFalse(valuesOf(record, KnowledgeField.WEAPON_PRESENCE).isEmpty());
            assertTrue(valuesOf(record, KnowledgeField.SUBSYSTEM_CELLS).isEmpty());
            assertTrue(valuesOf(record, KnowledgeField.SHIELD_FREQUENCY_EXACT).isEmpty());
        }
    }

    private static ObserverContext science() {
        return SweepFixtures.observer(
                1L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.science());
    }

    private static ObserverContext tactical() {
        return SweepFixtures.observer(
                2L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.tactical());
    }

    private static ObserverContext helm() {
        return SweepFixtures.observer(
                3L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.helm());
    }

    private static void intact(ComponentRegistry registry) {
        registry.register(
                SweepFixtures.TARGET_SHIP,
                dev.voidcraft.domain.weapon.WeaponTypes.BEAM_MOUNT,
                new dev.voidcraft.model.component.ComponentPlacement(
                        new BlockCell(3, 1, -2), new dev.voidcraft.model.space.ModelVector(0, 0, -1)),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new dev.voidcraft.model.weapon.WeaponExtension(
                        dev.voidcraft.domain.weapon.WeaponTypes.BEAM_MOUNT,
                        dev.voidcraft.model.weapon.WeaponKind.BEAM,
                        400,
                        new dev.voidcraft.model.weapon.WeaponState(
                                0, 0, 0, dev.voidcraft.model.power.ThermalAlarmLevel.NOMINAL))),
                ComponentCause.EXPLICIT_MUTATION,
                new TickStamp(1L)).orElseThrow();
    }
}
