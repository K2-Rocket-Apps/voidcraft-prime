package dev.voidcraft.bootstrap.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.sensor.SensorTickDriver;
import dev.voidcraft.bootstrap.ewar.LiveInterferenceIndex;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.client.hud.OverlayContacts;
import dev.voidcraft.client.hud.OverlayMark;
import dev.voidcraft.client.hud.TacticalOverlay;
import dev.voidcraft.client.hud.ViewPose;
import dev.voidcraft.client.hud.ViewProjection;
import dev.voidcraft.client.sensor.ContactPlot;
import dev.voidcraft.client.sensor.ContactPlotPresentation;
import dev.voidcraft.client.sensor.PlotFixtures;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.ScienceProjectionCodec;
import dev.voidcraft.domain.component.ComponentCommands;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.ewar.DecoyContactMerge;
import dev.voidcraft.domain.ewar.DecoyLauncher;
import dev.voidcraft.domain.ewar.EwarPowerPort;
import dev.voidcraft.domain.ewar.EwarSystem;
import dev.voidcraft.domain.ewar.EwarTypes;
import dev.voidcraft.domain.ewar.SpoofProjection;
import dev.voidcraft.domain.ewar.SpoofProjectionStore;
import dev.voidcraft.domain.sensor.ComponentTruthContributor;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.DiscoveredSubsystems;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.sensor.PhysicalTruthAssembler;
import dev.voidcraft.domain.sensor.SensorCandidate;
import dev.voidcraft.domain.sensor.SensorEnvironment;
import dev.voidcraft.domain.sensor.SensorSuiteIndex;
import dev.voidcraft.domain.sensor.SensorSweep;
import dev.voidcraft.domain.sensor.SensorSweepBudget;
import dev.voidcraft.domain.sensor.SensorSweepResult;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.sensor.SensorWorldView;
import dev.voidcraft.domain.sensor.ShieldSnapshotSource;
import dev.voidcraft.domain.sensor.ShieldTruthContributor;
import dev.voidcraft.domain.sensor.SpoofOverlay;
import dev.voidcraft.domain.sensor.SubsystemCatalog;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.domain.targeting.TargetSolutionService;
import dev.voidcraft.domain.targeting.TargetSolutionTuning;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.ewar.EwarExtension;
import dev.voidcraft.model.ewar.EwarMode;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.ewar.SpoofTuning;
import dev.voidcraft.model.pointdefense.PointDefenseModeCounts;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.EmissionTuning;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.ScanThresholds;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorCapability;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.sensor.SensorSuiteMath;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.sensor.SuiteAssessment;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.replication.lock.LockProjector;
import dev.voidcraft.replication.sensor.ContactProjector;
import dev.voidcraft.replication.sensor.ScienceProjector;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #164: what the tactical plot draws for a decoy and for jamming, produced by the real server
 * sensor pipeline rather than by a hand-written report.
 *
 * <p>Every other plot test starts from a {@code ScienceProjection} somebody typed. This one starts
 * from installed hardware: a survey array on the observer's hull, a decoy launcher or a jammer array
 * on the other, and the production systems run in {@code VoidcraftBootstrap.endTick}'s order:
 * {@link EwarSystem} solve, {@link DecoyLauncher} launch, the published interference field, the
 * barrage overlay, the {@link SensorSweep} with sharing and ageing as {@code SensorTickDriver} runs
 * them, then {@link DecoyContactMerge}. Each report is built by
 * {@link ScienceReplicationHook#reportOf}, put through the real {@link ScienceProjectionCodec}, and
 * handed to {@link ContactPlotPresentation#plotOf}. The Valkyrien Skies ship directory is scripted,
 * behind the same {@link SensorWorldView} the production adapter implements, and a few collaborators
 * that play no part in what is measured are neutral: emitters are unmetered
 * ({@code EwarPowerPort.UNMETERED}), every array counts as operational, there is no shield snapshot,
 * no designation and no lock registry. The tick order is copied from {@code VoidcraftBootstrap.endTick}
 * and {@code SensorTickDriver.tick} (without the observer sync, which this scene does not need), so a
 * change to that order must be made here too. The domain module's own sweep fixtures are not on this
 * source set's classpath, so the scene is wired here from the production classes directly.
 *
 * <p><b>A decoy against a real hull.</b> One decoy is launched, and a real hull is placed exactly
 * where the launcher put it, between the launch and the sweep of the same tick, so the sweep
 * acquires the hull on the tick the merge acquires the decoy. The two are then compared on every
 * tick the sweep re-observes the hull (the only ticks on which both were last observed at the same
 * moment and held for the same time) until the decoy expires. The geometry is chosen so a real hull
 * there returns a signal between the classification and analysis floors, as the decoy's tuned
 * signal does: a hull close enough to be analysed would be, and a decoy never is (ADR-0041 D1), which
 * is a designed difference rather than a tell.
 *
 * <p>Before classification the two plot entries are identical in every field but the token. After
 * it they are not quite, and the tests say so rather than comparing less:
 *
 * <ul>
 *   <li>The banded {@code ESTIMATED_POSITION} fact can differ by up to half the sweep's own
 *       uncertainty plus one disclosure grid step, per axis — often several grid steps.
 *       {@code SensorSweep} snaps a real hull's estimate to a range- and confidence-dependent
 *       uncertainty before the disclosure grid bands it; {@code DecoyLauncher} offsets a decoy from the
 *       observer's belief by an exact distance and nothing snaps it. Every other value the plot reads
 *       matches <em>in this scene</em>, and the positions are asserted to agree within that bound.
 *   <li>The decoy can classify one sweep before the real hull. The merge re-observes a decoy every
 *       tick while the sweep re-observes a hull once per revisit interval, and each promotes on the
 *       hold time it had <em>before</em> the observation, so on the one sweep whose previous hold
 *       was still under the classification hold the decoy is already {@code BETTER}. That is
 *       asserted to happen at most once, and in that direction only.
 * </ul>
 *
 * <p><b>The scene is stationary</b>, and that hides a third tell rather than disproving it: a decoy
 * reports the launcher's believed velocity (and so its motion state) for its whole life while its
 * position never advances, where a real hull moving at that velocity crosses the grid. Every tell
 * here is server-side decoy behaviour, outside Issue #164's scope, and is filed as #220.
 *
 * <p><b>Jamming.</b> Nothing in the real system removes a contact from an observer's knowledge
 * because of jamming: {@link EwarSystem#installSpoofEffects} caps depth and confidence and suppresses
 * no field, {@code SpoofEffect} refuses a {@code NONE} tier cap ("a total blackout is the absence of
 * a return"), and the production {@code SensorEnvironment} is {@code CLEAR}. So the strongest real
 * version is proven instead: the jammed report carries only the band overlay, the jammed contact is
 * held shallower, less confidently and with a wider uncertainty band than the same contact unjammed,
 * and it is on the plot on every tick of both runs.
 */
class ContactPlotPipelineTest {

    private static final WorldPoint ORIGIN = new WorldPoint(0, 64, 0);
    private static final DimensionKey DIMENSION = new DimensionKey("voidcraft", "space");
    private static final double HULL_SIZE_METRES = 48.0;
    private static final ShipKey OBSERVER_SHIP = new ShipKey(100L);
    private static final ShipKey EMITTER_SHIP = new ShipKey(200L);
    private static final ShipKey TWIN_SHIP = new ShipKey(500L);
    /**
     * Far enough that a real hull a decoy's offset away from the emitter returns a signal between the
     * classification and analysis floors, as the decoy's tuned signal does, and beyond the decoy
     * launcher's own barrage reach, so the launcher does not also jam the observer.
     */
    private static final WorldPoint EMITTER_FAR = new WorldPoint(0, 64, -1500);
    /** Well inside the jammer array's barrage reach. */
    private static final WorldPoint EMITTER_NEAR = new WorldPoint(0, 64, -200);
    private static final long HOLD_UNTIL_TICK = 200L;
    /** Past the survey array's analysis hold, so an unjammed observer has analysed the hull. */
    private static final long JAM_UNTIL_TICK = 400L;
    private static final ContactProjector CONTACTS = new ContactProjector(DecayPolicy.DEFAULT);
    private static final ScienceProjector SCIENCE = new ScienceProjector(ScanThresholds.DEFAULT);
    private static final LockProjector LOCKS = new LockProjector();
    private static final Function<ShipKey, PointDefenseModeCounts> NO_POINT_DEFENSE =
            ship -> PointDefenseModeCounts.NONE;

    /** A scripted stand-in for the Valkyrien Skies ship directory, behind the production interface. */
    private static final class ScriptedWorld implements SensorWorldView {

        private final Map<ShipKey, ShipFrame> frames = new HashMap<>();
        private final List<SensorCandidate> candidates = new ArrayList<>();

        void place(ShipKey ship, WorldPoint anchor) {
            frames.put(ship, new ShipFrame(DIMENSION, ModelPoint.ORIGIN, anchor, Rotation.IDENTITY, 1.0));
            candidates.add(hull(ship, anchor));
        }

        void present(SensorCandidate candidate) {
            candidates.add(candidate);
        }

        @Override
        public Optional<ShipFrame> frameOf(ShipKey ship) {
            return Optional.ofNullable(frames.get(ship));
        }

        @Override
        public List<SensorCandidate> candidatesNear(
                ShipKey observer, WorldPoint origin, double radiusMetres, int limit) {
            List<SensorCandidate> near = new ArrayList<>();
            for (SensorCandidate candidate : candidates) {
                if (near.size() >= limit) {
                    break;
                }
                if (!candidate.ship().equals(observer) && origin.distanceTo(candidate.position()) <= radiusMetres) {
                    near.add(candidate);
                }
            }
            return List.copyOf(near);
        }
    }

    private static SensorCandidate hull(ShipKey ship, WorldPoint position) {
        return new SensorCandidate(ship, position, WorldVector.ZERO, HULL_SIZE_METRES, EmissionProfile.SILENT);
    }

    /** An observer hull with a survey array and one seat, and another hull, wired as production wires them. */
    private static final class Scene {

        final ComponentRegistry registry;
        final ScriptedWorld world = new ScriptedWorld();
        final KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, DecayPolicy.DEFAULT);
        final DiscoveredSubsystems discovered =
                new DiscoveredSubsystems(SensorSweepBudget.DEFAULT.analysedTargetsPerObserver());
        final SpoofOverlay spoof = new SpoofOverlay();
        final SensorSuiteIndex suites;
        final SensorSweep sweep;
        final SpoofProjectionStore store = new SpoofProjectionStore(SpoofTuning.DEFAULT);
        final LiveInterferenceIndex interference = new LiveInterferenceIndex();
        final ScienceProjectionCodec codec = new ScienceProjectionCodec();
        final ObserverContext watcher = ObserverContext.seated(new ObserverId(1L), new ActorKey(1L), OBSERVER_SHIP,
                StationRoles.TACTICAL, 0L, StationPermissions.standard(), SharePolicy.CREW);
        final EwarSystem ewar;
        final DecoyLauncher launchers;
        final DecoyContactMerge merge;
        final TargetSolutionService solutions;
        long tick = 10L;
        SensorSweepResult lastSweep = SensorSweepResult.IDLE;

        Scene(WorldPoint emitterAt) {
            ComponentTypeCatalog catalog = new ComponentTypeCatalog();
            SensorTypes.registerInto(catalog);
            EwarTypes.registerInto(catalog);
            registry = new ComponentRegistry(catalog);
            suites = new SensorSuiteIndex(registry, (ship, array) -> true);
            ComponentTruthContributor components = new ComponentTruthContributor(registry, SubsystemCatalog.builtIn());
            sweep = new SensorSweep(ledger, suites, world,
                    PhysicalTruthAssembler.of(components, new ShieldTruthContributor(ShieldSnapshotSource.NONE)),
                    components, discovered, spoof, SensorEnvironment.CLEAR, SensorSweepBudget.DEFAULT,
                    ScanThresholds.DEFAULT, EmissionTuning.DEFAULT);
            install(OBSERVER_SHIP, SensorTypes.SURVEY_ARRAY, new BlockCell(0, 0, 4), new ModelVector(0, 0, -1),
                    new SensorExtension(SensorTypes.SURVEY_ARRAY, SensorMode.ACTIVE));
            world.place(OBSERVER_SHIP, ORIGIN);
            world.place(EMITTER_SHIP, emitterAt);
            ledger.register(watcher);
            ewar = new EwarSystem(registry, new ComponentCommands(registry), EwarPowerPort.UNMETERED, world,
                    EwarSystem.seatsOfLedger(ledger));
            launchers = new DecoyLauncher(registry, ewar.runtime(), store, ledger, EwarPowerPort.UNMETERED,
                    SpoofTuning.DEFAULT);
            merge = new DecoyContactMerge(store, ledger, world, this::envelopeOf, ScanThresholds.DEFAULT);
            solutions = new TargetSolutionService(ledger, discovered, TargetSolutionTuning.DEFAULT);
        }

        ComponentRecord install(
                ShipKey ship, ComponentTypeId type, BlockCell cell, ModelVector forward, ComponentExtension extension) {
            return registry.register(ship, type, new ComponentPlacement(cell, forward), new ComponentHealth(100, 100),
                    ComponentOperatingState.OPERATIONAL, Optional.of(extension), ComponentCause.EXPLICIT_MUTATION,
                    new TickStamp(1L)).orElseThrow();
        }

        /** The production envelope lookup: the same index and runtime the sweep just used. */
        Optional<SensorCapability> envelopeOf(ShipKey ship) {
            return SensorSuiteMath.assess(suites.contributionsOf(ship, sweep.runtime()))
                    .map(SuiteAssessment::capability);
        }

        /**
         * One server tick, in {@code VoidcraftBootstrap.endTick}'s order for these systems.
         *
         * @param afterLaunch what the world does between the launch and the sweep of this tick
         */
        void step(Runnable afterLaunch) {
            TickStamp now = new TickStamp(tick);
            ewar.solve(EMITTER_SHIP, now);
            launchers.launch(EMITTER_SHIP, now);
            afterLaunch.run();
            interference.publish(ewar.buildField(now));
            ewar.installSpoofEffects(spoof, now);
            spoof.expire(now);
            lastSweep = sweep.tick(now);
            ledger.share(now, SensorTickDriver.DEFAULT_SHARE_BUDGET);
            ledger.tick(now);
            merge.merge(now);
            store.expire(now);
            tick++;
        }

        void step() {
            step(() -> { });
        }

        ObserverKnowledge knowledge() {
            return ledger.knowledgeOf(watcher.id()).orElseThrow();
        }

        /** The report the hook would publish to the seat for the last tick, as the client decodes it. */
        ScienceProjection report() {
            TickStamp now = new TickStamp(tick - 1);
            ScienceProjection report = ScienceReplicationHook.reportOf(
                    CONTACTS, SCIENCE, LOCKS, solutions, new TargetDesignationRegistry(), Optional.empty(),
                    this::envelopeOf, ship -> interference.againstSuite(ship, now), NO_POINT_DEFENSE,
                    knowledge(), now, TargetSolutionTuning.DEFAULT.analysisFreshTicks());
            return codec.decode(codec.encode(report));
        }
    }

    /** The plot entry a report gives one contact, found by the token the ledger minted for it. */
    private static ContactPlot.Contact entryFor(ContactPlot plot, ContactToken token) {
        return plot.contacts().stream()
                .filter(candidate -> candidate.token().equals(token))
                .findFirst()
                .orElseThrow(() -> new AssertionError("the plot has no entry for " + token + ": " + plot));
    }

    /** The same entry with its banded position fact removed, and nothing else changed. */
    private static ContactPlot.Contact withoutPosition(ContactPlot.Contact entry) {
        List<DisclosedField> facts = entry.facts().stream()
                .filter(fact -> fact.field() != KnowledgeField.ESTIMATED_POSITION)
                .toList();
        return new ContactPlot.Contact(entry.token(), entry.placement(), entry.bearingFromDegrees(),
                entry.bearingToDegrees(), entry.rangeFrom(), entry.rangeTo(), entry.uncertaintyBand(),
                entry.uncertaintyBandCount(), entry.confidencePermille(), entry.ageTicks(), entry.freshness(),
                entry.fade(), entry.tier(), entry.deepestReachable(), entry.progressPermille(), entry.scanKnown(),
                entry.identification(), facts);
    }

    private static Optional<DisclosedValue.Vector> positionOf(ContactPlot.Contact entry) {
        for (DisclosedField fact : entry.facts()) {
            if (fact.field() == KnowledgeField.ESTIMATED_POSITION && fact.value() instanceof DisclosedValue.Vector v) {
                return Optional.of(v);
            }
        }
        return Optional.empty();
    }

    /**
     * One tick on which the observer's sweep re-observed the real hull, so both contacts were last
     * observed on the same tick and have been held for the same time.
     *
     * @param tick the tick
     * @param real the real hull's plot entry
     * @param decoy the decoy's plot entry, re-tokened to the real hull's token
     * @param realSigmaMetres the positional uncertainty the sweep snapped the real hull's estimate to
     * @param report the report both entries were read from, as the client decoded it
     * @param realToken the real hull's token in that report
     * @param realTruth where the real hull actually is: server truth, which never reaches the client
     */
    private record Sample(long tick, ContactPlot.Contact real, ContactPlot.Contact decoy, double realSigmaMetres,
            ScienceProjection report, ContactToken realToken, WorldPoint realTruth) {
    }

    /**
     * Launches one decoy through the real launcher, places a real hull exactly where it was put, and
     * records the plot entry of each on every tick the sweep observed the hull, until the decoy
     * expires.
     */
    private static List<Sample> decoyBesideARealHull() {
        Scene scene = new Scene(EMITTER_FAR);
        // Hold the emitting hull long enough to plot it, which is the launcher's own precondition,
        // and measure the survey array's revisit cadence rather than assuming it.
        long previousSweep = -1L;
        long cadence = -1L;
        while (scene.tick < HOLD_UNTIL_TICK) {
            long now = scene.tick;
            scene.step();
            if (scene.lastSweep.observationsApplied() > 0) {
                cadence = previousSweep < 0L ? cadence : now - previousSweep;
                previousSweep = now;
            }
        }
        assertTrue(cadence > 0L, "the observer's sweep never observed the emitting hull twice");
        long launchTick = previousSweep + cadence;
        while (scene.tick < launchTick) {
            scene.step();
        }

        // Production order within one tick: the launch (P6) precedes the sweep (P7). Placing the
        // real hull between the two is what lets the sweep acquire it on the very tick the merge
        // acquires the decoy, so neither has been held a tick longer than the other.
        scene.install(EMITTER_SHIP, EwarTypes.DECOY_LAUNCHER, new BlockCell(0, 2, 0), new ModelVector(0, 1, 0),
                new EwarExtension(EwarTypes.DECOY_LAUNCHER, EwarMode.BARRAGE));
        List<SpoofProjection> launched = new ArrayList<>();
        scene.step(() -> {
            List<SpoofProjection> held = scene.store.of(scene.watcher.id());
            assertEquals(1, held.size(), "the launcher should have placed exactly one decoy for this seat");
            SpoofProjection decoy = held.get(0);
            launched.add(decoy);
            scene.world.present(new SensorCandidate(TWIN_SHIP, decoy.believed().position(),
                    decoy.believed().velocity(), decoy.believed().sizeMetres(), EmissionProfile.SILENT));
        });
        SpoofProjection decoy = launched.get(0);
        ContactRecord realAtLaunch = scene.knowledge().of(TWIN_SHIP)
                .orElseThrow(() -> new AssertionError("the sweep did not acquire the real hull at launch"));
        assertEquals(launchTick, realAtLaunch.lastObserved().tick(),
                "the real hull must be acquired on the launch tick, or the two are not held for the same time");
        assertTrue(scene.knowledge().of(decoy.phantom()).isPresent(), "the decoy was not merged at launch");

        List<Sample> samples = new ArrayList<>();
        while (true) {
            long now = scene.tick - 1L;
            if (!decoy.activeAt(new TickStamp(now))) {
                break;
            }
            ContactRecord real = scene.knowledge().of(TWIN_SHIP).orElseThrow();
            ContactRecord fake = scene.knowledge().of(decoy.phantom()).orElseThrow();
            if (real.lastObserved().tick() == now) {
                assertEquals(now, fake.lastObserved().tick(), "the decoy was not re-merged on " + now);
                assertEquals(real.heldTicks(), fake.heldTicks(), "the two have not been held equally at " + now);
                ScienceProjection report = scene.report();
                ContactPlot plot = ContactPlotPresentation.plotOf(report);
                ContactPlot.Contact realEntry = entryFor(plot, real.token());
                ContactPlot.Contact decoyEntry = entryFor(plot, fake.token());
                samples.add(new Sample(now, realEntry, PlotFixtures.withToken(decoyEntry, real.token().value()),
                        real.estimate().positionSigmaMetres(), report, real.token(), decoy.believed().position()));
            }
            scene.step();
        }
        return List.copyOf(samples);
    }

    @Test
    @DisplayName("a decoy and a real hull where it was put are the same plot entry, token aside, until classified")
    void aDecoyIsARealHullOnThePlotBeforeClassification() {
        List<Sample> samples = decoyBesideARealHull();
        List<Sample> unclassified = samples.stream()
                .filter(sample -> sample.real().tier() == ScanTier.BASIC && sample.decoy().tier() == ScanTier.BASIC)
                .toList();
        assertTrue(unclassified.size() >= 2,
                "the comparison needs the acquisition and at least one refresh before classification, got "
                        + unclassified.size());
        assertEquals(samples.get(0), unclassified.get(0), "the first comparison must be the acquisition itself");
        for (Sample sample : unclassified) {
            assertEquals(sample.real(), sample.decoy(),
                    "at tick " + sample.tick() + " the decoy's plot entry differs from a real hull's at the same "
                            + "place, held for the same time, in something other than its token");
        }
    }

    @Test
    @DisplayName("once both are classified every value the plot reads matches, the position within one sweep quantum")
    void aClassifiedDecoyMatchesARealHullOnThePlot() {
        List<Sample> samples = decoyBesideARealHull();
        List<Sample> classified = samples.stream()
                .filter(sample -> sample.real().tier() == ScanTier.BETTER && sample.decoy().tier() == ScanTier.BETTER)
                .toList();
        assertTrue(classified.size() >= 5,
                "both contacts should stay classified for most of the decoy's life, got " + classified.size());
        for (Sample sample : classified) {
            assertEquals(withoutPosition(sample.real()), withoutPosition(sample.decoy()),
                    "at tick " + sample.tick() + " a classified decoy's plot entry differs from a real hull's in "
                            + "something other than its token and its banded position");
            DisclosedValue.Vector real = positionOf(sample.real()).orElseThrow(
                    () -> new AssertionError("a classified real hull discloses a position"));
            DisclosedValue.Vector decoy = positionOf(sample.decoy()).orElseThrow(
                    () -> new AssertionError("a classified decoy must disclose a position, as a real hull does"));
            assertEquals(real.quantum(), decoy.quantum(), "both positions must be on the same disclosed grid");
            // The real hull's estimate is snapped to the sweep's uncertainty before it is banded, and a
            // decoy's is not: each coordinate can differ by half that uncertainty plus one grid step.
            long bound = Math.round(sample.realSigmaMetres() * 50.0) + real.quantum();
            assertTrue(Math.abs(real.x() - decoy.x()) <= bound
                            && Math.abs(real.y() - decoy.y()) <= bound
                            && Math.abs(real.z() - decoy.z()) <= bound,
                    "at tick " + sample.tick() + " the decoy is plotted at " + decoy + " and the real hull at "
                            + real + ", further apart than the " + bound + " cm the sweep's own quantum explains");
        }
    }

    @Test
    @DisplayName("the only depth disagreement is the decoy classifying one sweep early, at most once")
    void theDecoyClassifiesAtMostOneSweepEarly() {
        List<Sample> samples = decoyBesideARealHull();
        List<Sample> disagreeing = samples.stream()
                .filter(sample -> sample.real().tier() != sample.decoy().tier())
                .toList();
        assertTrue(disagreeing.size() <= 1,
                "the decoy's depth disagreed with a real hull's on " + disagreeing.size() + " sweeps: "
                        + disagreeing.stream().map(Sample::tick).toList());
        for (Sample sample : disagreeing) {
            assertEquals(ScanTier.BASIC, sample.real().tier(), "at tick " + sample.tick());
            assertEquals(ScanTier.BETTER, sample.decoy().tier(), "at tick " + sample.tick());
        }
        assertEquals(ScanTier.BETTER, samples.get(samples.size() - 1).real().tier(),
                "the real hull must end classified, or the comparison never reached the classified phase");
    }

    /**
     * Issue #216's truth-against-belief fixture, through the real pipeline: the sweep snaps a real hull's
     * estimate to its own uncertainty and the disclosure grid bands it, so where the crew believes the
     * hull is and where it actually is differ. A view from the observer's hull looking straight at the
     * hull's true position must bracket the belief — the disclosed position — and not the truth, which
     * never reaches the client at all.
     */
    @Test
    @DisplayName("the conformal overlay brackets where the crew believes a real hull is, not where it is")
    void theOverlayBracketsBeliefNotTruth() {
        int differing = 0;
        int bracketed = 0;
        for (Sample sample : decoyBesideARealHull()) {
            OverlayContact real = OverlayContacts.of(sample.report()).contacts().stream()
                    .filter(contact -> contact.token().equals(sample.realToken())).findFirst().orElseThrow();
            if (!real.positioned()) {
                continue;
            }
            WorldPoint truth = sample.realTruth();
            ViewPose pose = ViewPose.looking(ORIGIN.x(), ORIGIN.y(), ORIGIN.z(), truth.x() - ORIGIN.x(),
                    truth.y() - ORIGIN.y(), truth.z() - ORIGIN.z(), 0, 1, 0, 70.0, 640, 360)
                    .withObserverVelocity(0, 0, 0);
            OverlayMark mark = TacticalOverlay.marksOf(pose, sample.report(), AccessibilityConfig.defaults(),
                    OptionalDouble.empty()).stream().filter(candidate -> candidate.token().equals(sample.realToken()))
                    .findFirst().orElseThrow();
            assertEquals(OverlayMark.Kind.BRACKET, mark.kind(), "at tick " + sample.tick());
            bracketed++;
            ViewProjection.ViewPoint believed = new ViewProjection.ViewPoint();
            ViewProjection.toView(pose, real.positionX(), real.positionY(), real.positionZ(), believed);
            assertEquals(believed.screenX(), mark.x(), 1e-9, "the bracket sits on the belief at " + sample.tick());
            assertEquals(believed.screenY(), mark.y(), 1e-9, "the bracket sits on the belief at " + sample.tick());
            double apart = Math.sqrt(Math.pow(real.positionX() - truth.x(), 2)
                    + Math.pow(real.positionY() - truth.y(), 2) + Math.pow(real.positionZ() - truth.z(), 2));
            if (apart >= 1.0) {
                differing++;
                // The truth is dead ahead, so it projects to the middle of the view; the bracket does not.
                assertTrue(Math.hypot(mark.x() - 320.0, mark.y() - 180.0) > 0.05,
                        "at tick " + sample.tick() + " the bracket sits on the truth, " + apart + " m from the belief");
            }
        }
        assertTrue(bracketed >= 5, "the real hull must be classified, and so bracketed, on several sweeps");
        assertTrue(differing > 0, "belief and truth never differed, so this proved nothing");
    }

    /** Runs one scene with the target's jammer array in {@code mode} and returns its last report. */
    private static ScienceProjection reportWithJammer(EwarMode mode, List<Integer> plottedEveryTick) {
        Scene scene = new Scene(EMITTER_NEAR);
        scene.install(EMITTER_SHIP, EwarTypes.JAMMER_ARRAY, new BlockCell(0, 0, 0), new ModelVector(0, 0, -1),
                new EwarExtension(EwarTypes.JAMMER_ARRAY, mode));
        ScienceProjection report = null;
        while (scene.tick < JAM_UNTIL_TICK) {
            scene.step();
            report = scene.report();
            plottedEveryTick.add(ContactPlotPresentation.plotOf(report).contacts().size());
            assertEquals(LOCKS.bandOf(scene.interference.againstSuite(OBSERVER_SHIP, new TickStamp(scene.tick - 1L))),
                    report.interference(), "the report's band must be the one the published field measures");
        }
        return report;
    }

    @Test
    @DisplayName("jamming degrades the jammed contact and adds only the band overlay; it never removes the contact")
    void jammingDegradesTheContactAndAddsOnlyTheBand() {
        List<Integer> quietCounts = new ArrayList<>();
        List<Integer> jammedCounts = new ArrayList<>();
        ScienceProjection quiet = reportWithJammer(EwarMode.STANDBY, quietCounts);
        ScienceProjection jammed = reportWithJammer(EwarMode.BARRAGE, jammedCounts);
        ContactPlot quietPlot = ContactPlotPresentation.plotOf(quiet);
        ContactPlot jammedPlot = ContactPlotPresentation.plotOf(jammed);

        assertEquals(InterferenceBand.NONE, quiet.interference());
        assertEquals(ContactPlot.Jamming.of(InterferenceBand.NONE), quietPlot.jamming());
        assertFalse(quietPlot.jamming().active());
        assertNotEquals(InterferenceBand.NONE, jammed.interference(), "the barrage should reach the observer");
        assertEquals(ContactPlot.Jamming.of(jammed.interference()), jammedPlot.jamming(),
                "the overlay is the band and the speckle count that band draws, and nothing else");

        assertEquals(1, quietPlot.contacts().size());
        assertEquals(1, jammedPlot.contacts().size(),
                "barrage jamming caps a return; it cannot suppress it (SpoofEffect refuses a NONE cap)");
        ContactPlot.Contact clear = quietPlot.contacts().get(0);
        ContactPlot.Contact degraded = jammedPlot.contacts().get(0);
        assertEquals(clear.token(), degraded.token(), "the same contact, acquired the same way");
        assertEquals(ScanTier.DEEP, clear.tier(), "unjammed, the observer analyses the hull");
        assertTrue(clear.tier().atLeast(degraded.tier()) && clear.tier() != degraded.tier(),
                "jammed, the same hull must be held shallower than " + clear.tier() + ", got " + degraded.tier());
        assertTrue(degraded.confidencePermille() < clear.confidencePermille(),
                "jammed confidence " + degraded.confidencePermille() + " should be below "
                        + clear.confidencePermille());
        assertTrue(degraded.uncertaintyBand() > clear.uncertaintyBand(),
                "the jammed contact should be drawn with a wider uncertainty band");
        int acquired = jammedCounts.indexOf(1);
        assertTrue(acquired >= 0, "the jammed contact was never plotted");
        assertTrue(jammedCounts.subList(acquired, jammedCounts.size()).stream().allMatch(count -> count == 1),
                "once acquired, jamming must never drop the contact from the plot: " + jammedCounts);
        assertEquals(quietCounts, jammedCounts,
                "jammed or not, the observer holds the same contacts on the same ticks");

        // Issue #216: the conformal overlay reads the same report the same way. The wash is the band's and
        // nothing else's, the jammed contact is still marked, and a shakier fix is a bigger box, never a
        // crisp one in the wrong place.
        OverlayContacts quietOverlay = OverlayContacts.of(quiet);
        OverlayContacts jammedOverlay = OverlayContacts.of(jammed);
        assertEquals(ContactPlot.Jamming.of(jammed.interference()), jammedOverlay.jamming());
        ViewPose pose = ViewPose.looking(ORIGIN.x(), ORIGIN.y(), ORIGIN.z(), EMITTER_NEAR.x() - ORIGIN.x(),
                EMITTER_NEAR.y() - ORIGIN.y(), EMITTER_NEAR.z() - ORIGIN.z(), 0, 1, 0, 70.0, 640, 360);
        List<OverlayMark> quietMarks = TacticalOverlay.marksOf(pose, quiet, AccessibilityConfig.defaults(),
                OptionalDouble.empty());
        List<OverlayMark> jammedMarks = TacticalOverlay.marksOf(pose, jammed, AccessibilityConfig.defaults(),
                OptionalDouble.empty());
        assertEquals(1, quietMarks.size());
        assertEquals(1, jammedMarks.size(), "jamming never takes a contact off the overlay");
        assertEquals(OverlayMark.Kind.BRACKET, quietMarks.get(0).kind(), "unjammed, the hull is bracketed");
        if (jammedOverlay.contacts().get(0).positioned()) {
            assertTrue(jammedMarks.get(0).halfSize() > quietMarks.get(0).halfSize(),
                    "the jammed fix is looser, so its box is bigger: " + jammedMarks.get(0) + " vs "
                            + quietMarks.get(0));
        } else {
            assertEquals(OverlayMark.Kind.STROBE, jammedMarks.get(0).kind(),
                    "jammed below classification, the hull is a bearing: a strobe, never a guessed box");
        }
        assertEquals(quietOverlay.contacts().get(0).token(), jammedOverlay.contacts().get(0).token());
    }
}
