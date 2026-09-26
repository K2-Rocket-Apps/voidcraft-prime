package dev.voidcraft.domain.sensor;

import dev.voidcraft.domain.component.ComponentCommands;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.ewar.EwarTypes;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.ScanThresholds;
import dev.voidcraft.model.sensor.SensorArrayTuning;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorCapability;
import dev.voidcraft.model.sensor.SensorSuiteMath;
import dev.voidcraft.model.sensor.SuiteAssessment;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldInteriorPolicy;
import dev.voidcraft.model.shield.ShieldOutsidePolicy;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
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
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * A whole scanning world, assembled from the real systems rather than from doubles.
 *
 * <p>The registry, the catalog, the ledger, and the shield snapshots here are the production
 * classes. Only the two things a headless test genuinely cannot have — a Valkyrien Skies frame and
 * a spatial query over a live level — are scripted, and both are scripted behind the same
 * {@link SensorWorldView} the production adapter implements. That is what makes these tests
 * evidence about the sweep rather than about a mock.
 */
public final class SweepFixtures {

    public static final ShipKey OBSERVER_SHIP = new ShipKey(100L);
    public static final ShipKey TARGET_SHIP = new ShipKey(200L);
    public static final ShipKey BLOCKER_SHIP = new ShipKey(300L);
    public static final ShipKey ALLY_SHIP = new ShipKey(400L);

    public static final DimensionKey DIMENSION = new DimensionKey("voidcraft", "space");

    /** The exact frequency the target's strongest raised region is radiating, in GHz. */
    public static final double SECRET_FREQUENCY_GHZ = 61.7;

    /** The declared generation capacity of the target's reactor. */
    public static final int SECRET_GENERATION = 48_000;

    /** The rated thrust of the target's one main engine, in newtons. */
    public static final double SECRET_THRUST = 1_250_000.0;

    private SweepFixtures() {
    }

    public static ComponentTypeCatalog catalog() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        SensorTypes.registerInto(catalog);
        EwarTypes.registerInto(catalog);
        WeaponTypes.registerInto(catalog);
        ThrusterTypes.registerInto(catalog);
        PowerTypes.registerInto(catalog);
        catalog.register(ShieldEmitterTypes.emitterDescriptor());
        return catalog;
    }

    public static ComponentRegistry registry() {
        return new ComponentRegistry(catalog());
    }

    public static ComponentRecord install(
            ComponentRegistry registry,
            ShipKey ship,
            ComponentTypeId typeId,
            BlockCell cell,
            ModelVector forward,
            ComponentHealth health,
            Optional<ComponentExtension> extension) {
        return registry.register(
                ship,
                typeId,
                new ComponentPlacement(cell, forward),
                health,
                health.isIntact()
                        ? ComponentOperatingState.OPERATIONAL
                        : ComponentOperatingState.DESTROYED,
                extension,
                ComponentCause.EXPLICIT_MUTATION,
                new TickStamp(1L)).orElseThrow();
    }

    /**
     * A tuning that deliberately diverges: 200 heat a sweep against 1 per tick of cooling over a
     * 10-tick interval. Nothing shipped is tuned this way — {@code SensorSweepTest} asserts that —
     * and it exists so the heat ceiling itself can be exercised rather than argued about.
     */
    public static final SensorArrayTuning RUNAWAY_TUNING = new SensorArrayTuning(
            2000, 180, ScanTier.DEEP, 10, 2, 100, 200, 1, 400, 100, 200);

    /** One survey array looking dead ahead, undamaged, in the given mode. */
    public static ComponentRecord surveyArray(ComponentRegistry registry, ShipKey ship, SensorMode mode) {
        return install(registry, ship, SensorTypes.SURVEY_ARRAY, new BlockCell(0, 0, 4),
                new ModelVector(0, 0, -1), new ComponentHealth(100, 100),
                Optional.of(new SensorExtension(SensorTypes.SURVEY_ARRAY, mode)));
    }

    /** One search array looking dead ahead, undamaged, in the given mode. */
    public static ComponentRecord searchArray(ComponentRegistry registry, ShipKey ship, SensorMode mode) {
        return install(registry, ship, SensorTypes.SEARCH_ARRAY, new BlockCell(0, 0, 2),
                new ModelVector(0, 0, -1), new ComponentHealth(100, 100),
                Optional.of(new SensorExtension(SensorTypes.SEARCH_ARRAY, mode)));
    }

    /**
     * A target hull carrying one of everything a scan can resolve: a beam mount, a main engine, a
     * generator, a shield emitter, and its own search array.
     */
    public static List<ComponentRecord> equipTarget(ComponentRegistry registry, ShipKey ship) {
        List<ComponentRecord> installed = new ArrayList<>();
        installed.add(install(registry, ship, WeaponTypes.BEAM_MOUNT, new BlockCell(3, 1, -2),
                new ModelVector(0, 0, -1), new ComponentHealth(80, 100),
                Optional.of(beamExtension())));
        installed.add(install(registry, ship, ThrusterTypes.MAIN_ENGINE, new BlockCell(0, 0, 8),
                new ModelVector(0, 0, 1), new ComponentHealth(100, 100),
                Optional.of(new ThrusterExtension(ThrusterTypes.MAIN_ENGINE, SECRET_THRUST,
                        ActuatorControlState.ENABLED, 1.0, 0.0, Optional.empty()))));
        installed.add(install(registry, ship, PowerTypes.GENERATOR, new BlockCell(-2, 0, 0),
                new ModelVector(0, 1, 0), new ComponentHealth(100, 100),
                Optional.of(new PowerLinkExtension(
                        PowerTypes.GENERATOR, SECRET_GENERATION, 1000, true))));
        installed.add(install(registry, ship, ShieldEmitterTypes.EMITTER, new BlockCell(0, 3, 0),
                new ModelVector(0, 1, 0), new ComponentHealth(60, 100), Optional.empty()));
        installed.add(install(registry, ship, SensorTypes.SEARCH_ARRAY, new BlockCell(0, 2, -4),
                new ModelVector(0, 0, -1), new ComponentHealth(100, 100),
                Optional.of(new SensorExtension(SensorTypes.SEARCH_ARRAY, SensorMode.PASSIVE))));
        return List.copyOf(installed);
    }

    private static ComponentExtension beamExtension() {
        return new dev.voidcraft.model.weapon.WeaponExtension(
                WeaponTypes.BEAM_MOUNT,
                dev.voidcraft.model.weapon.WeaponKind.BEAM,
                400,
                new dev.voidcraft.model.weapon.WeaponState(
                        0, 0, 0, dev.voidcraft.model.power.ThermalAlarmLevel.NOMINAL));
    }

    /** A shield bank with every region raised and the forward region strongest. */
    public static ShieldBankSnapshot shields(ShipKey ship) {
        Map<ShieldRegion, ShieldRegionState> regions = new EnumMap<>(ShieldRegion.class);
        for (ShieldRegion region : ShieldRegion.values()) {
            double capacity = 1000.0;
            double charge = region == ShieldRegion.FORWARD ? 900.0 : 400.0;
            regions.put(region, new ShieldRegionState(
                    region, capacity, charge, true, false, SECRET_FREQUENCY_GHZ, List.of()));
        }
        return new ShieldBankSnapshot(ship, 1L, geometry(), regions);
    }

    public static ShieldFieldGeometry geometry() {
        return new ShieldFieldGeometry(
                ModelPoint.ORIGIN,
                new ModelVector(16, 16, 16),
                0.25,
                1.5,
                ShieldInteriorPolicy.CLASSIFY_BY_INCOMING,
                ShieldOutsidePolicy.CLASSIFY,
                ShieldRegion.DEFAULT_TIE_ORDER);
    }

    public static ShipFrame frameAt(WorldPoint anchor) {
        return new ShipFrame(DIMENSION, ModelPoint.ORIGIN, anchor, Rotation.IDENTITY, 1.0);
    }

    public static ObserverContext observer(long id, ShipKey ship, StationRole role) {
        return ObserverContext.seated(new ObserverId(id), new ActorKey(id), ship, role, 0L,
                StationPermissions.standard(), SharePolicy.CREW);
    }

    public static KnowledgeLedger ledger() {
        return new KnowledgeLedger(KnowledgeBudget.PATROL, DecayPolicy.DEFAULT);
    }

    public static SensorCandidate candidate(ShipKey ship, WorldPoint position, EmissionProfile emission) {
        return new SensorCandidate(ship, position, WorldVector.ZERO, 48.0, emission);
    }

    /**
     * A world the test scripts directly, behind the same interface the production adapter binds.
     */
    public static final class ScriptedWorld implements SensorWorldView {

        private final Map<ShipKey, ShipFrame> frames = new HashMap<>();
        private final List<SensorCandidate> candidates = new ArrayList<>();
        private final Set<ShipKey> hidden = new HashSet<>();
        public int candidateQueries;

        public ScriptedWorld at(ShipKey ship, WorldPoint anchor) {
            frames.put(ship, frameAt(anchor));
            return this;
        }

        /** A frame whose model space is a far-off shipyard, as a Valkyrien Skies ship's is. */
        public ScriptedWorld at(ShipKey ship, WorldPoint anchor, ModelPoint modelAnchor) {
            frames.put(ship, new ShipFrame(DIMENSION, modelAnchor, anchor, Rotation.IDENTITY, 1.0));
            return this;
        }

        public ScriptedWorld hide(ShipKey ship) {
            hidden.add(ship);
            return this;
        }

        public ScriptedWorld reveal(ShipKey ship) {
            hidden.remove(ship);
            return this;
        }

        public ScriptedWorld present(SensorCandidate candidate) {
            candidates.add(candidate);
            return this;
        }

        public ScriptedWorld clearCandidates() {
            candidates.clear();
            return this;
        }

        @Override
        public Optional<ShipFrame> frameOf(ShipKey ship) {
            return hidden.contains(ship) ? Optional.empty() : Optional.ofNullable(frames.get(ship));
        }

        @Override
        public List<SensorCandidate> candidatesNear(
                ShipKey observer, WorldPoint origin, double radiusMetres, int limit) {
            candidateQueries++;
            List<SensorCandidate> near = new ArrayList<>();
            for (SensorCandidate candidate : candidates) {
                if (near.size() >= limit) {
                    break;
                }
                if (candidate.ship().equals(observer)) {
                    continue;
                }
                if (origin.distanceTo(candidate.position()) <= radiusMetres) {
                    near.add(candidate);
                }
            }
            return List.copyOf(near);
        }
    }

    /** A power network the test drives directly: every array served unless it is shed. */
    public static final class ScriptedPower implements SensorPowerPort {

        private final Set<ComponentKey> shed = new HashSet<>();

        public ScriptedPower shed(ComponentKey array) {
            shed.add(array);
            return this;
        }

        public ScriptedPower restore(ComponentKey array) {
            shed.remove(array);
            return this;
        }

        @Override
        public boolean powered(ShipKey ship, ComponentKey array) {
            return !shed.contains(array);
        }
    }

    /** Everything wired together, the way the composition root will wire it. */
    public static final class World {

        public final ComponentRegistry registry = SweepFixtures.registry();
        public final ComponentCommands commands = new ComponentCommands(registry);
        public final ScriptedPower power = new ScriptedPower();
        public final ScriptedWorld world = new ScriptedWorld();
        public final KnowledgeLedger ledger = SweepFixtures.ledger();
        public final DiscoveredSubsystems discovered =
                new DiscoveredSubsystems(SensorSweepBudget.DEFAULT.analysedTargetsPerObserver());
        public final SpoofOverlay spoof = new SpoofOverlay();
        public final Map<ShipKey, ShieldBankSnapshot> shields = new HashMap<>();
        /**
         * The tuning every survey array in this world is resolved with. A test that wants hardware
         * the shipped catalog does not contain sets this before installing its arrays.
         */
        public SensorArrayTuning surveyTuning = SensorTypes.SURVEY_TUNING;
        /**
         * What the sweep asks for each observation's relation (Issue #224). Read through a lambda so
         * a test can swap in an assessor after the world is built.
         */
        public RelationSource relations = RelationSource.NONE;

        public final SensorSuiteIndex suites = new SensorSuiteIndex(registry, power,
                typeId -> typeId.equals(SensorTypes.SURVEY_ARRAY)
                        ? Optional.of(surveyTuning)
                        : SensorTypes.tuningOf(typeId));
        public final ComponentTruthContributor components =
                new ComponentTruthContributor(registry, SubsystemCatalog.builtIn());
        public final SensorSweep sweep;

        public World() {
            ShieldTruthContributor shieldTruth = new ShieldTruthContributor(
                    ship -> Optional.ofNullable(shields.get(ship)));
            sweep = new SensorSweep(
                    ledger,
                    suites,
                    world,
                    PhysicalTruthAssembler.of(components, shieldTruth),
                    components,
                    discovered,
                    spoof,
                    SensorEnvironment.CLEAR,
                    SensorSweepBudget.DEFAULT,
                    ScanThresholds.DEFAULT,
                    dev.voidcraft.model.sensor.EmissionTuning.DEFAULT,
                    (target, observerShip) -> relations.relationOf(target, observerShip));
        }

        /**
         * The suite envelope a ship's own sweep just used, which is what production hands the
         * decoy merge. Built from the same index and the same runtime rather than from a second
         * reading of the registry, so a test cannot accidentally give a decoy a deeper suite than
         * the sweep beside it had.
         *
         * @param ship the observing hull
         * @return its envelope, empty when it has no working arrays
         */
        public Optional<SensorCapability> capabilityOf(ShipKey ship) {
            return SensorSuiteMath.assess(suites.contributionsOf(ship, sweep.runtime()))
                    .map(SuiteAssessment::capability);
        }

        public SensorSweepResult run(long tick, int ticks) {
            SensorSweepResult last = SensorSweepResult.IDLE;
            for (int step = 0; step < ticks; step++) {
                last = sweep.tick(new TickStamp(tick + step));
            }
            return last;
        }
    }

    public static StationRole science() {
        return StationRoles.SCIENCE;
    }

    public static StationRole tactical() {
        return StationRoles.TACTICAL;
    }

    public static StationRole helm() {
        return StationRoles.HELM;
    }
}
