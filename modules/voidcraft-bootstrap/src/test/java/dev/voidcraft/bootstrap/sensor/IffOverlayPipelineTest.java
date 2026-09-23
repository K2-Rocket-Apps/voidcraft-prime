package dev.voidcraft.bootstrap.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.sensor.SensorTickDriver;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.hud.FireControlMount;
import dev.voidcraft.client.hud.OverlayMark;
import dev.voidcraft.client.hud.TacticalOverlay;
import dev.voidcraft.client.hud.ViewPose;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.ScienceProjectionCodec;
import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.contract.tactical.WeaponMountReadiness;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.iff.IffAssessor;
import dev.voidcraft.domain.iff.IffTuning;
import dev.voidcraft.domain.lock.LockRecord;
import dev.voidcraft.domain.lock.LockRegistry;
import dev.voidcraft.domain.sensor.ComponentTruthContributor;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.DiscoveredSubsystems;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.PhysicalTruthAssembler;
import dev.voidcraft.domain.sensor.SensorCandidate;
import dev.voidcraft.domain.sensor.SensorEnvironment;
import dev.voidcraft.domain.sensor.SensorSuiteIndex;
import dev.voidcraft.domain.sensor.SensorSweep;
import dev.voidcraft.domain.sensor.SensorSweepBudget;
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
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockCycle;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.lock.LockTuning;
import dev.voidcraft.model.pointdefense.PointDefenseModeCounts;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.EmissionTuning;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.KnowledgeBudget;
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
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.replication.lock.LockProjector;
import dev.voidcraft.replication.sensor.ContactProjector;
import dev.voidcraft.replication.sensor.ScienceProjector;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #224 end to end: a relation decided on the server from how a hull has behaved toward the
 * observer's ship, carried by the existing {@code IFF_RELATION} field through the real sweep, the
 * replication hook's report and the real codec, and drawn by the overlay as the bracket's colour — with
 * the lead pip the Tactical view now draws for the mount its fire control commands.
 *
 * <p>The scene is {@link ContactPlotPipelineTest}'s, cut down: two hulls, each with a survey array
 * turned toward the other and one Tactical seat, a scripted ship directory behind the production
 * {@link SensorWorldView}, and the production systems in {@code VoidcraftBootstrap.endTick}'s order —
 * the assessor's refresh, then the sweep, then sharing and ageing as {@code SensorTickDriver} runs them.
 */
class IffOverlayPipelineTest {

    private static final DimensionKey DIMENSION = new DimensionKey("voidcraft", "space");
    private static final ShipKey US = new ShipKey(100L);
    private static final ShipKey THEM = new ShipKey(200L);
    private static final WorldPoint OUR_POSITION = new WorldPoint(0, 64, 0);
    private static final WorldPoint THEIR_POSITION = new WorldPoint(0, 64, -300);
    private static final ContactProjector CONTACTS = new ContactProjector(DecayPolicy.DEFAULT);
    private static final ScienceProjector SCIENCE = new ScienceProjector(ScanThresholds.DEFAULT);
    private static final LockProjector LOCKS = new LockProjector();
    private static final ScienceProjectionCodec CODEC = new ScienceProjectionCodec();
    private static final Optional<TacticalReadinessProjection> BEAM_IN_SLOT_ONE = Optional.of(
            new TacticalReadinessProjection(List.of(new WeaponMountReadiness(1, WeaponKind.BEAM, Optional.empty(),
                    1000, 250, PowerFeed.FED, ThermalAlarmLevel.NOMINAL, 0, 0)), 0, List.of(), 0, List.of(), 0));

    private static final class ScriptedWorld implements SensorWorldView {

        private final Map<ShipKey, ShipFrame> frames = new HashMap<>();
        private final List<SensorCandidate> candidates = new ArrayList<>();

        void place(ShipKey ship, WorldPoint anchor) {
            frames.put(ship, new ShipFrame(DIMENSION, ModelPoint.ORIGIN, anchor, Rotation.IDENTITY, 1.0));
            candidates.add(new SensorCandidate(ship, anchor, WorldVector.ZERO, 48.0, EmissionProfile.SILENT));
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
                if (near.size() < limit && !candidate.ship().equals(observer)
                        && origin.distanceTo(candidate.position()) <= radiusMetres) {
                    near.add(candidate);
                }
            }
            return List.copyOf(near);
        }
    }

    private static final class Scene {

        final ComponentRegistry registry;
        final ScriptedWorld world = new ScriptedWorld();
        final KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, DecayPolicy.DEFAULT);
        final DiscoveredSubsystems discovered =
                new DiscoveredSubsystems(SensorSweepBudget.DEFAULT.analysedTargetsPerObserver());
        final SensorSuiteIndex suites;
        final SensorSweep sweep;
        final LockRegistry locks = new LockRegistry(LockTuning.DEFAULT);
        final TargetDesignationRegistry designations = new TargetDesignationRegistry();
        final Map<ActorKey, String> teams = new HashMap<>();
        final IffAssessor iff;
        final TargetSolutionService solutions;
        final ObserverContext ours = seat(1L, US);
        final ObserverContext theirs = seat(2L, THEM);
        long tick = 10L;

        Scene() {
            ComponentTypeCatalog catalog = new ComponentTypeCatalog();
            SensorTypes.registerInto(catalog);
            registry = new ComponentRegistry(catalog);
            suites = new SensorSuiteIndex(registry, (ship, array) -> true);
            iff = new IffAssessor(ledger, locks, designations, () -> Map.copyOf(teams), IffTuning.DEFAULTS);
            ComponentTruthContributor components = new ComponentTruthContributor(registry, SubsystemCatalog.builtIn());
            sweep = new SensorSweep(ledger, suites, world,
                    PhysicalTruthAssembler.of(components, new ShieldTruthContributor(ShieldSnapshotSource.NONE)),
                    components, discovered, new SpoofOverlay(), SensorEnvironment.CLEAR, SensorSweepBudget.DEFAULT,
                    ScanThresholds.DEFAULT, EmissionTuning.DEFAULT, iff);
            array(US, new ModelVector(0, 0, -1));
            array(THEM, new ModelVector(0, 0, 1));
            world.place(US, OUR_POSITION);
            world.place(THEM, THEIR_POSITION);
            ledger.register(ours);
            ledger.register(theirs);
            solutions = new TargetSolutionService(ledger, discovered, TargetSolutionTuning.DEFAULT);
        }

        private static ObserverContext seat(long id, ShipKey ship) {
            return ObserverContext.seated(new ObserverId(id), new ActorKey(id), ship, StationRoles.TACTICAL, 0L,
                    StationPermissions.standard(), SharePolicy.CREW);
        }

        private void array(ShipKey ship, ModelVector facing) {
            registry.register(ship, SensorTypes.SURVEY_ARRAY, new ComponentPlacement(new BlockCell(0, 0, 0), facing),
                    new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                    Optional.of(new SensorExtension(SensorTypes.SURVEY_ARRAY, SensorMode.ACTIVE)),
                    ComponentCause.EXPLICIT_MUTATION, new TickStamp(1L)).orElseThrow();
        }

        Optional<SensorCapability> envelopeOf(ShipKey ship) {
            return SensorSuiteMath.assess(suites.contributionsOf(ship, sweep.runtime()))
                    .map(SuiteAssessment::capability);
        }

        /** One server tick, in {@code VoidcraftBootstrap.endTick}'s order for these systems. */
        void step(int ticks) {
            for (int step = 0; step < ticks; step++) {
                TickStamp now = new TickStamp(tick);
                iff.refresh(now);
                sweep.tick(now);
                ledger.share(now, SensorTickDriver.DEFAULT_SHARE_BUDGET);
                ledger.tick(now);
                tick++;
            }
        }

        Optional<ContactRecord> ourContact() {
            return ledger.knowledgeOf(ours.id()).orElseThrow().of(THEM);
        }

        /** The report our seat would be sent for the last tick, as the client decodes it. */
        ScienceProjection report() {
            TickStamp now = new TickStamp(tick - 1);
            ScienceProjection report = ScienceReplicationHook.reportOf(
                    CONTACTS, SCIENCE, LOCKS, solutions, designations, Optional.of(locks), this::envelopeOf,
                    ship -> 0, ship -> PointDefenseModeCounts.NONE, ledger.knowledgeOf(ours.id()).orElseThrow(), now,
                    TargetSolutionTuning.DEFAULT.analysisFreshTicks());
            return CODEC.decode(CODEC.encode(report));
        }

        /**
         * The overlay's one mark, from our bridge looking straight at the other hull. Our own velocity is
         * known, so a missing pip can only mean a missing round speed.
         */
        OverlayMark mark(double roundSpeed) {
            ViewPose pose = ViewPose.looking(OUR_POSITION.x(), OUR_POSITION.y(), OUR_POSITION.z(), 0, 0, -1, 0, 1, 0,
                    70.0, 640, 360).withObserverVelocity(0, 0, 0);
            List<OverlayMark> marks = TacticalOverlay.marksOf(pose, report(), AccessibilityConfig.defaults(),
                    Double.isNaN(roundSpeed) ? OptionalDouble.empty() : OptionalDouble.of(roundSpeed));
            assertEquals(1, marks.size(), "one contact, one mark");
            return marks.get(0);
        }

        void classify() {
            for (int guard = 0; guard < 400; guard++) {
                step(1);
                if (ourContact().map(record -> record.tier().atLeast(ScanTier.BETTER)).orElse(false)) {
                    return;
                }
            }
            throw new AssertionError("our contact on the other hull never classified: " + ourContact());
        }
    }

    @Test
    @DisplayName("unclassified, the relation is unknown; classified and doing nothing, it is drawn neutral")
    void unknownThenNeutral() {
        Scene scene = new Scene();
        boolean sawUnclassified = false;
        while (!scene.ourContact().map(record -> record.tier().atLeast(ScanTier.BETTER)).orElse(false)) {
            scene.step(1);
            if (scene.ourContact().isPresent() && !scene.ourContact().get().tier().atLeast(ScanTier.BETTER)) {
                sawUnclassified = true;
                OverlayMark mark = scene.mark(Double.NaN);
                assertTrue(mark.relation().isEmpty(), "a detected contact is not told its relation");
                assertEquals(ConsoleState.UNKNOWN_AFFILIATION, mark.colourState());
            }
            assertTrue(scene.tick < 500L, "never classified");
        }
        assertTrue(sawUnclassified, "the contact should be held shallow before it classifies");
        OverlayMark mark = scene.mark(Double.NaN);
        assertEquals(Optional.of(IffRelation.NEUTRAL), mark.relation());
        assertEquals(ConsoleState.NEUTRAL, mark.colourState());
    }

    @Test
    @DisplayName("a hull whose crew locks us is drawn hostile, and one whose crew shares our team friendly")
    void hostileThenFriendly() {
        Scene scene = new Scene();
        scene.classify();
        ContactRecord theirView = scene.ledger.knowledgeOf(scene.theirs.id()).orElseThrow().of(US)
                .orElseThrow(() -> new AssertionError("the other crew never saw us"));
        TickStamp at = new TickStamp(scene.tick);
        scene.locks.put(new LockRecord(scene.theirs.id(), US, theirView.token(),
                new LockCycle(LockState.LOCKED, 1000, 0, 0), 0, 0, Optional.empty(), LockCause.ACQUIRED, at, at, 1L));
        scene.step(60);
        OverlayMark hostile = scene.mark(Double.NaN);
        assertEquals(Optional.of(IffRelation.HOSTILE), hostile.relation());
        assertEquals(ConsoleState.HOSTILE, hostile.colourState());

        scene.teams.put(scene.ours.actor(), "blue");
        scene.teams.put(scene.theirs.actor(), "blue");
        scene.step(60);
        OverlayMark friendly = scene.mark(Double.NaN);
        assertEquals(Optional.of(IffRelation.FRIENDLY), friendly.relation());
        assertEquals(ConsoleState.FRIENDLY, friendly.colourState());
    }

    @Test
    @DisplayName("with a beam in slot one the Tactical view draws a pip on the contact; with no mount, none")
    void thePipFollowsFireControl() {
        Scene scene = new Scene();
        scene.classify();
        scene.step(20);
        OverlayMark armed = scene.mark(FireControlMount.roundSpeed(BEAM_IN_SLOT_ONE));
        assertTrue(armed.pip(), "a classified contact with a disclosed velocity is led for the slot-one beam");
        assertEquals(armed.x(), armed.pipX(), 1e-6, "a stationary contact under a hitscan weapon is aimed at itself");
        assertEquals(armed.y(), armed.pipY(), 1e-6);
        assertFalse(scene.mark(FireControlMount.roundSpeed(Optional.empty())).pip(), "no report, no mount, no pip");
    }
}
