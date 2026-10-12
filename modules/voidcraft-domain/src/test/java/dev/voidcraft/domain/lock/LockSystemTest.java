package dev.voidcraft.domain.lock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.ewar.InterferenceIndex;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.SweepFixtures;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.domain.targeting.TargetSolutionService;
import dev.voidcraft.domain.targeting.TargetSolutionTuning;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.lock.LockTuning;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Issue #36: a lock is earned over time from what the crew knows, held against conditions, and
 * degraded before it is lost.
 */
class LockSystemTest {

    private static final WorldPoint ORIGIN = new WorldPoint(0, 64, 0);
    private static final long SWEEP_START = 10L;
    private static final int SWEEP_TICKS = 400;

    private static final class Scene {

        final SweepFixtures.World fixture = new SweepFixtures.World();
        final TargetDesignationRegistry designations = new TargetDesignationRegistry();
        final LockRegistry locks;
        final List<LockChangeEvent> events = new ArrayList<>();
        final ObserverContext observer;
        final LockSystem system;
        long tick = SWEEP_START + SWEEP_TICKS;

        Scene() {
            this(LockTuning.DEFAULT);
        }

        Scene(LockTuning tuning) {
            locks = new LockRegistry(tuning);
            SweepFixtures.surveyArray(
                    fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
            SweepFixtures.equipTarget(fixture.registry, SweepFixtures.TARGET_SHIP);
            fixture.shields.put(
                    SweepFixtures.TARGET_SHIP, SweepFixtures.shields(SweepFixtures.TARGET_SHIP));
            fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
            fixture.world.present(SweepFixtures.candidate(
                    SweepFixtures.TARGET_SHIP, new WorldPoint(0, 64, -200), EmissionProfile.SILENT));
            observer = SweepFixtures.observer(
                    1L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.tactical());
            fixture.ledger.register(observer);
            fixture.run(SWEEP_START, SWEEP_TICKS);
            system = new LockSystem(
                    fixture.ledger,
                    designations,
                    new TargetSolutionService(
                            fixture.ledger, fixture.discovered, TargetSolutionTuning.DEFAULT),
                    locks,
                    tuning);
            system.useEventHook(new LockEventHook() {

                @Override
                public void onLockChanged(LockChangeEvent event) {
                    events.add(event);
                }
            });
        }

        ContactRecord contact() {
            return fixture.ledger.knowledgeOf(observer.id()).orElseThrow()
                    .of(SweepFixtures.TARGET_SHIP).orElseThrow();
        }

        Scene designate() {
            designations.designate(observer.id(),
                    TargetDesignation.ofHull(contact().token(), new TickStamp(tick)));
            return this;
        }

        Scene track() {
            designations.track(observer.id(), List.of(contact().token()));
            return this;
        }

        Scene untrack() {
            designations.track(observer.id(), List.of());
            return this;
        }

        Scene jamming(int permille) {
            system.useInterference(new InterferenceIndex() {

                @Override
                public int againstLock(ObserverId who, ShipKey target, TickStamp now) {
                    return permille;
                }

                @Override
                public int againstSuite(ShipKey observerShip, TickStamp now) {
                    return permille;
                }
            });
            return this;
        }

        Scene advance(int ticks) {
            for (int step = 0; step < ticks; step++) {
                system.tick(new TickStamp(++tick));
            }
            return this;
        }

        Optional<LockRecord> lock() {
            return locks.of(observer.id(), SweepFixtures.TARGET_SHIP);
        }

        LockState state() {
            return lock().map(record -> record.cycle().state()).orElse(LockState.UNLOCKED);
        }
    }

    @Nested
    @DisplayName("a lock is a standing designation, advanced over time")
    class Acquisition {

        @Test
        @DisplayName("no designation means no lock, however well the target is known")
        void undesignated() {
            Scene scene = new Scene().advance(200);
            assertEquals(LockState.UNLOCKED, scene.state());
            assertEquals(0, scene.locks.size());
        }

        @Test
        @DisplayName("a designation opens an acquisition rather than a lock")
        void designationOpensAnAcquisition() {
            Scene scene = new Scene().designate().advance(1);
            assertEquals(LockState.ACQUIRING, scene.state());
            assertEquals(0, scene.lock().orElseThrow().deliveredQualityPermille(),
                    "an acquisition guides nothing");
        }

        @Test
        @DisplayName("holding the designation converts the acquisition into a lock")
        void convertsAfterTheAcquisitionWindow() {
            Scene scene = new Scene().designate().advance(LockTuning.DEFAULT.acquireTicks() + 2);
            assertEquals(LockState.LOCKED, scene.state());
            assertTrue(scene.lock().orElseThrow().deliveredQualityPermille() > 0);
        }

        @Test
        @DisplayName("the opening tick is a step, not a free extra one")
        void openingIsItsOwnStep() {
            Scene scene = new Scene().designate().advance(1);
            assertEquals(LockCause.DESIGNATED, scene.lock().orElseThrow().lastCause());
            assertEquals(0, scene.lock().orElseThrow().cycle().progressPermille());
        }

        @Test
        @DisplayName("opening a lock is reported as a change from no lock at all")
        void openingIsReported() {
            Scene scene = new Scene().designate().advance(1);
            assertEquals(1, scene.events.size());
            assertEquals(LockState.UNLOCKED, scene.events.get(0).from());
            assertEquals(LockState.ACQUIRING, scene.events.get(0).to());
        }
    }

    @Nested
    @DisplayName("ADR-0106: a seat locks every contact it tracks, not only its designation")
    class Tracks {

        @Test
        @DisplayName("a tracked contact is acquired and locked without being designated")
        void aTrackedContactIsLocked() {
            Scene scene = new Scene().track().advance(LockTuning.DEFAULT.acquireTicks() + 2);
            assertEquals(LockState.LOCKED, scene.state());
            assertTrue(scene.lock().orElseThrow().deliveredQualityPermille() > 0, "a tracked lock guides");
        }

        @Test
        @DisplayName("a contact no longer tracked stops being fed, and its lock breaks")
        void anUntrackedContactsLockBreaks() {
            Scene scene = new Scene().track().advance(LockTuning.DEFAULT.acquireTicks() + 2);
            scene.untrack().advance(LockTuning.DEFAULT.graceTicks() + 2);
            assertTrue(scene.state() == LockState.BROKEN || scene.state() == LockState.UNLOCKED,
                    "no longer fed: " + scene.state());
        }

        @Test
        @DisplayName("tracking and designating the same contact holds one lock on it")
        void trackingTheDesignationHoldsOneLock() {
            Scene scene = new Scene().designate().track().advance(LockTuning.DEFAULT.acquireTicks() + 2);
            assertEquals(LockState.LOCKED, scene.state());
            assertEquals(1, scene.locks.size());
        }

        @Test
        @DisplayName("a full seat gives up a lock nothing feeds and that guides nothing to lock a tracked contact")
        void aTrackedContactTakesASpentSlot() {
            LockTuning one = new LockTuning(420, 300, 120, 30, 50, 40, 100, 600, 600, 500, 1);
            Scene scene = new Scene(one);
            // The seat's one slot holds an acquisition on a ship it no longer feeds.
            ShipKey gone = new ShipKey(999L);
            scene.locks.put(new LockRecord(scene.observer.id(), gone, new ContactToken(999L),
                    dev.voidcraft.model.lock.LockProgression.begin(one).cycle(), 0, 0, Optional.empty(),
                    LockCause.DESIGNATED, new TickStamp(scene.tick), new TickStamp(scene.tick), 0L));
            scene.track().advance(one.acquireTicks() + 2);
            assertEquals(LockState.LOCKED, scene.state(), "the tracked contact is locked");
            assertTrue(scene.locks.of(scene.observer.id(), gone).isEmpty(), "in the spent lock's slot");
        }

        @Test
        @DisplayName("the track list is bounded")
        void theTrackListIsBounded() {
            TargetDesignationRegistry registry = new TargetDesignationRegistry();
            List<ContactToken> many = new ArrayList<>();
            for (long token = 1; token <= TargetDesignationRegistry.MAX_TRACKS + 5; token++) {
                many.add(new ContactToken(token));
            }
            ObserverId seat = new ObserverId(7L);
            registry.track(seat, many);
            assertEquals(TargetDesignationRegistry.MAX_TRACKS, registry.tracks(seat).size());
            registry.clear(seat);
            assertTrue(registry.tracks(seat).isEmpty(), "giving the seat up drops its tracks");
        }
    }

    @Nested
    @DisplayName("electronic warfare")
    class Interference {

        @Test
        @DisplayName("heavy jamming degrades a held lock and names interference as the reason")
        void jammingDegrades() {
            Scene scene = new Scene().designate().advance(LockTuning.DEFAULT.acquireTicks() + 2);
            assertEquals(LockState.LOCKED, scene.state());
            scene.jamming(950).advance(1);
            assertEquals(LockState.DEGRADED, scene.state());
            assertEquals(LockCause.INTERFERENCE, scene.lock().orElseThrow().lastCause());
        }

        @Test
        @DisplayName("sustained jamming loses the lock through the grace clock, not in one tick")
        void sustainedJammingBreaksTheLock() {
            Scene scene = new Scene().designate().advance(LockTuning.DEFAULT.acquireTicks() + 2);
            scene.jamming(1000).advance(1);
            assertEquals(LockState.DEGRADED, scene.state(), "never severed outright");
            scene.advance(LockTuning.DEFAULT.graceTicks());
            assertEquals(LockState.BROKEN, scene.state());
        }

        @Test
        @DisplayName("a degraded lock delivers less quality than a held one")
        void degradedDeliversLess() {
            Scene scene = new Scene().designate().advance(LockTuning.DEFAULT.acquireTicks() + 2);
            int held = scene.lock().orElseThrow().deliveredQualityPermille();
            scene.jamming(700).advance(1);
            assertTrue(scene.lock().orElseThrow().deliveredQualityPermille() < held);
        }

        @Test
        @DisplayName("jamming stalls an acquisition instead of ending it")
        void jammingStallsAcquisition() {
            Scene scene = new Scene().designate().advance(3).jamming(1000).advance(5);
            assertEquals(LockState.ACQUIRING, scene.state());
        }

        @Test
        @DisplayName("interference the field does not report does not move the lock")
        void noFieldMeansNoInterference() {
            Scene scene = new Scene().designate().advance(LockTuning.DEFAULT.acquireTicks() + 20);
            assertEquals(LockState.LOCKED, scene.state());
            assertEquals(0, scene.lock().orElseThrow().interferencePermille());
        }
    }

    @Nested
    @DisplayName("letting go")
    class Release {

        @Test
        @DisplayName("clearing a designation stops feeding the lock, which breaks as undesignated and is retained")
        void undesignatingBreaksTheLock() {
            Scene scene = new Scene().designate().advance(LockTuning.DEFAULT.acquireTicks() + 2);
            scene.designations.clear(scene.observer.id());
            scene.advance(1);
            assertEquals(LockState.BROKEN, scene.state());
            assertEquals(LockCause.UNDESIGNATED, scene.lock().orElseThrow().lastCause(),
                    "a deliberate release must not read as a signal loss");
        }

        @Test
        @DisplayName("switching a designation to another target breaks the old lock as undesignated")
        void switchingDesignationBreaksTheOldLockAsUndesignated() {
            // A second, independently scanned target, built the same way Scene builds its own, so
            // the seat can hold a designation on one contact while a lock is retained on another.
            SweepFixtures.World fixture = new SweepFixtures.World();
            SweepFixtures.surveyArray(fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
            SweepFixtures.equipTarget(fixture.registry, SweepFixtures.TARGET_SHIP);
            SweepFixtures.equipTarget(fixture.registry, SweepFixtures.ALLY_SHIP);
            fixture.shields.put(
                    SweepFixtures.TARGET_SHIP, SweepFixtures.shields(SweepFixtures.TARGET_SHIP));
            fixture.shields.put(
                    SweepFixtures.ALLY_SHIP, SweepFixtures.shields(SweepFixtures.ALLY_SHIP));
            fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
            fixture.world.present(SweepFixtures.candidate(
                    SweepFixtures.TARGET_SHIP, new WorldPoint(0, 64, -200), EmissionProfile.SILENT));
            // Offset in x, not directly behind the first target on the same bearing, so the first
            // target's own hull does not occlude the line of sight to this one.
            fixture.world.present(SweepFixtures.candidate(
                    SweepFixtures.ALLY_SHIP, new WorldPoint(80, 64, -200), EmissionProfile.SILENT));
            ObserverContext observer =
                    SweepFixtures.observer(1L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.tactical());
            fixture.ledger.register(observer);
            fixture.run(SWEEP_START, SWEEP_TICKS);

            TargetDesignationRegistry designations = new TargetDesignationRegistry();
            LockRegistry locks = new LockRegistry(LockTuning.DEFAULT);
            LockSystem system = new LockSystem(
                    fixture.ledger, designations,
                    new TargetSolutionService(
                            fixture.ledger, fixture.discovered, TargetSolutionTuning.DEFAULT),
                    locks, LockTuning.DEFAULT);
            long tick = SWEEP_START + SWEEP_TICKS;

            ContactToken firstToken = fixture.ledger.knowledgeOf(observer.id()).orElseThrow()
                    .of(SweepFixtures.TARGET_SHIP).orElseThrow().token();
            ContactToken secondToken = fixture.ledger.knowledgeOf(observer.id()).orElseThrow()
                    .of(SweepFixtures.ALLY_SHIP).orElseThrow().token();

            designations.designate(observer.id(), TargetDesignation.ofHull(firstToken, new TickStamp(tick)));
            for (int step = 0; step < LockTuning.DEFAULT.acquireTicks() + 2; step++) {
                system.tick(new TickStamp(++tick));
            }
            assertEquals(LockState.LOCKED,
                    locks.of(observer.id(), SweepFixtures.TARGET_SHIP).orElseThrow().cycle().state());

            designations.designate(observer.id(), TargetDesignation.ofHull(secondToken, new TickStamp(tick)));
            system.tick(new TickStamp(++tick));

            assertEquals(LockCause.UNDESIGNATED,
                    locks.of(observer.id(), SweepFixtures.TARGET_SHIP).orElseThrow().lastCause(),
                    "re-designating to another target must not read the old lock as a signal loss");
            assertEquals(LockState.ACQUIRING,
                    locks.of(observer.id(), SweepFixtures.ALLY_SHIP).orElseThrow().cycle().state(),
                    "the new designation opens its own acquisition on the new target");
        }

        @Test
        @DisplayName("a retained lock is released once its reacquisition window runs out")
        void retentionExpires() {
            Scene scene = new Scene().designate().advance(LockTuning.DEFAULT.acquireTicks() + 2);
            scene.designations.clear(scene.observer.id());
            scene.advance(LockTuning.DEFAULT.reacquireWindowTicks() + 2);
            assertEquals(LockState.UNLOCKED, scene.state());
            assertEquals(0, scene.locks.size());
        }

        @Test
        @DisplayName("re-designating inside the window reacquires rather than starting over cold")
        void reacquisitionIsCheaper() {
            Scene scene = new Scene().designate().advance(LockTuning.DEFAULT.acquireTicks() + 2);
            scene.designations.clear(scene.observer.id());
            scene.advance(2);
            assertEquals(LockState.BROKEN, scene.state());
            scene.designate().advance(1);
            assertEquals(LockState.ACQUIRING, scene.state());
            assertEquals(LockCause.REACQUIRED, scene.lock().orElseThrow().lastCause());
        }

        @Test
        @DisplayName("a target that goes releases every lock on it outright")
        void targetGone() {
            Scene scene = new Scene().designate().advance(LockTuning.DEFAULT.acquireTicks() + 2);
            int released = scene.system.targetGone(SweepFixtures.TARGET_SHIP, new TickStamp(scene.tick));
            assertEquals(1, released);
            assertEquals(0, scene.locks.size());
            assertEquals(LockCause.TARGET_GONE,
                    scene.events.get(scene.events.size() - 1).cause());
        }

        @Test
        @DisplayName("a seat that ends takes its locks with it")
        void observerRetired() {
            Scene scene = new Scene().designate().advance(LockTuning.DEFAULT.acquireTicks() + 2);
            assertEquals(1, scene.system.retire(scene.observer.id(), new TickStamp(scene.tick)));
            assertEquals(0, scene.locks.size());
            assertEquals(LockCause.OBSERVER_RETIRED,
                    scene.events.get(scene.events.size() - 1).cause());
            assertFalse(scene.locks.of(scene.observer.id(), SweepFixtures.TARGET_SHIP).isPresent());
        }
    }

    @Nested
    @DisplayName("bookkeeping")
    class Bookkeeping {

        @Test
        @DisplayName("a quiet tick does not bump the lock's version")
        void quietTicksDoNotDirty() {
            Scene scene = new Scene().designate().advance(LockTuning.DEFAULT.acquireTicks() + 5);
            long version = scene.lock().orElseThrow().version();
            scene.advance(5);
            assertEquals(version, scene.lock().orElseThrow().version());
        }

        @Test
        @DisplayName("per-tick work is bounded by seats, not by ships or contacts")
        void workIsBoundedBySeats() {
            Scene scene = new Scene().designate().advance(LockTuning.DEFAULT.acquireTicks() + 2);
            assertTrue(scene.system.tick(new TickStamp(++scene.tick))
                    <= LockTuning.DEFAULT.maxLocksPerObserver() * scene.fixture.ledger.all().size());
        }
    }
}
