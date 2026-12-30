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
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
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
        return analysedBy(id, role, 0);
    }

    private static Scene analysedBy(long id, dev.voidcraft.model.station.StationRole role, int extra) {
        SweepFixtures.World fixture = new SweepFixtures.World();
        SweepFixtures.surveyArray(fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
        var parts = SweepFixtures.equipTarget(fixture.registry, SweepFixtures.TARGET_SHIP);
        var unit = parts.get(2);
        for (int i = 0; i < extra; i++) {
            SweepFixtures.install(fixture.registry, SweepFixtures.TARGET_SHIP, unit.typeId(),
                    new BlockCell(0, 1, i + 10), unit.placement().forward(), unit.health(), unit.extension());
        }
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
                fixture.ledger, fixture.discovered, TargetSolutionTuning.DEFAULT));
    }

    @Test
    void aPagePickResolvesOnlyItsSurveyedComponentAndRejectsMissingOrStaleMembers() {
        var scene = analysedBy(1, SweepFixtures.tactical(), 34);
        var token = scene.contact().token();
        var page = scene.fixture.discovered.detailOf(scene.observer.id(), SweepFixtures.TARGET_SHIP,
                scene.contact().lastObserved());
        assertTrue(page.cells().size() >= 17);
        var aim = AimSpec.Salvo.mapped(2, page.version(), 1, false, false);
        var hit = scene.service.solve(scene.observer, TargetDesignation.of(token, aim, SCAN_END), SCAN_END)
                .solution().orElseThrow().subsystem().orElseThrow();
        assertEquals(32, hit.index());
        assertEquals(page.cells().get(16).identity().component(), hit.component());
        var stale = AimSpec.Salvo.mapped(2, page.version() % 1023 + 1, 1, false, false);
        var absent = AimSpec.Salvo.mapped(2, page.version(), 0x8001, false, false);
        for (var bad : java.util.List.of(stale, absent)) {
            assertFalse(scene.service.solve(scene.observer, TargetDesignation.of(token, bad, SCAN_END),
                    SCAN_END).resolved());
        }
        assertFalse(scene.subsystem(32).resolved());
        long picks = 1L | 1L << 16 | 1L << 32;
        var set = AimSpec.Salvo.selection(page.version(), picks, null);
        assertTrue(scene.service.solve(scene.observer, TargetDesignation.of(token, set, SCAN_END),
                SCAN_END).resolved());
        var absentSet = AimSpec.Salvo.selection(page.version(), picks | Long.MIN_VALUE, null);
        var oldSet = AimSpec.Salvo.selection(page.version() % 1023 + 1, picks, null);
        var tag = AimSpec.decode(5, set.argument());
        for (var invalid : java.util.List.of(tag, absentSet, oldSet)) {
            assertFalse(scene.service.solve(scene.observer, TargetDesignation.of(token, invalid, SCAN_END),
                    SCAN_END).resolved());
        }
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

        /** Plan 3.9 (R2): Tactical may name any part the sweep told it of, not only mounts. */
        @Test
        void tacticalMayNameAnyComponentItWasTold() {
            Scene scene = analysedBy(2L, SweepFixtures.tactical());
            for (SubsystemClass wanted : List.of(SubsystemClass.SENSOR, SubsystemClass.PROPULSION)) {
                TargetSelection selection = scene.subsystem(scene.indexOf(wanted));
                assertTrue(selection.resolved(), "Tactical should name the " + wanted);
                assertEquals(wanted,
                        selection.solution().orElseThrow().subsystem().orElseThrow().subsystemClass());
            }
        }

        /**
         * The defect this replaced: entitlement used to be decided by matching the subsystem's
         * ship-local cell against the cells the observer held, and the component registry does not
         * enforce one component per cell. A generator sharing a cell with a weapon mount was
         * therefore authorised by the mount's disclosure alone. Tactical now earns both fields,
         * but each index still needs its own evidence even at a shared cell.
         */
        @Test
        void aComponentSharingAMountsCellIsNamedByTheFieldThatCarriedIt() {
            Scene scene = analysedBy(2L, SweepFixtures.tactical());
            ComponentRecord mount = mountOf(scene.fixture.registry);
            scene.fixture.registry.register(
                    SweepFixtures.TARGET_SHIP,
                    dev.voidcraft.domain.power.PowerTypes.GENERATOR,
                    new dev.voidcraft.model.component.ComponentPlacement(
                            mount.placement().cell(),
                            new dev.voidcraft.model.space.ModelVector(0, 1, 0)),
                    new ComponentHealth(100, 100),
                    ComponentOperatingState.OPERATIONAL,
                    java.util.Optional.of(new dev.voidcraft.domain.power.PowerLinkExtension(
                            dev.voidcraft.domain.power.PowerTypes.GENERATOR, 1000, 1000, true)),
                    ComponentCause.EXPLICIT_MUTATION,
                    new TickStamp(405L)).orElseThrow();
            scene.fixture.run(410L, 400);

            int colocated = scene.fixture.discovered
                    .discoveryOf(scene.observer.id(), SweepFixtures.TARGET_SHIP).orElseThrow()
                    .subsystems().stream()
                    .filter(identity -> identity.subsystemClass() == SubsystemClass.POWER_PLANT
                            && identity.cell().equals(mount.placement().cell()))
                    .findFirst()
                    .orElseThrow()
                    .index();
            TickStamp now = new TickStamp(820L);
            TargetSelection selection = scene.service.solve(scene.observer,
                    TargetDesignation.ofSubsystem(
                            scene.fixture.ledger.knowledgeOf(scene.observer.id()).orElseThrow()
                                    .of(SweepFixtures.TARGET_SHIP).orElseThrow().token(),
                            colocated, now),
                    now);
            assertTrue(selection.resolved(), "the generator was told as a subsystem, so it is Tactical's");
            assertEquals(SubsystemClass.POWER_PLANT,
                    selection.solution().orElseThrow().subsystem().orElseThrow().subsystemClass(),
                    "and it is named as the generator it was told as, never as the mount beside it");
        }

        @Test
        void helmMayNotNameAnySubsystemAtAll() {
            Scene scene = analysedBy(3L, SweepFixtures.helm());
            assertTrue(scene.fixture.discovered
                            .discoveryOf(scene.observer.id(), SweepFixtures.TARGET_SHIP).isPresent(),
                    "the ship's sweep analysed the target for the whole crew");
            assertEquals(TargetRefusal.SUBSYSTEM_UNAVAILABLE,
                    scene.subsystem(0).refusal().orElseThrow());
        }

        @Test
        void anIndexOutsideTheAnalysisResolvesToNothing() {
            Scene scene = analysedBy(1L, SweepFixtures.science());
            assertEquals(TargetRefusal.SUBSYSTEM_UNAVAILABLE,
                    scene.subsystem(99).refusal().orElseThrow());
        }
    }

    @Nested
    @DisplayName("Tactical aims at a whole system, or at what Science marked (plan 3.1 and 3.4)")
    class Aims {

        private TargetSelection aimed(Scene scene, dev.voidcraft.model.targeting.AimSpec aim) {
            return scene.service.solve(scene.observer,
                    TargetDesignation.of(scene.contact().token(), aim, SCAN_END), SCAN_END);
        }

        @Test
        void aSystemAimSolvesAndListsEveryEntryOfItsClassTheSeatWasTold() {
            Scene scene = analysedBy(2L, SweepFixtures.tactical());
            var aim = new dev.voidcraft.model.targeting.AimSpec.SystemClass(
                    dev.voidcraft.model.targeting.TargetSystem.PROPULSION);
            TargetSelection selection = aimed(scene, aim);
            assertTrue(selection.resolved());
            List<SubsystemAimPoint> entries = scene.service.systemEntries(scene.observer,
                    TargetDesignation.of(scene.contact().token(), aim, SCAN_END), SCAN_END);
            assertFalse(entries.isEmpty());
            for (SubsystemAimPoint entry : entries) {
                assertEquals(SubsystemClass.PROPULSION, entry.subsystemClass());
            }
        }

        @Test
        void wholeShipStartsAtTheReactorAndOneMissingMemberRejectsEverything() {
            Scene scene = analysedBy(2L, SweepFixtures.tactical());
            var whole = dev.voidcraft.model.targeting.AimSpec.decode(5, 1 << 26);
            var result = aimed(scene, whole).solution().orElseThrow();
            assertEquals(SubsystemClass.POWER_PLANT, result.subsystem().orElseThrow().subsystemClass());
            var guessed = dev.voidcraft.model.targeting.AimSpec.decode(5, 0x8001);
            assertFalse(aimed(scene, guessed).resolved());
        }

        /** The Target page's part keys step through exactly the parts the seat's own analysis resolved. */
        @Test
        void toldPartsAreTheSeatsOwnAnalysisInIndexOrder() {
            Scene scene = analysedBy(2L, SweepFixtures.tactical());
            List<Integer> told = scene.service.toldParts(scene.observer, scene.contact().token());
            List<Integer> expected = new java.util.ArrayList<>();
            for (var identity : scene.fixture.discovered.discoveryOf(scene.observer.id(), SweepFixtures.TARGET_SHIP)
                    .orElseThrow().subsystems()) {
                expected.add(identity.index());
            }
            java.util.Collections.sort(expected);
            assertFalse(told.isEmpty());
            assertEquals(expected, told);
            assertTrue(analysedBy(3L, SweepFixtures.helm()).service.toldParts(
                    analysedBy(3L, SweepFixtures.helm()).observer, scene.contact().token()).isEmpty(),
                    "a token the seat does not hold names nothing");
        }

        @Test
        void aSeatThatWasToldNothingIsRefusedASystemAsItIsASubsystem() {
            Scene scene = analysedBy(3L, SweepFixtures.helm());
            var aim = new dev.voidcraft.model.targeting.AimSpec.SystemClass(
                    dev.voidcraft.model.targeting.TargetSystem.PROPULSION);
            assertEquals(TargetRefusal.SUBSYSTEM_UNAVAILABLE, aimed(scene, aim).refusal().orElseThrow());
        }

        @Test
        void anAreaNeedsOnlyThePlottedContact() {
            Scene scene = analysedBy(3L, SweepFixtures.helm());
            TargetSelection selection = aimed(scene,
                    new dev.voidcraft.model.targeting.AimSpec.Area(dev.voidcraft.model.targeting.HullArea.BOW_UPPER));
            assertTrue(selection.resolved(), "an exterior area is box geometry, which every seat holds");
            assertTrue(selection.solution().orElseThrow().subsystem().isEmpty());
        }

        @Test
        void aScienceMarkResolvesOnlyToThePartScienceMarkedOnTheSameShip() {
            SweepFixtures.World fixture = new SweepFixtures.World();
            SweepFixtures.surveyArray(fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
            SweepFixtures.equipTarget(fixture.registry, SweepFixtures.TARGET_SHIP);
            fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
            fixture.world.present(SweepFixtures.candidate(
                    SweepFixtures.TARGET_SHIP, new WorldPoint(0, 64, -200), EmissionProfile.SILENT));
            ObserverContext science = SweepFixtures.observer(1L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.science());
            ObserverContext tactical =
                    SweepFixtures.observer(2L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.tactical());
            fixture.ledger.register(science);
            fixture.ledger.register(tactical);
            fixture.run(10L, 400);
            ScienceMarks marks = new ScienceMarks();
            TargetSolutionService service = new TargetSolutionService(
                    fixture.ledger, fixture.discovered, TargetSolutionTuning.DEFAULT, marks);
            ContactToken tacticalToken = fixture.ledger.knowledgeOf(tactical.id()).orElseThrow()
                    .of(SweepFixtures.TARGET_SHIP).orElseThrow().token();
            ContactToken scienceToken = fixture.ledger.knowledgeOf(science.id()).orElseThrow()
                    .of(SweepFixtures.TARGET_SHIP).orElseThrow().token();
            TargetDesignation onMark = TargetDesignation.of(tacticalToken,
                    dev.voidcraft.model.targeting.AimSpec.scienceMark(), SCAN_END);

            assertEquals(TargetRefusal.SUBSYSTEM_UNAVAILABLE,
                    service.solve(tactical, onMark, SCAN_END).refusal().orElseThrow(),
                    "with nothing marked there is nothing to aim at");

            int engine = fixture.discovered.discoveryOf(science.id(), SweepFixtures.TARGET_SHIP).orElseThrow()
                    .subsystems().stream().filter(identity -> identity.subsystemClass() == SubsystemClass.PROPULSION)
                    .findFirst().orElseThrow().index();
            assertTrue(service.mark(science, scienceToken, java.util.OptionalInt.of(engine), SCAN_END));
            TargetSelection selection = service.solve(tactical, onMark, SCAN_END);
            assertTrue(selection.resolved());
            assertEquals(SubsystemClass.PROPULSION,
                    selection.solution().orElseThrow().subsystem().orElseThrow().subsystemClass());

            assertFalse(service.mark(tactical, tacticalToken, java.util.OptionalInt.of(engine), SCAN_END),
                    "marking is Science's: a seat without SENSORS may not mark");
            assertTrue(marks.markOf(SweepFixtures.OBSERVER_SHIP, SweepFixtures.TARGET_SHIP).isPresent());
            assertTrue(marks.markOf(SweepFixtures.TARGET_SHIP, SweepFixtures.TARGET_SHIP).isEmpty(),
                    "a mark is kept under the marking ship's own key");

            assertTrue(service.mark(science, scienceToken, java.util.OptionalInt.empty(), SCAN_END));
            assertEquals(TargetRefusal.SUBSYSTEM_UNAVAILABLE,
                    service.solve(tactical, onMark, SCAN_END).refusal().orElseThrow(), "CLEAR MARK clears it");
        }
    }

    @Nested
    @DisplayName("an analysis goes out of date on the observer's own clock, not on the target's")
    class Freshness {

        @Test
        void aFreshAnalysisIsNotStale() {
            Scene scene = analysedBy(1L, SweepFixtures.science());
            int index = scene.indexOf(SubsystemClass.PROPULSION);
            assertFalse(scene.subsystem(index).solution().orElseThrow()
                    .subsystem().orElseThrow()
                    .stale(TargetSolutionTuning.DEFAULT.analysisFreshTicks()));
        }

        @Test
        void anAgeingAnalysisBecomesStaleAndCostsQuality() {
            Scene scene = analysedBy(1L, SweepFixtures.science());
            int index = scene.indexOf(SubsystemClass.PROPULSION);
            int fresh = scene.subsystem(index).solution().orElseThrow()
                    .quality().partsPerThousand();

            TickStamp later = new TickStamp(
                    SCAN_END.tick() + TargetSolutionTuning.DEFAULT.analysisFreshTicks() + 1L);
            TargetSelection aged = scene.service.solve(scene.observer,
                    TargetDesignation.ofSubsystem(scene.contact().token(), index, later), later);
            TargetSolution solution = aged.solution().orElseThrow();
            assertTrue(solution.subsystem().orElseThrow()
                    .stale(TargetSolutionTuning.DEFAULT.analysisFreshTicks()));
            assertTrue(solution.quality().partsPerThousand() < fresh);
        }

        /**
         * The defect this replaced: reading the target's live registry to decide staleness made the
         * solution a per-component destruction and repair oracle that an observer could poll for
         * free and that never decayed. Removing the component must therefore change nothing about
         * the answer.
         */
        @Test
        void destroyingTheComponentTellsTheObserverNothing() {
            Scene scene = analysedBy(1L, SweepFixtures.science());
            int index = scene.indexOf(SubsystemClass.WEAPON);
            TargetSolution before = scene.subsystem(index).solution().orElseThrow();

            ComponentRecord mount = mountOf(scene.fixture.registry);
            scene.fixture.registry.remove(
                    mount.key(), SweepFixtures.TARGET_SHIP, mount.revision(),
                    ComponentCause.DAMAGE, new TickStamp(405L)).orElseThrow();

            TargetSelection after = scene.subsystem(index);
            assertTrue(after.resolved(), "the designation must still resolve");
            TargetSolution solution = after.solution().orElseThrow();
            assertEquals(before.quality(), solution.quality(),
                    "a destroyed component must not move the solution's quality");
            assertEquals(before.subsystem().orElseThrow().ageTicks(),
                    solution.subsystem().orElseThrow().ageTicks());
        }

        @Test
        void repairingTheComponentTellsTheObserverNothingEither() {
            Scene scene = analysedBy(1L, SweepFixtures.science());
            int index = scene.indexOf(SubsystemClass.WEAPON);
            TargetSolution before = scene.subsystem(index).solution().orElseThrow();

            ComponentRecord mount = mountOf(scene.fixture.registry);
            scene.fixture.registry.update(
                    mount.key(), SweepFixtures.TARGET_SHIP, mount.revision(),
                    new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                    mount.extension(), ComponentCause.REPAIR, new TickStamp(405L)).orElseThrow();

            assertEquals(before.quality(),
                    scene.subsystem(index).solution().orElseThrow().quality());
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
            assertEquals(
                    dev.voidcraft.model.sensor.ScanProgression.disclosedConfidence(ScanTier.BASIC),
                    record.confidence(),
                    "confidence is the tier, not the strength of the return");
            TargetSolutionService service = new TargetSolutionService(
                    fixture.ledger, fixture.discovered, TargetSolutionTuning.DEFAULT);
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

    @Nested
    @DisplayName("Science and Tactical work the same contact from the same sweep")
    class Collaboration {

        /**
         * The issue's two-client case, end to end on one bridge: one ship's arrays sweep once, both
         * seats end up holding the same contact, each holds what its own role earns, and Tactical
         * turns its half into a firing solution. Nothing is shared between the seats to make this
         * work — the ship swept for its whole crew, which is the shape ADR-0039 D3 chose.
         */
        @Test
        void oneSweepGivesScienceTheIntelligenceAndTacticalTheAimPoint() {
            SweepFixtures.World fixture = new SweepFixtures.World();
            SweepFixtures.surveyArray(
                    fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
            SweepFixtures.equipTarget(fixture.registry, SweepFixtures.TARGET_SHIP);
            fixture.shields.put(
                    SweepFixtures.TARGET_SHIP, SweepFixtures.shields(SweepFixtures.TARGET_SHIP));
            fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
            fixture.world.present(SweepFixtures.candidate(SweepFixtures.TARGET_SHIP,
                    new WorldPoint(0, 64, -200), EmissionProfile.SILENT));
            ObserverContext science = SweepFixtures.observer(
                    1L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.science());
            ObserverContext tactical = SweepFixtures.observer(
                    2L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.tactical());
            fixture.ledger.register(science);
            fixture.ledger.register(tactical);
            fixture.run(10L, 400);

            ContactRecord scienceContact = fixture.ledger.knowledgeOf(science.id()).orElseThrow()
                    .of(SweepFixtures.TARGET_SHIP).orElseThrow();
            ContactRecord tacticalContact = fixture.ledger.knowledgeOf(tactical.id()).orElseThrow()
                    .of(SweepFixtures.TARGET_SHIP).orElseThrow();
            assertEquals(ScanTier.DEEP, scienceContact.tier());
            assertEquals(ScanTier.DEEP, tacticalContact.tier());
            assertTrue(holds(scienceContact,
                    dev.voidcraft.model.sensor.KnowledgeField.SHIELD_FREQUENCY_EXACT));
            assertTrue(holds(tacticalContact,
                    dev.voidcraft.model.sensor.KnowledgeField.SHIELD_FREQUENCY_EXACT),
                    "Tactical is told everything Science is (plan 3.9)");
            assertTrue(holds(tacticalContact,
                    dev.voidcraft.model.sensor.KnowledgeField.WEAPON_MOUNT_CELLS));
            assertFalse(holds(scienceContact,
                    dev.voidcraft.model.sensor.KnowledgeField.WEAPON_MOUNT_CELLS));

            TargetSolutionService service = new TargetSolutionService(
                    fixture.ledger, fixture.discovered, TargetSolutionTuning.DEFAULT);
            int mount = fixture.discovered
                    .discoveryOf(tactical.id(), SweepFixtures.TARGET_SHIP).orElseThrow()
                    .subsystems().stream()
                    .filter(identity -> identity.subsystemClass() == SubsystemClass.WEAPON)
                    .findFirst().orElseThrow().index();
            TargetSelection selection = service.solve(tactical,
                    TargetDesignation.ofSubsystem(tacticalContact.token(), mount, SCAN_END),
                    SCAN_END);
            assertTrue(selection.resolved(), "Tactical should be able to aim at a mount it holds");
            assertEquals(SubsystemClass.WEAPON,
                    selection.solution().orElseThrow().subsystem().orElseThrow().subsystemClass());
        }

        private boolean holds(
                ContactRecord record, dev.voidcraft.model.sensor.KnowledgeField field) {
            return record.believed().stream().anyMatch(believed -> believed.field() == field);
        }
    }

    private static ComponentRecord mountOf(ComponentRegistry registry) {
        return registry.recordsOf(SweepFixtures.TARGET_SHIP).stream()
                .filter(record -> record.placement().cell().equals(new BlockCell(3, 1, -2)))
                .findFirst()
                .orElseThrow();
    }
}
