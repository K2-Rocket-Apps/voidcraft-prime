package dev.voidcraft.replication.sensor;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.ComponentTruthContributor;
import dev.voidcraft.domain.sensor.DiscoveredSubsystems;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.PhysicalTruthAssembler;
import dev.voidcraft.domain.sensor.SensorCandidate;
import dev.voidcraft.domain.sensor.SensorEnvironment;
import dev.voidcraft.domain.sensor.SensorPowerPort;
import dev.voidcraft.domain.sensor.SensorSuiteIndex;
import dev.voidcraft.domain.sensor.SensorSweep;
import dev.voidcraft.domain.sensor.SensorSweepBudget;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.sensor.SensorWorldView;
import dev.voidcraft.domain.sensor.ShieldTruthContributor;
import dev.voidcraft.domain.sensor.SpoofOverlay;
import dev.voidcraft.domain.sensor.SubsystemCatalog;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.EmissionTuning;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.ScanThresholds;
import dev.voidcraft.model.sensor.SensorExtension;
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
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponState;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A real scanning world, assembled here rather than borrowed from {@code voidcraft-domain}'s test
 * source set — Gradle does not put one module's test classes on another's test classpath, and the
 * repository's convention is a fixture per module rather than a shared test artifact.
 *
 * <p>Everything except the world view is a production class. The world view is scripted because a
 * headless test has no Valkyrien Skies frame and no live level to query, and it is scripted behind
 * the same {@link SensorWorldView} the production adapter implements.
 */
final class SweepWorld {

    static final ShipKey OBSERVER_SHIP = new ShipKey(100L);
    static final ShipKey TARGET_SHIP = new ShipKey(200L);
    static final ShipKey ALLY_SHIP = new ShipKey(400L);

    /** The exact frequency the target's strongest raised region is radiating, in GHz. */
    static final double SECRET_FREQUENCY_GHZ = 61.7;

    /** The declared generation capacity of the target's reactor. */
    static final int SECRET_GENERATION = 48_000;

    /** The rated thrust of the target's one main engine, in newtons. */
    static final double SECRET_THRUST = 1_250_000.0;

    final ComponentRegistry registry;
    final KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, DecayPolicy.DEFAULT);
    final DiscoveredSubsystems discovered =
            new DiscoveredSubsystems(SensorSweepBudget.DEFAULT.analysedTargetsPerObserver());
    final Map<ShipKey, ShieldBankSnapshot> shields = new HashMap<>();
    final Map<ShipKey, ShipFrame> frames = new HashMap<>();
    final List<SensorCandidate> candidates = new ArrayList<>();
    final SensorSweep sweep;

    SweepWorld() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        SensorTypes.registerInto(catalog);
        WeaponTypes.registerInto(catalog);
        ThrusterTypes.registerInto(catalog);
        PowerTypes.registerInto(catalog);
        catalog.register(ShieldEmitterTypes.emitterDescriptor());
        // Component keys are minted from a distinctive high value on purpose. The leak sweep
        // below searches payload bytes for each key as a 64-bit needle, and a key of 1 or 2 is
        // seven zero bytes and a small one — a sequence that occurs by chance in almost any
        // payload, which would make the test fail on encoding noise rather than on a leak.
        registry = new ComponentRegistry(
                catalog, 0x00A1_B2C3_D4E5_0001L, ComponentRegistry.DEFAULT_REGION_LIMIT);
        ComponentTruthContributor components =
                new ComponentTruthContributor(registry, SubsystemCatalog.builtIn());
        sweep = new SensorSweep(
                ledger,
                new SensorSuiteIndex(registry, SensorPowerPort.ALWAYS_POWERED),
                view(),
                PhysicalTruthAssembler.of(components,
                        new ShieldTruthContributor(ship -> Optional.ofNullable(shields.get(ship)))),
                components,
                discovered,
                new SpoofOverlay(),
                SensorEnvironment.CLEAR,
                SensorSweepBudget.DEFAULT,
                ScanThresholds.DEFAULT,
                EmissionTuning.DEFAULT);
    }

    private SensorWorldView view() {
        return new SensorWorldView() {

            @Override
            public Optional<ShipFrame> frameOf(ShipKey ship) {
                return Optional.ofNullable(frames.get(ship));
            }

            @Override
            public List<SensorCandidate> candidatesNear(
                    ShipKey observer, WorldPoint origin, double radiusMetres, int limit) {
                List<SensorCandidate> near = new ArrayList<>();
                for (SensorCandidate candidate : candidates) {
                    if (near.size() >= limit || candidate.ship().equals(observer)) {
                        continue;
                    }
                    if (origin.distanceTo(candidate.position()) <= radiusMetres) {
                        near.add(candidate);
                    }
                }
                return List.copyOf(near);
            }
        };
    }

    /** An observing ship with one active survey array, a shielded, equipped target 200 m ahead. */
    static SweepWorld engagement() {
        return engagementAt(200.0);
    }

    /** The same engagement with the target running as loudly as a ship can run. */
    static SweepWorld loudEngagement() {
        return engagementAt(200.0, new EmissionProfile(true, 1000, 1000, 1000));
    }

    /** The same engagement with the target at a chosen range dead ahead. */
    static SweepWorld engagementAt(double rangeMetres) {
        return engagementAt(rangeMetres, EmissionProfile.SILENT);
    }

    /** The same engagement with a chosen range and a chosen emission. */
    static SweepWorld engagementAt(double rangeMetres, EmissionProfile emission) {
        SweepWorld world = new SweepWorld();
        world.install(OBSERVER_SHIP, SensorTypes.SURVEY_ARRAY, new BlockCell(0, 0, 4),
                new ComponentHealth(100, 100),
                Optional.of(new SensorExtension(SensorTypes.SURVEY_ARRAY, SensorMode.ACTIVE)));
        world.equipTarget();
        world.shields.put(TARGET_SHIP, shieldsOf(TARGET_SHIP));
        world.frames.put(OBSERVER_SHIP, frameAt(new WorldPoint(0, 64, 0)));
        world.candidates.add(new SensorCandidate(TARGET_SHIP, new WorldPoint(0, 64, -rangeMetres),
                WorldVector.ZERO, 48.0, emission));
        return world;
    }

    void equipTarget() {
        install(TARGET_SHIP, WeaponTypes.BEAM_MOUNT, new BlockCell(3, 1, -2),
                new ComponentHealth(80, 100),
                Optional.of(new WeaponExtension(WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM, 400,
                        new WeaponState(0, 0, 0, ThermalAlarmLevel.NOMINAL))));
        install(TARGET_SHIP, ThrusterTypes.MAIN_ENGINE, new BlockCell(0, 0, 8),
                new ComponentHealth(100, 100),
                Optional.of(new ThrusterExtension(ThrusterTypes.MAIN_ENGINE, SECRET_THRUST,
                        ActuatorControlState.ENABLED, 1.0, 0.0, Optional.empty())));
        install(TARGET_SHIP, PowerTypes.GENERATOR, new BlockCell(-2, 0, 0),
                new ComponentHealth(100, 100),
                Optional.of(new PowerLinkExtension(
                        PowerTypes.GENERATOR, SECRET_GENERATION, 1000, true)));
        install(TARGET_SHIP, ShieldEmitterTypes.EMITTER, new BlockCell(0, 3, 0),
                new ComponentHealth(60, 100), Optional.empty());
    }

    void install(
            ShipKey ship,
            ComponentTypeId typeId,
            BlockCell cell,
            ComponentHealth health,
            Optional<ComponentExtension> extension) {
        registry.register(
                ship,
                typeId,
                new ComponentPlacement(cell, new ModelVector(0, 0, -1)),
                health,
                ComponentOperatingState.OPERATIONAL,
                extension,
                ComponentCause.EXPLICIT_MUTATION,
                new TickStamp(1L)).orElseThrow();
    }

    ObserverContext seat(long id, StationRole role) {
        ObserverContext context = ObserverContext.seated(
                new ObserverId(id), new ActorKey(id), OBSERVER_SHIP, role, 0L,
                StationPermissions.standard(), SharePolicy.CREW);
        ledger.register(context);
        return context;
    }

    void run(long from, int ticks) {
        for (int step = 0; step < ticks; step++) {
            sweep.tick(new TickStamp(from + step));
        }
    }

    void runAndAge(long from, int ticks) {
        for (int step = 0; step < ticks; step++) {
            sweep.tick(new TickStamp(from + step));
            ledger.tick(new TickStamp(from + step));
        }
    }

    static ShipFrame frameAt(WorldPoint anchor) {
        return new ShipFrame(new DimensionKey("voidcraft", "space"), ModelPoint.ORIGIN, anchor,
                Rotation.IDENTITY, 1.0);
    }

    static ShieldBankSnapshot shieldsOf(ShipKey ship) {
        Map<ShieldRegion, ShieldRegionState> regions = new EnumMap<>(ShieldRegion.class);
        for (ShieldRegion region : ShieldRegion.values()) {
            regions.put(region, new ShieldRegionState(region, 1000.0,
                    region == ShieldRegion.FORWARD ? 900.0 : 400.0,
                    true, false, SECRET_FREQUENCY_GHZ, List.of()));
        }
        return new ShieldBankSnapshot(ship, 1L, new ShieldFieldGeometry(
                ModelPoint.ORIGIN, new ModelVector(16, 16, 16), 0.25, 1.5,
                ShieldInteriorPolicy.CLASSIFY_BY_INCOMING, ShieldOutsidePolicy.CLASSIFY,
                ShieldRegion.DEFAULT_TIE_ORDER), regions);
    }
}
