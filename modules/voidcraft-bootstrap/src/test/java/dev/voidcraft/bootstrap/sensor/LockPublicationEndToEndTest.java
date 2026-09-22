package dev.voidcraft.bootstrap.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lock.LockCue;
import dev.voidcraft.client.lock.LockIndicatorPresentation.CauseKind;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.lock.LockPanel;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.sensor.ScienceHudPresentation;
import dev.voidcraft.contract.lock.LockProjection;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.ScienceProjectionCodec;
import dev.voidcraft.domain.ewar.InterferenceIndex;
import dev.voidcraft.domain.lock.LockRegistry;
import dev.voidcraft.domain.lock.LockSystem;
import dev.voidcraft.domain.sensor.DiscoveredSubsystems;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.Observation;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.domain.targeting.TargetSolutionService;
import dev.voidcraft.domain.targeting.TargetSolutionTuning;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.lock.LockTuning;
import dev.voidcraft.model.pointdefense.PointDefenseModeCounts;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanThresholds;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.replication.lock.LockProjector;
import dev.voidcraft.replication.sensor.ContactProjector;
import dev.voidcraft.replication.sensor.ScienceProjector;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #163: the lock a Tactical seat reads is one the authoritative server produced, carried on
 * the real wire format, and shown by the real client component — end to end, with nothing between
 * the systems replaced by a hand-written row.
 *
 * <p>Every other test of this UI starts from a {@code LockRow} somebody typed. So did the issue's
 * screenshots, which is what its own outstanding note ("the locks are synthetic") was about. This
 * one starts from a contact in the knowledge ledger and a designation, runs the real
 * {@link LockSystem} tick by tick, projects each tick through the production report path
 * ({@link ScienceReplicationHook#reportOf}), puts every report through the real
 * {@link ScienceProjectionCodec}, and feeds the decoded reports to the real {@link LockTracker}
 * the HUD and the Tactical console both draw from. What is asserted is what an operator would
 * read: the progression, the reason, the cues, and that both surfaces read the same thing.
 *
 * <p>What it cannot show is pixels — {@code verification/issue-163-lock-ui/} is for those — and
 * it cannot name either surface: {@code ScienceHud} and the Tactical console are Fabric client
 * classes, and that they read one tracker and draw with one indicator is checked by
 * {@code LockIndicatorConsumersTest} and {@code TacticalConsolePanelTest} instead. What this
 * proves is the half above them: that what a surface is handed is what the server committed.
 */
class LockPublicationEndToEndTest {

    private static final ShipKey OBSERVER_SHIP = new ShipKey(1L);
    private static final ShipKey TARGET_SHIP = new ShipKey(2L);
    private static final ContactProjector CONTACTS = new ContactProjector(DecayPolicy.DEFAULT);
    private static final ScienceProjector SCIENCE = new ScienceProjector(ScanThresholds.DEFAULT);
    private static final LockProjector LOCKS = new LockProjector();
    private static final Function<ShipKey, PointDefenseModeCounts> NO_POINT_DEFENSE =
            ship -> PointDefenseModeCounts.NONE;

    /** One tactical seat, its ledger, its designation, and the lock system over them. */
    private static final class Scene {

        final KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, DecayPolicy.DEFAULT);
        final TargetDesignationRegistry designations = new TargetDesignationRegistry();
        final LockRegistry locks = new LockRegistry(LockTuning.DEFAULT);
        final ObserverContext observer = ObserverContext.seated(
                new ObserverId(1L), new ActorKey(100L), OBSERVER_SHIP, StationRoles.TACTICAL, 0L,
                StationPermissions.standard(), SharePolicy.CREW);
        final TargetSolutionService solutions;
        final LockSystem system;
        final ScienceProjectionCodec codec = new ScienceProjectionCodec();
        final LockTracker tracker;
        final List<LockCue> cues = new ArrayList<>();
        final List<ScienceProjection> published = new ArrayList<>();

        int jammingPermille;
        long tick = 100L;
        long clientTick;

        Scene() {
            ledger.register(observer);
            solutions = new TargetSolutionService(ledger, new DiscoveredSubsystems(8), TargetSolutionTuning.DEFAULT);
            system = new LockSystem(ledger, designations, solutions, locks, LockTuning.DEFAULT);
            system.useInterference(new InterferenceIndex() {

                @Override
                public int againstLock(ObserverId who, ShipKey target, TickStamp now) {
                    return jammingPermille;
                }

                @Override
                public int againstSuite(ShipKey observerShip, TickStamp now) {
                    return jammingPermille;
                }
            });
            tracker = new LockTracker((cue, contact) -> cues.add(cue));
        }

        /** A real, fresh, deeply scanned observation of the target: what a working suite earns. */
        Scene observe() {
            ledger.observe(observer.id(), Observation.genuine(
                    TARGET_SHIP, ScanTier.DEEP, new Confidence(950),
                    new ContactEstimate(new WorldPoint(0, 64, -120), new WorldVector(0, 0, 0), 4.0, 1.0, 8.0),
                    Provenance.OWN_SENSORS, List.of(), new TickStamp(tick)));
            return this;
        }

        ContactToken token() {
            return ledger.knowledgeOf(observer.id()).orElseThrow().of(TARGET_SHIP).orElseThrow().token();
        }

        Scene designate() {
            designations.designate(observer.id(), TargetDesignation.ofHull(token(), new TickStamp(tick)));
            return this;
        }

        Scene release() {
            designations.clear(observer.id());
            return this;
        }

        /**
         * Runs the whole server-to-client path for one tick: the lock system advances, the
         * production report is built for this observer, it goes through the real codec, and the
         * client tracker accepts what came back and eases its animation by one client tick.
         */
        Scene step(int ticks) {
            for (int step = 0; step < ticks; step++) {
                tick++;
                // A contact the crew keeps looking at: without this the estimate ages and the
                // lock would be reading a decaying track rather than a held one.
                observe();
                system.tick(new TickStamp(tick));
                ScienceProjection report = reportNow();
                published.add(report);
                ScienceProjection decoded = codec.decode(codec.encode(report));
                tracker.accept(
                        ScienceHudPresentation.lockRowsOf(decoded), clientTick, contactTier(decoded));
                tracker.advance(++clientTick, AccessibilityConfig.defaults());
            }
            return this;
        }

        private ScienceProjection reportNow() {
            ToIntFunction<ShipKey> interference = ship -> jammingPermille;
            return ScienceReplicationHook.reportOf(
                    CONTACTS, SCIENCE, LOCKS, solutions, designations, Optional.of(locks),
                    ship -> Optional.empty(), interference, NO_POINT_DEFENSE,
                    ledger.knowledgeOf(observer.id()).orElseThrow(), new TickStamp(tick),
                    TargetSolutionTuning.DEFAULT.analysisFreshTicks());
        }

        private static Function<ContactToken, Optional<ScanTier>> contactTier(ScienceProjection report) {
            return token -> {
                for (ContactProjection contact : report.knowledge().contacts()) {
                    if (contact.token().equals(token)) {
                        return Optional.of(contact.tier());
                    }
                }
                return Optional.empty();
            };
        }

        LockState serverState() {
            return locks.of(observer.id(), TARGET_SHIP)
                    .map(record -> record.cycle().state())
                    .orElse(LockState.UNLOCKED);
        }

        Readout shown() {
            assertEquals(1, tracker.size(), "the seat holds exactly one lock");
            return tracker.track(0).readout();
        }
    }

    @Test
    @DisplayName("a real designation acquires, locks, and the client shows the server's own progression")
    void aRealLockAcquiresAndTheClientFollowsIt() {
        Scene scene = new Scene().observe().designate();

        scene.step(1);
        assertEquals(LockState.ACQUIRING, scene.serverState(), "a designation starts an acquisition");
        assertEquals(LockState.ACQUIRING, scene.shown().state(), "and the client shows that, not a guess");

        int acquiringProgress = scene.shown().progressPermille();
        scene.step(3);
        assertTrue(scene.shown().progressPermille() > acquiringProgress,
                "the ring fills from progress the server published, was " + acquiringProgress
                        + " now " + scene.shown().progressPermille());

        scene.step(60);
        assertEquals(LockState.LOCKED, scene.serverState(), "a held, deeply scanned contact locks");
        assertEquals(LockState.LOCKED, scene.shown().state());
        assertTrue(scene.shown().qualityVisible(), "a guiding lock shows its quality");
        assertTrue(scene.shown().qualityPercent() > 0, "and that quality is a real delivered number");
        assertTrue(scene.cues.contains(LockCue.LOCK_ACQUIRED),
                "the audio hook fires on the published transition, cues=" + scene.cues);
    }

    @Test
    @DisplayName("a jammer degrades a real lock, and the client reads it as being jammed rather than lost")
    void jammingReadsAsJammingAllTheWayToTheClient() {
        Scene scene = new Scene().observe().designate();
        scene.step(64);
        assertEquals(LockState.LOCKED, scene.serverState(), "the lock is held before the jammer starts");

        scene.jammingPermille = 1000;
        scene.step(12);

        assertEquals(LockState.DEGRADED, scene.serverState(), "a jammed lock degrades rather than breaking");
        Readout shown = scene.shown();
        assertEquals(LockState.DEGRADED, shown.state());
        assertEquals(CauseKind.JAMMED, shown.cause(), "the reason line names jamming, not a lost contact");
        assertNotEquals(InterferenceBand.NONE, shown.jamming(), "and the band the suite feels is published too");
        assertFalse(scene.cues.contains(LockCue.LOCK_LOST), "a degraded lock is not a lost one");
    }

    @Test
    @DisplayName("a lock the server breaks reads as lost on the client, once, with the reason it broke for")
    void aRealLossReadsAsALoss() {
        Scene scene = new Scene().observe().designate();
        scene.step(64);
        assertEquals(LockState.LOCKED, scene.serverState());
        scene.cues.clear();

        // The crew lets go: Issue #182 gives that its own cause, and it is not a loss.
        scene.release();
        scene.step(4);

        assertEquals(LockState.BROKEN, scene.serverState(), "an undesignated lock breaks");
        assertEquals(LockState.BROKEN, scene.shown().state());
        assertEquals(CauseKind.UNDESIGNATED, scene.shown().cause(),
                "letting go deliberately is not the same as losing the contact");
        assertFalse(scene.cues.contains(LockCue.LOCK_LOST), "and it raises no loss cue");
    }

    @Test
    @DisplayName("the client never runs ahead of the server: ticking alone advances no state")
    void theClientNeverAdvancesARealLockOnItsOwn() {
        Scene scene = new Scene().observe().designate();
        scene.step(2);
        LockState published = scene.shown().state();
        assertEquals(LockState.ACQUIRING, published);

        Readout before = scene.shown();
        for (int tick = 0; tick < 200; tick++) {
            scene.tracker.advance(++scene.clientTick, AccessibilityConfig.defaults());
        }

        assertSame(before, scene.shown(), "no report arrived, so the readout cannot have changed");
        assertEquals(published, scene.shown().state());
    }

    @Test
    @DisplayName("what a console plans to draw is the lock the server published, field for field")
    void theConsolePlansOverThePublishedLock() {
        Scene scene = new Scene().observe().designate();
        scene.step(64);

        List<Readout> readouts = new ArrayList<>();
        for (int index = 0; index < scene.tracker.size(); index++) {
            readouts.add(scene.tracker.track(index).readout());
        }
        // The console is the bounded surface, so it is the one with a decision to make; with a
        // real one-lock report it shows that lock and reports nothing hidden.
        LockPanel.Plan plan = LockPanel.plan(readouts, 160);

        assertEquals(1, plan.shown());
        assertEquals(0, plan.hidden());
        assertFalse(plan.noLocks());

        // Not "the tracker equals itself": the rows a surface would draw are checked against the
        // projection that crossed the wire, which is the server's own answer for this observer.
        LockProjection published = scene.published.get(scene.published.size() - 1).locks().get(0);
        Readout drawn = readouts.get(0);
        assertEquals(1, readouts.size());
        assertEquals(published.contact(), drawn.contact());
        assertEquals(published.state(), drawn.state());
        assertEquals(published.deliveredQualityPermille(), drawn.qualityPermille());
        assertEquals(published.progressPermille(), drawn.progressPermille());
        assertEquals(published.interference(), drawn.jamming());
    }

    @Test
    @DisplayName("what the client shows survives the real wire format: the decoded report is what it reads")
    void theReportIsTheOneThatCrossedTheWire() {
        Scene scene = new Scene().observe().designate();
        scene.step(64);

        ScienceProjection sent = scene.published.get(scene.published.size() - 1);
        ScienceProjection decoded = scene.codec.decode(scene.codec.encode(sent));

        assertEquals(sent.locks(), decoded.locks(), "the locks a seat is shown are the bytes it received");
        assertEquals(1, decoded.locks().size());
        assertEquals(scene.shown().qualityPermille(), decoded.locks().get(0).deliveredQualityPermille());
        assertEquals(scene.shown().progressPermille(), decoded.locks().get(0).progressPermille());
    }
}
