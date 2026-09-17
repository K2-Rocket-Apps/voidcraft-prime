package dev.voidcraft.domain.ewar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.sensor.SweepFixtures;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ewar.EwarMode;
import dev.voidcraft.model.ewar.SpoofTuning;
import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #36: a decoy launcher that is powered, cool and off cooldown puts false contacts into the
 * belief of the crews that can see the hull carrying it — and into nobody else's.
 *
 * <p>The fixture is deliberately the sensor one rather than the electronic-warfare one: what is
 * under test here is the join between a launcher and real observers holding real contacts, so the
 * contacts have to be earned by a real sweep rather than hand-built.
 */
class DecoyLauncherTest {

    private static final WorldPoint ORIGIN = new WorldPoint(0, 64, 0);
    private static final long SWEEP_START = 10L;
    private static final int SWEEP_TICKS = 200;

    private static final class Scene {

        final SweepFixtures.World fixture = new SweepFixtures.World();
        final SpoofProjectionStore store = new SpoofProjectionStore(SpoofTuning.DEFAULT);
        final EwarEmitterRuntime runtime = new EwarEmitterRuntime();
        final ObserverContext watcher;
        final ObserverContext ownCrew;
        final ComponentRecord launcher;
        final DecoyLauncher decoys;

        /**
         * The observer ship watches the target ship; the target ship carries the launcher, so the
         * decoys are projected into the watcher's belief about the target.
         */
        Scene() {
            this(SWEEP_TICKS);
        }

        Scene(int sweepTicks) {
            SweepFixtures.surveyArray(
                    fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
            SweepFixtures.equipTarget(fixture.registry, SweepFixtures.TARGET_SHIP);
            fixture.shields.put(
                    SweepFixtures.TARGET_SHIP, SweepFixtures.shields(SweepFixtures.TARGET_SHIP));
            fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
            fixture.world.present(SweepFixtures.candidate(
                    SweepFixtures.TARGET_SHIP, new WorldPoint(0, 64, -200), EmissionProfile.SILENT));
            watcher = SweepFixtures.observer(
                    1L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.tactical());
            ownCrew = SweepFixtures.observer(
                    2L, SweepFixtures.TARGET_SHIP, SweepFixtures.science());
            fixture.ledger.register(watcher);
            fixture.ledger.register(ownCrew);
            fixture.run(SWEEP_START, sweepTicks);
            launcher = EwarFixtures.decoyLauncher(
                    fixture.registry, SweepFixtures.TARGET_SHIP, EwarMode.BARRAGE);
            decoys = new DecoyLauncher(
                    fixture.registry,
                    runtime,
                    store,
                    fixture.ledger,
                    EwarPowerPort.UNMETERED,
                    SpoofTuning.DEFAULT);
        }

        int launch(long tick) {
            return decoys.launch(SweepFixtures.TARGET_SHIP, new TickStamp(tick));
        }

        ContactRecord watcherContact() {
            return fixture.ledger.knowledgeOf(watcher.id()).orElseThrow()
                    .of(SweepFixtures.TARGET_SHIP).orElseThrow();
        }
    }

    @Test
    @DisplayName("a launcher puts a decoy into the belief of a crew that can see the hull")
    void aWatcherIsFooled() {
        Scene scene = new Scene();
        assertEquals(1, scene.launch(400L));
        assertEquals(1, scene.store.countOf(scene.watcher.id()));
    }

    @Test
    @DisplayName("a crew is not fooled by its own countermeasures")
    void ownCrewIsNotFooled() {
        Scene scene = new Scene();
        scene.launch(400L);
        assertEquals(0, scene.store.countOf(scene.ownCrew.id()));
    }

    @Test
    @DisplayName("a decoy is believed beside what the observer believes, never beside the truth")
    void theDecoySitsBesideTheBelief() {
        Scene scene = new Scene();
        scene.launch(400L);
        List<SpoofProjection> held = scene.store.of(scene.watcher.id());
        assertEquals(1, held.size());
        WorldPoint believed = scene.watcherContact().estimate().position();
        WorldPoint decoy = held.get(0).believed().position();
        assertNotEquals(believed, decoy, "a decoy on top of the track it copies is not a decoy");
        double offset = believed.distanceTo(decoy);
        assertEquals(SpoofTuning.DEFAULT.offsetMetres(), offset, 1.0,
                "the offset is the tuned one rather than an arbitrary one");
    }

    @Test
    @DisplayName("a decoy carries the observer's own uncertainty, so it does not stand out")
    void theDecoyBorrowsTheTracksUncertainty() {
        Scene scene = new Scene();
        scene.launch(400L);
        SpoofProjection projection = scene.store.of(scene.watcher.id()).get(0);
        ContactRecord real = scene.watcherContact();
        assertEquals(real.estimate().positionSigmaMetres(),
                projection.believed().positionSigmaMetres());
        assertEquals(real.estimate().sizeMetres(), projection.believed().sizeMetres());
    }

    @Test
    @DisplayName("a decoy imitates a signal too weak to analyse, whatever the real track is")
    void aDecoyIsNeverAnAnalysis() {
        Scene scene = new Scene();
        scene.launch(400L);
        assertEquals(ScanTier.BETTER, scene.watcherContact().tier(),
                "the fixture's real contact must be deeper than BASIC for this to mean anything");
        assertTrue(scene.store.of(scene.watcher.id()).get(0).signalPermille()
                        < dev.voidcraft.model.sensor.ScanThresholds.DEFAULT.deepFloorPermille(),
                "an analysable decoy would have to report subsystems it does not have");
    }

    @Test
    @DisplayName("a crew who actually analysed the hull is not fooled by anything it launches")
    void aDeepAnalysisIsNotFooled() {
        Scene scene = new Scene(400);
        assertEquals(ScanTier.DEEP, scene.watcherContact().tier(),
                "this scene exists to hold a deep analysis");
        assertEquals(0, scene.launch(600L),
                "counter-detection is a crew earning immunity, not a flag telling them they were");
        assertEquals(0, scene.store.countOf(scene.watcher.id()));
    }

    @Test
    @DisplayName("the launch cooldown is spent on the attempt, so a launcher cannot spam every tick")
    void cooldownIsSpentOnTheAttempt() {
        Scene scene = new Scene();
        assertEquals(1, scene.launch(400L));
        assertEquals(0, scene.launch(401L), "still inside the tuned launch interval");
        assertEquals(1, scene.store.countOf(scene.watcher.id()));
    }

    @Test
    @DisplayName("a launcher commanded to standby launches nothing")
    void standbyLaunchesNothing() {
        Scene scene = new Scene();
        EwarFixtures.decoyLauncher(
                scene.fixture.registry, SweepFixtures.ALLY_SHIP, EwarMode.STANDBY);
        assertEquals(0, scene.decoys.launch(SweepFixtures.ALLY_SHIP, new TickStamp(400L)));
    }

    @Test
    @DisplayName("an unpowered launcher launches nothing")
    void unpoweredLaunchesNothing() {
        Scene scene = new Scene();
        DecoyLauncher shed = new DecoyLauncher(
                scene.fixture.registry,
                scene.runtime,
                scene.store,
                scene.fixture.ledger,
                EwarPowerPort.SHED,
                SpoofTuning.DEFAULT);
        assertEquals(0, shed.launch(SweepFixtures.TARGET_SHIP, new TickStamp(400L)));
        assertEquals(0, scene.store.size());
    }

    @Test
    @DisplayName("the same launcher, tick and seat always produce the same decoy")
    void deterministicAndReplaySafe() {
        Scene first = new Scene();
        Scene second = new Scene();
        first.launch(400L);
        second.launch(400L);
        assertEquals(first.store.of(first.watcher.id()).get(0).believed().position(),
                second.store.of(second.watcher.id()).get(0).believed().position());
    }

    @Test
    @DisplayName("two seats watching the same hull are shown decoys in different places")
    void twoSeatsSeeDifferentDecoys() {
        Scene scene = new Scene();
        ObserverContext secondWatcher = SweepFixtures.observer(
                3L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.science());
        scene.fixture.ledger.register(secondWatcher);
        scene.fixture.run(SWEEP_START + SWEEP_TICKS, 60);
        scene.launch(500L);
        assertTrue(scene.store.countOf(scene.watcher.id()) > 0);
        assertTrue(scene.store.countOf(secondWatcher.id()) > 0);
        assertNotEquals(
                scene.store.of(scene.watcher.id()).get(0).believed().position(),
                scene.store.of(secondWatcher.id()).get(0).believed().position());
    }

    /**
     * Regression for the side channel an adversarial review demonstrated: the launcher minted the
     * projection's contact token before the store decided whether anybody would believe it, and the
     * token counter is on the wire for every contact its owner holds. The victim could therefore
     * count the decoys fired at them by sampling their own next token — an attacker-timed source
     * count handed to the one crew the whole subsystem exists to keep in the dark.
     */
    @Test
    @DisplayName("a decoy nobody believes costs its target nothing it can observe")
    void adiscriminatedLaunchMintsNoToken() {
        Scene scene = new Scene(400);
        ObserverKnowledge victim =
                scene.fixture.ledger.knowledgeOf(scene.watcher.id()).orElseThrow();
        long before = victim.mintToken().value();
        for (long tick = 600L; tick < 700L; tick++) {
            scene.launch(tick);
        }
        assertEquals(0, scene.store.countOf(scene.watcher.id()),
                "this scene's analysis discriminates every projection");
        assertEquals(before + 1L, victim.mintToken().value(),
                "only this test's own two samples may have moved the counter");
    }
}
