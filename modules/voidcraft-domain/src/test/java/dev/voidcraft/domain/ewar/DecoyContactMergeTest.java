package dev.voidcraft.domain.ewar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.sensor.BelievedField;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.RelationSource;
import dev.voidcraft.domain.sensor.SweepFixtures;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetSolution;
import dev.voidcraft.domain.targeting.TargetSolutionTuning;
import dev.voidcraft.domain.targeting.TargetSelection;
import dev.voidcraft.domain.targeting.TargetSolutionService;
import dev.voidcraft.model.lock.LockTuning;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ewar.DecoyIdentity;
import dev.voidcraft.model.ewar.EwarMode;
import dev.voidcraft.model.ewar.SpoofTuning;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanProgression;
import dev.voidcraft.model.sensor.ScanThresholds;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Issue #36's last acceptance criterion: a decoy that somebody actually believes.
 *
 * <p>The write half shipped first — a launcher that draws power, makes heat, spends a cooldown and
 * stores a bounded, counter-detected, expiring projection per fooled seat. Nothing read that store,
 * so the honest summary at the time was that a decoy "is created, bounded, counter-detected,
 * stored, expired and inspectable server-side, and it moves nobody's belief". These are the tests
 * for moving one.
 *
 * <p>The scene is the sensor fixture rather than the electronic-warfare one, for the same reason
 * {@code DecoyLauncherTest}'s is: the contacts a decoy is placed beside have to be earned by a real
 * sweep, or the join under test is being assumed rather than exercised.
 */
class DecoyContactMergeTest {

    private static final WorldPoint ORIGIN = new WorldPoint(0, 64, 0);
    private static final long SWEEP_START = 10L;
    private static final int SWEEP_TICKS = 200;
    private static final long LAUNCH_TICK = 400L;

    private static final class Scene {

        final SweepFixtures.World fixture = new SweepFixtures.World();
        final SpoofProjectionStore store = new SpoofProjectionStore(SpoofTuning.DEFAULT);
        final EwarEmitterRuntime runtime = new EwarEmitterRuntime();
        final ObserverContext watcher;
        final ComponentRecord launcher;
        final DecoyLauncher decoys;
        final DecoyContactMerge merge;

        Scene() {
            this(RelationSource.NONE);
        }

        Scene(RelationSource relations) {
            this(relations, Optional.empty());
        }

        /**
         * @param shipyard where the observing hull's survey array and body origin sit in model space,
         *     when that is a Valkyrien Skies shipyard rather than beside the hull
         */
        Scene(RelationSource relations, Optional<BlockCell> shipyard) {
            fixture.relations = relations;
            if (shipyard.isPresent()) {
                SweepFixtures.install(fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorTypes.SURVEY_ARRAY,
                        shipyard.get(), new ModelVector(0, 0, -1), new ComponentHealth(100, 100),
                        Optional.of(new SensorExtension(SensorTypes.SURVEY_ARRAY, SensorMode.ACTIVE)));
                fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN, shipyard.get().centreInModel());
            } else {
                SweepFixtures.surveyArray(
                        fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
                fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
            }
            SweepFixtures.equipTarget(fixture.registry, SweepFixtures.TARGET_SHIP);
            fixture.shields.put(
                    SweepFixtures.TARGET_SHIP, SweepFixtures.shields(SweepFixtures.TARGET_SHIP));
            fixture.world.present(SweepFixtures.candidate(
                    SweepFixtures.TARGET_SHIP, new WorldPoint(0, 64, -200), EmissionProfile.SILENT));
            watcher = SweepFixtures.observer(
                    1L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.tactical());
            fixture.ledger.register(watcher);
            fixture.run(SWEEP_START, SWEEP_TICKS);
            launcher = EwarFixtures.decoyLauncher(
                    fixture.registry, SweepFixtures.TARGET_SHIP, EwarMode.BARRAGE);
            decoys = new DecoyLauncher(
                    fixture.registry,
                    runtime,
                    store,
                    fixture.ledger,
                    EwarPowerPort.UNMETERED,
                    SpoofTuning.DEFAULT);
            merge = new DecoyContactMerge(store, fixture.ledger, fixture.world,
                    fixture::capabilityOf, ScanThresholds.DEFAULT, relations);
        }

        int launch(long tick) {
            return decoys.launch(SweepFixtures.TARGET_SHIP, new TickStamp(tick));
        }

        int merge(long tick) {
            return merge.merge(new TickStamp(tick));
        }

        List<ContactRecord> watcherContacts() {
            return List.copyOf(
                    fixture.ledger.knowledgeOf(watcher.id()).orElseThrow().contacts());
        }

        Optional<ContactRecord> decoyContact() {
            return watcherContacts().stream()
                    .filter(record -> DecoyIdentity.isDecoy(record.target()))
                    .findFirst();
        }

        ContactRecord realContact() {
            return fixture.ledger.knowledgeOf(watcher.id()).orElseThrow()
                    .of(SweepFixtures.TARGET_SHIP).orElseThrow();
        }
    }

    @Nested
    @DisplayName("a decoy becomes a contact the crew holds")
    class Believed {

        @Test
        @DisplayName("merging puts the decoy into the fooled seat's own contact list")
        void theDecoyBecomesAContact() {
            Scene scene = new Scene();
            int before = scene.watcherContacts().size();
            assertEquals(1, scene.launch(LAUNCH_TICK));
            assertEquals(1, scene.merge(LAUNCH_TICK),
                    "the live projection should have been merged exactly once");
            assertEquals(before + 1, scene.watcherContacts().size(),
                    "the fooled seat should now hold one more contact than the hull it can see");
            assertTrue(scene.decoyContact().isPresent(),
                    "and that contact should be the decoy");
        }

        @Test
        @DisplayName("a hull whose model space is a far shipyard is fooled all the same")
        void aShipyardHullIsFooledAllTheSame() {
            // Issue #171: the merge measures range and bearing from the observing hull, and on
            // Valkyrien Skies that hull's model origin is its shipyard's, tens of millions of metres
            // away. Measured from there, no decoy is ever in range.
            Scene plain = new Scene();
            Scene yard = new Scene(RelationSource.NONE, Optional.of(new BlockCell(-28_669_960, 144, 12_290_044)));
            for (Scene scene : List.of(plain, yard)) {
                assertEquals(1, scene.launch(LAUNCH_TICK));
                assertEquals(1, scene.merge(LAUNCH_TICK));
            }
            // The same decoy, the same distance and bearing from the same hull: what the crew is
            // told about it cannot depend on where the hull's blocks happen to be stored.
            assertEquals(plain.decoyContact().orElseThrow().believed(),
                    yard.decoyContact().orElseThrow().believed(),
                    "the range and bearing a crew is shown are measured from their own hull");
        }

        @Test
        @DisplayName("nothing reads the store until the merge runs, which was the whole gap")
        void withoutTheMergeNobodyBelievesAnything() {
            Scene scene = new Scene();
            int before = scene.watcherContacts().size();
            scene.launch(LAUNCH_TICK);
            assertEquals(1, scene.store.countOf(scene.watcher.id()),
                    "the projection exists in the store");
            assertEquals(before, scene.watcherContacts().size(),
                    "but until the merge runs it has moved nobody's belief, which is exactly what "
                            + "Issue #36 shipped and said so");
        }

        @Test
        @DisplayName("merging the same projection again keeps one contact, not a new one per tick")
        void repeatedMergesDoNotMultiply() {
            Scene scene = new Scene();
            scene.launch(LAUNCH_TICK);
            for (long tick = LAUNCH_TICK; tick < LAUNCH_TICK + 20L; tick++) {
                scene.merge(tick);
            }
            assertEquals(1, scene.watcherContacts().stream()
                            .filter(record -> DecoyIdentity.isDecoy(record.target())).count(),
                    "a decoy re-observed every tick is one track being kept fresh, exactly as a "
                            + "real hull swept every tick is");
        }
    }

    @Nested
    @DisplayName("a decoy contact is shaped like every other contact")
    class Indistinguishable {

        @Test
        @DisplayName("it claims own sensors and a shallow return, like any faint real track")
        void itLooksLikeARealShallowTrack() {
            Scene scene = new Scene();
            scene.launch(LAUNCH_TICK);
            scene.merge(LAUNCH_TICK);
            ContactRecord decoy = scene.decoyContact().orElseThrow();
            assertEquals(Provenance.OWN_SENSORS, decoy.provenance(),
                    "a decoy reports the provenance it imitates; there is no spoofed provenance");
            assertEquals(ScanTier.BASIC, decoy.tier(),
                    "a decoy the crew has only just noticed is a bare detection, like any other");
            assertTrue(decoy.state().plotted(), "a decoy the crew cannot plot is not a decoy");
        }

        @Test
        @DisplayName("its confidence is a number an honest contact at that tier also reports")
        void itsConfidenceIsOneAnHonestContactCanReport() {
            Scene scene = new Scene();
            scene.launch(LAUNCH_TICK);
            scene.merge(LAUNCH_TICK);
            ContactRecord decoy = scene.decoyContact().orElseThrow();

            assertEquals(ScanProgression.disclosedConfidence(decoy.tier()).permille(),
                    decoy.confidence().permille(),
                    "a decoy carrying any other confidence carries a number no real contact can "
                            + "report, and one integer comparison on a field already on the wire "
                            + "separates every decoy in the plot from every real one");
        }

        @Test
        @DisplayName("no decoy ever reports a confidence outside the honest set, at any age")
        void noDecoyEverReportsAnImpossibleConfidence() {
            Set<Integer> honest = new HashSet<>();
            for (ScanTier tier : ScanTier.values()) {
                if (tier != ScanTier.NONE) {
                    honest.add(ScanProgression.disclosedConfidence(tier).permille());
                }
            }
            Scene scene = new Scene();
            scene.launch(LAUNCH_TICK);
            Set<Integer> seen = new HashSet<>();
            for (long tick = LAUNCH_TICK; tick < LAUNCH_TICK + 120L; tick++) {
                scene.merge(tick);
                scene.decoyContact().ifPresent(
                        decoy -> seen.add(decoy.confidence().permille()));
            }
            assertTrue(!seen.isEmpty(), "the sweep of ticks must actually observe a decoy");
            assertTrue(honest.containsAll(seen),
                    "over a hundred and twenty ticks a decoy reported " + seen + ", and the only "
                            + "confidences an honest contact can report are " + honest);
        }

        @Test
        @DisplayName("a held decoy classifies, so its scan does not sit finished and shallow forever")
        void aHeldDecoyClassifies() {
            Scene scene = new Scene();
            scene.launch(LAUNCH_TICK);
            Set<ScanTier> tiers = new HashSet<>();
            for (long tick = LAUNCH_TICK; tick < LAUNCH_TICK + 120L; tick++) {
                scene.merge(tick);
                scene.decoyContact().ifPresent(decoy -> tiers.add(decoy.tier()));
            }
            assertTrue(tiers.contains(ScanTier.BETTER),
                    "a decoy held for two minutes never left " + tiers + ". A track pinned at one "
                            + "tier while a real contact under the same suite promotes is a decoy "
                            + "the crew can spot on the stock Science console");
            assertTrue(!tiers.contains(ScanTier.DEEP),
                    "a decoy reached " + tiers + "; an analysed decoy would have to report "
                            + "subsystems it does not have");
        }

        @Test
        @DisplayName("the server records it as a deception, for the one audited view that may say so")
        void theServerRecordsTheDeception() {
            Scene scene = new Scene();
            scene.launch(LAUNCH_TICK);
            scene.merge(LAUNCH_TICK);
            assertTrue(scene.decoyContact().orElseThrow().spoofed(),
                    "ADR-0031 D15 records a deception on ContactRecord.spoofed, and D16's "
                            + "permissioned inspector is the one reader that may say so. A decoy "
                            + "filed as a genuine return makes the strongest deception the system "
                            + "can produce the one the audit trail calls honest");
        }

        @Test
        @DisplayName("it carries believed fields, because a contact carrying none is a tell")
        void itCarriesTheFieldsItsTierGrants() {
            Scene scene = new Scene();
            scene.launch(LAUNCH_TICK);
            scene.merge(LAUNCH_TICK);
            ContactRecord decoy = scene.decoyContact().orElseThrow();
            assertFalse(decoy.believed().isEmpty(),
                    "an empty field list would single the decoy out without anybody looking at "
                            + "what is in it");
            for (var field : decoy.believed()) {
                assertTrue(field.survivesAt(ScanTier.BASIC),
                        field.field() + " does not survive at the tier the decoy claims, so the "
                                + "decoy carries something a real contact at that tier could not");
            }
        }

        @Test
        @DisplayName("the token comes from the same counter every real contact's does")
        void theTokenIsDrawnFromTheOrdinarySequence() {
            Scene scene = new Scene();
            scene.launch(LAUNCH_TICK);
            scene.merge(LAUNCH_TICK);
            long real = scene.realContact().token().value();
            long decoy = scene.decoyContact().orElseThrow().token().value();
            assertNotEquals(real, decoy);
            assertTrue(decoy > 0L, "a token is positive whatever it names");
        }
    }

    @Nested
    @DisplayName("a decoy reads as its launcher does (Issue #224)")
    class Relation {

        @Test
        @DisplayName("a classified decoy carries its launcher's relation, not one of its own")
        void aDecoyWearsItsLaunchersRelation() {
            // Hostile for the launcher's real hull and neutral for anything else, so a merge that
            // asked about the phantom key rather than the emitting ship would be caught.
            Scene scene = new Scene((target, observerShip) -> Optional.of(
                    target.equals(SweepFixtures.TARGET_SHIP) ? IffRelation.HOSTILE : IffRelation.NEUTRAL));
            assertEquals(1, scene.launch(LAUNCH_TICK));
            ContactRecord decoy = null;
            for (long tick = LAUNCH_TICK; tick < LAUNCH_TICK + 120L; tick++) {
                scene.merge(tick);
                Optional<ContactRecord> held = scene.decoyContact();
                if (held.isPresent() && held.get().tier() == ScanTier.BETTER) {
                    decoy = held.get();
                    break;
                }
                held.ifPresent(shallow -> assertTrue(relationOf(shallow).isEmpty(),
                        "a decoy held at " + shallow.tier() + " must withhold the relation as a real contact does"));
            }
            assertTrue(decoy != null, "the decoy never classified");
            assertEquals(Optional.of(IffRelation.HOSTILE), relationOf(decoy));
            assertEquals(relationOf(scene.realContact()), relationOf(decoy),
                    "the decoy and the hull it imitates must not differ on the one field a crew reads first");
        }

        private Optional<IffRelation> relationOf(ContactRecord record) {
            for (BelievedField field : record.believed()) {
                if (field.field() == KnowledgeField.IFF_RELATION) {
                    return IffRelation.of((DisclosedValue.Bucket) field.value());
                }
            }
            return Optional.empty();
        }
    }

    @Nested
    @DisplayName("a decoy wears its launcher's shape (ADR-0130 D5)")
    class Shape {

        @Test
        @DisplayName("a classified decoy carries the silhouette field and maps to its launcher, until it expires")
        void aDecoyWearsItsLaunchersShape() {
            Scene scene = new Scene();
            scene.merge.imitate(List.of(new dev.voidcraft.domain.sensor.silhouette.HullSilhouetteTruthContributor()));
            DecoyShapes shapes = new DecoyShapes(scene.store);
            assertEquals(1, scene.launch(LAUNCH_TICK));
            ContactRecord decoy = null;
            long tick = LAUNCH_TICK;
            for (; tick < LAUNCH_TICK + 120L; tick++) {
                scene.merge(tick);
                Optional<ContactRecord> held = scene.decoyContact();
                if (held.isPresent() && held.get().tier() == ScanTier.BETTER) {
                    decoy = held.get();
                    break;
                }
                held.ifPresent(shallow -> assertFalse(carries(shallow, KnowledgeField.HULL_SILHOUETTE),
                        "a bare detection carries no silhouette, decoy or hull"));
            }
            assertTrue(decoy != null, "the decoy never classified");
            assertTrue(carries(decoy, KnowledgeField.HULL_SILHOUETTE),
                    "a classified decoy carries the silhouette field, as every classified hull does");
            assertEquals(Optional.of(SweepFixtures.TARGET_SHIP), shapes.shapeOf(scene.watcher.id(), decoy.target()),
                    "and wears its launcher's shape");
            assertEquals(Optional.of(SweepFixtures.TARGET_SHIP),
                    shapes.shapeOf(scene.watcher.id(), SweepFixtures.TARGET_SHIP), "a hull wears its own");
            scene.store.expire(new TickStamp(tick + 100_000L));
            assertTrue(shapes.shapeOf(scene.watcher.id(), decoy.target()).isEmpty(),
                    "once its projection is gone the store no longer knows it; the replication keeps the mapping it "
                            + "made while the contact lasts");
        }

        private boolean carries(ContactRecord record, KnowledgeField wanted) {
            for (BelievedField field : record.believed()) {
                if (field.field() == wanted) {
                    return true;
                }
            }
            return false;
        }
    }

    @Nested
    @DisplayName("a decoy is something fire control has to answer")
    class Actionable {

        @Test
        @DisplayName("a held decoy produces a firing solution good enough to lock")
        void aHeldDecoyIsLockable() {
            Scene scene = new Scene();
            scene.launch(LAUNCH_TICK);
            long tick = LAUNCH_TICK;
            for (; tick < LAUNCH_TICK + 120L; tick++) {
                scene.merge(tick);
                if (scene.decoyContact().map(record -> record.tier() == ScanTier.BETTER)
                        .orElse(false)) {
                    break;
                }
            }
            ContactRecord decoy = scene.decoyContact().orElseThrow();
            assertEquals(ScanTier.BETTER, decoy.tier(),
                    "the crew has to be able to classify a decoy, or fire control can never act "
                            + "on one and nobody ever has to answer it");

            TargetSolutionService solutions = new TargetSolutionService(
                    scene.fixture.ledger, scene.fixture.discovered, TargetSolutionTuning.DEFAULT);
            TargetSelection selection = solutions.solve(
                    scene.watcher,
                    new TargetDesignation(
                            decoy.token(), OptionalInt.empty(), new TickStamp(tick)),
                    new TickStamp(tick));

            TargetSolution solution = selection.solution().orElseThrow(
                    () -> new AssertionError("designating a decoy was refused: "
                            + selection.refusal()));
            assertTrue(solution.quality().partsPerThousand()
                            >= LockTuning.DEFAULT.acquireThresholdPermille(),
                    "a decoy solved to quality " + solution.quality().partsPerThousand()
                            + " against an acquire threshold of "
                            + LockTuning.DEFAULT.acquireThresholdPermille()
                            + ". A decoy fire control can never lock is a decoy no round ever "
                            + "follows, and the whole emitter buys nothing");
        }
    }

    @Nested
    @DisplayName("a decoy is bounded, and it leaves the way a real contact leaves")
    class Bounded {

        @Test
        @DisplayName("an expired projection is not deleted; it goes stale like a lost track")
        void anExpiredDecoyDecaysRatherThanVanishing() {
            Scene scene = new Scene();
            scene.launch(LAUNCH_TICK);
            scene.merge(LAUNCH_TICK);
            ContactState fresh = scene.decoyContact().orElseThrow().state();

            long expired = LAUNCH_TICK + SpoofTuning.DEFAULT.lifetimeTicks() + 1L;
            // Deliberately NOT calling store.expire first. In production the merge runs before
            // the sweep of expiries, so an expired projection is still in the store when the merge
            // walks it, and the merge's own activeAt guard is the only thing that stops it being
            // re-observed. Emptying the store here first made this assertion pass with the guard
            // deleted, which is how a review found it untested.
            assertEquals(1, scene.store.countOf(scene.watcher.id()),
                    "the projection must still be in the store, or this tests nothing");
            assertEquals(0, scene.merge(expired),
                    "an expired projection is no longer merged, even though it is still held");
            scene.store.expire(new TickStamp(expired));
            assertTrue(scene.decoyContact().isPresent(),
                    "but the contact is still held: a contact that vanished the instant its "
                            + "projection expired would be a decoy you could recognise by how it "
                            + "left");
            assertTrue(fresh.plotted(), "and it was a plotted track while it was being renewed");
        }

        @Test
        @DisplayName("a decoy is never shared to a crewmate who was not fooled")
        void aDecoyIsNeverShared() {
            Scene scene = new Scene();
            scene.launch(LAUNCH_TICK);
            scene.merge(LAUNCH_TICK);

            // Seated after the launch, so this crewmate was never a candidate for a decoy of their
            // own. Anything they end up holding, they got from sharing.
            ObserverContext crewmate = SweepFixtures.observer(
                    3L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.science());
            scene.fixture.ledger.register(crewmate);
            scene.fixture.ledger.share(new TickStamp(LAUNCH_TICK + 1L), 64);

            List<ContactRecord> received = List.copyOf(
                    scene.fixture.ledger.knowledgeOf(crewmate.id()).orElseThrow().contacts());
            assertTrue(received.stream()
                            .anyMatch(record -> record.target().equals(SweepFixtures.TARGET_SHIP)),
                    "the real hull should have been shared, or this test proves nothing about "
                            + "what was withheld");
            assertFalse(received.stream()
                            .anyMatch(record -> DecoyIdentity.isDecoy(record.target())),
                    "sharing a decoy would put the deception on a seat that was never targeted, "
                            + "past a per-observer cap that was never checked and a discrimination "
                            + "test it never had to pass");
        }
    }

    @Nested
    @DisplayName("what a seat holds is bounded, not only what the store holds")
    class BoundedInThePlot {

        @Test
        @DisplayName("a squadron of launchers cannot fill a seat's whole contact budget with decoys")
        void decoyContactsStayInsideTheirCap() {
            Scene scene = new Scene();
            int worst = 0;
            for (long tick = LAUNCH_TICK; tick < LAUNCH_TICK + 2000L; tick++) {
                scene.launch(tick);
                scene.merge(tick);
                scene.fixture.ledger.tick(new TickStamp(tick));
                scene.store.expire(new TickStamp(tick));
                worst = Math.max(worst, (int) scene.watcherContacts().stream()
                        .filter(record -> DecoyIdentity.isDecoy(record.target())).count());
            }
            assertTrue(worst <= SpoofTuning.DEFAULT.maxPerObserver(),
                    "the seat held " + worst + " decoy contacts against a per-observer cap of "
                            + SpoofTuning.DEFAULT.maxPerObserver() + ". The store's caps bound live "
                            + "projections; a decoy contact outlives its projection by design and "
                            + "every launch mints a fresh key, so without a cap on the tracks "
                            + "themselves a squadron fills the seat's whole budget and its real "
                            + "contact capacity collapses");
        }

        @Test
        @DisplayName("a destroyed jammer stops refreshing the decoys it placed")
        void aDestroyedEmitterStopsDeceiving() {
            Scene scene = new Scene();
            scene.launch(LAUNCH_TICK);
            assertEquals(1, scene.merge(LAUNCH_TICK));

            assertEquals(1, scene.store.forgetEmitter(SweepFixtures.TARGET_SHIP),
                    "the emitter's projections should be dropped with it");
            assertEquals(0, scene.merge(LAUNCH_TICK + 1L),
                    "a merge refreshes a track rather than letting it age, so a destroyed hull "
                            + "that kept being merged would keep a live plotted contact on the "
                            + "victim's console for the rest of the decoy's lifetime");
        }
    }

    @Nested
    @DisplayName("a decoy is not a ship, and nothing can make it one")
    class NotAShip {

        @Test
        @DisplayName("the key a decoy wears is reserved, so no adapter will ever mint it")
        void theKeyIsReserved() {
            Scene scene = new Scene();
            scene.launch(LAUNCH_TICK);
            ShipKey phantom = scene.store.of(scene.watcher.id()).get(0).phantom();
            assertTrue(phantom.reserved());
            assertTrue(DecoyIdentity.isDecoy(phantom));
            assertFalse(DecoyIdentity.isDecoy(SweepFixtures.TARGET_SHIP),
                    "and a real hull is never mistaken for one");
        }

        @Test
        @DisplayName("the decoy's key is never the emitter's, or a round at it would hit the jammer")
        void theKeyIsNeverTheEmitters() {
            Scene scene = new Scene();
            scene.launch(LAUNCH_TICK);
            SpoofProjection projection = scene.store.of(scene.watcher.id()).get(0);
            assertNotEquals(projection.emittingShip(), projection.phantom());
            assertEquals(SweepFixtures.TARGET_SHIP, projection.emittingShip(),
                    "the emitter is recorded for server-side accounting, and it is a real hull");
        }

        @Test
        @DisplayName("two decoys never wear the same key")
        void keysAreUnique() {
            Scene scene = new Scene();
            ShipKey first = scene.store.mintPhantom();
            ShipKey second = scene.store.mintPhantom();
            assertNotEquals(first, second);
            assertTrue(first.reserved() && second.reserved());
        }
    }
}
