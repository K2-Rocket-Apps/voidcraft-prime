package dev.voidcraft.domain.targeting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.SweepFixtures;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Issue #35: a weapon is handed a solution the crew's knowledge justifies, and a subsystem it has
 * earned the right to name — or it is handed a refusal.
 */
class TargetSolutionServiceTest {

    private static final WorldPoint ORIGIN = new WorldPoint(0, 64, 0);
    private static final TickStamp SCAN_END = new TickStamp(410L);

    private record Scene(
            SweepFixtures.World fixture, ObserverContext observer, TargetSolutionService service) {

        ContactRecord contact() {
            return fixture.ledger.knowledgeOf(observer.id()).orElseThrow()
                    .of(SweepFixtures.TARGET_SHIP).orElseThrow();
        }

        TargetSelection hull() {
            return service.solve(observer,
                    TargetDesignation.ofHull(contact().token(), SCAN_END), SCAN_END);
        }

        TargetSelection subsystem(int index) {
            return service.solve(observer,
                    TargetDesignation.ofSubsystem(contact().token(), index, SCAN_END), SCAN_END);
        }

        int indexOf(SubsystemClass subsystemClass) {
            return fixture.discovered
                    .discoveryOf(observer.id(), SweepFixtures.TARGET_SHIP)
                    .orElseThrow()
                    .subsystems()
                    .stream()
                    .filter(identity -> identity.subsystemClass() == subsystemClass)
                    .findFirst()
                    .orElseThrow()
                    .index();
        }
    }

    private static Scene analysedBy(long id, dev.voidcraft.model.station.StationRole role) {
        SweepFixtures.World fixture = new SweepFixtures.World();
        SweepFixtures.surveyArray(fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
        SweepFixtures.equipTarget(fixture.registry, SweepFixtures.TARGET_SHIP);
        fixture.shields.put(
                SweepFixtures.TARGET_SHIP, SweepFixtures.shields(SweepFixtures.TARGET_SHIP));
        fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
        fixture.world.present(SweepFixtures.candidate(
                SweepFixtures.TARGET_SHIP, new WorldPoint(0, 64, -200), EmissionProfile.SILENT));
        ObserverContext observer =
                SweepFixtures.observer(id, SweepFixtures.OBSERVER_SHIP, role);
        fixture.ledger.register(observer);
        fixture.run(10L, 400);
        return new Scene(fixture, observer, new TargetSolutionService(
                fixture.ledger, fixture.discovered, fixture.registry,
                TargetSolutionTuning.DEFAULT));
    }

    @Nested
    @DisplayName("a hull solution needs only a plotted contact")
    class HullSolution {

        @Test
        void anAnalysedContactProducesASolution() {
            TargetSelection selection = analysedBy(1L, SweepFixtures.science()).hull();
            assertTrue(selection.resolved());
            assertEquals(ScanTier.DEEP, selection.solution().orElseThrow().tier());
        }

        @Test
        void theSolutionCarriesTheBelievedPositionRatherThanTheActualOne() {
            Scene scene = analysedBy(1L, SweepFixtures.science());
            TargetSolution solution = scene.hull().solution().orElseThrow();
            assertEquals(scene.contact().estimate().position(), solution.aimPoint());
            assertTrue(solution.positionSigmaMetres() > 0.0,
                    "a believed position without uncertainty is truth wearing a nicer name");
        }

        @Test
        void aTokenThisObserverNeverMintedResolvesToNothing() {
            Scene scene = analysedBy(1L, SweepFixtures.science());
            TargetSelection selection = scene.service.solve(
                    scene.observer,
                    TargetDesignation.ofHull(new ContactToken(999_999L), SCAN_END),
                    SCAN_END);
            assertEquals(TargetRefusal.CONTACT_UNAVAILABLE, selection.refusal().orElseThrow());
        }

        @Test
        void anotherObserversTokenResolvesToNothingEvenForTheSameHull() {
            Scene scene = analysedBy(1L, SweepFixtures.science());
            ObserverContext stranger = SweepFixtures.observer(
                    77L, SweepFixtures.ALLY_SHIP, SweepFixtures.tactical());
            scene.fixture.ledger.register(stranger);
            TargetSelection selection = scene.service.solve(
                    stranger, TargetDesignation.ofHull(scene.contact().token(), SCAN_END), SCAN_END);
            assertEquals(TargetRefusal.CONTACT_UNAVAILABLE, selection.refusal().orElseThrow());
        }
    }

    @Nested
    @DisplayName("a subsystem is selectable only where the observer holds its cell")
    class Entitlement {

        @Test
        void scienceMayNameAnyComponentItsAnalysisResolved() {
            Scene scene = analysedBy(1L, SweepFixtures.science());
            TargetSelection selection = scene.subsystem(scene.indexOf(SubsystemClass.PROPULSION));
            assertTrue(selection.resolved());
            assertEquals(SubsystemClass.PROPULSION,
                    selection.solution().orElseThrow().subsystem().orElseThrow().subsystemClass());
        }

        @Test
        void tacticalMayNameAWeaponMountBecauseItHoldsTheMountCells() {
            Scene scene = analysedBy(2L, SweepFixtures.tactical());
            TargetSelection selection = scene.subsystem(scene.indexOf(SubsystemClass.WEAPON));
            assertTrue(selection.resolved(),
                    "Tactical earns WEAPON_MOUNT_CELLS, so a mount is aimable");
        }

        @Test
        void tacticalMayNotNameAComponentWhoseCellItWasNeverGiven() {
            Scene scene = analysedBy(2L, SweepFixtures.tactical());
            TargetSelection selection = scene.subsystem(scene.indexOf(SubsystemClass.SENSOR));
            assertEquals(TargetRefusal.SUBSYSTEM_NOT_ENTITLED, selection.refusal().orElseThrow(),
                    "a sensor array is neither a mount nor a weak point");
        }

        @Test
        void helmMayNotNameAnySubsystemAtAll() {
            Scene scene = analysedBy(3L, SweepFixtures.helm());
            assertTrue(scene.fixture.discovered
                            .discoveryOf(scene.observer.id(), SweepFixtures.TARGET_SHIP).isPresent(),
                    "the ship's sweep analysed the target for the whole crew");
            assertEquals(TargetRefusal.SUBSYSTEM_NOT_ENTITLED,
                    scene.subsystem(0).refusal().orElseThrow());
        }

        @Test
        void anIndexOutsideTheAnalysisResolvesToNothing() {
            Scene scene = analysedBy(1L, SweepFixtures.science());
            assertEquals(TargetRefusal.SUBSYSTEM_NOT_DISCOVERED,
                    scene.subsystem(99).refusal().orElseThrow());
        }
    }

    @Nested
    @DisplayName("identity is versioned, so an analysis can go out of date")
    class Freshness {

        @Test
        void aRepairedComponentMakesTheSolutionStaleRatherThanWrong() {
            Scene scene = analysedBy(1L, SweepFixtures.science());
            int index = scene.indexOf(SubsystemClass.WEAPON);
            assertFalse(scene.subsystem(index).solution().orElseThrow()
                    .subsystem().orElseThrow().stale());

            ComponentRecord mount = mountOf(scene.fixture.registry);
            scene.fixture.registry.update(
                    mount.key(), SweepFixtures.TARGET_SHIP, mount.revision(),
                    new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                    mount.extension(), ComponentCause.REPAIR, new TickStamp(405L)).orElseThrow();

            TargetSolution solution = scene.subsystem(index).solution().orElseThrow();
            assertTrue(solution.subsystem().orElseThrow().stale());
        }

        @Test
        void aStaleSubsystemCostsQuality() {
            Scene scene = analysedBy(1L, SweepFixtures.science());
            int index = scene.indexOf(SubsystemClass.WEAPON);
            int fresh = scene.subsystem(index).solution().orElseThrow()
                    .quality().partsPerThousand();

            ComponentRecord mount = mountOf(scene.fixture.registry);
            scene.fixture.registry.update(
                    mount.key(), SweepFixtures.TARGET_SHIP, mount.revision(),
                    new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                    mount.extension(), ComponentCause.REPAIR, new TickStamp(405L)).orElseThrow();

            int stale = scene.subsystem(index).solution().orElseThrow()
                    .quality().partsPerThousand();
            assertTrue(stale < fresh, stale + " should be worse than " + fresh);
        }

        @Test
        void aComponentThatIsGoneRefusesRatherThanAimingAtEmptySpace() {
            Scene scene = analysedBy(1L, SweepFixtures.science());
            int index = scene.indexOf(SubsystemClass.WEAPON);
            ComponentRecord mount = mountOf(scene.fixture.registry);
            scene.fixture.registry.remove(
                    mount.key(), SweepFixtures.TARGET_SHIP, mount.revision(),
                    ComponentCause.DAMAGE, new TickStamp(405L)).orElseThrow();
            assertEquals(TargetRefusal.SUBSYSTEM_GONE, scene.subsystem(index).refusal().orElseThrow());
        }
    }

    @Nested
    @DisplayName("quality is bought with depth and spent by time")
    class Quality {

        @Test
        void anAnalysisSupportsABetterSolutionThanADetection() {
            Scene deep = analysedBy(1L, SweepFixtures.science());
            int deepQuality = deep.hull().solution().orElseThrow().quality().partsPerThousand();
            assertTrue(deepQuality > TargetSolutionTuning.DEFAULT.basicCeilingPermille(),
                    "an analysis should beat the ceiling a bare detection can ever reach");
        }

        @Test
        void aBareDetectionCanNeverBeatItsOwnCeilingHoweverConfidentItIs() {
            SweepFixtures.World fixture = new SweepFixtures.World();
            SweepFixtures.surveyArray(
                    fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
            fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
            fixture.world.present(SweepFixtures.candidate(
                    SweepFixtures.TARGET_SHIP, new WorldPoint(0, 64, -50), EmissionProfile.SILENT));
            ObserverContext observer = SweepFixtures.observer(
                    9L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.science());
            fixture.ledger.register(observer);
            fixture.sweep.tick(new TickStamp(10L));
            ContactRecord record = fixture.ledger.knowledgeOf(observer.id()).orElseThrow()
                    .of(SweepFixtures.TARGET_SHIP).orElseThrow();
            assertEquals(ScanTier.BASIC, record.tier());
            assertTrue(record.confidence().permille() > 900,
                    "a hull at fifty metres is a very strong return");
            TargetSolutionService service = new TargetSolutionService(
                    fixture.ledger, fixture.discovered, fixture.registry,
                    TargetSolutionTuning.DEFAULT);
            TargetSelection selection = service.solve(observer,
                    TargetDesignation.ofHull(record.token(), new TickStamp(10L)),
                    new TickStamp(10L));
            assertEquals(TargetSolutionTuning.DEFAULT.basicCeilingPermille(),
                    selection.solution().orElseThrow().quality().partsPerThousand());
        }

        @Test
        void ageCostsQuality() {
            Scene scene = analysedBy(1L, SweepFixtures.science());
            int fresh = scene.hull().solution().orElseThrow().quality().partsPerThousand();
            TargetSelection later = scene.service.solve(
                    scene.observer,
                    TargetDesignation.ofHull(scene.contact().token(), new TickStamp(430L)),
                    new TickStamp(430L));
            assertTrue(later.solution().orElseThrow().quality().partsPerThousand() < fresh);
        }
    }

    private static ComponentRecord mountOf(ComponentRegistry registry) {
        return registry.recordsOf(SweepFixtures.TARGET_SHIP).stream()
                .filter(record -> record.placement().cell().equals(new BlockCell(3, 1, -2)))
                .findFirst()
                .orElseThrow();
    }
}
