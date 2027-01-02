package dev.voidcraft.bootstrap;

import dev.voidcraft.model.profile.TickWork;
import dev.voidcraft.diagnostics.profile.ProfileSession;
import dev.voidcraft.diagnostics.profile.WorkLedger;
import dev.voidcraft.adapter.fabric.audio.CombatSounds;
import dev.voidcraft.adapter.fabric.atmosphere.AtmosphereRegistrations;
import dev.voidcraft.adapter.fabric.bridge.BridgeRegistrations;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge;
import dev.voidcraft.adapter.fabric.bridge.TacticalFleetChannel;
import dev.voidcraft.adapter.fabric.damage.VanillaExplosionIngressBridge;
import dev.voidcraft.adapter.fabric.repair.FabricRepairAccess;
import dev.voidcraft.adapter.fabric.repair.FabricRepairGateway;
import dev.voidcraft.adapter.fabric.repair.FabricRepairInventory;
import dev.voidcraft.adapter.fabric.repair.RepairInteractionBridge;
import dev.voidcraft.adapter.fabric.ewar.EwarRegistrations;
import dev.voidcraft.adapter.fabric.launcher.LauncherRegistrations;
import dev.voidcraft.adapter.fabric.pointdefense.PointDefenseRegistrations;
import dev.voidcraft.adapter.fabric.power.PowerBlockBridge;
import dev.voidcraft.adapter.fabric.power.PowerRegistrations;
import dev.voidcraft.adapter.fabric.propulsion.PropulsionRegistrations;
import dev.voidcraft.adapter.fabric.repair.RepairRegistrations;
import dev.voidcraft.adapter.fabric.hull.HullRegistrations;
import dev.voidcraft.adapter.fabric.content.VoidcraftCreativeTab;
import dev.voidcraft.adapter.fabric.protection.ProtectionCommands;
import dev.voidcraft.adapter.fabric.shield.ShieldRegistrations;
import dev.voidcraft.adapter.fabric.sensor.SensorRegistrations;
import dev.voidcraft.adapter.fabric.tractor.TractorRegistrations;
import dev.voidcraft.adapter.fabric.weapon.FabricWorldBlockImpact;
import dev.voidcraft.adapter.fabric.weapon.WeaponRegistrations;
import dev.voidcraft.application.atmosphere.AtmosphereTickDriver;
import dev.voidcraft.application.component.ComponentTickDriver;
import dev.voidcraft.application.damage.DamageTickDriver;
import dev.voidcraft.application.damage.DamageProtectionRuntime;
import dev.voidcraft.application.damage.TractorProtectionPolicies;
import dev.voidcraft.application.damage.ExternalExplosionIngress;
import dev.voidcraft.bootstrap.alert.HookFanout;
import dev.voidcraft.bootstrap.alert.ShipAlertReplicationHook;
import dev.voidcraft.bootstrap.engine.AssemblyWatch;
import dev.voidcraft.bootstrap.engine.ShipApi;
import dev.voidcraft.bootstrap.engine.ShipDiagnostics;
import dev.voidcraft.bootstrap.engine.ShipEngine;
import dev.voidcraft.bootstrap.engine.ShipEngines;
import dev.voidcraft.bootstrap.engine.ShipPlates;
import dev.voidcraft.bootstrap.engine.ShipWorld;
import dev.voidcraft.domain.alert.ShipAlertConditions;
import dev.voidcraft.domain.alert.ShipAlertFeed;
import dev.voidcraft.domain.alert.ShipAlertSystem;
import dev.voidcraft.domain.damage.ServerAutomationActors;
import dev.voidcraft.application.helm.FlightTickDriver;
import dev.voidcraft.application.power.PowerTickDriver;
import dev.voidcraft.application.repair.RepairActionGateway;
import dev.voidcraft.application.repair.RepairLocationGateway;
import dev.voidcraft.application.repair.RepairTickDriver;
import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.application.station.StationTickDriver;
import dev.voidcraft.bootstrap.bridge.BridgeReadoutReplicationHook;
import dev.voidcraft.bootstrap.bridge.ShipSystemsWiring;
import dev.voidcraft.bootstrap.bridge.BridgeStatusSourceImpl;
import dev.voidcraft.bootstrap.bridge.StationCommandDiagnostics;
import dev.voidcraft.bootstrap.damage.HullImpactBroadcastHook;
import dev.voidcraft.bootstrap.ewar.LiveInterferenceIndex;
import dev.voidcraft.bootstrap.ewar.LockChangeDiagnostics;
import dev.voidcraft.bootstrap.atmosphere.AtmosphereDoorStateProjection;
import dev.voidcraft.bootstrap.atmosphere.DecompressionReplicationHook;
import dev.voidcraft.bootstrap.pointdefense.PointDefenseFireBroadcastHook;
import dev.voidcraft.bootstrap.power.PowerBlockStatusSourceImpl;
import dev.voidcraft.bootstrap.projectile.ProjectileBroadcastHook;
import dev.voidcraft.bootstrap.propulsion.ThrusterPlumeBroadcastHook;
import dev.voidcraft.bootstrap.sensor.ScienceReplicationHook;
import dev.voidcraft.bootstrap.sensor.TacticalPictureReplicationHook;
import dev.voidcraft.bootstrap.sensor.ScoreboardActorTeams;
import dev.voidcraft.bootstrap.shield.ShieldImpactBroadcastHook;
import dev.voidcraft.bootstrap.scenario.ScenarioPhysicsPort;
import dev.voidcraft.bootstrap.tractor.TractorBeamBroadcastHook;
import dev.voidcraft.bootstrap.weapon.FireResultReplicationHook;
import dev.voidcraft.bootstrap.weapon.WeaponFireBroadcastHook;
import dev.voidcraft.domain.firecontrol.FireResultLedger;
import dev.voidcraft.domain.firecontrol.SeatContacts;
import dev.voidcraft.adapter.fabric.devcommand.DevCommandBridge;
import dev.voidcraft.adapter.fabric.devcommand.DevCommands;
import dev.voidcraft.bootstrap.devcommand.DevCommandContext;
import dev.voidcraft.bootstrap.devcommand.DevCommandGatewayImpl;
import dev.voidcraft.bootstrap.scenario.ScenarioCatalog;
import dev.voidcraft.bootstrap.scenario.ScenarioControl;
import dev.voidcraft.bootstrap.scenario.ScenarioCrewRoster;
import dev.voidcraft.bootstrap.scenario.ScenarioDamageLedger;
import dev.voidcraft.bootstrap.scenario.ScenarioManager;
import dev.voidcraft.bootstrap.scenario.ScenarioSystems;
import dev.voidcraft.bootstrap.scenario.ShipBuildProgress;
import dev.voidcraft.adapter.fabric.scenario.FabricScenarioStage;
import dev.voidcraft.application.scenario.ScenarioShipFactory;
import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.application.scenario.ScenarioStageException;
import dev.voidcraft.diagnostics.atmosphere.AirlockInspector;
import dev.voidcraft.diagnostics.atmosphere.CompartmentInspector;
import dev.voidcraft.diagnostics.component.ComponentInspector;
import dev.voidcraft.diagnostics.helm.HelmInspector;
import dev.voidcraft.diagnostics.hazard.HazardInspector;
import dev.voidcraft.diagnostics.lock.PermissionedLockInspector;
import dev.voidcraft.diagnostics.tractor.PermissionedTractorInspector;
import dev.voidcraft.diagnostics.power.PowerInspector;
import dev.voidcraft.diagnostics.power.ReactorInspector;
import dev.voidcraft.diagnostics.propulsion.PropulsionInspector;
import dev.voidcraft.diagnostics.shield.ShieldInspector;
import dev.voidcraft.diagnostics.station.StationInspector;
import dev.voidcraft.domain.atmosphere.AirlockSystem;
import dev.voidcraft.domain.atmosphere.AirlockTuning;
import dev.voidcraft.domain.atmosphere.CompartmentAtmosphereSystem;
import dev.voidcraft.domain.atmosphere.CompartmentTopologyBudgets;
import dev.voidcraft.domain.atmosphere.CompartmentTopologyScheduler;
import dev.voidcraft.domain.atmosphere.CompartmentTopologySystem;
import dev.voidcraft.domain.atmosphere.DecompressionSystem;
import dev.voidcraft.domain.atmosphere.DecompressionTuning;
import dev.voidcraft.domain.atmosphere.ProductionSealCatalog;
import dev.voidcraft.domain.atmosphere.RegionGraphEngine;
import dev.voidcraft.domain.atmosphere.ThreadPoolCompartmentJobExecutor;
import dev.voidcraft.domain.bridge.BridgeAlertSystem;
import dev.voidcraft.domain.combat.ShipCombatStatusSystem;
import dev.voidcraft.domain.condition.ComponentConditionLedger;
import dev.voidcraft.domain.condition.ShipConditionSystem;
import dev.voidcraft.domain.hazard.CompartmentHazardEnvironment;
import dev.voidcraft.domain.hazard.HazardFuelCatalog;
import dev.voidcraft.domain.hazard.ShipBlockHazardBlockDamagePort;
import dev.voidcraft.domain.hazard.HazardSystem;
import dev.voidcraft.domain.hazard.ShipBlockHazardSpreadPort;
import dev.voidcraft.domain.component.ComponentCommands;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.collision.ContactCrushView;
import dev.voidcraft.domain.damage.ContactDamageRequest;
import dev.voidcraft.domain.damage.DamageCommitObserver;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.MechanicalMaterialCatalog;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.helm.HelmCommands;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.helm.PhysicsResultIngestor;
import dev.voidcraft.domain.launcher.LauncherMagazineAssociationSystem;
import dev.voidcraft.domain.launcher.LauncherSystem;
import dev.voidcraft.domain.pointdefense.PointDefenseSystem;
import dev.voidcraft.domain.power.PowerAllocationCommands;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerCommands;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.ReactorCommands;
import dev.voidcraft.domain.vessel.ShipPlateException;
import dev.voidcraft.domain.vessel.ShipPlatePlan;
import dev.voidcraft.domain.viewscreen.HullCameraPowerPort;
import dev.voidcraft.domain.power.ReactorCoolingDamageObserver;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.power.ThreadPoolJobExecutor;
import dev.voidcraft.domain.projectile.ProjectileRegistry;
import dev.voidcraft.domain.projectile.ProjectileSystem;
import dev.voidcraft.domain.repair.EmergencyCableSystem;
import dev.voidcraft.domain.repair.EmergencyCableTuning;
import dev.voidcraft.domain.repair.RepairCoolantPort;
import dev.voidcraft.domain.repair.RepairHazardPort;
import dev.voidcraft.domain.repair.RepairInventoryPort;
import dev.voidcraft.domain.repair.RepairSystem;
import dev.voidcraft.domain.repair.RepairTuning;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.application.shield.ShieldTickDriver;
import dev.voidcraft.application.time.SimulationClock;
import dev.voidcraft.adapter.fabric.time.SimulationTimescaleBroadcast;
import dev.voidcraft.domain.shield.ShieldCommands;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.station.ShieldAllocationHandler;
import dev.voidcraft.domain.station.ShieldColourHandler;
import dev.voidcraft.domain.station.ShieldEnabledHandler;
import dev.voidcraft.domain.station.ViewerRequestHandler;
import dev.voidcraft.domain.viewscreen.ViewerSelectionBook;
import dev.voidcraft.domain.station.ShieldFrequencyHandler;
import dev.voidcraft.domain.station.ShieldOverchargeHandler;
import dev.voidcraft.domain.station.ShieldReinforcementHandler;
import dev.voidcraft.model.shield.ShieldFeedbackTuning;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.HullImpactFeedbackTuning;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairReservation;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.domain.station.EwarModeHandler;
import dev.voidcraft.domain.station.AutopilotHandler;
import dev.voidcraft.domain.station.HelmIntentHandler;
import dev.voidcraft.domain.station.HelmPowerDistributionHandler;
import dev.voidcraft.domain.station.HelmThrottleHandler;
import dev.voidcraft.domain.station.HelmVerticalModeHandler;
import dev.voidcraft.domain.station.NavTargetHandler;
import dev.voidcraft.domain.navigation.NavTargetRegistry;
import dev.voidcraft.domain.navigation.NavigableContacts;
import dev.voidcraft.domain.station.TargetReleaseHandler;
import dev.voidcraft.domain.station.AirlockCycleHandler;
import dev.voidcraft.domain.station.AirlockOverrideHandler;
import dev.voidcraft.domain.station.AtmosphereDoorHandler;
import dev.voidcraft.domain.station.HelmLeaseBridge;
import dev.voidcraft.domain.station.LauncherFireHandler;
import dev.voidcraft.domain.station.PointDefenseModeHandler;
import dev.voidcraft.domain.station.PowerBreakerHandler;
import dev.voidcraft.domain.station.PowerPriorityHandler;
import dev.voidcraft.domain.station.ReactorFlushCoolantHandler;
import dev.voidcraft.domain.station.ReactorRestartHandler;
import dev.voidcraft.domain.station.ReactorScramHandler;
import dev.voidcraft.domain.station.ReactorSetTargetHandler;
import dev.voidcraft.domain.station.ReactorShutdownHandler;
import dev.voidcraft.application.sensor.SensorTickDriver;
import dev.voidcraft.domain.sensor.CombatStatusTruthContributor;
import dev.voidcraft.domain.sensor.ComponentTruthContributor;
import dev.voidcraft.domain.sensor.DiscoveredSubsystems;
import dev.voidcraft.domain.sensor.HullExtentSource;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverDirectory;
import dev.voidcraft.domain.sensor.PhysicalTruthAssembler;
import dev.voidcraft.domain.sensor.SensorEnvironment;
import dev.voidcraft.domain.sensor.SensorObserverSync;
import dev.voidcraft.domain.sensor.SensorPowerPort;
import dev.voidcraft.domain.sensor.SensorSuiteIndex;
import dev.voidcraft.domain.sensor.SensorSweep;
import dev.voidcraft.domain.sensor.SensorSweepBudget;
import dev.voidcraft.domain.ewar.DecoyContactMerge;
import dev.voidcraft.domain.ewar.DecoyLauncher;
import dev.voidcraft.domain.ewar.EwarPowerPort;
import dev.voidcraft.domain.ewar.EwarSystem;
import dev.voidcraft.domain.ewar.SpoofProjectionStore;
import dev.voidcraft.domain.iff.IffAssessor;
import dev.voidcraft.domain.iff.IffTuning;
import dev.voidcraft.domain.lock.LockRegistry;
import dev.voidcraft.domain.lock.LockSystem;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.sensor.ShieldSnapshotSource;
import dev.voidcraft.domain.sensor.ShieldTruthContributor;
import dev.voidcraft.domain.sensor.SensorWorldView;
import dev.voidcraft.domain.sensor.ShipDirectorySensorWorldView;
import dev.voidcraft.domain.sensor.ShipEmissionSource;
import dev.voidcraft.domain.sensor.SpoofOverlay;
import dev.voidcraft.domain.sensor.SubsystemCatalog;
import dev.voidcraft.domain.station.FireControlModeHandler;
import dev.voidcraft.domain.station.SensorModeHandler;
import dev.voidcraft.domain.station.TargetSelectionHandler;
import dev.voidcraft.domain.targeting.KnowledgeLockQualityProvider;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.domain.targeting.TargetSolutionService;
import dev.voidcraft.domain.targeting.TargetSolutionTuning;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.EmissionTuning;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.ScanThresholds;
import dev.voidcraft.model.sensor.SensorCapability;
import dev.voidcraft.model.sensor.SensorSuiteMath;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.sensor.SuiteAssessment;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.adapter.fabric.VoidcraftBuildIdentity;
import dev.voidcraft.adapter.fabric.match.ServerAdminCommands;
import dev.voidcraft.application.match.ServerAdminControl;
import dev.voidcraft.bootstrap.config.ServerBootChecks;
import dev.voidcraft.bootstrap.config.ServerConfig;
import dev.voidcraft.bootstrap.config.ServerLocations;
import dev.voidcraft.bootstrap.devcommand.DevInspections;
import dev.voidcraft.bootstrap.match.MatchAdminService;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.replication.lock.LockProjector;
import dev.voidcraft.replication.sensor.ContactProjector;
import dev.voidcraft.replication.sensor.ScienceProjector;
import dev.voidcraft.replication.systems.ShipSystemsSources;
import dev.voidcraft.domain.station.StationCommandBus;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.domain.station.StationSwitchAuthority;
import dev.voidcraft.domain.station.TractorModeAllHandler;
import dev.voidcraft.domain.station.TractorModeHandler;
import dev.voidcraft.domain.station.TractorLengthHandler;
import dev.voidcraft.domain.station.TractorStrengthHandler;
import dev.voidcraft.domain.station.TractorAutoLevelHandler;
import dev.voidcraft.domain.station.TractorSwitchHandler;
import dev.voidcraft.domain.station.WeaponFireHandler;
import dev.voidcraft.domain.tractor.TractorDesignations;
import dev.voidcraft.domain.tractor.TractorLineOfFire;
import dev.voidcraft.domain.tractor.TractorPowerPort;
import dev.voidcraft.domain.tractor.TractorSystem;
import dev.voidcraft.domain.weapon.WeaponSystem;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.atmosphere.AtmosphereTuning;
import dev.voidcraft.model.hazard.HazardTuning;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.persistence.atmosphere.AtmosphereCodec;
import dev.voidcraft.persistence.atmosphere.AtmospherePersister;
import dev.voidcraft.persistence.atmosphere.FileAtmosphereStore;
import dev.voidcraft.persistence.combat.CombatStatusCodec;
import dev.voidcraft.persistence.combat.CombatStatusPersister;
import dev.voidcraft.persistence.combat.FileCombatStatusStore;
import dev.voidcraft.persistence.hazard.FileHazardStore;
import dev.voidcraft.persistence.hazard.HazardCodec;
import dev.voidcraft.persistence.hazard.HazardPersister;
import dev.voidcraft.persistence.repair.EmergencyCableCodec;
import dev.voidcraft.persistence.repair.EmergencyCablePersister;
import dev.voidcraft.persistence.repair.FileEmergencyCableStore;
import dev.voidcraft.persistence.repair.FileRepairTaskStore;
import dev.voidcraft.persistence.repair.RepairTaskCodec;
import dev.voidcraft.persistence.repair.RepairTaskPersister;
import dev.voidcraft.persistence.component.AsyncComponentPersistence;
import dev.voidcraft.persistence.component.ComponentCodec;
import dev.voidcraft.persistence.component.FileComponentStore;
import dev.voidcraft.persistence.damage.DamageCodec;
import dev.voidcraft.persistence.damage.AsyncDamagePersistence;
import dev.voidcraft.persistence.damage.FileDamageStore;
import dev.voidcraft.persistence.power.FilePowerAllocationStore;
import dev.voidcraft.persistence.power.FilePowerStore;
import dev.voidcraft.persistence.power.FileReactorStore;
import dev.voidcraft.persistence.power.PowerAllocationFrameCodec;
import dev.voidcraft.persistence.power.PowerAllocationPersister;
import dev.voidcraft.persistence.power.PowerCodec;
import dev.voidcraft.persistence.power.PowerPersister;
import dev.voidcraft.persistence.power.ReactorFrameCodec;
import dev.voidcraft.persistence.power.ReactorPersister;
import dev.voidcraft.model.ewar.SpoofTuning;
import dev.voidcraft.model.lock.LockTuning;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.persistence.shield.FileShieldStore;
import dev.voidcraft.persistence.shield.ShieldCodec;
import dev.voidcraft.persistence.shield.ShieldPersister;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.Objects;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Composition root for Voidcraft Prime.
 *
 * <p>ADR-0002 Decision D1 makes this module the only one that may see every
 * other module, and in exchange forbids it {@code net.minecraft.network}: it
 * wires collaborators and handles nothing. Issue #10 composes the live Ship
 * API adapter with bounded component discovery, its tick driver, and
 * asynchronous persistence. Issue #20 registers the shield-emitter component
 * type and loads per-ship shield banks; the discovery catalog stays empty
 * because this issue does not author emitter blocks. Each tick binds
 * {@code frameOf} for active ships so classification uses the P1-fixed view.
 * Issue #12 registers both actuator types, solves propulsion against the
 * P1-fixed kinematics, commits materially changed demand throttles, and
 * publishes one actuator frame per active ship; actuator state persists
 * through the component store, so no separate propulsion store exists.
 * Issue #13 wires Helm sessions and the P1 physics-result ingestor through
 * {@code FlightTickDriver}: ingest consumes actuator generation (R6) before
 * bind, Helm demand feeds the same allocator, and shutdown quiesces P1.
 * Issue #15 registers the five power node types and their discovery rules,
 * subscribes {@code PowerNetworkSystem} to the registry and lifecycle, pumps
 * P4 through {@code PowerTickDriver}, and persists dirty power graphs in P10;
 * Issue #16 composes {@code PowerAllocationSystem} as the P5 consumer of the published
 * view, writes actuator power fractions before the propulsion solve, and persists stored
 * energy plus priorities dirty-only under {@code voidcraft/power-alloc}.
 * Issue #17 composes {@code ReactorThermalSystem} as the generation governor and the P5
 * thermal step after each allocation solve, commits queued protective trips and damage in
 * P8 under the cascade budget, and persists reactor stocks dirty-only under
 * {@code voidcraft/reactor}.</p>
 *
 * <p>The class is deliberately not a registry, a feature flag holder, or a
 * service locator.</p>
 */
public final class VoidcraftBootstrap implements ModInitializer {

    /** Mod id declared in {@code fabric.mod.json}; the two must not drift apart. */
    public static final String MOD_ID = "voidcraft";

    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static final int DISCOVERY_CELL_BUDGET = 4_096;
    private static final int OWNERSHIP_COMPONENT_BUDGET = 256;
    private static final int PERSISTENCE_CAPTURE_BUDGET = 256;
    private static final int ATMOSPHERE_CELL_BUDGET = 4_096;

    /**
     * The knowledge budget the sensor ledger is built against.
     *
     * <p>ADR-0003's S tier, matching every other scale-sensitive budget this bootstrap installs.
     * It caps how many contacts and how many analyses one observer may hold and, through
     * {@code KnowledgeBudget}'s own constructor check, guarantees the set can be refreshed inside
     * its own replication window.
     */
    private static final KnowledgeBudget SENSOR_BUDGET = KnowledgeBudget.PATROL;

    /**
     * The hull size a ship with no shield bank is disclosed at.
     *
     * <p>Voidcraft has no per-ship hull extent yet, so {@code HullExtentSource.ofShields} measures a
     * hull from its shield field where it has one. A ship with no shield bank has nothing to
     * measure, and this is the stated size it is treated as — which means the size band an observer
     * sees for such a ship is a property of this constant rather than of the hull. That is worth
     * knowing rather than hiding, which is why it is named here and documented on the source
     * itself; a real hull-extent port is the follow-up that removes it.
     */
    private static final double NOMINAL_HULL_SIZE_METRES = 32.0;

    /**
     * Enables the {@code /voidcraftdev} developer-only command suite. Off by default, exactly like
     * the ship engine adapter's {@code voidcraft.force.diagnostic} measurement gate: a server that
     * never sets this never registers the command tree at all, so there is no way to reach it as an
     * ordinary player, or even see it exists, without an operator deliberately opting in.
     */
    /**
     * How many locks one developer-console read reports before it caps. Eight seated crew at
     * {@code LockTuning.DEFAULT.maxLocksPerObserver()} apiece, so a fully crewed bridge fits.
     */
    private static final int LOCK_INSPECTION_LOCKS_PER_READ = 64;

    /** How many lock reads one principal may make in a tick. */
    private static final int LOCK_INSPECTION_READS_PER_TICK = 4;

    /** How many emitter rows one {@code inspect tractor} read returns. */
    private static final int TRACTOR_INSPECTION_EMITTERS_PER_READ = 16;
    /** The most transporter installations one {@code inspect transporter} read lists (plan section 13.5). */
    private static final int TRANSPORTER_INSPECTION_OPERATIONS_PER_READ = 16;

    /** How many principals may hold lock-inspection rate state at once. */
    private static final int LOCK_INSPECTION_MAX_PRINCIPALS = 8;

    /** How many admitted lock reads the bounded audit ring retains. */
    private static final int LOCK_INSPECTION_AUDIT_CAPACITY = 64;

    /** The engine under every ship of this build. */
    private final ShipEngine shipEngine = ShipEngines.selected();
    private ServerConfig serverConfig;
    private dev.voidcraft.adapter.fabric.profile.ProfileServer profileServer;
    private volatile ServerAdminControl adminControl;

    /**
     * Selects the shield balance by profile name ({@link ShieldTuning#named}): {@code standard}, the
     * default, or {@code issue21}, the light Issue #21 reference Issue #31's cascade was designed
     * against. An operator rebalances a server with it rather than with a code change, which is what
     * {@link ShieldTuning} has always said it is for.
     */
    static final String SHIELD_TUNING_PROPERTY = "voidcraft.shieldTuning";

    private RuntimeState runtime;
    /** Keeps a store's I/O failure in P10 out of the server tick (the 2026-12-12 Windows crash). */
    private final PersistenceGuard persistenceGuard = new PersistenceGuard(LOGGER);
    /** chasestage: the stores written on threads of their own, flushed at each world save and closed at stop. */
    private final WriteBehindStores writeBehind = new WriteBehindStores(LOGGER);
    private volatile DevCommandContext devContext;
    private dev.voidcraft.bootstrap.collision.CollisionRange collisionRange;
    /** Issue #745: {@code /voidcraftdev ship space}; composed only with the developer commands. */
    private dev.voidcraft.bootstrap.shipmove.DevSpaceRelocation spaceRelocation;
    /** Issue #660: the one collision configuration every collision issue reads. Server-only, never replicated. */
    private volatile dev.voidcraft.bootstrap.collision.CollisionConfigHolder collisionConfig;
    private volatile dev.voidcraft.bootstrap.environment.EnvironmentHost environment;
    private Path environmentConfigDirectory;
    private final dev.voidcraft.model.damage.MaterialCatalog environmentMaterials =
            dev.voidcraft.domain.damage.ProductionMaterialCatalog.create();

    /** ADR-0180: the one readout the consoles, the Captain, Lumen and the bridge warnings share. */
    private java.util.Optional<dev.voidcraft.model.environment.EnvironmentReadout> environmentReadout(
            dev.voidcraft.model.ship.ShipKey ship) {
        dev.voidcraft.bootstrap.environment.EnvironmentHost heating = environment;
        return heating == null ? java.util.Optional.empty() : heating.readout(ship);
    }
    private volatile ScenarioManager scenarioManager;
    private volatile dev.voidcraft.bootstrap.scenario.HangarService hangarService;
    private volatile dev.voidcraft.bootstrap.scenario.ShipSpawnService spawnService;
    /** ADR-0159: the Bug Recorder's server half, for this runtime. */
    private volatile dev.voidcraft.bootstrap.bugreport.BugRecorderService bugRecorder;
    /** Issue #313: the server's one match; composed in production, with or without the dev flag. */
    /**
     * Every per-ship store directory under {@code <world>/voidcraft/}, each of which writes one {@code ship-<key>.dat}
     * per ship: what Issue #315's reset and crash sweep check a match ship leaves none of. A new per-ship store adds
     * its directory here.
     */
    static final java.util.List<String> PER_SHIP_STORES = java.util.List.of("components", "shields", "power",
            "power-alloc", "reactor", "damage", "atmosphere", "hazards", "combat-status", "emergency-cables",
            "repair-tasks", "crew", "environment");

    private volatile dev.voidcraft.bootstrap.match.MatchRuntime matchRuntime;
    /** Where {@code /voidcraftdev match guardprobe} acts on the running server (Issue #314); null before it starts. */
    private volatile dev.voidcraft.bootstrap.match.MatchGuardProbeTargets guardProbeTargets;
    private dev.voidcraft.persistence.match.MatchRecordStore matchRecords;
    /**
     * ADR-0059's developer timescale: decides which server ticks run the P0 to P10 pipeline and
     * which Voidcraft tick they stamp. One per server run, at 1.0 until a developer changes it.
     */
    private volatile SimulationClock simulationClock;
    /** Issue #685 (E3): each hull's last collision, for its Helm; null until the collision drivers are wired. */
    private volatile dev.voidcraft.replication.bridge.RecentImpacts recentImpacts;
    private volatile dev.voidcraft.bootstrap.gravity.CrewGravityHook crewGravity;
    /** Issue #682 (D6): every gravity generator's damper headroom; D5 puts collision pulses against it. */
    private volatile dev.voidcraft.domain.gravity.DamperBook dampers;
    /** Issue #513's diagnostics: the server and ships the gravity and residency lines read, while running. */
    private volatile net.minecraft.server.MinecraftServer gravityServer;
    private volatile ShipWorld residencyShips;
    /** ADR-0136: the ship computer's server half for this run. */
    private volatile dev.voidcraft.bootstrap.computer.LumenRuntime lumen;
    /** Issue #139: committed reactor heat and conduit load, written onto the blocks that show them. */
    private volatile dev.voidcraft.bootstrap.presentation.EmissiveStateProjection emissive;
    /** Issue #677 (D1): dented and crushed cells shown to nearby players as crack overlays. */
    private volatile dev.voidcraft.bootstrap.presentation.DentProjection dents;
    /** Issue #999: far hulls, each opted-in player told where the hulls they could see from far away are. */
    private volatile dev.voidcraft.bootstrap.farhull.FarHullRuntime farHulls;
    /** Issue #999: the far-ship gallery's queue, spawned one at a time by {@link #spawnService}. */
    private final dev.voidcraft.bootstrap.farhull.FarHullGallery farHullGallery =
            new dev.voidcraft.bootstrap.farhull.FarHullGallery();
    /** Issue #683 (E1): committed collision cues the crash drivers offer, drained by {@link #collisionEvents}. */
    private volatile dev.voidcraft.domain.collision.CollisionCueBook collisionCues;
    /** Issue #681 (D5): each hull's crash pulses reach her crew after P8; null until the dampers exist. */
    private volatile dev.voidcraft.bootstrap.collision.CrewEffectsHook crewEffects;
    private volatile dev.voidcraft.bootstrap.presentation.CollisionEventProjection collisionEvents;
    /** Issue #716: the flak turrets' shots and lay, for the client's turret renderer; presentation only. */
    private volatile dev.voidcraft.bootstrap.weapon.FlakTurretPresentation flakTurrets;
    private volatile dev.voidcraft.bootstrap.weapon.FlakImpactPresentation flakImpacts;
    /** ADR-0107: every player's air and suit tank, and the server's half of zero-g. */
    private volatile dev.voidcraft.bootstrap.lifesupport.CrewLifeSupportHook crewLifeSupport;
    /** Issue #37, ADR-0025: the celestial registry, sector residency and sky of voidcraft:space. */
    private volatile dev.voidcraft.bootstrap.space.SpaceRuntime space;
    /** Issue #42, ADR-0169: destinations, every ship's charts and route, and the Helm map. */
    private volatile dev.voidcraft.bootstrap.navigation.NavigationRuntime navigation;
    /** Plan 8.2 (ADR-0184): every ship's survey log and the pass that fills it; null while stopped. */
    private volatile dev.voidcraft.bootstrap.survey.SpaceSurveyRuntime survey;
    /** ADR-0193: the survey ahead of every ship in warp, over the survey runtime's log. */
    private volatile dev.voidcraft.bootstrap.survey.WarpSurveyRuntime warpSurvey;
    /** Issue #43's warp drive (ADR-0171); null while it is not running. */
    private volatile dev.voidcraft.bootstrap.warp.WarpRuntime warp;
    /** Where breaker and life support lock cues are sent, while a server runs. */
    private volatile dev.voidcraft.bootstrap.power.PowerCueProjection.Sink powerCueSink;
    private volatile dev.voidcraft.bootstrap.power.PowerCueProjection powerCues;
    /** Issue #39: the planet transition prototype; recovery always runs, admission is developer-only. */
    private volatile dev.voidcraft.bootstrap.planet.PlanetRuntime planet;
    /** The ship an unresolved planet transfer named at boot, read from the journal alone (fail-closed gate). */
    private volatile dev.voidcraft.model.ship.ShipKey planetHeld;
    /** Issue #414: the ships content declares, built once each; null when space did not start. */
    private volatile dev.voidcraft.bootstrap.vessel.VesselRuntime vessels;
    /** Issue #279, ADR-0049 D8: automatic doors open for the crew who walk up to them. */
    private volatile dev.voidcraft.bootstrap.atmosphere.CrewDoorHook crewDoors;
    private volatile dev.voidcraft.application.automation.CourseKeeper courseKeepers;

    /** The course keeper, or none before it is composed: a developer Helm seat offers its course to it (ADR-0181). */
    private dev.voidcraft.application.station.CourseKeeping courseKeeping() {
        dev.voidcraft.application.automation.CourseKeeper keeper = courseKeepers;
        return keeper == null ? dev.voidcraft.application.station.CourseKeeping.NONE : keeper;
    }
    /** ADR-0106: ships shot at answer their attackers. */
    private volatile dev.voidcraft.application.automation.ReturnFireAutomation returnFires;
    /** ADR-0112: the shared crew framework's tick, and where each ship's crew and work are saved. */
    private volatile dev.voidcraft.application.crew.CrewTickDriver crews;
    private volatile dev.voidcraft.persistence.crew.CrewPersister crewPersister;
    /** ADR-0147: every ship's automation rules and switches, the engine that runs them, and where they are saved. */
    private volatile dev.voidcraft.domain.automation.ShipAutomationBook automationBooks;
    /** ADR-0148: hull polarization, breach fields, camouflage and the cloak; the exterior scans; their saves. */
    private volatile dev.voidcraft.domain.hullfield.HullFieldSystem hullFields;
    /** ADR-0149: handheld phaser fire, resolved in P7. */
    private volatile dev.voidcraft.domain.weapon.personal.PersonalWeaponSystem personalWeapons;
    /** ADR-0149: the armory racks' charging from ship power. */
    private volatile dev.voidcraft.domain.weapon.personal.ArmoryChargingSystem armoryCharging;
    private volatile dev.voidcraft.domain.transporter.TransporterSystem transporters;
    private volatile dev.voidcraft.domain.transporter.TransportOperations transportOperations;
    /** The transporter's own share of each server tick, measured live (plan section 20.1). */
    private final dev.voidcraft.bootstrap.transporter.TransporterTickTimer transporterTickTimer =
            new dev.voidcraft.bootstrap.transporter.TransporterTickTimer();
    private volatile dev.voidcraft.domain.transporter.TransportWindows transportWindows;
    private volatile dev.voidcraft.bootstrap.transporter.FabricTransportLoadHold transportLoadHold;
    /** Plan section 13.5: transporter commands and stage changes on {@code voidcraft/transporter}. */
    private final dev.voidcraft.bootstrap.transporter.TransporterDiagnostics transporterDiagnostics =
            new dev.voidcraft.bootstrap.transporter.TransporterDiagnostics();
    private volatile dev.voidcraft.domain.transporter.TransportWindowRequests transportWindowRequests;
    /** ADR-0152 Amendment 9: the server's transporter rules, read at start. */
    private volatile dev.voidcraft.model.transporter.TransporterRules transporterRules =
            dev.voidcraft.model.transporter.TransporterRules.DEFAULTS;
    /** ADR-0152 Amendment 8: who may be beamed home, the pairings, their store and the revision last saved. */
    private volatile dev.voidcraft.domain.transporter.TransportRecallService transportRecalls;
    private volatile dev.voidcraft.domain.transporter.CommunicatorRegistry communicatorRegistry;
    private volatile dev.voidcraft.persistence.transporter.FileCommunicatorStore communicatorStore;
    /** Plan section 5.9 (Amendment 23): every transport beacon, where they are saved, and their looks. */
    private volatile dev.voidcraft.domain.transporter.TransportBeacons transportBeacons;
    private volatile dev.voidcraft.persistence.transporter.FileBeaconStore beaconStore;
    private volatile dev.voidcraft.bootstrap.presentation.BeaconSignalProjection beaconSignals;
    private long beaconsSaved = Long.MIN_VALUE;
    private long communicatorsSaved = -1;
    /** Plan section 7.3, step 4: the rooms the generators named, and their file. */
    private volatile dev.voidcraft.domain.transporter.ShipRoomNames shipRoomNames =
            new dev.voidcraft.domain.transporter.ShipRoomNames();
    private volatile dev.voidcraft.persistence.transporter.FileRoomNameStore roomNameStore;
    private long roomNamesSaved = -1;
    /** ADR-0152 Amendment 7: each ship's landing sites. */
    private volatile dev.voidcraft.domain.transporter.TransportSiteCatalog transportSites;
    /** ADR-0155: personnel sensing (levels 3 and 4), its server-side reads, and which rooms each side knows. */
    private volatile dev.voidcraft.domain.transporter.PersonnelSensing personnelSensing;
    private volatile dev.voidcraft.bootstrap.transporter.FabricPersonnelSensing personnelSensingPorts;
    private volatile dev.voidcraft.domain.transporter.InteriorDisclosure interiorDisclosure;
    private volatile dev.voidcraft.bootstrap.transporter.TransporterConsoleSource transporterConsoleSource;
    /** ADR-0156 D5: involuntary transport's authorizations, brig cages and warnings. */
    private volatile dev.voidcraft.domain.transporter.CaptainAuthorizations captainAuthorizations;
    private volatile dev.voidcraft.domain.transporter.BrigFields brigFields;
    private volatile dev.voidcraft.bootstrap.transporter.InvoluntaryWarningsServer involuntaryWarnings;
    /** ADR-0152 Amendment 5: each transport's authoritative moments, sent to the players near it. */
    private volatile dev.voidcraft.application.transporter.TransportCycleBroadcaster transportCycles;
    private volatile dev.voidcraft.persistence.transporter.FileTransportJournal transportJournal;
    private volatile dev.voidcraft.bootstrap.presentation.TransporterConditionProjection transporterLooks;
    /** ADR-0148: who is told what about hull fields, and who the server counts aboard which ship. */
    private volatile dev.voidcraft.bootstrap.defense.HullFieldReplicationHook hullFieldReplication;
    /** Survival ownership for this world. Null before the runtime starts and after it stops. */
    private volatile dev.voidcraft.bootstrap.ownership.SurvivalOwnershipHost survivalOwnership;
    /** ADR-0152 Amendment 18: who stands in a room an inhibitor holds, for its wall ripple. */
    private volatile dev.voidcraft.bootstrap.transporter.InhibitorFieldNotices inhibitorFieldNotices;
    /** ADR-0154 D3: hostile contacts' appearance shells, built on an operator's demand. */
    private volatile dev.voidcraft.domain.sensor.silhouette.AppearanceShellService appearanceShells;
    private volatile dev.voidcraft.domain.hullfield.ExteriorShellService hullShells;
    /** Issue #661, ADR-0164: every demanded hull's occupied and exterior cells near a box, for contact code. */
    private volatile dev.voidcraft.domain.surface.HullSurfaceIndex hullSurfaces;
    private dev.voidcraft.domain.collision.CollisionWitnessTracker collisionWitnesses;
    /** Issue #647, A4: the durable contact episodes and their joule ledgers; null when their store could not open. */
    private volatile dev.voidcraft.bootstrap.collision.ContactEpisodeRuntime contactEpisodes;
    /** Issue #651 (B4): P7/P8 ground-crash damage from the episode book's pending work; null while stopped. */
    private volatile dev.voidcraft.domain.collision.GroundCrashDriver groundCrash;
    private volatile dev.voidcraft.domain.collision.ShipCrashDriver shipCrash;
    /** Issue #672 (C5): a charged bubble holding a hull off; null while stopped or without contact episodes. */
    private volatile dev.voidcraft.domain.collision.KineticShieldBarrier kineticShields;
    private long collisionWorkNanos;
    private volatile dev.voidcraft.persistence.hullfield.HullFieldPersister hullFieldPersister;
    /** Repair drone spec: every fitted ship's drones and their saves; null while no server runs. */
    private volatile dev.voidcraft.domain.drone.RepairDroneSystem repairDrones;
    private volatile dev.voidcraft.bootstrap.drone.SurvivalDroneBays survivalDroneBays;
    private dev.voidcraft.domain.drone.DroneBayPower droneBayPower;
    private dev.voidcraft.bootstrap.drone.PhysicalDroneBays droneBayMachinery;
    private dev.voidcraft.bootstrap.presentation.RepairDroneProjection droneProjection;
    private volatile dev.voidcraft.persistence.drone.DroneFleetPersister droneFleetPersister;
    private volatile dev.voidcraft.application.automation.ShipAutomationRules automationEngines;
    private volatile dev.voidcraft.persistence.automation.AutomationPersister automationPersister;
    /** Tractor v2's kept settings (plan section 1.4): the store, and the system it reads and writes. */
    private volatile dev.voidcraft.persistence.tractor.TractorSettingsPersister tractorSettingsPersister;
    private volatile TractorSystem tractorSettingsBook;
    private volatile SimulationTimescaleBroadcast timescaleBroadcast;

    /**
     * @return the collision configuration (Issue #660), read at boot; collisions are off whenever it could not be
     *     trusted
     */
    public dev.voidcraft.model.collision.CollisionConfig collisionConfig() {
        dev.voidcraft.bootstrap.collision.CollisionConfigHolder holder = collisionConfig;
        return holder == null ? dev.voidcraft.model.collision.CollisionConfig.OFF : holder.config();
    }

    @Override
    public void onInitialize() {
        dev.voidcraft.adapter.fabric.personal.AegisServer.registerRule();
        shipEngine.registerAttachments();
        initialize(net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir());
    }

    void initialize(Path configDirectory) {
        environmentConfigDirectory = configDirectory;
        serverConfig = ServerConfig.load(configDirectory, System::getProperty,
                message -> LOGGER.info("Voidcraft server config: {}", message));
        serverConfig.logLevel().ifPresent(level -> {
            org.apache.logging.log4j.Level selected = org.apache.logging.log4j.Level.toLevel(
                    level.toUpperCase(java.util.Locale.ROOT));
            org.apache.logging.log4j.core.config.Configurator.setLevel(MOD_ID, selected);
            org.apache.logging.log4j.core.config.Configurator.setLevel("voidcraft-match", selected);
        });
        collisionConfig = new dev.voidcraft.bootstrap.collision.CollisionConfigHolder(configDirectory,
                () -> System.getProperty(dev.voidcraft.model.collision.CollisionConfigFiles.PROPERTY));
        collisionConfig.logBootLine();
        dev.voidcraft.adapter.fabric.profile.ProfileCallbacks.observe(timing);
        shipEngine.profile(engineTime);
        profileServer = new dev.voidcraft.adapter.fabric.profile.ProfileServer(serverConfig.adminLevel());
        profileServer.register(profiles::summary, (id, request, detail, aggregate) ->
                profiles.subscribe(id, request, detail, aggregate)
                        == dev.voidcraft.diagnostics.profile.ProfileWatch.Decision.DENY, profiles::remove);
        BridgeRegistrations.registerAll();
        RepairRegistrations.registerAll();
        dev.voidcraft.adapter.fabric.hull.HullShapeRegistrations.registerAll();
        HullRegistrations.registerAll();
        EwarRegistrations.registerAll();
        PropulsionRegistrations.registerAll();
        ShieldRegistrations.registerAll();
        SensorRegistrations.registerAll();
        dev.voidcraft.adapter.fabric.sensor.SurveyInstrumentRegistrations.registerAll();
        PowerRegistrations.registerAll();
        AtmosphereRegistrations.registerAll();
        WeaponRegistrations.registerAll();
        dev.voidcraft.adapter.fabric.orientation.OrientationRegistrations.registerAll();
        // The appearance tool: restyles placed blocks without touching them (docs/appearance-tool.md).
        dev.voidcraft.adapter.fabric.appearance.AppearanceRegistrations.registerAll();
        dev.voidcraft.adapter.fabric.devcommand.DevUiSettings.registerAll(serverConfig.devCommands());
        dev.voidcraft.adapter.fabric.transit.TurboliftRegistrations.registerAll();
        // ADR-0129/0130: the physical chairs, their seat entity and the seat channel.
        dev.voidcraft.adapter.fabric.seat.SeatRegistrations.registerAll();
        dev.voidcraft.adapter.fabric.gravity.GravityRegistrations.registerAll();
        dev.voidcraft.adapter.fabric.planet.PlanetRegistrations.registerAll();
        dev.voidcraft.bootstrap.planet.PlanetTerrainSources.registerAll();
        // ADR-0171: the warp coils, the ship's warp drive.
        dev.voidcraft.adapter.fabric.warp.WarpRegistrations.registerAll();
        // ADR-0178/0173: the repair drone feature's blocks (Stage 2: the GeckoLib PoC stand).
        dev.voidcraft.adapter.fabric.drone.RepairDroneRegistrations.registerAll();
        dev.voidcraft.adapter.fabric.drone.DroneConsoleNetwork.register();
        dev.voidcraft.adapter.fabric.power.PowerPanelNetwork.register();
        // ADR-0136: the ship computer core block and the Lumen channels.
        dev.voidcraft.adapter.fabric.computer.ComputerRegistrations.registerAll();
        dev.voidcraft.adapter.fabric.computer.LumenNetworking.registerAll();
        // ADR-0147: the Automation Console's edit and view channels.
        dev.voidcraft.adapter.fabric.automation.AutomationNetworking.registerAll();
        dev.voidcraft.adapter.fabric.navigation.NavMapNetworking.registerAll();
        dev.voidcraft.adapter.fabric.bugreport.BugRecorderNetworking.registerAll();
        // ADR-0148: hull field emitters, cloaking devices and the emergency breach field block.
        dev.voidcraft.adapter.fabric.defense.DefenseRegistrations.registerAll();
        dev.voidcraft.adapter.fabric.defense.HullFieldNetworking.registerAll();
        // ADR-0152: the transporter core, pad, emitter and pattern buffer.
        dev.voidcraft.adapter.fabric.transporter.TransporterRegistrations.registerAll();
        // ADR-0149: handheld phasers, their cells, the stun effect and the armory rack.
        dev.voidcraft.adapter.fabric.personal.PersonalCombatRegistrations.registerAll();
        // ADR-0107: the space suit, and beds in voidcraft:space that refuse rather than explode.
        dev.voidcraft.adapter.fabric.lifesupport.SpaceSuitRegistrations.registerAll();
        dev.voidcraft.adapter.fabric.space.SpaceBeds.register();
        dev.voidcraft.adapter.fabric.hangar.HangarRegistrations.registerAll();
        dev.voidcraft.adapter.fabric.assembly.AssemblyRegistrations.registerAll();
        dev.voidcraft.adapter.fabric.devcommand.ScenarioPickerMenu.registerAll();
        dev.voidcraft.adapter.fabric.devcommand.ScenarioCastMenu.registerAll();
        dev.voidcraft.adapter.fabric.devcommand.DevSettingsMenu.registerAll();
        LauncherRegistrations.registerAll();
        PointDefenseRegistrations.registerAll();
        TractorRegistrations.registerAll();
        VoidcraftCreativeTab.register();
        // Issue #168's sound events. Registered on the server too so both sides hold the same
        // sound-event registry; only a client ever plays one.
        CombatSounds.registerAll();
        // Issue #513: a held player's client reports their feet in her frame; registered once, read on the server
        // thread by whichever runtime is live.
        dev.voidcraft.adapter.fabric.gravity.CrewGravityPosePacket.registerServer((player, pose) -> {
            dev.voidcraft.bootstrap.gravity.CrewGravityHook gravity = crewGravity;
            if (gravity != null) {
                gravity.pose(player, pose);
            }
        });
        dev.voidcraft.adapter.fabric.gravity.CrewGravityServerMoves.heldBy(player -> {
            dev.voidcraft.bootstrap.gravity.CrewGravityHook gravity = crewGravity;
            return gravity != null && gravity.held(player);
        });
        dev.voidcraft.adapter.fabric.gravity.CrewGravityServerMoves.listen(player -> {
            dev.voidcraft.bootstrap.gravity.CrewGravityHook gravity = crewGravity;
            if (gravity != null) {
                gravity.serverMoved(player);
            }
        });
        dev.voidcraft.bootstrap.drone.SurvivalDroneBays.listen(() -> survivalDroneBays);
        dev.voidcraft.adapter.fabric.terrain.IntegratedTerrainSnapshot.register();
        dev.voidcraft.adapter.fabric.farhull.FarHullNetworking.register(() -> farHulls);
        dev.voidcraft.adapter.fabric.terrain.RemoteTerrainService.registerNetworking();
        ServerLifecycleEvents.SERVER_STARTED.register(this::startRuntime);
        ServerLifecycleEvents.SERVER_STOPPING.register(this::stopRuntime);
        ServerTickEvents.START_SERVER_TICK.register(this::startTick);
        ServerTickEvents.END_SERVER_TICK.register(this::endTick);
        if (slowTicks != null) {
            ServerTickEvents.START_WORLD_TICK.register(level -> slowTicks.levelStarted(
                    level.dimension().location().toString()));
            ServerTickEvents.END_WORLD_TICK.register(level -> slowTicks.levelEnded(
                    level.dimension().location().toString()));
            dev.voidcraft.adapter.fabric.profile.SavePhases.listen(slowTicks::reached);
        }
        ServerTickEvents.END_SERVER_TICK.register(server ->
                dev.voidcraft.adapter.fabric.personal.PersonalWeaponServer.finishAxTick());
        net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof net.minecraft.server.level.ServerPlayer player) {
                dev.voidcraft.bootstrap.match.MatchRuntime match = matchRuntime;
                if (match != null && match.hasParticipant(player.getUUID())) {
                    match.ledger().alive(ActorKeys.fromUuid(player.getUUID()), false,
                            BridgeStationBridge.simulationTick(player.server.getTickCount()).tick());
                }
            }
        });
        net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents.AFTER_RESPAWN.register((old, player, alive) -> {
            dev.voidcraft.bootstrap.environment.EnvironmentHost exposed = environment;
            if (exposed != null && !alive) {
                exposed.forgetCrew(player.getUUID()); // a new body carries no dose
            }
            dev.voidcraft.bootstrap.match.MatchRuntime match = matchRuntime;
            if (match != null && match.hasParticipant(player.getUUID())) {
                match.ledger().alive(ActorKeys.fromUuid(player.getUUID()), true,
                        BridgeStationBridge.simulationTick(player.server.getTickCount()).tick());
            }
        });
        // ADR-0148: the dimension's stealth list before Valkyrien Skies sends this player any ship: on joining, on
        // changing dimension, and on respawning (which can land them in another dimension without a world change).
        ServerPlayConnectionEvents.JOIN.register(
                (handler, sender, server) -> arrivedForHullFields(handler.getPlayer()));
        net.fabricmc.fabric.api.entity.event.v1.ServerEntityWorldChangeEvents.AFTER_PLAYER_CHANGE_WORLD.register(
                (player, origin, destination) -> arrivedForHullFields(player));
        net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents.AFTER_RESPAWN.register(
                (old, player, alive) -> arrivedForHullFields(player));
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            dev.voidcraft.bootstrap.match.MatchRuntime match = matchRuntime;
            if (match != null) {
                match.ledger().alive(ActorKeys.fromUuid(handler.getPlayer().getUUID()), true,
                        BridgeStationBridge.simulationTick(server.getTickCount()).tick());
            }
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            // ADR-0129: a seated player stands up before anything below closes their station, so they come back on
            // the deck, and the seat (never saved) cannot outlive them.
            dev.voidcraft.adapter.fabric.seat.SeatService.disconnect(handler.getPlayer());
            dev.voidcraft.bootstrap.bugreport.BugRecorderService recorder = bugRecorder;
            if (recorder != null) {
                recorder.disconnect(handler.getPlayer().getUUID());
            }
            dev.voidcraft.bootstrap.computer.LumenRuntime computer = lumen;
            if (computer != null) {
                // Fabric can notify disconnect on the connection thread. Lumen's rate,
                // subscription and seat maps are owned by the server tick (issue #1104).
                var leaving = handler.getPlayer();
                server.execute(() -> {
                    if (lumen != computer) return;
                    var current = server.getPlayerList().getPlayer(leaving.getUUID());
                    if (current == null || current == leaving) {
                        computer.disconnect(ActorKeys.fromUuid(leaving.getUUID()));
                    }
                });
            }
            dev.voidcraft.bootstrap.match.MatchRuntime match = matchRuntime;
            if (match != null) {
                match.ledger().alive(ActorKeys.fromUuid(handler.getPlayer().getUUID()), false,
                        BridgeStationBridge.simulationTick(server.getTickCount()).tick());
            }
            RuntimeState active = runtime;
            if (active != null && active.server() == server) {
                active.repairGateway().disconnect(handler.getPlayer());
                // A course set at the Helm flies on after its pilot logs out (ADR-0091): the keeper takes
                // the seat's lease before the disconnect closes it.
                dev.voidcraft.application.automation.CourseKeeper keeper = courseKeepers;
                if (keeper != null) {
                    keeper.keepAll(ActorKeys.fromUuid(handler.getPlayer().getUUID()),
                            BridgeStationBridge.simulationTick(server.getTickCount()));
                }
                active.stationGateway().disconnect(
                        ActorKeys.fromUuid(handler.getPlayer().getUUID()),
                        BridgeStationBridge.simulationTick(server.getTickCount()));
                active.decompressionReplication().disconnect(
                        ActorKeys.fromUuid(handler.getPlayer().getUUID()));
                active.bridgeReadouts().disconnect(
                        ActorKeys.fromUuid(handler.getPlayer().getUUID()));
                active.shipAlerts().disconnect(ActorKeys.fromUuid(handler.getPlayer().getUUID()));
                active.tacticalPictures().disconnect(ActorKeys.fromUuid(handler.getPlayer().getUUID()));
                active.fireResults().disconnect(ActorKeys.fromUuid(handler.getPlayer().getUUID()));
            }
            dev.voidcraft.bootstrap.gravity.CrewGravityHook gravityHook = crewGravity;
            if (gravityHook != null) {
                gravityHook.disconnect(handler.getPlayer());
            }
            dev.voidcraft.bootstrap.lifesupport.CrewLifeSupportHook lifeSupportHook = crewLifeSupport;
            if (lifeSupportHook != null) {
                lifeSupportHook.disconnect(handler.getPlayer());
            }
            dev.voidcraft.bootstrap.planet.PlanetRuntime leavingPlanets = planet;
            if (leavingPlanets != null) {
                leavingPlanets.onDisconnect(handler.getPlayer());
            }
            dev.voidcraft.bootstrap.warp.WarpRuntime leavingWarp = warp;
            if (leavingWarp != null) {
                leavingWarp.onDisconnect(handler.getPlayer());
            }
            dev.voidcraft.bootstrap.space.SpaceRuntime spaceRuntime = space;
            if (spaceRuntime != null) {
                spaceRuntime.disconnect(handler.getPlayer());
            }
            dev.voidcraft.bootstrap.atmosphere.CrewDoorHook doorHook = crewDoors;
            if (doorHook != null) {
                doorHook.disconnect(handler.getPlayer());
            }
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            dev.voidcraft.bootstrap.planet.PlanetRuntime planets = planet;
            if (planets != null) {
                planets.onJoin(handler.getPlayer());
            }
            dev.voidcraft.bootstrap.warp.WarpRuntime joiningWarp = warp;
            if (joiningWarp != null) {
                joiningWarp.onJoin(handler.getPlayer());
            }
            RuntimeState active = runtime;
            if (active != null && active.server() == server) {
                active.repairInventory().deliverPending(handler.getPlayer());
                SimulationTimescaleBroadcast broadcast = timescaleBroadcast;
                if (broadcast != null) {
                    broadcast.join(handler.getPlayer());
                }
            }
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                ProtectionCommands.register(dispatcher, commandServer -> {
                    RuntimeState active = runtime;
                    if (active == null || active.server() != commandServer) {
                        return new ProtectionCommands.Result(false, "Voidcraft runtime is unavailable");
                    }
                    try {
                        boolean loaded = active.protection().reload();
                        String source = serverConfig.claims().isPresent() ? ServerConfig.FILE
                                : active.protection().file().toString();
                        return new ProtectionCommands.Result(true, loaded ? "Damage claims applied from " + source
                                : "Damage claims missing; damage protection is unconfigured");
                    } catch (IllegalArgumentException invalid) {
                        LOGGER.error("Damage claim reload refused; prior policy retained", invalid);
                        return new ProtectionCommands.Result(false,
                                "Damage claims invalid; prior policy retained: " + invalid.getMessage());
                    }
                }));
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                dev.voidcraft.adapter.fabric.personal.PersonalCombatRegistrations.registerCommands(dispatcher));
        // Issue #283: /helm goto and /helm autopilot, for a player seated at a Helm console holding its
        // lease. Not a developer command: the station pipeline gates it exactly as it gates a key.
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                dev.voidcraft.adapter.fabric.bridge.HelmChatCommands.register(dispatcher));
        // Issue #43, ADR-0171 D4: /warp, a warp order from whichever console the player sits at; the warp panel's keys.
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                dev.voidcraft.adapter.fabric.warp.WarpChatCommands.register(dispatcher));
        // Issue #313, ADR-0122: /vcmatch start|abort|status. Not a developer command: its own permission node, no dev
        // flag. It reaches whichever runtime the running server composed.
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                dev.voidcraft.adapter.fabric.match.MatchCommands.register(dispatcher,
                        () -> Optional.ofNullable(matchRuntime), serverConfig.adminLevel()));
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                ServerAdminCommands.register(dispatcher, serverConfig.adminLevel(),
                        () -> Optional.ofNullable(adminControl)));
        // Issue #41, ADR-0170 D9: /vcadmin planet status|compat <ship>, the operator's read-only view.
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                dev.voidcraft.adapter.fabric.planet.PlanetAdminCommands.register(dispatcher, serverConfig.adminLevel(),
                        () -> {
                            dev.voidcraft.bootstrap.planet.PlanetRuntime running = planet;
                            return running == null ? Optional.empty() : Optional.of(
                                    new dev.voidcraft.adapter.fabric.planet.PlanetAdminCommands.Admin() {
                                        @Override public List<String> status() { return running.adminStatus(); }
                                        @Override public List<String> compat(ShipKey ship) {
                                            return running.adminCompat(ship);
                                        }
                                    });
                        }));
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                dev.voidcraft.adapter.fabric.ownership.ShipCrewCommands.register(dispatcher,
                        () -> survivalOwnership));
        dev.voidcraft.adapter.fabric.ownership.CrewNetworking.register(() -> survivalOwnership);
        // Issue #316: /crew and /crew role <seat>, every player's own, at no operator level.
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                dev.voidcraft.adapter.fabric.match.MatchCommands.registerCrew(dispatcher,
                        () -> Optional.ofNullable(matchRuntime)));
        if (serverConfig.devCommands()) {
            CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                    DevCommands.register(dispatcher));
            CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                    dev.voidcraft.adapter.fabric.drone.DroneDevCommands.register(dispatcher, ship ->
                            Optional.ofNullable(repairDrones).flatMap(fleet -> fleet.fleet(ship)),
                            ship -> Optional.ofNullable(droneBayMachinery).flatMap(bays -> bays.driveReport(ship)),
                            ship -> Optional.ofNullable(repairDrones).flatMap(fleet -> fleet.consoleReport(ship))));
            // ADR-0149: one real handheld shot from a fake player, for the live check of personal combat.
            CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                    dev.voidcraft.adapter.fabric.personal.PersonalWeaponProbe.register(dispatcher));
            // Issue #314: the block guard's live check, through the engine's own break, place, pour and fire paths.
            CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                    dev.voidcraft.adapter.fabric.match.MatchGuardProbe.register(dispatcher, () -> {
                        dev.voidcraft.bootstrap.match.MatchGuardProbeTargets targets = guardProbeTargets;
                        return targets == null ? List.of() : targets.get();
                    }));
            // Issue #999: the far-hull service's lines, and the far-ship gallery.
            CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                    dev.voidcraft.adapter.fabric.farhull.FarHullDevCommands.register(dispatcher, () -> {
                        dev.voidcraft.bootstrap.farhull.FarHullRuntime running = farHulls;
                        return running == null ? List.of() : running.describe();
                    }, (player, space) -> {
                        var location = player.level().dimension().location();
                        if (space && !location.toString().equals("voidcraft:space")) {
                            return List.of("the space gallery is built where you stand: /voidcraftdev space go first");
                        }
                        if (spawnService == null) {
                            return List.of();
                        }
                        return farHullGallery.start(new DimensionKey(location.getNamespace(), location.getPath()),
                                new dev.voidcraft.model.space.WorldPoint(player.getX(), player.getY(), player.getZ()),
                                player.getYRot(),
                                player.getUUID());
                    }, () -> {
                        var terrain = dev.voidcraft.adapter.fabric.terrain.RemoteTerrainService.running();
                        return terrain == null ? List.of() : terrain.describe();
                    }));
            // Issue #513: crew gravity's holds and releases, and each ship's physics residency budget.
            CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                    dev.voidcraft.adapter.fabric.gravity.CrewGravityDevCommands.register(dispatcher, () -> {
                        dev.voidcraft.bootstrap.gravity.CrewGravityHook gravity = crewGravity;
                        net.minecraft.server.MinecraftServer running = gravityServer;
                        return gravity == null || running == null ? List.of() : gravity.describe(running);
                    }, () -> {
                        ShipDiagnostics engine = residencyShips;
                        return engine == null ? List.of() : engine.physicsResidencyReport();
                    }, () -> {
                        dev.voidcraft.domain.gravity.DamperBook book = dampers;
                        ShipApi ships = residencyShips;
                        net.minecraft.server.MinecraftServer running = gravityServer;
                        if (book == null || ships == null || running == null) {
                            return List.of();
                        }
                        // The simulation tick, the clock crew effects spend headroom on (timescale slows both).
                        long tick = ships.tick().tick();
                        List<String> lines = new java.util.ArrayList<>();
                        lines.add("dampers #682: pulses=" + book.pulses() + " felt=" + book.saturated());
                        for (var handle : ships.directory().activeShips()) {
                            for (var row : book.view(handle.ship(), tick)) {
                                lines.add("  ship#" + handle.ship().value() + " " + row.line());
                            }
                        }
                        return lines;
                    }));
            CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                    dev.voidcraft.adapter.fabric.space.SpaceDevCommands.register(dispatcher,
                            new dev.voidcraft.adapter.fabric.space.SpaceDiagnostics() {
                                @Override
                                public List<String> stats() {
                                    dev.voidcraft.bootstrap.space.SpaceRuntime running = space;
                                    return running == null ? List.of() : running.stats();
                                }

                                @Override
                                public List<String> resetStats() {
                                    dev.voidcraft.bootstrap.space.SpaceRuntime running = space;
                                    return running == null ? List.of() : running.resetStats();
                                }

                                @Override
                                public List<String> contentStatus() {
                                    dev.voidcraft.bootstrap.space.SpaceRuntime running = space;
                                    return running == null ? List.of() : running.contentStatus();
                                }

                                @Override
                                public List<String> contentReload() {
                                    dev.voidcraft.bootstrap.space.SpaceRuntime running = space;
                                    return running == null ? List.of() : running.reloadContent();
                                }

                                @Override
                                public List<String> objectsNear(double x, double y, double z, int radiusMetres,
                                        int limit, Optional<java.util.UUID> asPlayer) {
                                    dev.voidcraft.bootstrap.space.SpaceRuntime running = space;
                                    return running == null
                                            ? List.of()
                                            : running.objectsNear(x, y, z, radiusMetres, limit, asPlayer);
                                }

                                @Override
                                public List<String> inspect(String key, double x, double y, double z) {
                                    dev.voidcraft.bootstrap.space.SpaceRuntime running = space;
                                    return running == null ? List.of() : running.inspect(key, x, y, z);
                                }

                                @Override
                                public List<String> bodies(double x, double y, double z) {
                                    dev.voidcraft.bootstrap.space.SpaceRuntime running = space;
                                    return running == null ? List.of() : running.bodies(x, y, z);
                                }

                                @Override
                                public List<String> activity() {
                                    dev.voidcraft.bootstrap.space.SpaceRuntime running = space;
                                    return running == null ? List.of() : running.activity();
                                }

                                @Override
                                public List<String> verify(String key) {
                                    dev.voidcraft.bootstrap.space.SpaceRuntime running = space;
                                    return running == null ? List.of() : running.verify(key);
                                }

                                @Override
                                public List<String> discoveries(String player) {
                                    dev.voidcraft.bootstrap.space.SpaceRuntime running = space;
                                    return running == null ? List.of() : running.discoveries(player);
                                }

                                @Override
                                public List<String> vessels() {
                                    dev.voidcraft.bootstrap.space.SpaceRuntime running = space;
                                    return running == null ? List.of() : running.vessels();
                                }

                                @Override
                                public List<String> bindVessel(String key, long ship) {
                                    dev.voidcraft.bootstrap.space.SpaceRuntime running = space;
                                    return running == null ? List.of() : running.bindVessel(key, ship);
                                }

                                @Override
                                public List<String> unbindVessel(String key) {
                                    dev.voidcraft.bootstrap.space.SpaceRuntime running = space;
                                    return running == null ? List.of() : running.unbindVessel(key);
                                }

                                @Override
                                public List<String> vesselSpawns() {
                                    dev.voidcraft.bootstrap.vessel.VesselRuntime running = vessels;
                                    return running == null
                                            ? List.of("vessels: space did not start this run, so none is built")
                                            : running.status();
                                }

                                @Override
                                public List<String> despawnVessel(String key, int revision) {
                                    dev.voidcraft.bootstrap.vessel.VesselRuntime running = vessels;
                                    return running == null
                                            ? List.of("refused: space did not start this run")
                                            : running.despawn(key, revision);
                                }
                            }));
            LOGGER.warn("Voidcraft developer commands are ENABLED (-D{}=true): /voidcraftdev is "
                    + "registered for permission-level-4 operators. Never set this on a server "
                    + "players other than developers can reach.", "voidcraft.devCommands");
        }
        LOGGER.info("Voidcraft Prime baseline initialised on the common entry point. "
                + "Shield emitter type and physical bridge stations are registered.");
    }

    /** Mean of the server's last 100 tick times, milliseconds (Nullstar adaptive wave budget). */
    private static double averageTickMillis(MinecraftServer server) {
        long[] nanos = server.tickTimes;
        if (nanos == null || nanos.length == 0) {
            return 0.0;
        }
        long sum = 0;
        for (long n : nanos) {
            sum += n;
        }
        return sum / (double) nanos.length / 1.0e6;
    }

    private void startRuntime(MinecraftServer server) {
        LOGGER.info("Voidcraft build identity: {}", VoidcraftBuildIdentity.current());
        ServerLocations locations = new ServerLocations(server, serverConfig);
        if (server.isDedicatedServer()) {
            ServerBootChecks.environment(shipEngine::loadDistances, Runtime.getRuntime().maxMemory(),
                    serverConfig.definition(dev.voidcraft.bootstrap.match.MatchDefinition.MAX_SHIPS_PER_SIDE),
                    serverConfig.devCommands(),
                    serverConfig.profile() == ServerConfig.Profile.PRODUCTION).forEach(check -> {
                        if (check.warning()) {
                            LOGGER.warn("Voidcraft boot check: {}", check.message());
                        } else {
                            LOGGER.info("Voidcraft boot check: {}", check.message());
                        }
                    });
            locations.check().forEach(message -> LOGGER.info("Voidcraft boot check: {}", message));
        }
        // Never carried over from a previous world in the same JVM, and never persisted: every
        // server run starts at 1.0 with the Voidcraft tick equal to the server tick.
        SimulationClock clock = new SimulationClock();
        simulationClock = clock;
        timescaleBroadcast = new SimulationTimescaleBroadcast();
        ComponentTypeCatalog componentTypes = ProductionComponents.types();
        ComponentRegistry registry = new ComponentRegistry(componentTypes);
        PropulsionSystem propulsion = new PropulsionSystem(registry);
        propulsion.profile(timing);
        PropulsionCommands propulsionCommands = new PropulsionCommands(propulsion, registry);
        // The knowledge ledger is built this early because the Helm's autopilot asks it, through the
        // seat's own navigation target, where an APPROACH or FOLLOW target is believed to be (ADR-0077);
        // its constructor takes nothing else.
        KnowledgeLedger knowledge = new KnowledgeLedger(SENSOR_BUDGET, DecayPolicy.DEFAULT);
        NavTargetRegistry navTargets = new NavTargetRegistry();
        NavigableContacts navigableContacts = new NavigableContacts(knowledge, navTargets);
        // ADR-0181: the INTERCEPT autopilot flies where the planet runtime last solved her interception. That runtime
        // is composed later in start-up, so it is read when the autopilot asks.
        dev.voidcraft.domain.helm.AutopilotTargetFixes helmFixes =
                new dev.voidcraft.domain.helm.AutopilotTargetFixes() {
            @Override
            public Optional<dev.voidcraft.model.helm.NavFix> fixOf(dev.voidcraft.model.helm.AutopilotTarget target,
                    dev.voidcraft.model.time.TickStamp now) {
                return navigableContacts.fixOf(target, now);
            }

            @Override
            public Optional<dev.voidcraft.model.helm.HullBox> hullOf(dev.voidcraft.model.ship.ShipKey ship) {
                return navigableContacts.hullOf(ship);
            }

            @Override
            public Optional<dev.voidcraft.model.helm.InterceptAim> interceptOf(dev.voidcraft.model.ship.ShipKey ship,
                    dev.voidcraft.model.time.TickStamp now) {
                dev.voidcraft.bootstrap.planet.PlanetRuntime running = planet;
                return running == null ? Optional.empty() : running.interceptAim(ship);
            }
        };
        HelmSystem helm = new HelmSystem(propulsion, propulsionCommands, Optional.empty(), helmFixes);
        helm.profile(timing);
        // ADR-0170 Amendment 1: hover climbs and sinks faster in clear air, above each level's build height and a
        // margin, where no block can stand. The levels are fixed for the run, so the floors are read once.
        java.util.Map<DimensionKey, Double> clearAirFloors = new java.util.HashMap<>();
        for (ServerLevel level : server.getAllLevels()) {
            clearAirFloors.put(dimensionKeyOf(level),
                    dev.voidcraft.model.helm.ClearAirCorridor.floorAbove(level.getMaxBuildHeight()));
        }
        java.util.Map<DimensionKey, Double> floors = java.util.Map.copyOf(clearAirFloors);
        helm.useClearAirFloors(dimension -> floors.getOrDefault(dimension,
                dev.voidcraft.model.helm.ClearAirCorridor.NONE));
        PhysicsResultIngestor ingest = new PhysicsResultIngestor(propulsion);
        FlightTickDriver flight = new FlightTickDriver(helm, propulsion, ingest);
        flight.profile(timing);
        // ADR-0069: each ship is solved under the smallest ADR-0003 tier its graph fits, so a patrol
        // hull keeps exactly the tier-S budgets it always had and a capital hull is not refused.
        PowerTopologyScheduler powerScheduler = new PowerTopologyScheduler(
                List.of(PowerTopologyBudgets.tierS(), PowerTopologyBudgets.tierL(), PowerTopologyBudgets.tierM()),
                SpanningForestEngine::new);
        ThreadPoolJobExecutor powerExecutor =
                new ThreadPoolJobExecutor(PowerTopologyBudgets.tierS().workers());
        powerScheduler.setExecutor(powerExecutor);
        registry.addListener(propulsion);
        ShipWorld ships = shipEngine.attachTo(server, serverConfig.worldResidency(), serverConfig.devCommands());
        ships.lifecycle().addLifecycleListener(propulsion);
        ships.lifecycle().addLifecycleListener(helm);
        ships.lifecycle().addLifecycleListener(flight);
        ComponentDiscoveryCatalog discoveryCatalog = ProductionComponents.discovery();

        IncrementalComponentDiscovery discovery = new IncrementalComponentDiscovery(
                registry,
                discoveryCatalog,
                ships.blocks(),
                ships.lifecycle());
        // A breach field proves a hole. Water or fire alone cannot tell a hit from a manual removal.
        discovery.useVacantFillers(dev.voidcraft.domain.hullfield.HullFieldTypes.BREACH_FIELD_BLOCK::equals);
        ShieldSystem shields = new ShieldSystem(
                registry, Optional.of(discovery.journal()), Optional.of(ships.blocks()));
        // Issue #131: a placed emitter block authors a bare component through discovery; this is
        // how ShieldSystem itself learns one appeared or vanished, so it can derive the region
        // that ship-local position implies rather than leaving placement unreachable, exactly as
        // PropulsionSystem already listens for placed actuators.
        shields.profile(timing);
        registry.addListener(shields);
        ships.lifecycle().addLifecycleListener(shields);
        // Issue #109: a bank fits its field box to the hull it is created for, and a later
        // structural change (a deck added or blown off) queues a refit for the next tick rather
        // than leaving the box sized for a hull the ship no longer has.
        ships.blocks().addStructureListener(shields);
        PowerNetworkSystem power = new PowerNetworkSystem(
                registry, powerScheduler, Optional.of(discovery.journal()));
        PowerAllocationSystem allocation =
                new PowerAllocationSystem(registry, power, Optional.of(discovery.journal()));
        ReactorThermalSystem reactors = new ReactorThermalSystem(
                registry, power, allocation, ReactorTuning.defaults(),
                Optional.of(discovery.journal()));
        allocation.governGeneration(reactors);
        // ADR-0098: the Helm's power distribution, read by every system it scales.
        allocation.useDistribution(helm);
        propulsion.useDistribution(helm);
        // Issue #22's presentation half: committed impacts and collapses become the one bounded
        // client effect packet here, at the composition root, so no domain system learns what a
        // client is or how to reach one.
        // Issue #161: the ship alert system, built before the systems whose commit hooks feed it. The
        // projectile registry and the knowledge ledger are constructed here rather than beside the
        // guided-weapon and sensor systems below because the feed resolves a launch's committed
        // target and a lock's owning ship through them; both constructors take nothing else.
        ProjectileRegistry projectileRegistry = new ProjectileRegistry();
        ShipAlertSystem shipAlerts = new ShipAlertSystem();
        ShipAlertFeed shipAlertFeed = new ShipAlertFeed(
                shipAlerts,
                ShipAlertFeed.detectedTargets(key -> projectileRegistry.get(key).value(), knowledge),
                observer -> knowledge.knowledgeOf(observer).map(held -> held.context().ship()));
        ShieldFeedbackTuning shieldFeedback = ShieldFeedbackTuning.defaults();
        // ADR-0058: what committed damage and shield impacts did to the ships a developer scenario
        // watches. It records nothing about a ship no run is watching.
        ScenarioDamageLedger scenarioDamage = new ScenarioDamageLedger();
        // Issue #716 Stage 6: a committed flak hit's shield pepper and hull sparks, from the shield system's own
        // impact anchors and the damage engine's own outcomes; it decides nothing.
        dev.voidcraft.bootstrap.weapon.FlakImpactPresentation impactLooks =
                dev.voidcraft.bootstrap.weapon.FlakImpactPresentation.live(server, ships);
        flakImpacts = impactLooks;
        ShieldPowerSystem shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, power, shieldTuning(serverConfig.shieldTuning()),
                ShieldFrequencyTuning.defaults(), shieldFeedback,
                Optional.of(discovery.journal()),
                Optional.of(HookFanout.shields(
                        new ShieldImpactBroadcastHook(server, ships, shields, shieldFeedback), shipAlertFeed,
                        scenarioDamage, impactLooks)));
        ships.lifecycle().addLifecycleListener(shieldPower);
        shieldPower.useDistribution(helm);
        ShieldTickDriver shieldDriver = new ShieldTickDriver(shieldPower);
        DamageState damageState = new DamageState(DamageRuntimeConfig.defaults());
        ships.onBlockReplacement(damageState::replaced);
        // ADR-0067 D6: a ship no claim names can be fought unless the operator says otherwise
        // (-Dvoidcraft.damage.unclaimed=protected). A claim always decides for the ship it names.
        // Issue #314, ADR-0123: the side of every match ship and who crews each, written only by the match runtime.
        // Protection, IFF, station access and ENGAGE ALL all read this one assignment; outside a match it is empty
        // and each of them behaves as before.
        dev.voidcraft.domain.match.MatchSideRegistry matchSides = new dev.voidcraft.domain.match.MatchSideRegistry();
        DamageProtectionRuntime protection = new DamageProtectionRuntime(
                server.getWorldPath(LevelResource.ROOT).resolve("voidcraft/damage-claims.txt"),
                serverConfig.unclaimed(), matchSides, serverConfig.claims());
        LOGGER.info("Voidcraft damage protection: unclaimed ships are {} ({}={})",
                protection.unclaimed() == dev.voidcraft.application.damage.UnclaimedShips.OPEN
                        ? "open to any attributed attacker" : "protected",
                dev.voidcraft.application.damage.UnclaimedShips.PROPERTY,
                protection.unclaimed().name().toLowerCase(java.util.Locale.ROOT));
        try {
            protection.reload();
        } catch (IllegalArgumentException invalid) {
            LOGGER.error("Damage claims invalid at startup; every hit is refused ({}) until"
                    + " /voidcraft protection reload loads a valid file",
                    dev.voidcraft.application.damage.DamageProtectionRuntime.INVALID_FILE_REASON, invalid);
        }
        DamageEngine damage = new DamageEngine(
                ships.directory(),
                ships.state(),
                ships.blocks(),
                registry,
                shields,
                shieldPower,
                ProductionMaterialCatalog.create(),
                DamageConfig.defaults(DamageTier.S),
                protection.policy(),
                damageState,
                discovery.invalidations(),
                Optional.of(discovery.journal()));
        damage.profile(timing);
        DamageTickDriver damageDriver = new DamageTickDriver(damage);
        ships.lifecycle().addLifecycleListener(damage);
        // Issue #28: compartments derive from the same authoritative blocks damage mutates, so
        // the topology system subscribes to structure events, the registry (for door state), the
        // lifecycle, and committed damage plans — damage commits its blocks without publishing a
        // structure event, so the plan is how atmosphere learns a hull opened.
        CompartmentTopologyScheduler compartmentScheduler = new CompartmentTopologyScheduler(
                List.of(CompartmentTopologyBudgets.tierS(), CompartmentTopologyBudgets.tierL(),
                        CompartmentTopologyBudgets.tierM()),
                RegionGraphEngine::new);
        ThreadPoolCompartmentJobExecutor compartmentExecutor =
                new ThreadPoolCompartmentJobExecutor(
                        CompartmentTopologyBudgets.tierS().workers());
        compartmentScheduler.setExecutor(compartmentExecutor);
        CompartmentTopologySystem atmosphere = new CompartmentTopologySystem(
                compartmentScheduler,
                ProductionSealCatalog.create(),
                ships.blocks(),
                registry,
                Optional.of(discovery.journal()),
                CompartmentTopologySystem.DEFAULT_LOOSE_CELL_CAPACITY,
                CompartmentTopologySystem.DEFAULT_PENDING_REGION_CAPACITY);
        ships.blocks().addStructureListener(atmosphere);
        ships.lifecycle().addLifecycleListener(atmosphere);
        registry.addListener(atmosphere);
        AtmosphereDoorStateProjection atmosphereDoorProjection =
                new AtmosphereDoorStateProjection(server, ships, registry);
        ships.lifecycle().addLifecycleListener(atmosphereDoorProjection::onLifecycleTransition);
        registry.addCommitListener(atmosphereDoorProjection);
        damage.addCommitObserver(atmosphere);
        // ADR-0148: hull polarization, emergency breach fields, camouflage and the cloak. The exterior scan runs only
        // for hulls carrying an emitter; the field system reads power, the Helm's shields pip, the shields, the
        // engines' committed thrust and atmosphere's durable breaches through narrow ports, and takes its share of a
        // hit inside the damage engine's transaction after the shield's. Registered as a commit observer after
        // atmosphere, so a breach is minted before the field that seals it is planned.
        dev.voidcraft.domain.hullfield.ExteriorShellService exteriorShells =
                new dev.voidcraft.domain.hullfield.ExteriorShellService(ships.directory(), ships.blocks());
        ships.blocks().addStructureListener(exteriorShells);
        dev.voidcraft.domain.hullfield.HullFieldSystem hullFieldSystem =
                dev.voidcraft.bootstrap.defense.HullFieldWiring.compose(ships.directory(), ships.blocks(), registry,
                        exteriorShells, allocation, helm, shields, shieldPower, propulsion, atmosphere);
        ships.blocks().addStructureListener(hullFieldSystem);
        ships.lifecycle().addLifecycleListener(hullFieldSystem);
        damage.addCommitObserver(hullFieldSystem);
        damage.useHullFields(hullFieldSystem);
        hullFields = hullFieldSystem;
        // The owner's ruling: a Fleet Battle allows neither camouflage nor the cloak; survival allows both.
        hullFieldSystem.forbidStealthWhere(ship -> matchSides.sideOf(ship).isPresent());
        // Issue #43 (the owner, 2026-11-22): a cloaked ship cannot go to warp (a warp blocker below), and a ship in
        // warp cannot raise her cloak.
        hullFieldSystem.refuseStealthWhere((ship, mode) -> {
            dev.voidcraft.bootstrap.warp.WarpRuntime drive = warp;
            return mode == dev.voidcraft.model.hullfield.StealthMode.CLOAK && drive != null && drive.inWarp(ship)
                    ? Optional.of(dev.voidcraft.model.hullfield.HullFieldFaultCode.IN_WARP) : Optional.empty();
        });
        hullShells = exteriorShells;
        // Issue #661, ADR-0164: the hull surface index. Nothing is read until somebody demands a hull (A2's broad
        // phase, `voidcraftdev surface ... demand`); ordinary commits and damage plans, which commit without a
        // structure event, both mark what they touched for a re-read in the next P3.
        dev.voidcraft.domain.surface.HullSurfaceIndex surfaceIndex =
                new dev.voidcraft.domain.surface.HullSurfaceIndex(ships.directory(), ships.blocks());
        ships.blocks().addStructureListener(surfaceIndex);
        damage.addCommitObserver(surfaceIndex);
        hullSurfaces = surfaceIndex;
        collisionWitnesses = new dev.voidcraft.domain.collision.CollisionWitnessTracker(
                ships.collisionWitnessSteps(), surfaceIndex, ships.directory(), ships.state(), ships.blocks(),
                ships.collisionGeometry(), propulsion::generationOf);
        // The engine passes the target and witnessed counterpart to the collision claim policy
        // before sampling. The resident view adds structural and material validation.
        damage.useContactView(ContactCrushView.resident(ships.directory(), surfaceIndex,
                ships.collisionMaterials(), registry, (ship, cell) -> true),
                new MechanicalMaterialCatalog(discoveryCatalog));
        damage.addCommitObserver(new DamageCommitObserver() {
            @Override
            public void onDamageCommitted(DamagePlan plan, TickStamp tick) {
                // The Bug Recorder's existing weapon trace follows fire results.
            }

            @Override
            public void onContactDamageCommitted(DamagePlan plan, TickStamp tick, ContactDamageRequest request) {
                var recorder = bugRecorder;
                if (recorder != null) {
                    recorder.contactDamage(plan, request);
                }
            }
        });
        // Issue #647, A4: the contact episode book, read back from <world>/voidcraft/collision/ and reconciled before
        // the first tick. A dead match's ships (the crash sweep removes them) end their episodes now.
        java.util.Set<ShipKey> sweptForEpisodes = new java.util.HashSet<>();
        try {
            new dev.voidcraft.bootstrap.match.MatchArenaLedger.FileStore(server.getWorldPath(LevelResource.ROOT)
                    .resolve("voidcraft").resolve("match").resolve("arena-ledger.properties")).load()
                    .ifPresent(left -> sweptForEpisodes.addAll(left.keys()));
        } catch (RuntimeException unreadable) {
            LOGGER.warn("Voidcraft contact episodes could not read the match arena ledger: {}", unreadable.toString());
        }
        contactEpisodes = dev.voidcraft.bootstrap.collision.ContactEpisodeRuntime.open(
                server.getWorldPath(LevelResource.ROOT).resolve("voidcraft").resolve("collision"), sweptForEpisodes,
                ships.tick().tick()).orElse(null);
        if (contactEpisodes != null) {
            // Issue #650 (B3): the inspector names a ground contact's surface from the world cell's own material.
            contactEpisodes.useTerrainMaterial(ships.collisionMaterials());
            // Issue #651 (B4): ground crashes become hull damage through the damage engine's contact ingress, only
            // while the shipTerrainDamage gate, the dimension and a calibration all allow it.
            dev.voidcraft.domain.damage.DamageEngine crushEngine = damage;
            dev.voidcraft.domain.collision.GroundCrashDriver.Damage crushIngress =
                    new dev.voidcraft.domain.collision.GroundCrashDriver.Damage() {
                        @Override
                        public Optional<dev.voidcraft.domain.collision.ContactCrushPlanner> planner() {
                            return crushEngine.contactPlanner();
                        }

                        @Override
                        public Optional<ContactCrushView> view() {
                            return crushEngine.contactView();
                        }

                        @Override
                        public Optional<Long> frameVersion(dev.voidcraft.model.ship.ShipHandle ship) {
                            return crushEngine.boundFrameVersion(ship);
                        }

                        @Override
                        public Optional<String> defenseUp(dev.voidcraft.model.ship.ShipHandle ship) {
                            return crushEngine.contactDefenseUp(ship.ship());
                        }

                        @Override
                        public Optional<String> defenseUp(dev.voidcraft.model.ship.ShipHandle ship,
                                Optional<dev.voidcraft.model.ship.ShipHandle> against) {
                            dev.voidcraft.domain.collision.KineticShieldBarrier barrier = kineticShields;
                            var dimension = ships.state().kinematicsOf(ship).value()
                                    .map(kinematics -> kinematics.frame().dimension());
                            if (barrier == null || dimension.isEmpty() || !collisionConfig().allows(
                                    dev.voidcraft.model.collision.CollisionGate.KINETIC_SHIELDS, dimension.get())) {
                                return defenseUp(ship);
                            }
                            // Issue #672 (C5): the bubble is a barrier now. A crash reaches this hull unless the
                            // bubble is holding that very hull off; it never holds terrain off.
                            Optional<String> polarized = crushEngine.contactPolarizationUp(ship.ship());
                            if (polarized.isPresent() || against.isEmpty()) {
                                return polarized;
                            }
                            return barrier.holds(ship.ship(), against.get().ship(), ships.tick().tick())
                                    ? Optional.of("shield") : Optional.empty();
                        }

                        @Override
                        public Optional<String> protectedFrom(dev.voidcraft.model.ship.ShipHandle target,
                                dev.voidcraft.model.damage.DamageProvenance provenance) {
                            var verdict = protection.policy().evaluateContact(target, provenance);
                            return verdict.allowed() ? Optional.empty() : Optional.of(verdict.reason());
                        }

                        @Override
                        public dev.voidcraft.model.damage.DamageResult<DamagePlan> admit(
                                ContactDamageRequest request) {
                            return damageDriver.admitContact(request);
                        }

                        @Override
                        public dev.voidcraft.model.damage.DamageResult<dev.voidcraft.model.damage.DamageCommit> commit(
                                DamagePlan plan) {
                            return damageDriver.commitContact(plan);
                        }

                        @Override
                        public Optional<dev.voidcraft.model.damage.DamageFault> preflight(DamagePlan plan) {
                            return damageDriver.preflightContact(plan);
                        }

                        @Override
                        public void abandon(DamagePlan plan) {
                            damageDriver.abandonContact(plan);
                        }
                    };
            groundCrash = new dev.voidcraft.domain.collision.GroundCrashDriver(contactEpisodes.book(),
                    contactEpisodes.coordinator(), this::collisionConfig,
                    new dev.voidcraft.domain.collision.GroundContactColumns(ships.collisionMaterials()), crushIngress);
            if (serverConfig.devCommands() && "1".equals(System.getenv("COLLISION_RANGE_SMALL_SLICES"))) {
                groundCrash.limitRangeSlice(2);
            }
            // Issue #669 (C2): ship against ship, both hulls in one slice through the same coordinator, only while
            // the shipShipDamage gate, the dimension and a calibration all allow it.
            shipCrash = new dev.voidcraft.domain.collision.ShipCrashDriver(contactEpisodes.book(),
                    contactEpisodes.coordinator(), this::collisionConfig,
                    new dev.voidcraft.domain.collision.ShipContactColumns(ships.collisionMaterials()), crushIngress);
            // Issue #672 (C5): a charged bubble holds an approaching hull off by its face's own charge, spent through
            // the shield system's own accounting, with a one-time impulse in each ship's actuator frame.
            ShieldPowerSystem barrierShields = shieldPower;
            dev.voidcraft.domain.collision.ContactAuthorizations barrierGrants =
                    contactEpisodes.book().authorizations();
            kineticShields = new dev.voidcraft.domain.collision.KineticShieldBarrier(
                    new dev.voidcraft.domain.collision.KineticShieldBarrier.World() {
                        @Override
                        public List<dev.voidcraft.model.ship.ShipHandle> active() {
                            List<dev.voidcraft.model.ship.ShipHandle> list =
                                    new java.util.ArrayList<>(ships.directory().activeShips());
                            list.sort(java.util.Comparator.comparing(handle -> handle.ship().toString()));
                            return list;
                        }

                        @Override
                        public Optional<dev.voidcraft.domain.collision.KineticShieldBarrier.Body> body(
                                dev.voidcraft.model.ship.ShipHandle ship) {
                            var kinematics = ships.state().kinematicsOf(ship).value();
                            var extent = ships.blocks().extentOf(ship).value();
                            if (kinematics.isEmpty() || extent.isEmpty()) {
                                return Optional.empty();
                            }
                            return Optional.of(new dev.voidcraft.domain.collision.KineticShieldBarrier.Body(
                                    kinematics.get(), extent.get()));
                        }

                        @Override
                        public Optional<dev.voidcraft.model.shield.ShieldBankSnapshot> bank(ShipKey ship) {
                            return shields.snapshot(ship).value();
                        }

                        @Override
                        public Optional<dev.voidcraft.domain.collision.KineticShieldBarrier.Plan> plan(
                                dev.voidcraft.model.ship.ShipHandle ship,
                                dev.voidcraft.model.shield.ShieldRegion region,
                                dev.voidcraft.model.space.ModelPoint localImpact, int energy, int frequency) {
                            // Another hull meeting the field: drawn as a collision (ADR-0063, 2026-12-28).
                            var planned = barrierShields.planImpact(ship, region, Optional.of(localImpact), energy,
                                    frequency, dev.voidcraft.model.shield.ShieldHitSource.COLLISION).value();
                            return planned.map(impact -> new dev.voidcraft.domain.collision.KineticShieldBarrier
                                    .Plan() {
                                @Override
                                public dev.voidcraft.model.shield.ShieldImpactOutcome outcome() {
                                    return impact.outcome();
                                }

                                @Override
                                public boolean commit(dev.voidcraft.model.time.TickStamp tick) {
                                    return barrierShields.commitImpact(impact, tick).isAvailable();
                                }
                            });
                        }

                        @Override
                        public boolean exempt(ShipKey defender, ShipKey intruder, double closing,
                                double tiltDegrees, long now) {
                            // Only a dock or a bay launch against her own carrier passes: a teleport, a spawn or a
                            // pad never lets a hull through somebody else's bubble.
                            dev.voidcraft.model.collision.ContactAuthorization grant = barrierGrants.classify(
                                    defender, Optional.of(intruder), closing,
                                    java.util.OptionalDouble.of(tiltDegrees), now);
                            return grant.kind() == dev.voidcraft.model.collision.ContactAuthorization.Kind.CONTROLLED
                                    || grant.cause()
                                            == dev.voidcraft.model.collision.ContactAuthorization.Cause.BAY_LAUNCH;
                        }
                    }, this::collisionConfig);
            // Issue #683 (E1): both drivers offer each committed slice as a presentation cue.
            collisionCues = new dev.voidcraft.domain.collision.CollisionCueBook();
            groundCrash.cues(collisionCues);
            shipCrash.cues(collisionCues);
            dev.voidcraft.domain.collision.GroundCrashDriver crashLines = groundCrash;
            // Issue #670 (C3): every ram's split, protection refusal and commit on voidcraft/collision, server side
            // only.
            org.slf4j.Logger collisionAudit = LoggerFactory.getLogger("voidcraft/collision");
            shipCrash.useAuditor(outcome -> collisionAudit.info("ram {} tick {}: {} joulesA={} joulesB={}"
                    + " cellsA={} cellsB={}", outcome.episode(), outcome.tick(), outcome.what(),
                    outcome.joulesA(), outcome.joulesB(), outcome.cellsA(), outcome.cellsB()));
            // Issue #685 (E3): each hull's share of a committed slice, in the words its Helm is answered with.
            java.util.function.Consumer<dev.voidcraft.domain.collision.ImpactReport> impactLine = report ->
                    collisionAudit.info("impact {} {} episode={} joules={} cells={} tick={}", report.ship(),
                            report.words(), report.episode().text(), report.joules(), report.cells(), report.tick());
            dev.voidcraft.replication.bridge.RecentImpacts helmImpacts =
                    new dev.voidcraft.replication.bridge.RecentImpacts(server::getTickCount);
            recentImpacts = helmImpacts;
            java.util.function.Consumer<dev.voidcraft.domain.collision.ImpactReport> impactSink =
                    impactLine.andThen(helmImpacts::accept);
            groundCrash.useImpacts(impactSink);
            shipCrash.useImpacts(impactSink);
            dev.voidcraft.domain.collision.ShipCrashDriver ramLines = shipCrash;
            contactEpisodes.useGroundCrash(() -> {
                List<String> lines = new java.util.ArrayList<>();
                lines.add(crashLines.describe());
                var recent = crashLines.recent();
                int shown = Math.max(0, recent.size() - 6);
                // Issue #679 (D3): a component's shock line is evidence the range judge reads; later slices must
                // not push it out of the six shown.
                recent.subList(0, shown).stream().filter(outcome -> outcome.what().startsWith("shock "))
                        .forEach(outcome -> lines.add("  " + outcome));
                recent.subList(shown, recent.size()).forEach(outcome -> lines.add("  " + outcome));
                lines.add(ramLines.describe());
                dev.voidcraft.domain.collision.KineticShieldBarrier barrierLines = kineticShields;
                if (barrierLines != null) {
                    lines.add(barrierLines.describe());
                    var held = barrierLines.recent();
                    held.subList(Math.max(0, held.size() - 4), held.size())
                            .forEach(contact -> lines.add("  " + contact));
                }
                dev.voidcraft.bootstrap.collision.CrewEffectsHook crewLines = crewEffects;
                if (crewLines != null) {
                    lines.add(crewLines.describe());
                }
                var rams = ramLines.recent();
                rams.subList(Math.max(0, rams.size() - 6), rams.size())
                        .forEach(outcome -> lines.add("  " + outcome));
                var events = collisionEvents;
                lines.add(events == null ? "collision events #683: not running" : events.describe());
                var shownDents = dents;
                lines.add(shownDents == null ? "dents #677: not running" : shownDents.describe());
                return lines;
            });
        }
        collisionWorkNanos = 0;
        // Issue #664 (B6): scenario, hangar, tractor and match code grant soft contacts through this one facade.
        dev.voidcraft.bootstrap.collision.SoftContactGrants.install(() -> {
            dev.voidcraft.bootstrap.collision.ContactEpisodeRuntime runtime = contactEpisodes;
            return runtime == null ? Optional.<dev.voidcraft.domain.collision.ContactEpisodeBook>empty()
                    : Optional.of(runtime.book());
        }, () -> ships.tick().tick());
        if (contactEpisodes != null) {
            contactEpisodes.useEventObserver(event -> {
                var recorder = bugRecorder;
                if (recorder != null) {
                    recorder.collision(event);
                }
            });
        }
        ships.lifecycle().addLifecycleListener(transition -> {
            dev.voidcraft.bootstrap.environment.EnvironmentHost heating = environment;
            if (heating != null && transition.to() == ShipLifecycleState.RETIRED) {
                heating.retire(transition.after().ship());
            }
        });
        ships.lifecycle().addLifecycleListener(transition -> {
            dev.voidcraft.bootstrap.collision.ContactEpisodeRuntime episodes = contactEpisodes;
            if (episodes != null && transition.to() == ShipLifecycleState.RETIRED) {
                episodes.book().retire(transition.after().ship(), ships.tick().tick());
            } else if (episodes != null && transition.from() == ShipLifecycleState.DISCOVERED
                    && transition.to() == ShipLifecycleState.ACTIVE) {
                // Issue #664 (B6): a ship that just became active was created, assembled, copied, launched from a bay,
                // built from content or loaded: whatever she overlaps as her body settles is recovery, not impact.
                // RECONCILING -> ACTIVE (a dimension change or transfer) is covered by A2's STALE_INCARNATION and
                // CROSS_DIMENSION grants instead, and by the warp and planet hooks when the hull is let go.
                episodes.book().authorizations().recover(transition.after().ship(),
                        dev.voidcraft.model.collision.ContactAuthorization.Cause.CREATED, ships.tick().tick());
            }
        });
        // ADR-0148 D9: aboard is a seat or a body cell in one of her rooms, decided here and told only to that player.
        hullFieldReplication = new dev.voidcraft.bootstrap.defense.HullFieldReplicationHook(server, ships,
                hullFieldSystem, new dev.voidcraft.application.hullfield.ShipOccupancy(ships.state(),
                        ship -> atmosphere.published(ship)
                                .map(dev.voidcraft.model.atmosphere.CompartmentPublishedView::lookup),
                        handle -> {
                            dev.voidcraft.model.fault.ShipResult<dev.voidcraft.model.space.BlockRegion> extent =
                                    ships.blocks().extentOf(handle);
                            return extent.isAvailable() ? Optional.of(extent.orElseThrow()) : Optional.empty();
                        }));
        dev.voidcraft.bootstrap.defense.HullFieldReplicationHook exteriorRule = hullFieldReplication;
        dev.voidcraft.adapter.fabric.defense.ExteriorVisibility.install((engineId, player) -> ships
                .handleForEngineId(engineId).map(handle -> exteriorRule.hiddenFrom(handle.ship(), player))
                .orElse(false));
        dev.voidcraft.adapter.fabric.defense.BreachFieldAuthority.install((level, pos) -> {
            dev.voidcraft.domain.hullfield.HullFieldSystem fields = hullFields;
            if (fields == null) {
                return dev.voidcraft.adapter.fabric.defense.BreachFieldAuthority.Verdict.UNKNOWN;
            }
            Optional<dev.voidcraft.model.space.ShipBlockSite> site = ships.locator().shipOwningPlacedBlock(
                    dimensionKeyOf(level), new dev.voidcraft.model.space.BlockCell(pos.getX(), pos.getY(), pos.getZ()));
            if (site.isEmpty()) {
                return ships.inShipyard(level, pos)
                        ? dev.voidcraft.adapter.fabric.defense.BreachFieldAuthority.Verdict.UNKNOWN
                        : dev.voidcraft.adapter.fabric.defense.BreachFieldAuthority.Verdict.NOT_ON_SHIP;
            }
            return switch (fields.ownerOf(site.orElseThrow().ship().ship(), site.orElseThrow().cell())) {
                case OWNED -> dev.voidcraft.adapter.fabric.defense.BreachFieldAuthority.Verdict.OWNED;
                case UNOWNED -> dev.voidcraft.adapter.fabric.defense.BreachFieldAuthority.Verdict.UNOWNED_ON_SHIP;
                case UNKNOWN -> dev.voidcraft.adapter.fabric.defense.BreachFieldAuthority.Verdict.UNKNOWN;
            };
        });
        // Issue #161: a committed plan that removed hull is a breach alert on the struck ship.
        damage.addCommitObserver(shipAlertFeed);
        // Issue #29: gas rides on top of that published topology and never touches the mirror. It
        // is a lifecycle listener only — it learns about rooms from the published view and about
        // watts from the allocation solve, so there is nothing else for it to subscribe to.
        // Landed in open air the outside of a door is not vacuum. The gas flow, the door interlock,
        // the airlock cycle and decompression all read it from this one port.
        dev.voidcraft.domain.atmosphere.ExteriorAirPort exteriorAir =
                dev.voidcraft.domain.atmosphere.ExteriorAirPort.byDimension(ships.state());
        CompartmentAtmosphereSystem atmosphereGas = new CompartmentAtmosphereSystem(
                atmosphere,
                registry,
                allocation,
                AtmosphereTuning.defaults(),
                Optional.of(discovery.journal()),
                exteriorAir);
        ships.lifecycle().addLifecycleListener(atmosphereGas);
        allocation.rateLifeSupport(grade -> dev.voidcraft.model.atmosphere.LifeSupportMath.wattsFor(
                atmosphereGas.tuning(), grade));
        AtmosphereTickDriver atmosphereDriver =
                new AtmosphereTickDriver(atmosphere, atmosphereGas, ATMOSPHERE_CELL_BUDGET);
        DecompressionSystem decompression = new DecompressionSystem(
                registry,
                atmosphere,
                atmosphere,
                atmosphereGas,
                allocation,
                ships.state(),
                ships.entityEffects(),
                DecompressionTuning.defaults(),
                exteriorAir);
        ships.lifecycle().addLifecycleListener(decompression);
        // Issue #129: the airlock cycle rides on the same published topology and the same gas
        // system, and drives doors through the door intake the station path already owns rather
        // than through a second one. It is handed the door policy as well as its own, because the
        // rating it equalises to and the rating the door refuses on have to be the same number.
        AirlockSystem airlocks = new AirlockSystem(
                registry,
                atmosphere,
                atmosphereGas,
                allocation,
                decompression,
                decompression,
                AirlockTuning.defaults(),
                DecompressionTuning.defaults().pressureInterlockThresholdPascals(),
                exteriorAir);
        ships.lifecycle().addLifecycleListener(airlocks);
        // Issue #279, ADR-0049 D8: doors for people. A walk-up and a hand on a door both reach the door
        // intake above, with the interlock in front of it; this only says who is standing where.
        dev.voidcraft.domain.atmosphere.CrewDoorSystem crewDoorSystem =
                new dev.voidcraft.domain.atmosphere.CrewDoorSystem(registry, decompression);
        registry.addListener(crewDoorSystem);
        ships.lifecycle().addLifecycleListener(crewDoorSystem);
        dev.voidcraft.bootstrap.atmosphere.CrewDoorHook doorHook =
                new dev.voidcraft.bootstrap.atmosphere.CrewDoorHook(ships, crewDoorSystem);
        crewDoors = doorHook;
        dev.voidcraft.adapter.fabric.atmosphere.AtmosphereDoorBlock.installUseHandler(doorHook::queueUse);
        // ADR-0068: a block a fire burns through is owed a rebuild like a block a hit destroyed. The
        // repair system is built below, so the burn observer reaches it through this holder.
        java.util.concurrent.atomic.AtomicReference<RepairSystem> burnRepairs =
                new java.util.concurrent.atomic.AtomicReference<>();
        HazardSystem hazards = new HazardSystem(
                HazardTuning.defaults(),
                new CompartmentHazardEnvironment(atmosphere, atmosphereGas),
                new ShipBlockHazardSpreadPort(ships.blocks(), HazardFuelCatalog.defaults()),
                Optional.of(registry),
                Optional.of(new ShipBlockHazardBlockDamagePort(
                        ships.blocks(), HazardFuelCatalog.defaults(), damage::nextBlockPlanId,
                        Optional.of((ship, burned) -> {
                            RepairSystem owed = burnRepairs.get();
                            if (owed != null) {
                                owed.reportDestroyedBlocks(ship, burned, "hazard:fire", ships.tick());
                            }
                        }))));
        ships.lifecycle().addLifecycleListener(hazards);
        damage.addCommitObserver(hazards);
        registry.addListener(hazards);
        EmergencyCableSystem emergencyCables = new EmergencyCableSystem(
                EmergencyCableTuning.defaults(), ships.blocks(), damage::nextBlockPlanId);
        ships.lifecycle().addLifecycleListener(emergencyCables);
        RepairLocationGateway repairLocations = new RepairLocationGateway(
                ships.locator(), ships.proximity(), ships.state());
        FabricRepairAccess repairAccess = new FabricRepairAccess(server, repairLocations);
        FabricRepairInventory repairInventory = new FabricRepairInventory(server);
        damage.addCommitObserver(new ReactorCoolingDamageObserver(registry, reactors));
        // Developer scenarios' scripted crew have no body to hold a tool or stand in reach, so
        // their repairs are admitted by this roster and every other actor is forwarded to the
        // player port unchanged. It stays empty unless a scenario enlists someone, which only
        // happens behind -Dvoidcraft.devCommands=true; see ScenarioCrewRoster and ADR-0058.
        ScenarioCrewRoster scenarioCrew = new ScenarioCrewRoster();
        // Repair drone spec sections 10-13: drones act through the same RepairSystem as the crew. They are built
        // first because the repair system's access and inventory chains hold their roster; the system reaches
        // back through a late-bound board.
        RepairSystem[] lateRepairs = new RepairSystem[1];
        // Same-ship cargo: the containers inside the asking ship's own shipyard extent, cached and bounded.
        dev.voidcraft.adapter.fabric.drone.FabricShipCargo droneCargo =
                new dev.voidcraft.adapter.fabric.drone.FabricShipCargo(server, ship -> ships.locator().activeShips()
                        .stream().filter(handle -> handle.ship().equals(ship)).findFirst()
                        .flatMap(handle -> ships.state().frameOf(handle).value()
                                .flatMap(frame -> ships.blocks().extentOf(handle).value()
                                        .map(extent -> new dev.voidcraft.adapter.fabric.drone.FabricShipCargo.Site(
                                                frame.dimension(), extent)))));
        dev.voidcraft.domain.drone.RecentHostility droneThreat = new dev.voidcraft.domain.drone.RecentHostility(
                ship -> shieldPower.lastImpact(ship).map(dev.voidcraft.domain.shield.ShieldImpactEvent::tick));
        var bayPower = new dev.voidcraft.domain.drone.DroneBayPower(allocation);
        var physicalBays = new dev.voidcraft.bootstrap.drone.PhysicalDroneBays(server, ships, registry,
                atmosphere, atmosphereGas, exteriorAir, decompression, bayPower);
        droneBayPower = bayPower;
        droneBayMachinery = physicalBays;
        decompression.setMechanicalInterlock(physicalBays::permitsCrewAccess);
        // Navigation reads collision shapes independently of the exterior classification used by hull effects.
        var droneWorld = new dev.voidcraft.bootstrap.drone.DroneWorldGeometry(server, ships.directory(),
                ships.state(), ships.locator(), ships.blocks(), key -> ships.engineIdFor(key).orElse(-1L));
        var droneAirspace = new dev.voidcraft.domain.drone.ShipDroneAirspace(ships.directory(), ships.blocks(),
                droneWorld);
        ships.blocks().addStructureListener(droneAirspace);
        damage.addCommitObserver(droneAirspace);
        atmosphereDoorProjection.onCollisionChanged(droneAirspace::collisionChanged);
        dev.voidcraft.domain.drone.RepairDroneSystem drones = new dev.voidcraft.domain.drone.RepairDroneSystem(
                dev.voidcraft.domain.drone.RepairDroneTuning.defaults(),
                dev.voidcraft.domain.drone.DroneRepairBoard.late(() -> lateRepairs[0]),
                new dev.voidcraft.domain.drone.DroneTaskTiers(
                        key -> registry.get(key).value().map(record -> record.typeId())),
                new dev.voidcraft.domain.drone.DroneNavigator(droneAirspace),
                bayPower,
                new dev.voidcraft.domain.drone.ShipCargoPort() {
                    @Override
                    public List<RepairMaterial> observedCargo(ShipKey ship) {
                        return droneCargo.observedCargo(ship);
                    }

                    @Override
                    public int withdraw(dev.voidcraft.model.ship.ShipKey ship,
                            dev.voidcraft.model.block.BlockTypeId type, int max) {
                        return droneCargo.withdraw(ship, type, max);
                    }

                    @Override
                    public int deposit(dev.voidcraft.model.ship.ShipKey ship,
                            dev.voidcraft.model.block.BlockTypeId type, int count) {
                        return droneCargo.deposit(ship, type, count);
                    }
                },
                droneThreat,
                physicalBays,
                new dev.voidcraft.domain.drone.DroneFleetBattleLock(matchSides));
        drones.watchBayFeeds(registry, ships.blocks());
        matchSides.addListener(drones);
        ships.lifecycle().addLifecycleListener(drones);
        ships.lifecycle().addLifecycleListener(transition -> {
            if (transition.to() == dev.voidcraft.model.ship.ShipLifecycleState.RETIRED) {
                bayPower.forget(transition.after().ship());
                physicalBays.forget(transition.after().ship());
                droneCargo.forget(transition.after().ship());
                droneThreat.forget(transition.after().ship());
            }
        });
        damage.addCommitObserver(drones);
        damage.addCommitObserver(droneThreat);
        // A drone's own ship rule: in a match no drone is crew, so it is refused (the Fleet Battle lock again);
        // outside one the ship's own drones may repair her, never another ship (DroneActorRoster checks that).
        dev.voidcraft.domain.repair.RepairAccessPort droneShipRule = dev.voidcraft.bootstrap.match.MatchRepairAccess
                .of(matchSides, (action, task) -> Optional.empty(), (action, task) -> Optional.empty());
        RepairSystem repairs = new RepairSystem(
                RepairTuning.defaults(),
                ships.blocks(),
                registry,
                // Issue #316: a match ship's own crew repair her by crew membership, not operator level; everyone else
                // is refused on her, and every other ship is judged by the operator rule as before (ADR-0143 D5).
                new dev.voidcraft.domain.drone.DroneActorRoster(drones).accessBefore(droneShipRule,
                scenarioCrew.accessBefore(dev.voidcraft.bootstrap.match.MatchRepairAccess.of(matchSides,
                        repairAccess::validateCrew, (action, task) -> {
                            dev.voidcraft.bootstrap.ownership.SurvivalOwnershipHost host = survivalOwnership;
                            if (host != null) {
                                dev.voidcraft.domain.ownership.AccessAnswer.Kind kind =
                                        host.repairKind(action.actor(), task.ship().ship());
                                if (kind == dev.voidcraft.domain.ownership.AccessAnswer.Kind.DENY) {
                                    return Optional.of(
                                            dev.voidcraft.model.repair.RepairFaultCode.ACTOR_UNAUTHORIZED);
                                }
                                if (kind == dev.voidcraft.domain.ownership.AccessAnswer.Kind.ALLOW) {
                                    return repairAccess.validateCrew(action, task);
                                }
                            }
                            return repairAccess.validate(action, task);
                        }))),
                new dev.voidcraft.domain.drone.DroneRepairInventory(drones).inventoryBefore(
                        scenarioCrew.inventoryBefore(inventoryPort(repairInventory))),
                Optional.of(new RepairHazardPort() {
                    @Override
                    public boolean activeAt(dev.voidcraft.model.ship.ShipKey ship,
                            dev.voidcraft.model.space.BlockCell cell) {
                        return hazards.activeAt(ship, cell);
                    }

                    @Override
                    public boolean suppress(dev.voidcraft.model.ship.ShipKey ship,
                            dev.voidcraft.model.space.BlockCell cell) {
                        return hazards.suppress(ship, cell);
                    }
                }),
                Optional.of(emergencyCables),
                Optional.of(new RepairCoolantPort() {
                    @Override
                    public boolean needsRepair(
                            dev.voidcraft.model.ship.ShipHandle ship,
                            dev.voidcraft.model.component.ComponentKey component) {
                        return reactors.coolingDamaged(ship, component);
                    }

                    @Override
                    public boolean repair(
                            dev.voidcraft.model.ship.ShipHandle ship,
                            dev.voidcraft.model.component.ComponentKey component,
                            dev.voidcraft.model.time.TickStamp tick) {
                        return reactors.repairCooling(ship, component).isAvailable();
                    }
                }),
                damage::nextBlockPlanId);
        lateRepairs[0] = repairs;
        repairDrones = drones;
        survivalDroneBays = new dev.voidcraft.bootstrap.drone.SurvivalDroneBays(ships.locator(), ships.blocks(),
                registry, drones, matchSides, () -> survivalOwnership);
        drones.protectDirectHits(protection.policy(), (ship, player) ->
                exteriorRule.aboard(player).filter(ship::equals).isPresent() || survivalOwnership == null
                        || survivalOwnership.book().role(ship, player).isPresent());
        droneProjection = new dev.voidcraft.bootstrap.presentation.RepairDroneProjection(exteriorRule::hiddenFrom);
        dev.voidcraft.adapter.fabric.drone.DroneConsoleNetwork.install(ship -> drones.consoleReport(ship)
                .map(report -> report.withObservedCargo(droneCargo.observedCargo(ship))));
        RepairTickDriver repairDriver = new RepairTickDriver(repairs, Optional.of(drones));
        RepairActionGateway repairActions = new RepairActionGateway(repairs, repairLocations);
        FabricRepairGateway repairGateway = new FabricRepairGateway(server, repairActions);
        RepairInteractionBridge.install(repairGateway);
        dev.voidcraft.adapter.fabric.repair.AdventureRepairUse.register();
        damage.addCommitObserver(repairs);
        ships.lifecycle().addLifecycleListener(repairs);
        // ADR-0068: every committed component change and every rebuilt cell, not only a damage
        // plan, decides what work is owed; both are noted here and settled at the next P3.
        registry.addCommitListener(repairs);
        ships.blocks().addStructureListener(repairs);
        burnRepairs.set(repairs);
        // ADR-0038, ADR-0148: a cell a field owns, or whose lost block is still owed, is a hole whatever is in it.
        discovery.useVacantCells((ship, cell) -> hullFieldSystem.ownsHole(ship, cell)
                || repairs.owesRebuild(ship, cell));
        // ADR-0038: a component block put back by hand in the hole of a lost one is a new component.
        discovery.useLostCells(repairs::lostBlockAt);
        // No automation principal is registered until trusted server automation state exists.
        ServerAutomationActors automationActors = new ServerAutomationActors(ships.directory());
        ships.lifecycle().addLifecycleListener(automationActors);
        WeaponSystem weapons = new WeaponSystem(
                registry, allocation, damage, ships.state(), ships.blocks(), ships.locator(),
                Optional.of(new WeaponFireBroadcastHook(server, ships)), automationActors, shields.fieldLookup());
        // ADR-0151 / design §10.2 step 6: the Nullstar terrain wave must see the ships it reaches. Their blocks live
        // in their shipyards, so the world cells they cover read as air; the occupancy lookup samples each ship's own
        // blocks through the Ship API instead. Without it the wave crossed every hull as vacuum.
        dev.voidcraft.application.weapon.NullstarShipOccupancy nullstarOccupancy =
                new dev.voidcraft.application.weapon.NullstarShipOccupancy(
                        ships.directory(), ships.state(), ships.blocks(), server::getTickCount);
        FabricWorldBlockImpact worldBlockImpact = new FabricWorldBlockImpact(
                server, (level, pos, player) -> true, nullstarOccupancy::occupying);
        weapons.useWorldBlocks(worldBlockImpact);
        weapons.useDistribution(helm);
        // ADR-0148: a cloaked or settling ship cannot fire, and a camouflaged one gives herself away by firing.
        weapons.useFireGate(hullFieldSystem);
        // ADR-0149: living bodies on an energy weapon's line take their share of it, in path order, outside a hull
        // (the shot's own sweep) and inside one it breaks into (the damage walk). One adapter for both, one harm rule:
        // vanilla PvP and teams, then a Fleet Battle's sides.
        dev.voidcraft.adapter.fabric.personal.StunController stuns =
                new dev.voidcraft.adapter.fabric.personal.StunController(
                        dev.voidcraft.adapter.fabric.personal.PersonalCombatRegistrations.STUNNED);
        dev.voidcraft.adapter.fabric.personal.FabricEntityImpact entityImpact =
                new dev.voidcraft.adapter.fabric.personal.FabricEntityImpact(server, stuns,
                        (attacker, attackerPlayer, target) -> {
                            if (!(target instanceof net.minecraft.server.level.ServerPlayer victim)
                                    || attacker.isEmpty()) {
                                return true;
                            }
                            Optional<dev.voidcraft.model.ship.ShipKey> theirs =
                                    matchSides.crewShipOf(ActorKeys.fromUuid(victim.getUUID()));
                            Optional<dev.voidcraft.model.ship.ShipKey> ours = attacker.orElseThrow().sourceShip()
                                    .or(() -> matchSides.crewShipOf(attacker.orElseThrow().actor()));
                            if (theirs.isEmpty() || ours.isEmpty()) {
                                return true;
                            }
                            Optional<?> victimSide = matchSides.sideOf(theirs.orElseThrow());
                            Optional<?> attackerSide = matchSides.sideOf(ours.orElseThrow());
                            return victimSide.isEmpty() || attackerSide.isEmpty()
                                    || !victimSide.equals(attackerSide);
                        });
        weapons.useEntities(entityImpact);
        damage.useEntities(entityImpact);
        dev.voidcraft.domain.weapon.personal.PersonalWeaponSystem personal =
                new dev.voidcraft.domain.weapon.personal.PersonalWeaponSystem(damage, ships.state(), ships.blocks(),
                        ships.locator(), shields.fieldLookup());
        personal.observeAx(report ->
                dev.voidcraft.adapter.fabric.personal.PersonalWeaponServer.reportAx(server, report),
                dev.voidcraft.adapter.fabric.personal.PersonalWeaponServer::axStride);
        personal.useWorldBlocks(worldBlockImpact);
        personal.useEntities(entityImpact);
        personal.addObserver(outcome ->
                dev.voidcraft.adapter.fabric.personal.PersonalWeaponServer.broadcast(server, outcome));
        personalWeapons = personal;
        dev.voidcraft.domain.weapon.personal.ArmoryChargingSystem armory =
                new dev.voidcraft.domain.weapon.personal.ArmoryChargingSystem(registry, allocation, ships.state());
        armory.useRacks(new dev.voidcraft.adapter.fabric.personal.FabricArmoryRacks(server));
        armoryCharging = armory;
        // ADR-0152: every ship's transporter installations: binding, idle demand, served state and heat, and the look
        // the server writes onto their blocks from it.
        dev.voidcraft.bootstrap.presentation.TransporterConditionProjection transporterLooksProjection =
                new dev.voidcraft.bootstrap.presentation.TransporterConditionProjection(server, ships);
        dev.voidcraft.domain.transporter.TransporterSystem transporterSystem =
                new dev.voidcraft.domain.transporter.TransporterSystem(registry,
                        dev.voidcraft.domain.transporter.TransporterSystem.PowerPort.ofAllocation(allocation));
        // ADR-0152 Amendment 3 / ADR-0153: transport operations, journalled off the server thread. A journal that
        // cannot be opened leaves the machinery powered and inspectable but every transport refused.
        dev.voidcraft.persistence.transporter.FileTransportJournal journal = null;
        try {
            journal = dev.voidcraft.persistence.transporter.FileTransportJournal.open(
                    server.getWorldPath(LevelResource.ROOT).resolve("voidcraft").resolve("transporter")
                            .resolve("journal"), ships.tick().tick());
            for (String line : journal.recoveryLines()) {
                LOGGER.info("Transport journal: {}", line);
            }
        } catch (java.io.IOException failure) {
            LOGGER.error("The transport journal could not be opened; no transport will commit this run", failure);
        }
        transportJournal = journal;
        dev.voidcraft.persistence.transporter.FileTransportJournal openJournal = journal;
        dev.voidcraft.domain.transporter.TransportJournalPort journalPort = openJournal != null ? openJournal
                : new dev.voidcraft.domain.transporter.TransportJournalPort() {
                    @Override
                    public void append(dev.voidcraft.model.transporter.TransportJournalEntry entry) {
                    }

                    @Override
                    public boolean durable(dev.voidcraft.model.transporter.TransportOperationId operation) {
                        return false;
                    }

                    @Override
                    public long serverEpoch() {
                        return 0;
                    }
                };
        dev.voidcraft.adapter.fabric.transporter.FabricTransportActor transportActor =
                new dev.voidcraft.adapter.fabric.transporter.FabricTransportActor(server, (player, ship, feet) -> {
                    dev.voidcraft.bootstrap.gravity.CrewGravityHook gravity = crewGravity;
                    if (gravity != null) {
                        gravity.placed(player, ship, feet);
                    }
                });
        dev.voidcraft.bootstrap.transporter.FabricTransportPassengers transportPassengers =
                new dev.voidcraft.bootstrap.transporter.FabricTransportPassengers(server, ships.state(), player -> {
                    dev.voidcraft.bootstrap.defense.HullFieldReplicationHook occupancy = hullFieldReplication;
                    return occupancy == null ? Optional.empty() : occupancy.aboard(player);
                }, player -> {
                    // Plan section 9.2: a room open to space through a breach, or burning, is an emergency.
                    dev.voidcraft.bootstrap.defense.HullFieldReplicationHook occupancy = hullFieldReplication;
                    if (occupancy == null) {
                        return false;
                    }
                    dev.voidcraft.application.hullfield.ShipOccupancy.Answer answer = occupancy.answer(player);
                    if (answer.aboard().isEmpty() || answer.room().isEmpty()) {
                        return false;
                    }
                    ShipKey ship = answer.aboard().orElseThrow();
                    dev.voidcraft.model.atmosphere.CompartmentId room = answer.room().orElseThrow();
                    Optional<dev.voidcraft.model.atmosphere.CompartmentPublishedView> view = atmosphere.published(ship);
                    if (view.isEmpty()) {
                        return false;
                    }
                    var aggregates = view.get().compartments().get(room);
                    if (aggregates != null && aggregates.breached()) {
                        return true;
                    }
                    return hazards.last(ship).map(seen -> seen.hazards().stream().anyMatch(hazard ->
                            hazard.kind() == dev.voidcraft.model.hazard.HazardKind.FIRE
                                    && view.get().lookup().compartmentAt(hazard.cell()).filter(room::equals)
                                            .isPresent())).orElse(false);
                });
        // ADR-0152 D7 / ADR-0156: who is friendly to whom, the open transport windows, and the beam path rule.
        dev.voidcraft.domain.transporter.TransportAffiliation affiliation =
                new dev.voidcraft.application.transporter.ClaimTransportAffiliation(matchSides,
                        protection::fileClaims, protection.unclaimed());
        survivalOwnership = dev.voidcraft.bootstrap.ownership.SurvivalOwnershipHost.open(server, ships, matchSides,
                server.getWorldPath(LevelResource.ROOT).resolve("voidcraft").resolve("ownership"));
        dev.voidcraft.bootstrap.ownership.SurvivalOwnershipHost ownership = survivalOwnership;
        ships.lifecycle().addLifecycleListener(ownership::onLifecycle);
        // Issue #670 (C3): a ram between two ships of one owner damages both; a stranger's ram does not damage hers.
        protection.useOwners(ship -> ownership.book().ownerOf(ship));
        shipEngine.watchAssemblies(new AssemblyWatch() {
            @Override
            public java.util.Set<Long> engineIds() {
                return ships.knownEngineIds();
            }

            @Override
            public void assembled(java.util.Set<Long> before, java.util.Set<Long> after, java.util.UUID player) {
                ownership.assembled(before, after, player);
            }
        });
        dev.voidcraft.adapter.fabric.ownership.OwnedHullGuard.install(ownership::refusesHull);
        dev.voidcraft.adapter.fabric.ownership.OwnedHullGuard.installCargo(ownership::refusesCargo);
        if (crewDoors != null) {
            crewDoors.useOwnership(ownership::allowsDoor);
        }
        // ADR-0155 D3: which rooms of a ship each side knows: its own crew's visits, deep scans and recon beacons.
        dev.voidcraft.domain.transporter.TransportCrew transportCrew =
                new dev.voidcraft.application.transporter.ClaimTransportCrew(matchSides, protection::fileClaims,
                        protection.unclaimed());
        dev.voidcraft.domain.transporter.InteriorDisclosure disclosure =
                new dev.voidcraft.domain.transporter.InteriorDisclosure(transportCrew, affiliation);
        dev.voidcraft.domain.transporter.TransportWindowLedger windowLedger =
                new dev.voidcraft.domain.transporter.TransportWindowLedger();
        transportWindows = new dev.voidcraft.domain.transporter.TransportWindows(shieldPower, hullFieldSystem,
                ships.directory(), windowLedger);
        dev.voidcraft.domain.transporter.TransportOperations operations =
                new dev.voidcraft.domain.transporter.TransportOperations(transporterSystem,
                        new dev.voidcraft.domain.transporter.TransportOperations.Ports(ships.state(), ships.blocks(),
                                Optional.of(ships.directory()), transportPassengers, transportActor::relocate,
                                journalPort, Optional.of(new dev.voidcraft.domain.transporter.ShieldPathEvaluator(
                                        shields.fieldLookup(), ships.state(), windowLedger, affiliation)),
                                affiliation));
        if (ownership != null) {
            ownership.useTransports(operations);
        }
        // ADR-0152 Amendment 7: where a transport may land besides pads, built only for ships a console looks at.
        dev.voidcraft.domain.transporter.TransportSiteCatalog siteCatalog =
                new dev.voidcraft.domain.transporter.TransportSiteCatalog(atmosphere::published, ships.blocks(),
                        ships.directory(), ship -> transporterSystem.padsOf(ship).stream()
                                .map(pad -> pad.placement().cell()).toList());
        transportSites = siteCatalog;
        // Plan section 7.3, step 4: the rooms the generators named, restored from the transporter's directory.
        dev.voidcraft.domain.transporter.ShipRoomNames roomNames = new dev.voidcraft.domain.transporter.ShipRoomNames();
        dev.voidcraft.persistence.transporter.FileRoomNameStore roomStore =
                new dev.voidcraft.persistence.transporter.FileRoomNameStore(server.getWorldPath(LevelResource.ROOT)
                        .resolve("voidcraft").resolve("transporter"));
        boolean roomsReadable = true;
        try {
            roomNames.restore(roomStore.load());
        } catch (java.io.IOException failure) {
            LOGGER.error("The named rooms could not be read; rooms named this run are not saved", failure);
            roomsReadable = false;
        }
        shipRoomNames = roomNames;
        roomNameStore = roomsReadable ? roomStore : null;
        // The Engineering console's power panel: breakers numbered as the ship computer numbers them.
        dev.voidcraft.bootstrap.power.PowerPanelProjector powerPanel = new dev.voidcraft.bootstrap.power
                .PowerPanelProjector(power, allocation, dev.voidcraft.adapter.fabric.computer.ComputerViews::fixtures,
                        ship -> atmosphere.published(ship)
                                .map(dev.voidcraft.model.atmosphere.CompartmentPublishedView::lookup),
                        roomNames::namesOf);
        dev.voidcraft.adapter.fabric.power.PowerPanelNetwork.install(powerPanel::report);
        roomNamesSaved = roomNames.revision();
        siteCatalog.useNames(roomNames);
        dev.voidcraft.application.transporter.TransportCycleBroadcaster cycles =
                new dev.voidcraft.application.transporter.TransportCycleBroadcaster(ships.directory(), ships.state(),
                        (dimension, anchors, radius, event) -> dev.voidcraft.adapter.fabric.transporter
                                .TransporterNetworking.sendCycle(server, dimension, anchors, radius, event));
        // ADR-0152 Amendment 9: the server's transporter rules, boarding by them, and intruder alerts.
        dev.voidcraft.model.transporter.TransporterRules rules = dev.voidcraft.bootstrap.transporter
                .TransporterRulesFile.load(net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir());
        transporterRules = rules;
        dev.voidcraft.application.transporter.RulesTransportBoarding boardingPolicy =
                new dev.voidcraft.application.transporter.RulesTransportBoarding(() -> rules,
                matchSides, () -> {
                    dev.voidcraft.bootstrap.match.MatchRuntime match = matchRuntime;
                    return match != null && match.state() == dev.voidcraft.bootstrap.match.MatchState.LIVE;
                }, atmosphere::published, disclosure, ship -> {
                    var handle = ships.directory().resolve(ship);
                    return handle.isAvailable() ? Optional.of(handle.orElseThrow()) : Optional.empty();
                });
        // Plan section 11.2, D-12: a reactor room is no_transport to boarders (every generator node is a reactor,
        // ADR-0017 D1).
        boardingPolicy.useReactors(ship -> registry.recordsOf(ship).stream()
                .filter(record -> dev.voidcraft.domain.power.PowerTypes.GENERATOR.equals(record.typeId()))
                .map(record -> record.placement().cell()).toList());
        operations.useBoarding(boardingPolicy);
        // Plan section 7: from LOCKED to the operation's end, a distant destination is held loaded by a bounded,
        // timed chunk ticket at the destination slot (9 chunks an operation, 64 a server).
        transportLoadHold = new dev.voidcraft.bootstrap.transporter.FabricTransportLoadHold(() -> server);
        operations.useLoadHold(transportLoadHold);
        // Plan section 12.3, D-07: a Transporter console asks for a window, the blocking ship's Tactical (or her
        // policy, on by default outside a match) opens it, bound to that transport.
        transportWindowRequests = new dev.voidcraft.domain.transporter.TransportWindowRequests(operations,
                dev.voidcraft.domain.transporter.TransportWindowRequests.WindowOpener.of(transportWindows),
                ships.directory(), affiliation, () -> {
                    dev.voidcraft.bootstrap.match.MatchRuntime match = matchRuntime;
                    return match != null && match.state() == dev.voidcraft.bootstrap.match.MatchState.LIVE;
                });
        // Plan section 15.1: the cues the server plays from its own outcomes, to those aboard.
        dev.voidcraft.bootstrap.transporter.TransporterCuesServer transporterCues =
                new dev.voidcraft.bootstrap.transporter.TransporterCuesServer(server, player -> {
                    dev.voidcraft.bootstrap.defense.HullFieldReplicationHook occupancy = hullFieldReplication;
                    return occupancy == null ? dev.voidcraft.application.hullfield.ShipOccupancy.Answer.NOWHERE
                            : occupancy.answer(player);
                });
        operations.useEmergencyCue(transporterCues::emergency);
        dev.voidcraft.domain.transporter.TransportIntruderAlerts intruderAlerts =
                new dev.voidcraft.domain.transporter.TransportIntruderAlerts(shipAlerts, affiliation, (ship, at) ->
                        // Plan section 11.5: her security sensing is a working inhibitor in the room, or a working
                        // sensor array of her own (her own interior is always known to her crew).
                        transporterSystem.inhibitors().coveringInhibitor(ship, at, false).isPresent()
                                || registry.byCapability(ship, dev.voidcraft.domain.sensor.SensorTypes.SENSOR_ARRAY)
                                        .stream().anyMatch(dev.voidcraft.domain.transporter.TransporterInstallations
                                                ::inService));
        intruderAlerts.onIntrusion(transporterCues::intruded);
        operations.useCycleListener(dev.voidcraft.domain.transporter.TransportCycleListener.both(cycles,
                intruderAlerts));
        // Plan section 5.8: an inhibitor protects rooms of the published topology, and its crew hear when it fails.
        transporterSystem.inhibitors().useTopology(atmosphere::published);
        inhibitorFieldNotices = new dev.voidcraft.bootstrap.transporter.InhibitorFieldNotices(server, player -> {
            dev.voidcraft.bootstrap.defense.HullFieldReplicationHook occupancy = hullFieldReplication;
            return occupancy == null ? dev.voidcraft.application.hullfield.ShipOccupancy.Answer.NOWHERE
                    : occupancy.answer(player);
        }, transporterSystem.inhibitors());
        transporterSystem.inhibitors().onOffline((ship, inhibitor) -> shipAlerts.raise(ship,
                dev.voidcraft.model.alert.ShipAlertKind.TRANSPORT_INHIBITOR_OFFLINE,
                Optional.of(dev.voidcraft.model.alert.ShipAlertSubject.component(inhibitor)),
                dev.voidcraft.model.bridge.AlertLevel.WARNING,
                BridgeStationBridge.simulationTick(server.getTickCount())));
        transportCycles = cycles;
        dev.voidcraft.bootstrap.transporter.TransporterConsoleSource consoleSource =
                new dev.voidcraft.bootstrap.transporter.TransporterConsoleSource(ships.directory(), operations,
                        transportPassengers,
                        new dev.voidcraft.bootstrap.transporter.TransporterConsoleSource.Projection(
                                ships.state(), ships::engineIdFor, player -> {
                                    // ADR-0148's occupancy: who the server counts aboard which ship.
                                    dev.voidcraft.bootstrap.defense.HullFieldReplicationHook occupancy =
                                            hullFieldReplication;
                                    return occupancy == null ? Optional.empty() : occupancy.aboard(player);
                                }, new dev.voidcraft.application.transporter.TransportProjectionAudience(
                                        affiliation), siteCatalog, player -> Optional.ofNullable(
                                                server.getPlayerList().getPlayer(player))
                                                .map(found -> found.getGameProfile().getName())));
        transporterConsoleSource = consoleSource;
        // ADR-0152 Amendment 24: the console offers only the ships its crew's sensors hold, as Tactical shows them.
        consoleSource.usePicture(new dev.voidcraft.bootstrap.transporter.CrewSensorPicture(knowledge));
        consoleSource.useClock(() -> BridgeStationBridge.simulationTick(server.getTickCount()).tick());
        consoleSource.useWindows(transportWindowRequests, windowLedger);
        dev.voidcraft.adapter.fabric.transporter.TransporterConsoles.install(consoleSource);
        dev.voidcraft.bootstrap.transporter.TransportFaultPause.install(operations, serverConfig.devCommands());
        // ADR-0152 Amendment 8: communicators, their pairings on disk, and who may be beamed home with what consent.
        java.nio.file.Path communicatorDirectory = server.getWorldPath(LevelResource.ROOT).resolve("voidcraft")
                .resolve("transporter");
        dev.voidcraft.persistence.transporter.FileCommunicatorStore communicatorStore =
                new dev.voidcraft.persistence.transporter.FileCommunicatorStore(communicatorDirectory);
        dev.voidcraft.domain.transporter.CommunicatorRegistry communicators =
                new dev.voidcraft.domain.transporter.CommunicatorRegistry();
        byte[] communicatorSecret;
        boolean communicatorsReadable = true;
        try {
            communicators.restore(communicatorStore.load());
            communicatorSecret = communicatorStore.secret();
        } catch (java.io.IOException failure) {
            // Not saved this run either, so the file that could not be read is never overwritten.
            LOGGER.error("The communicator registry could not be read; communicators work this run only", failure);
            communicatorSecret = new byte[dev.voidcraft.domain.transporter.CommunicatorSeal.SECRET_BYTES];
            new java.security.SecureRandom().nextBytes(communicatorSecret);
            communicatorsReadable = false;
        }
        dev.voidcraft.domain.transporter.TransportRecallService recallService =
                new dev.voidcraft.domain.transporter.TransportRecallService(communicators,
                        new dev.voidcraft.domain.transporter.CommunicatorSeal(communicatorSecret), operations,
                        ships.directory(), transportPassengers,
                        prompt -> dev.voidcraft.bootstrap.transporter.TransporterCommunicatorSource.prompt(server,
                                prompt)).useCrew(transportCrew)
                        .usePairing(new dev.voidcraft.application.ownership.OwnedTransportCrew(ownership.book(),
                                dev.voidcraft.domain.ownership.ShipPermission.PAIR_COMMUNICATOR, transportCrew,
                                key -> ships.engineIdFor(new dev.voidcraft.model.ship.ShipKey(key)).orElse(-1L),
                                matchSides::owns))
                        .useRecall(new dev.voidcraft.application.ownership.OwnedTransportCrew(ownership.book(),
                                dev.voidcraft.domain.ownership.ShipPermission.RECALL, transportCrew,
                                key -> ships.engineIdFor(new dev.voidcraft.model.ship.ShipKey(key)).orElse(-1L),
                                matchSides::owns))
                        .useCells(new dev.voidcraft.bootstrap.transporter.FabricCommunicatorCells(server));
        dev.voidcraft.bootstrap.transporter.TransporterCommunicatorSource communicatorSource =
                new dev.voidcraft.bootstrap.transporter.TransporterCommunicatorSource(communicators, recallService,
                        ships.locator(), ships::shipCarrying, ships::inShipyard, site -> {
                            dev.voidcraft.model.fault.ShipResult<dev.voidcraft.model.space.ShipFrame> frame =
                                    ships.state().frameOf(site.ship());
                            return frame.isAvailable()
                                    ? Optional.of(frame.orElseThrow().toWorld(site.cell().centreInModel()))
                                    : Optional.empty();
                        }, () -> ships.tick().tick());
        // Plan section 9.4: the communicator overlay's status line, computed as the CREW SIGNALS tab's row is.
        communicatorSource.useLimits(operations.requestLimits());
        communicatorSource.useStatus((communicator, charges) -> consoleSource.communicatorStatus(communicator, charges,
                ships.tick().tick()));
        dev.voidcraft.adapter.fabric.transporter.TransporterCommunicators.install(communicatorSource);
        transportRecalls = recallService;
        dev.voidcraft.bootstrap.transporter.TransporterLumenStatus.install(
                new dev.voidcraft.bootstrap.transporter.TransporterLumenStatus(operations, communicators,
                        recallService, () -> ships.tick().tick()));
        communicatorRegistry = communicators;
        if (survivalOwnership != null) {
            survivalOwnership.useCommunicators(communicators);
        }
        this.communicatorStore = communicatorsReadable ? communicatorStore : null;
        ships.lifecycle().addLifecycleListener(transition -> {
            if (transition.to() == ShipLifecycleState.RETIRED) {
                operations.forget(transition.after().ship(), ships.tick().tick());
                siteCatalog.forget(transition.after().ship());
                boardingPolicy.forget(transition.after().ship());
                roomNames.forget(transition.after().ship());
                disclosure.forget(transition.after().ship());
                dev.voidcraft.domain.transporter.BrigFields retiringCages = brigFields;
                if (retiringCages != null) {
                    retiringCages.forget(transition.after().ship());
                }
                dev.voidcraft.domain.transporter.CaptainAuthorizations retiringGrants = captainAuthorizations;
                if (retiringGrants != null) {
                    retiringGrants.forget(transition.after().ship());
                }
                dev.voidcraft.domain.transporter.PersonnelSensing retiring = personnelSensing;
                if (retiring != null) {
                    retiring.forget(transition.after().ship());
                }
                recallService.shipRetired(transition.after().ship());
                windowLedger.forget(transition.after().ship());
                transporterLooksProjection.forget(transition.after().ship());
            }
        });
        transportOperations = operations;
        transporters = transporterSystem;
        transporterLooks = transporterLooksProjection;
        dev.voidcraft.adapter.fabric.personal.AegisServer.install(player ->
                matchSides.crewShipOf(ActorKeys.fromUuid(player.getUUID())).isEmpty()
                        && (matchRuntime == null || !matchRuntime.hasParticipant(player.getUUID())), player -> {
            var gravity = crewGravity;
            if (gravity == null) return Optional.empty();
            return gravity.holding(player.getUUID()).flatMap(engine ->
                    gravity.heldFeet(player, engine).flatMap(feet -> ships.shipKeyForEngine(engine)
                            .flatMap(key -> ships.directory().resolve(key).value())
                            .flatMap(handle -> ships.state().frameOf(handle).value())
                            .map(frame -> dev.voidcraft.adapter.fabric.personal.ProjectorFrame.aboard(
                                    player, frame, feet))));
        });
        dev.voidcraft.adapter.fabric.personal.PersonalWeaponServer.install(personal::submit,
                dev.voidcraft.adapter.fabric.personal.PersonalCombatRegistrations::stunned,
                (viewer, shooter) -> {
                    dev.voidcraft.bootstrap.defense.HullFieldReplicationHook defense = hullFieldReplication;
                    if (defense == null) {
                        return true;
                    }
                    // ADR-0148/0149: a shot fired aboard a hidden ship is hidden with her.
                    return defense.aboard(shooter.getUUID())
                            .map(ship -> !defense.hiddenFrom(ship, viewer.getUUID())).orElse(true);
                });
        dev.voidcraft.adapter.fabric.personal.PersonalCombatRegistrations.installReach((player, rack) -> {
            if (rack.isRemoved() || !(rack.getLevel() instanceof ServerLevel rackLevel)
                    || rackLevel.getBlockEntity(rack.getBlockPos()) != rack) {
                return false;
            }
            net.minecraft.core.BlockPos pos = rack.getBlockPos();
            dev.voidcraft.model.space.WorldPoint at = new dev.voidcraft.model.space.WorldPoint(
                    pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
            Optional<dev.voidcraft.model.space.ShipBlockSite> site = ships.locator().shipOwningPlacedBlock(
                    dimensionKeyOf(rackLevel), new dev.voidcraft.model.space.BlockCell(
                            pos.getX(), pos.getY(), pos.getZ()));
            if (site.isPresent()) {
                var frame = ships.state().frameOf(site.orElseThrow().ship());
                if (!frame.isAvailable()) {
                    return false;
                }
                at = frame.orElseThrow().toWorld(site.orElseThrow().cell().centreInModel());
            }
            return player.distanceToSqr(at.x(), at.y(), at.z()) <= 64.0;
        });
        // ADR-0072: tractor beams. Their spring is composed into the one actuator frame propulsion
        // already publishes, through the ledger, so no second publisher races the physics slot and no
        // Valkyrien Skies call is added. The line of fire asks the same sweeps a beam weapon's shot does
        // and the same shield fields; the protection question is the configured damage policy, with
        // non-damaging interactions allowed when that policy is unconfigured.
        TractorSystem tractors = new TractorSystem(registry, TractorPowerPort.ofAllocation(allocation));
        // Tractor v2 seam: a cold emitter's 5% standby is the allocation's continuous load, gated by the tractor
        // system (switched off, tripped, browned out).
        allocation.useTractorStandby(tractors::standsBy);
        // Tractor v2's auto catch takes only a crew's own ships (owner's question 5, ADR-0160's records).
        tractors.useCatchConsent(dev.voidcraft.domain.tractor.TractorCatchConsent.ofOwners(
                ship -> ownership.book().ownerOf(ship), (ship, player) -> ownership.book().role(ship, player)
                        .isPresent()));
        // Issue #670 (C3): a held ship's contacts belong to her tug.
        protection.useTugs(tractors::tugsOf);
        tractors.useLineOfFire(new TractorLineOfFire(ships.blocks(), ships.locator(), ships.state(),
                shields.fieldLookup()));
        tractors.useProtection(TractorProtectionPolicies.nonDamaging(protection.policy()));
        tractors.useJournal(discovery.journal());
        // ADR-0148: a polarized target hull takes a share of every beam's force off.
        tractors.useResistance(hullFieldSystem);
        // The warp drive swings her onto her lane through the same frame; only one of them ever acts on a charging
        // ship, since a tractor's hold refuses a warp, but a tow that just caught her adds to it rather than replacing
        // it.
        dev.voidcraft.domain.propulsion.ExternalWrenchSource tows = tractors.ledger();
        propulsion.useExternalWrenches((ship, tick) -> {
            Optional<dev.voidcraft.domain.propulsion.ExternalWrenchSource.ExternalWrench> tow =
                    tows.externalWrench(ship, tick).filter(w -> w.freshFor(ship, tick));
            dev.voidcraft.bootstrap.warp.WarpRuntime swinging = warp;
            Optional<dev.voidcraft.domain.propulsion.ExternalWrenchSource.ExternalWrench> swing = swinging == null
                    ? Optional.empty() : swinging.swingForce(ship).filter(w -> w.freshFor(ship, tick));
            if (tow.isEmpty() || swing.isEmpty()) {
                return tow.or(() -> swing);
            }
            return Optional.of(new dev.voidcraft.domain.propulsion.ExternalWrenchSource.ExternalWrench(ship, tick,
                    tow.get().wrench().plus(swing.get().wrench())));
        });
        // Issue #672 (C5): a kinetic shield's one-time impulse rides the same frame, applied on its first step only.
        // The master plan's section 9: a guest flying in a warp bubble is pushed out of another hull the same way.
        propulsion.useExternalImpulses((ship, tick) -> {
            dev.voidcraft.domain.collision.KineticShieldBarrier barrier = kineticShields;
            Optional<dev.voidcraft.domain.propulsion.ExternalWrenchSource.ExternalWrench> shield = barrier == null
                    ? Optional.empty() : barrier.externalWrench(ship, tick);
            dev.voidcraft.bootstrap.warp.WarpRuntime flying = warp;
            Optional<dev.voidcraft.domain.propulsion.ExternalWrenchSource.ExternalWrench> keep = flying == null
                    ? Optional.empty() : flying.keepOutImpulse(ship, tick);
            if (shield.isEmpty() || keep.isEmpty()) {
                return shield.or(() -> keep);
            }
            return Optional.of(new dev.voidcraft.domain.propulsion.ExternalWrenchSource.ExternalWrench(ship, tick,
                    shield.get().wrench().plus(keep.get().wrench())));
        });
        registry.addListener(tractors);
        ships.lifecycle().addLifecycleListener(tractors);
        damage.addCommitObserver(tractors);
        // ADR-0072 D10: a beam that breaks on a fault is TRACTOR_LOST on its source; the target's
        // TRACTOR_HELD is a condition, read below by the one ship condition.
        tractors.addLinkHook(shipAlertFeed);
        // Issue #664 (B6): a tractor in DOCK pulls one ship against another on purpose; TOW and the rest do not.
        tractors.addLinkHook(dev.voidcraft.bootstrap.collision.SoftContactGrants::onTractorEvent);
        // Issue #26 composes launchers, world-space projectiles, and point defense as three more
        // consumers of the same registry/allocation/damage collaborators WeaponSystem already uses;
        // see the constructors of LauncherSystem (Task 8), ProjectileSystem (Task 9), and
        // PointDefenseSystem (Task 11) for why each needs exactly these dependencies and no others.
        // Issue #35 composes the sensor subsystem here, immediately before the guided-weapon
        // systems, because the lock-quality provider below is the seam it replaces: guidance now
        // steers by what the crew has earned rather than by how far away the target is.
        ShieldSnapshotSource shieldSnapshots = ShieldSnapshotSource.of(shields);
        DiscoveredSubsystems discoveredSubsystems =
                new DiscoveredSubsystems(SensorSweepBudget.DEFAULT.analysedTargetsPerObserver());
        SpoofOverlay spoofOverlay = new SpoofOverlay();
        ComponentTruthContributor componentTruth =
                new ComponentTruthContributor(registry, SubsystemCatalog.builtIn(), power);
        // ADR-0068: the one ship condition every surface shows. Its per-family component tallies are
        // kept by registry commit events rather than by walking a ship's components.
        ComponentConditionLedger conditionLedger = new ComponentConditionLedger(registry);
        registry.addCommitListener(conditionLedger);
        ships.lifecycle().addLifecycleListener(conditionLedger);
        // Issue #312 (ADR-0121): whether each ship is still in the fight, derived from what changed. Built
        // before the sensor sweep, because a classification scan discloses the one bit of it an enemy may
        // learn; the match runtime (#313) listens to its changes.
        ShipCombatStatusSystem combatStatus = new ShipCombatStatusSystem(new ShipCombatStatusSystem.Sources(
                registry,
                conditionLedger,
                allocation::last,
                allocation::networkAt,
                ship -> ships.directory().resolve(ship).isAvailable()
                        ? ships.blocks().occupiedBlockCountOf(ships.directory().resolve(ship).orElseThrow())
                        : java.util.OptionalInt.empty(),
                (ship, node) -> power.published(ship).flatMap(published -> published.networkOf(node))));
        registry.addCommitListener(combatStatus);
        ships.lifecycle().addLifecycleListener(combatStatus);
        ships.blocks().addStructureListener(combatStatus);
        damage.addOutcomeObserver(combatStatus);
        damage.addCommitObserver(combatStatus);
        SensorSuiteIndex sensorSuites =
                new SensorSuiteIndex(registry, SensorPowerPort.ofAllocation(allocation));
        // One view, three readers: the sweep, the electronic-warfare solve, and the decoy
        // merge. It holds no per-tick state, and three separately constructed copies of one
        // thing is three places to forget when one of its sources changes.
        // ADR-0148: a polarized hull is louder, and so is a ship that just fired.
        ShipEmissionSource emissions = new ShipEmissionSource(registry, shieldSnapshots);
        emissions.useStealthSignature(hullFieldSystem);
        // ADR-0186: a forming warp field is louder the fuller it is. The drive is built later, so it is read through
        // the field it is published in; before it is, no field forms.
        emissions.useWarpSignature(ship -> {
            dev.voidcraft.bootstrap.warp.WarpRuntime drive = warp;
            return drive == null ? 0 : drive.fieldPermille(ship);
        });
        // Plan 8.4 (ADR-0184 D7): no sensor reads into or out of the warp corridor, except between ships in one bubble
        // (ADR-0187: bubble mates sense and fight each other; the master plan's rule).
        SensorWorldView sensorWorld = new dev.voidcraft.domain.sensor.BlindSensorWorldView(
                new ShipDirectorySensorWorldView(
                        ships.directory(),
                        ships.state(),
                        emissions,
                        HullExtentSource.ofShields(shieldSnapshots, NOMINAL_HULL_SIZE_METRES)),
                dev.voidcraft.bootstrap.survey.CorridorBlindness::separates);
        // ADR-0095: an autopilot's standoff is measured from box to box, the shield field box being the one
        // Voidcraft fits to a hull; the Helm was built before the shield system and is handed the boxes now.
        navigableContacts.useHulls(dev.voidcraft.domain.navigation.HullBoxes.ofShields(
                shieldSnapshots, sensorWorld::frameOf));
        TargetDesignationRegistry targetDesignations = new TargetDesignationRegistry();
        LockRegistry lockRegistry = new LockRegistry(LockTuning.DEFAULT);
        // Issue #224: what each ship believes each contact to be, from how that contact has behaved
        // toward it — fired on it, painted it, designated it — and whether their crews share a
        // scoreboard team. The sweep and the decoy merge ask it per observation; the reduction
        // decides whether the observer's tier may hold the answer.
        IffAssessor iff = new IffAssessor(knowledge, lockRegistry, targetDesignations,
                new ScoreboardActorTeams(server), matchSides, IffTuning.DEFAULTS);
        damage.addSubmitObserver(iff);
        // ADR-0134, milestone M-E: every hull has an exterior shape, which a classification scan may be told exists
        // and the silhouette channel then sends, built from the hull's own blocks for the few contacts that need it.
        dev.voidcraft.domain.sensor.silhouette.HullSilhouetteTruthContributor silhouetteTruth =
                new dev.voidcraft.domain.sensor.silhouette.HullSilhouetteTruthContributor();
        dev.voidcraft.domain.sensor.silhouette.HullSilhouetteService hullSilhouettes =
                new dev.voidcraft.domain.sensor.silhouette.HullSilhouetteService(ships.directory(), ships.blocks());
        ships.blocks().addStructureListener(hullSilhouettes);
        SensorSweep sensorSweep = new SensorSweep(
                knowledge,
                sensorSuites,
                sensorWorld,
                new PhysicalTruthAssembler(java.util.List.of(
                        componentTruth, new ShieldTruthContributor(shieldSnapshots),
                        new CombatStatusTruthContributor(combatStatus::status), silhouetteTruth,
                        new dev.voidcraft.domain.sensor.HullIntegrityTruthContributor(
                                combatStatus::record, hullFieldSystem::polarizationSetting),
                        // ADR-0152 Amendment 9: who is aboard, counted and placed by the server alone.
                        new dev.voidcraft.domain.sensor.CrewTruthContributor(ship -> crewAboard(server,
                                transportPassengers, ships, ship), ship -> extentOf(ships, ship)))),
                componentTruth,
                discoveredSubsystems,
                spoofOverlay,
                // ADR-0148: a camouflaged or cloaked ship weakens every return from her.
                new dev.voidcraft.domain.sensor.StealthSensorEnvironment(SensorEnvironment.CLEAR, hullFieldSystem),
                SensorSweepBudget.DEFAULT,
                ScanThresholds.DEFAULT,
                EmissionTuning.DEFAULT,
                iff);
        composeSurvey(server, ships, registry, sensorSuites, sensorSweep, SensorPowerPort.ofAllocation(allocation));
        sensorSweep.profile(timing, key -> ships.directory().resolve(key).value().orElse(null));
        Function<ShipKey, Optional<SensorCapability>> sensorEnvelopeOf = ship -> SensorSuiteMath
                .assess(sensorSuites.contributionsOf(ship, sensorSweep.runtime()))
                .map(SuiteAssessment::capability);
        TargetSolutionService targetSolutions = new TargetSolutionService(
                knowledge, discoveredSubsystems, TargetSolutionTuning.DEFAULT,
                new dev.voidcraft.domain.targeting.ScienceMarks(),
                ship -> ships.directory().resolve(ship).value()
                        .flatMap(handle -> ships.state().frameOf(handle).value()));
        // Plan 3.1: a retired ship's Science marks, and the marks others hold on her, go with her.
        ships.lifecycle().addLifecycleListener(transition -> {
            if (transition.to() == ShipLifecycleState.RETIRED) {
                targetSolutions.marks().forgetShip(transition.after().ship());
            }
        });
        // Issue #26's DefaultLockQualityProvider said in its own javadoc that it was "deliberately
        // not real sensors" and named this issue as what replaces it. It is replaced rather than
        // wrapped: a range falloff underneath knowledge would let a ship lock a hull nobody has
        // detected, which is the exact property the swap exists to remove.
        // Issue #36's electronic-warfare chain. The emitter runtime holds live heat and launch
        // cooldowns off the component record, so a running jammer does not dirty its ship twenty
        // times a second; the field is rebuilt each tick and is the only thing locks, guidance and
        // point defense can ask about being jammed.
        SpoofProjectionStore spoofProjections = new SpoofProjectionStore(SpoofTuning.DEFAULT);
        EwarSystem ewar = new EwarSystem(
                registry,
                new ComponentCommands(registry),
                EwarPowerPort.ofAllocation(allocation),
                sensorWorld,
                EwarSystem.seatsOfLedger(knowledge));
        // The launcher shares the system's emitter runtime rather than owning a second one, so a
        // launcher's heat and its launch cooldown are the same numbers the jamming solve advances.
        DecoyLauncher decoyLaunchers = new DecoyLauncher(
                registry,
                ewar.runtime(),
                spoofProjections,
                knowledge,
                EwarPowerPort.ofAllocation(allocation),
                SpoofTuning.DEFAULT);
        // The read half of the decoy. Without it a launcher spends power, heat and a cooldown to
        // put projections into a store nothing reads, which is what Issue #36 shipped and said so.
        DecoyContactMerge decoyContacts = new DecoyContactMerge(
                spoofProjections, knowledge, sensorWorld, sensorEnvelopeOf, ScanThresholds.DEFAULT, iff);
        // A decoy carries the silhouette field as every hull does, and wears its launcher's shape (ADR-0134).
        decoyContacts.imitate(java.util.List.of(silhouetteTruth));
        LockSystem locks = new LockSystem(
                knowledge, targetDesignations, targetSolutions, lockRegistry, LockTuning.DEFAULT);
        // One field per tick, read by four consumers. See LiveInterferenceIndex for why they share
        // an indirection rather than each holding the system or a field frozen at construction.
        LiveInterferenceIndex interference = new LiveInterferenceIndex();
        // ADR-0155: personnel sensing at levels 3 and 4, read from the ledger, EWAR, occupancy and the hull's fields.
        dev.voidcraft.bootstrap.transporter.FabricPersonnelSensing sensingPorts =
                new dev.voidcraft.bootstrap.transporter.FabricPersonnelSensing(server, knowledge,
                        ship -> interference.field().bandAgainstSuite(ship, ships.tick()), player -> {
                            dev.voidcraft.bootstrap.defense.HullFieldReplicationHook occupancy =
                                    hullFieldReplication;
                            return occupancy == null ? dev.voidcraft.application.hullfield.ShipOccupancy.Answer.NOWHERE
                                    : occupancy.answer(player);
                        }, transportPassengers, ships.directory(), hullFieldSystem, transportCrew, affiliation,
                        () -> communicatorRegistry);
        dev.voidcraft.domain.transporter.PersonnelSensing sensing =
                new dev.voidcraft.domain.transporter.PersonnelSensing(transporterSystem, ships.directory(),
                        ships.state(), operations.ports().shields(), disclosure, atmosphere::published, siteCatalog,
                        sensingPorts);
        personnelSensing = sensing;
        personnelSensingPorts = sensingPorts;
        interiorDisclosure = disclosure;
        // ADR-0156 D5: involuntary transport, off unless the server's rules turn it on: the Captain's authorizations,
        // the brig receivers' cages, and the warning its target and their crew are given.
        dev.voidcraft.domain.transporter.CaptainAuthorizations authorizations =
                new dev.voidcraft.domain.transporter.CaptainAuthorizations();
        dev.voidcraft.domain.transporter.BrigFields brigFieldSystem =
                new dev.voidcraft.domain.transporter.BrigFields(transporterSystem, ships.blocks());
        dev.voidcraft.bootstrap.transporter.InvoluntaryWarningsServer warningsServer =
                new dev.voidcraft.bootstrap.transporter.InvoluntaryWarningsServer(server, shipAlerts);
        java.util.function.BooleanSupplier matchLiveNow = () -> {
            dev.voidcraft.bootstrap.match.MatchRuntime match = matchRuntime;
            return match != null && match.state() == dev.voidcraft.bootstrap.match.MatchState.LIVE;
        };
        operations.useInvoluntary(new dev.voidcraft.domain.transporter.TransportOperations.Involuntary(
                () -> transporterRules, matchLiveNow, authorizations, sensing, brigFieldSystem, player -> {
                    net.minecraft.server.level.ServerPlayer online = server.getPlayerList().getPlayer(player);
                    return online != null && dev.voidcraft.adapter.fabric.lifesupport.SpaceSuitRegistrations
                            .isSealed(online);
                }, (dimension, at) -> openSpace(server, ships, dimension, at), warningsServer));
        // Plan sections 7.2 and 7.4: a landing in a breached room is in vacuum, as the site catalog reads it; it is
        // AMBER, offered only once acknowledged, and taken only with every passenger in a sealed suit.
        operations.useVacuum((vacuumShip, floor) -> atmosphere.published(vacuumShip)
                .flatMap(view -> view.lookup().compartmentAt(
                        new dev.voidcraft.model.space.BlockCell(floor.x(), floor.y() + 1, floor.z()))
                        .map(id -> view.compartments().get(id)))
                .map(dev.voidcraft.model.atmosphere.CompartmentAggregates::breached).orElse(false), player -> {
                    net.minecraft.server.level.ServerPlayer online = server.getPlayerList().getPlayer(player);
                    return online != null && dev.voidcraft.adapter.fabric.lifesupport.SpaceSuitRegistrations
                            .isSealed(online);
                });
        // Plan section 8, mode 6 (ADR-0152 Amendment 21): a space deployment lands in the open space the involuntary
        // exterior slot is judged by, and is offered only from a ship in the space dimension, where it is no fall.
        operations.useOpenSpace((dimension, at) -> openSpace(server, ships, dimension, at),
                dimension -> dimension.equals(dev.voidcraft.model.helm.DimensionGravity.SPACE));
        // Plan section 8, mode 5 (Amendment 22): the space content's stations and derelicts as destinations, held
        // realized while chosen (cause TRANSPORT_DESTINATION), their sites scanned within a budget on the pipeline's
        // clock.
        dev.voidcraft.bootstrap.transporter.FabricTransportStations stationWorld =
                new dev.voidcraft.bootstrap.transporter.FabricTransportStations(server, () -> space);
        operations.useStations(stationWorld, new dev.voidcraft.domain.transporter.StationSiteCatalog(stationWorld));
        // Plan section 5.9 (Amendment 23, the owner's decisions): a beacon on a ship is her component and charges from
        // her; one off a ship belongs to the ship its placer crews, transmits about ten minutes and is not recharged.
        dev.voidcraft.domain.transporter.TransportBeacons beaconRegistry =
                new dev.voidcraft.domain.transporter.TransportBeacons(registry);
        dev.voidcraft.persistence.transporter.FileBeaconStore beaconFile =
                new dev.voidcraft.persistence.transporter.FileBeaconStore(server.getWorldPath(LevelResource.ROOT)
                        .resolve("voidcraft").resolve("transporter"));
        try {
            dev.voidcraft.persistence.transporter.FileBeaconStore.Saved savedBeacons = beaconFile.load();
            beaconRegistry.restore(savedBeacons.world(), savedBeacons.shipCells());
            beaconStore = beaconFile;
        } catch (java.io.IOException failure) {
            // Not saved this run either, so the file that could not be read is never overwritten.
            LOGGER.error("The transport beacons could not be read; beacons placed this run are not saved", failure);
            beaconStore = null;
        }
        operations.useBeacons(beaconRegistry, transportCrew);
        transportBeacons = beaconRegistry;
        beaconSignals = new dev.voidcraft.bootstrap.presentation.BeaconSignalProjection(server, ships);
        dev.voidcraft.adapter.fabric.transporter.TransportBeaconAuthority.install(
                new dev.voidcraft.adapter.fabric.transporter.TransportBeaconAuthority.Sink() {
                    @Override
                    public void placed(ServerLevel level, net.minecraft.core.BlockPos pos,
                            Optional<net.minecraft.server.level.ServerPlayer> placer, long milli) {
                        DimensionKey dimension = dimensionKeyOf(level);
                        dev.voidcraft.model.space.BlockCell cell =
                                new dev.voidcraft.model.space.BlockCell(pos.getX(), pos.getY(), pos.getZ());
                        Optional<dev.voidcraft.model.space.ShipBlockSite> site =
                                ships.locator().shipOwningPlacedBlock(dimension, cell);
                        if (site.isPresent()) {
                            beaconRegistry.placedOnShip(site.get().ship().ship(), site.get().cell(), milli);
                            return;
                        }
                        java.util.UUID who = placer.map(net.minecraft.server.level.ServerPlayer::getUUID)
                                .orElse(new java.util.UUID(0L, 0L));
                        // The placer's crew ship: one they crew by her claim or their match side before one open
                        // to everyone only because she is unclaimed, and of those the nearest to them.
                        Optional<dev.voidcraft.model.space.WorldPoint> at = placer.map(player ->
                                new dev.voidcraft.model.space.WorldPoint(player.getX(), player.getY(), player.getZ()));
                        Optional<ShipKey> owner = ships.directory().activeShips().stream()
                                .filter(handle -> transportCrew.crew(who, handle.ship()))
                                .sorted(java.util.Comparator.comparing(
                                        (dev.voidcraft.model.ship.ShipHandle handle) ->
                                                !transportCrew.namedCrew(who, handle.ship()))
                                        .thenComparingDouble(handle -> {
                                            var frame = ships.state().frameOf(handle);
                                            return at.isPresent() && frame.isAvailable()
                                                    && frame.orElseThrow().dimension().equals(dimension)
                                                    ? frame.orElseThrow().worldAnchor().distanceTo(at.orElseThrow())
                                                    : Double.MAX_VALUE;
                                        })
                                        .thenComparingLong(handle -> handle.ship().value()))
                                .map(dev.voidcraft.model.ship.ShipHandle::ship).findFirst();
                        if (beaconRegistry.placeWorld(dimension, cell, who, owner, milli).isEmpty()) {
                            LOGGER.warn("A transport beacon at {} was not registered: the server already keeps {}",
                                    cell, dev.voidcraft.domain.transporter.TransportBeacons.MAX_WORLD_BEACONS);
                        }
                    }

                    @Override
                    public java.util.OptionalLong removed(ServerLevel level, net.minecraft.core.BlockPos pos) {
                        DimensionKey dimension = dimensionKeyOf(level);
                        dev.voidcraft.model.space.BlockCell cell =
                                new dev.voidcraft.model.space.BlockCell(pos.getX(), pos.getY(), pos.getZ());
                        Optional<dev.voidcraft.model.space.ShipBlockSite> site =
                                ships.locator().shipOwningPlacedBlock(dimension, cell);
                        return site.isPresent() ? beaconRegistry.shipCellAt(site.get().ship().ship(), site.get().cell())
                                : beaconRegistry.removeWorld(dimension, cell);
                    }
                });
        captainAuthorizations = authorizations;
        brigFields = brigFieldSystem;
        involuntaryWarnings = warningsServer;
        dev.voidcraft.adapter.fabric.transporter.BrigFieldAuthority.install((level, pos) -> {
            dev.voidcraft.domain.transporter.BrigFields cages = brigFields;
            if (cages == null) {
                return dev.voidcraft.adapter.fabric.transporter.BrigFieldAuthority.Verdict.UNKNOWN;
            }
            Optional<dev.voidcraft.model.space.ShipBlockSite> site = ships.locator().shipOwningPlacedBlock(
                    dimensionKeyOf(level), new dev.voidcraft.model.space.BlockCell(pos.getX(), pos.getY(), pos.getZ()));
            if (site.isEmpty()) {
                return ships.inShipyard(level, pos)
                        ? dev.voidcraft.adapter.fabric.transporter.BrigFieldAuthority.Verdict.UNKNOWN
                        : dev.voidcraft.adapter.fabric.transporter.BrigFieldAuthority.Verdict.UNOWNED;
            }
            return cages.owns(site.orElseThrow().ship().ship(), site.orElseThrow().cell())
                    ? dev.voidcraft.adapter.fabric.transporter.BrigFieldAuthority.Verdict.OWNED
                    : dev.voidcraft.adapter.fabric.transporter.BrigFieldAuthority.Verdict.UNOWNED;
        });
        transporterConsoleSource.useInvoluntary(authorizations, brigFieldSystem, () -> transporterRules,
                matchLiveNow);
        transporterConsoleSource.useSensing(sensing, () -> communicatorRegistry, transportRecalls);
        // ADR-0154 D3 and decision D-04: a hostile target's appearance shell at the tier her ship knows her at, and her
        // attitude at DEEP while this ship holds a transporter or fire-control lock on her.
        dev.voidcraft.domain.sensor.silhouette.AppearanceShellService shells =
                new dev.voidcraft.domain.sensor.silhouette.AppearanceShellService(ships.directory(), ships.blocks());
        ships.blocks().addStructureListener(shells);
        appearanceShells = shells;
        transporterConsoleSource.useAppearance(new dev.voidcraft.bootstrap.transporter.TransporterConsoleSource
                .Appearance(shells, sensingPorts::deepest, (ship, target) -> lockRegistry.onTarget(target).stream()
                        .anyMatch(held -> held.cycle().state() == dev.voidcraft.model.lock.LockState.LOCKED
                                && knowledge.knowledgeOf(held.observer())
                                        .filter(seat -> seat.context().ship().equals(ship)).isPresent())));
        locks.useInterference(interference);
        // The server's side of the causal record. A crew already sees why their own lock moved,
        // through the cause on their projection; this is the only place the target's identity
        // appears beside the reason, which is why it is a log and not a packet.
        locks.useEventHook(HookFanout.locks(new LockChangeDiagnostics(), shipAlertFeed));
        // Issue #26's DefaultLockQualityProvider said in its own javadoc that it was "deliberately
        // not real sensors" and named this issue as what replaces it. It is replaced rather than
        // wrapped: a range falloff underneath knowledge would let a ship lock a hull nobody has
        // detected, which is the exact property the swap exists to remove.
        KnowledgeLockQualityProvider lockQuality = new KnowledgeLockQualityProvider(
                knowledge, targetSolutions, targetDesignations, lockRegistry, LockTuning.DEFAULT);
        lockQuality.useInterference(interference);
        // A designated tractor engage spends the submitting seat's own designation and lock, resolved
        // here on the server; the station payload names no ship (ADR-0072 D8, ADR-0050 D5).
        tractors.useDesignations(TractorDesignations.of(knowledge, targetDesignations, targetSolutions, lockRegistry));
        LauncherSystem launchers = new LauncherSystem(
                registry, allocation, projectileRegistry, ships.state(), automationActors);
        launchers.useFireGate(hullFieldSystem);
        // Issue #132: a placed magazine block authors an unassociated component through discovery
        // (no BlockSample-scoped rule can name a real launcher's ComponentKey); this is how a
        // magazine's launcher gets assigned, exactly as ShieldSystem listens for placed emitters.
        LauncherMagazineAssociationSystem magazineAssociation = new LauncherMagazineAssociationSystem(registry);
        registry.addListener(magazineAssociation);
        ProjectileSystem projectiles = new ProjectileSystem(
                projectileRegistry, lockQuality, ships.state(), ships.locator(), ships.blocks(), damage,
                ships.directory(), shields.fieldLookup(), worldBlockImpact);
        projectiles.useEntities(entityImpact);
        PointDefenseSystem pointDefense =
                new PointDefenseSystem(registry, allocation, projectileRegistry, ships.state());
        pointDefense.useFireGate(hullFieldSystem);
        pointDefense.useInterference(interference);
        // ProjectileSystem implements ShipLifecycleListener, and onLifecycleTransition is the only
        // thing that removes a retired ship's already-launched munitions (ADR-0036 Decision 5).
        // Without this registration that method is never invoked in production, exactly as the
        // neighbouring damage engine's own registration above would be.
        ships.lifecycle().addLifecycleListener(projectiles);
        // A ship that has ceased to exist is not a lock that lost its signal: there is nothing left
        // to reacquire, so every lock on it is released outright rather than retained for a window
        // that can never pay off. Without this the locks would still go, but by decaying out
        // through KNOWLEDGE_LOST several seconds later and under the wrong cause, which is the one
        // thing a causal record exists to get right.
        ships.lifecycle().addLifecycleListener(transition -> {
            if (transition.to() == ShipLifecycleState.RETIRED) {
                locks.targetGone(transition.after().ship(), ships.tick());
                // Per-ship emitter state is reclaimed for the same reason per-observer state is:
                // the runtime keeps a heat and cooldown entry per hull that ever radiated, and
                // retainOnly only ever visits hulls that are still being solved, so a retired hull
                // would keep its entry forever.
                ewar.forgetShip(transition.after().ship());
                // And the deceptions it put into other crews' plots. Without this a jammer that
                // has just been blown apart keeps having its decoys re-merged for the rest of
                // their lifetime, and a merge refreshes a track rather than letting it age — so
                // the victim's console carries a live, plotted contact placed there by a ship that
                // no longer exists.
                spoofProjections.forgetEmitter(transition.after().ship());
            }
        });
        // The one presentation hook every guided-weapon causal event funnels through, exactly like
        // ShieldImpactBroadcastHook above: composition-root code that reads committed domain events
        // and hands plain values to the Fabric transport module. Unlike ShieldPowerSystem's
        // constructor-Optional hook, Tasks 8/9/11's own constructors were already committed and
        // reviewed without a hook parameter, so registration happens here via each system's own
        // addEffectHook, added by this task — see ProjectileBroadcastHook's own javadoc for why no
        // ship-frame conversion (and therefore no ship dependency) is needed here.
        ProjectileBroadcastHook projectileBroadcast = new ProjectileBroadcastHook(server);
        // Issue #161: a launch is also an alert on the hull it was aimed at.
        launchers.addEffectHook(HookFanout.projectiles(projectileBroadcast, shipAlertFeed));
        // ADR-0067: the one record of what became of each seat's fire and launch presses. It hears
        // every owner's own answer — stage 10, the shot's P7 geometry, the damage pipeline's end of
        // each request, and each round's end — and decides nothing itself.
        FireResultLedger fireResultLedger = new FireResultLedger(
                registry, SeatContacts.of(knowledge, targetDesignations),
                (ship, mount) -> allocation.last(ship)
                        .map(view -> view.attached().get(mount))
                        .map(share -> share.served() == 0)
                        .orElse(true));
        weapons.addShotObserver(fireResultLedger);
        damage.addSubmitObserver(fireResultLedger);
        damage.addOutcomeObserver(fireResultLedger);
        damage.addOutcomeObserver(impactLooks);
        projectiles.addEffectHook(HookFanout.projectiles(projectileBroadcast, fireResultLedger));
        // ADR-0151: a Nullstar mount launches through the shared projectile registry, guided by the
        // firing ship's own guiding lock (any of her seats; lowest observer id wins, never herself),
        // and its contact hands the locked budget to the detonation system, which spends it only
        // through DamageEngine requests and books every EU into a per-shot ledger.
        dev.voidcraft.domain.weapon.NullstarLaunch.LockLookup firingLocks =
                firer -> lockRegistry.all().stream()
                        .filter(dev.voidcraft.domain.lock.LockRecord::guiding)
                        .filter(lock -> !lock.target().equals(firer))
                        .filter(lock -> knowledge.knowledgeOf(lock.observer())
                                .map(seat -> seat.context().ship().equals(firer))
                                .orElse(false))
                        .min(java.util.Comparator.comparingLong(
                                (dev.voidcraft.domain.lock.LockRecord lock) -> lock.observer().value()))
                        .map(lock -> new dev.voidcraft.model.lock.TargetRef(lock.target()));
        weapons.useNullstarLaunch(new dev.voidcraft.domain.weapon.NullstarLaunch(
                projectileRegistry, firingLocks,
                Optional.of(HookFanout.projectiles(projectileBroadcast, fireResultLedger))));
        // Issue #716: a flak cannon's shell rides the same registry, unguided. Its fuse is set by the
        // server from the same lock: the distance along the line of fire to the locked ship's closest
        // approach. With no lock it is fused at the class's maximum range. The shell's burst reaches
        // the damage engine only through ProjectileSystem's flak resolver.
        dev.voidcraft.bootstrap.weapon.FlakTurretPresentation turretLooks =
                new dev.voidcraft.bootstrap.weapon.FlakTurretPresentation(server, ships, registry, firingLocks);
        flakTurrets = turretLooks;
        weapons.useFlakLaunch(new dev.voidcraft.domain.weapon.FlakLaunch(
                projectileRegistry,
                (firer, dimension, muzzle, heading) -> firingLocks.lockFor(firer)
                        .flatMap(target -> {
                            var handle = ships.directory().resolve(target.ship());
                            if (!handle.isAvailable()) {
                                return Optional.empty();
                            }
                            var frame = ships.state().frameOf(handle.orElseThrow());
                            if (!frame.isAvailable() || !frame.orElseThrow().dimension().equals(dimension)) {
                                return Optional.empty();
                            }
                            double along = frame.orElseThrow().worldAnchor().minus(muzzle).dot(heading);
                            return along > 0.0 ? Optional.of(along) : Optional.empty();
                        })
                        .map(java.util.OptionalDouble::of)
                        .orElseGet(java.util.OptionalDouble::empty),
                Optional.of(HookFanout.projectiles(projectileBroadcast, fireResultLedger, turretLooks, impactLooks))));
        // Issue #716: a shell's burst is announced from the projectile system's own hook, so the turret presentation
        // rides it too. addEffectHook keeps one hook; this replaces the fan-out installed above with one that adds it.
        projectiles.addEffectHook(HookFanout.projectiles(projectileBroadcast, fireResultLedger, turretLooks));
        dev.voidcraft.domain.weapon.NullstarDetonationSystem nullstarDetonations =
                new dev.voidcraft.domain.weapon.NullstarDetonationSystem(
                        dev.voidcraft.domain.weapon.NullstarDamagePort.of(damage), damage.config());
        damage.addOutcomeObserver(nullstarDetonations);
        // Every corridor line and splash pulse comes from outside the struck ship's shield bubble and starts inside it,
        // so the engine's boundary meets each one where it crossed the field.
        nullstarDetonations.useShieldFields(shields.fieldLookup());
        projectiles.useNullstarHook(nullstarDetonations);
        // ADR-0151 / design A10.2: the terrain wave spends what the ship hit left (or the whole budget on
        // ground contact) on blocks, ships the wave reaches and crew in its radius, under global and
        // adaptive per-tick caps. It is ticked by the detonation system in P7 and reports each wave's
        // end so the detonation closes its ledger after the grace.
        dev.voidcraft.application.weapon.NullstarWaveScheduler nullstarWaves =
                new dev.voidcraft.application.weapon.NullstarWaveScheduler(
                        worldBlockImpact, entityImpact, ProductionMaterialCatalog.create(),
                        new dev.voidcraft.adapter.fabric.weapon.FabricTickHealth(server),
                        (key, shipKey, cell, eu) -> {
                            var handle = ships.directory().resolve(shipKey);
                            return handle.isAvailable()
                                    && nullstarDetonations.submitSplash(key, handle.orElseThrow(), cell, eu);
                        });
        // A separate crew sweep cannot spend through a ship boundary. The ship's own wave
        // share must resolve those shields and cells first. Recheck survivors on later sweeps.
        nullstarWaves.useCrewExposure((dimension, from, to) ->
                dev.voidcraft.domain.ship.ShipSegmentSweep.firstField(ships.locator(), ships.state(),
                        shields.fieldLookup(), dimension, from, to, ignored -> true).isEmpty()
                && dev.voidcraft.domain.ship.ShipSegmentSweep.firstContact(ships.locator(), ships.state(),
                        ships.blocks(), dimension, from, to, ignored -> true).isEmpty());
        nullstarWaves.useEndHook(nullstarDetonations::waveEnded);
        nullstarDetonations.useWaves(nullstarWaves);
        // ADR-0151: flash / shockwave progress / end packets to nearby clients.
        var nullstarFx = new dev.voidcraft.bootstrap.weapon.NullstarBroadcastHook(server);
        nullstarDetonations.useDetonationListener(nullstarFx);
        nullstarWaves.useListener(nullstarFx);
        pointDefense.addEffectHook(HookFanout.projectiles(projectileBroadcast, fireResultLedger));
        // Firing is announced apart from interception: a miss is fired all the same, and until this
        // hook existed a mount's fire had no client-visible event at all. It needs the ship adapter
        // the intercept hook above does not, because a volley is ship-local geometry.
        pointDefense.addFireHook(HookFanout.volleys(new PointDefenseFireBroadcastHook(server, ships), shipAlertFeed));
        PowerTickDriver powerDriver = new PowerTickDriver(power, allocation, reactors);
        registry.addListener(power);
        registry.addListener(allocation);
        registry.addListener(reactors);
        ships.lifecycle().addLifecycleListener(power);
        ships.lifecycle().addLifecycleListener(allocation);
        ships.lifecycle().addLifecycleListener(reactors);

        StationRegistry stations = new StationRegistry();
        powerCues = new dev.voidcraft.bootstrap.power.PowerCueProjection();
        powerCueSink = new dev.voidcraft.bootstrap.power.PowerCueProjection.Sink(server, ships, registry, stations);
        // Plan section 11.2: during a LIVE match no boarder lands within 2 cells of a station, where her crew respawn.
        boardingPolicy.useStations(ship -> stations.stationsOf(ship).stream()
                .map(dev.voidcraft.model.station.StationDescriptor::cell).toList());
        // Plan section 5.7: each transporter console's nearest projector table draws its hologram while served.
        dev.voidcraft.bootstrap.transporter.ProjectorTables projectorTables =
                new dev.voidcraft.bootstrap.transporter.ProjectorTables(operations.installations(), stations,
                        ships.directory(), ships.blocks(), () -> ships.tick().tick());
        operations.installations().useProjectors(projectorTables::wanted);
        transporterConsoleSource.useTables(projectorTables);
        // ADR-0136 D14, ADR-0141 D1: the operator's switches for the ship computer and whether it answers anywhere
        // aboard. Each ship's computer acts from a server seat of her own, which needs no remote role in the policy.
        dev.voidcraft.bootstrap.computer.LumenServerConfig lumenConfig =
                dev.voidcraft.bootstrap.computer.LumenServerConfig.read(
                        net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir(),
                        System.getProperty(dev.voidcraft.bootstrap.computer.LumenServerConfig.PROPERTY),
                        System.getProperty(dev.voidcraft.bootstrap.computer.LumenServerConfig.LINK_PROPERTY));
        StationPolicy stationPolicy = StationPolicy.standard();
        StationProtocol stationProtocol = new StationProtocol(
                stations, stationPolicy, StationPermissions.standard(), ships.proximity(),
                Optional.empty(), matchSides);
        if (survivalOwnership != null) {
            stationProtocol.useOwnedConsoles(new dev.voidcraft.bootstrap.ownership.OwnedConsoleAdapter(
                    survivalOwnership));
            survivalOwnership.useStations(stationProtocol);
        }
        // Issue #158: a committed hull hit reaches a client as a located spark/flash, coarse enough
        // that a hidden receiver learns nothing beyond what a visible one could already see, plus a
        // system name sent only to a seat holding DAMAGE_CONTROL on the struck ship. It changes
        // nothing in DamagePipeline; it only reads the same lastCommit() DamageProjector already
        // reads, and forgets a ship's bookkeeping when the ship is retired.
        HullImpactBroadcastHook hullImpactReplication = new HullImpactBroadcastHook(
                server, ships, damage, registry, stationProtocol, HullImpactFeedbackTuning.defaults());
        ships.lifecycle().addLifecycleListener(hullImpactReplication);
        HelmCommands helmCommands = new HelmCommands(helm);
        // ADR-0130: a single-seat ship's Conn holds the stick as a Helm does.
        HelmLeaseBridge helmLeases = new HelmLeaseBridge(helmCommands, HelmLeaseBridge.PILOT_ROLES);
        stationProtocol.addLeaseListener(helmLeases);
        PowerCommands powerCommands =
                new PowerCommands(power, new StationSwitchAuthority(stationProtocol));
        PowerAllocationCommands allocationCommands =
                new PowerAllocationCommands(allocation, new StationSwitchAuthority(stationProtocol));
        ReactorCommands reactorCommands =
                new ReactorCommands(reactors, new StationSwitchAuthority(stationProtocol));
        StationCommandBus stationBus =
                new StationCommandBus(stationProtocol, StationCommandKinds.registered());
        stationBus.register(new HelmIntentHandler(helmCommands));
        stationBus.register(new PowerPriorityHandler(registry, allocationCommands));
        stationBus.register(new PowerBreakerHandler(registry, powerCommands));
        stationBus.register(new dev.voidcraft.domain.station.EmergencyPowerModeHandler(power));
        stationBus.register(new dev.voidcraft.domain.station.LifeSupportLockHandler(allocation));
        stationBus.register(new AtmosphereDoorHandler(registry, decompression));
        stationBus.register(new AirlockCycleHandler(registry, airlocks));
        stationBus.register(new AirlockOverrideHandler(registry, decompression));
        stationBus.register(new ReactorScramHandler(registry, reactorCommands));
        stationBus.register(new ReactorShutdownHandler(registry, reactorCommands));
        stationBus.register(new ReactorRestartHandler(registry, reactorCommands));
        stationBus.register(new ReactorFlushCoolantHandler(registry, reactorCommands));
        stationBus.register(new ReactorSetTargetHandler(registry, reactorCommands));
        stationBus.register(new ShieldAllocationHandler(shieldPower));
        stationBus.register(new ShieldOverchargeHandler(stations, shieldPower));
        stationBus.register(new ShieldFrequencyHandler(shieldPower));
        stationBus.register(new ShieldReinforcementHandler(shieldPower));
        stationBus.register(new ShieldColourHandler(shieldPower));
        // Repair drone spec section 14: Damage Control's DRONES tab orders, judged by the drone system.
        dev.voidcraft.domain.station.DroneCommandHandler.all(drones,
                dev.voidcraft.adapter.fabric.drone.DroneConsoleNetwork::resolved).forEach(stationBus::register);
        // ADR-0148: raising shields during camouflage or a cloak starts a controlled decloak instead.
        stationBus.register(new ShieldEnabledHandler(shieldPower, hullFieldSystem));
        dev.voidcraft.domain.station.DefenseCommandHandler.all(hullFieldSystem).forEach(stationBus::register);
        // Plan section 4.5: at most 10 transporter requests a second a player, over every transporter command.
        dev.voidcraft.domain.transporter.TransportRequestLimits requestLimits = transportOperations.requestLimits();
        java.util.List<dev.voidcraft.domain.station.StationCommandHandler> transporterHandlers =
                new java.util.ArrayList<>();
        transporterHandlers.addAll(dev.voidcraft.domain.station.TransporterCommandHandler.all(transportOperations));
        transporterHandlers.addAll(dev.voidcraft.domain.station.PersonnelSensingHandler.all(personnelSensing));
        transporterHandlers.addAll(dev.voidcraft.domain.station.InvoluntaryTransportHandler.all(transportOperations,
                captainAuthorizations, brigFields));
        transporterHandlers.addAll(dev.voidcraft.domain.station.InhibitorModeHandler.all(
                transporterSystem.inhibitors()));
        transporterHandlers.addAll(dev.voidcraft.domain.station.TransportRecallHandler.all(transportRecalls));
        transporterHandlers.add(new dev.voidcraft.domain.station.TransportWindowHandler(transportWindows));
        transporterHandlers.addAll(dev.voidcraft.domain.station.TransportWindowRequestHandler.all(
                transportWindowRequests, transportOperations));
        dev.voidcraft.domain.station.TransportRequestGate.limited(transporterHandlers, requestLimits)
                .forEach(stationBus::register);
        // ADR-0071: a phaser array, and every mount a bank fire names, is aimed on the server at the
        // pressing seat's own designation, never at anything a client sent.
        dev.voidcraft.domain.firecontrol.SeatAim seatAim = dev.voidcraft.domain.firecontrol.SeatAim.of(
                ObserverDirectory.ofLedger(knowledge), targetDesignations, targetSolutions, ships.state(),
                // ADR-0095 D7: a mount lays on the part of a designated hull nearest its bore.
                dev.voidcraft.domain.navigation.HullBoxes.ofShields(shieldSnapshots, sensorWorld::frameOf),
                // ADR-0106: a tube is offered each tracked contact its seat's own lock guides.
                java.util.Optional.of(lockRegistry));
        stationBus.register(new WeaponFireHandler(registry, weapons, fireResultLedger, seatAim));
        stationBus.register(new dev.voidcraft.domain.station.FlakBarrageHandler(registry, weapons, fireResultLedger,
                seatAim));
        // ADR-0071: every ship's weapon banks, kept by the registry's own commit events, so a bank fire
        // and the readiness report never walk a hull's components to find the port phasers.
        dev.voidcraft.domain.firecontrol.WeaponBankIndex weaponBanks =
                new dev.voidcraft.domain.firecontrol.WeaponBankIndex(registry);
        registry.addCommitListener(weaponBanks);
        ships.lifecycle().addLifecycleListener(weaponBanks);
        stationBus.register(new dev.voidcraft.domain.station.WeaponBankFireHandler(registry, weaponBanks, weapons,
                launchers, seatAim, ships.state(), ships.blocks(), fireResultLedger));
        stationBus.register(new dev.voidcraft.domain.station.PointDefenseModeAllHandler(registry, pointDefense));
        stationBus.register(new LauncherFireHandler(registry, launchers, fireResultLedger, seatAim));
        stationBus.register(new PointDefenseModeHandler(registry, pointDefense));
        var scans = new dev.voidcraft.domain.station.ScanTargetHandler(
                sensorSuites, sensorSweep.runtime(), knowledge, targetDesignations);
        stationProtocol.addLeaseListener(scans);
        stationBus.register(scans);
        var scanFocus = new dev.voidcraft.domain.station.ScanFocusHandler(knowledge, sensorSweep);
        stationProtocol.addLeaseListener(scanFocus);
        stationBus.register(scanFocus);
        stationBus.register(new SensorModeHandler(registry, new ComponentCommands(registry),
                sensorSweep.runtime().surveyLoans()::reclaim));
        stationBus.register(new FireControlModeHandler(registry, new ComponentCommands(registry)));
        stationBus.register(new TargetSelectionHandler(
                ObserverDirectory.ofLedger(knowledge), targetSolutions, targetDesignations));
        stationBus.register(new dev.voidcraft.domain.station.ScienceMarkHandler(
                ObserverDirectory.ofLedger(knowledge), targetSolutions));
        stationBus.register(new EwarModeHandler(registry, new ComponentCommands(registry)));
        stationBus.register(new TargetReleaseHandler(
                ObserverDirectory.ofLedger(knowledge), targetDesignations));
        // ADR-0119: the Operations seat's own designation for its tractor beams, in the TRACTOR domain.
        stationBus.register(new TargetSelectionHandler(ObserverDirectory.ofLedger(knowledge), targetSolutions,
                targetDesignations, StationCommandKinds.TRACTOR_SELECT_TARGET));
        stationBus.register(new TargetReleaseHandler(ObserverDirectory.ofLedger(knowledge), targetDesignations,
                StationCommandKinds.TRACTOR_RELEASE_TARGET));
        // ADR-0106: the contacts a Tactical seat tracks beside its designation, each fed a lock.
        stationBus.register(new dev.voidcraft.domain.station.TargetTracksHandler(
                ObserverDirectory.ofLedger(knowledge), targetDesignations));
        stationBus.register(new TractorModeHandler(registry, tractors, ObserverDirectory.ofLedger(knowledge)));
        stationBus.register(new TractorStrengthHandler(registry, tractors));
        stationBus.register(new TractorLengthHandler(registry, tractors));
        stationBus.register(new TractorSwitchHandler(registry, tractors));
        stationBus.register(new TractorAutoLevelHandler(tractors));
        // ADR-0119 Amendment 1: the Operations console's master keys, one order for every emitter in position.
        stationBus.register(new TractorModeAllHandler(tractors, ObserverDirectory.ofLedger(knowledge)));
        // Tractor v2's group order and auto catch list (plan section 6.1).
        stationBus.register(new dev.voidcraft.domain.station.TractorGroupHandler(tractors,
                ObserverDirectory.ofLedger(knowledge)));
        stationBus.register(new dev.voidcraft.domain.station.TractorAutoCatchHandler(tractors,
                ObserverDirectory.ofLedger(knowledge),
                dev.voidcraft.domain.station.TractorAutoCatchHandler.CatchTargets.ofSolutions(targetSolutions)));
        // The main viewer's one selection per ship (ADR-0078): written by a seated officer's press
        // through this pipeline, read by every screen and console, forgotten when the ship retires.
        ViewerSelectionBook viewerSelections = new ViewerSelectionBook();
        ships.lifecycle().addLifecycleListener(viewerSelections);
        stationBus.register(new ViewerRequestHandler(viewerSelections));
        // Issue #283 (ADR-0077): the Helm's throttle lever, its autopilot, and its own navigation target.
        stationBus.register(new HelmThrottleHandler(helmCommands));
        stationBus.register(new HelmVerticalModeHandler(helmCommands));
        stationBus.register(new HelmPowerDistributionHandler(helmCommands));
        stationBus.register(new AutopilotHandler(
                helmCommands, ObserverDirectory.ofLedger(knowledge), navigableContacts));
        stationBus.register(new NavTargetHandler(ObserverDirectory.ofLedger(knowledge), navigableContacts));
        // Issue #41 (ADR-0170): the Helm asks the planet runtime to enter or leave a body's orbit. Composed later in
        // start-up, so read when the command drains; empty (and refused) while it is not running.
        stationBus.register(new dev.voidcraft.domain.station.PlanetTransitionHandler(() -> {
            dev.voidcraft.bootstrap.planet.PlanetRuntime running = planet;
            return java.util.Optional.ofNullable(running);
        }, Optional.of(helmCommands)));
        // Issue #42 (ADR-0169): the Helm's route, planned on the server from the ship's own charts. Composed here so
        // nav.set_route is registered with every kind; it is attached to the celestial registry once space boots.
        dev.voidcraft.bootstrap.navigation.NavigationRuntime navigationRuntime =
                new dev.voidcraft.bootstrap.navigation.NavigationRuntime(
                        server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("voidcraft"),
                        (ship, tick) -> navigationOrigin(ships, ship, tick),
                        () -> server.overworld().getGameTime());
        navigation = navigationRuntime;
        // ADR-0184 D5: her working planet, far planet and solar system scanners carry her charts further.
        navigationRuntime.useInstrumentReach(ship -> {
            dev.voidcraft.bootstrap.survey.SpaceSurveyRuntime scanning = survey;
            return scanning == null || !scanning.config().surveyFromAfar()
                    ? dev.voidcraft.domain.navigation.InstrumentReach.NONE
                    : scanning.service().map(service -> service.reachOf(ship))
                            .orElse(dev.voidcraft.domain.navigation.InstrumentReach.NONE);
        });
        // Issue #43: the star map draws the ships her own sensors hold, as disclosed to her crew.
        navigationRuntime.useContacts(new dev.voidcraft.bootstrap.navigation.NavigationContacts(knowledge));
        stationBus.register(new dev.voidcraft.domain.station.RouteHandler(navigationRuntime.service()));
        ships.lifecycle().addLifecycleListener(transition -> {
            if (transition.to() == ShipLifecycleState.RETIRED) {
                navigationRuntime.retired(transition.after().ship());
            }
        });
        // ADR-0087: Tactical's ENGAGE ALL key. The handler only records the seat's order; the automation
        // composed below seats itself at the Helm and Tactical and acts on it after the drain.
        dev.voidcraft.domain.automation.EngagementOrders engagementOrders =
                new dev.voidcraft.domain.automation.EngagementOrders();
        stationBus.register(new dev.voidcraft.domain.station.EngageAllHandler(engagementOrders));
        ships.lifecycle().addLifecycleListener(engagementOrders);
        // ADR-0147: every ship's automation rules and switches, changed only by her Automation Console's seat through
        // this pipeline, and forgotten (and her file deleted) when she retires.
        dev.voidcraft.domain.automation.ShipAutomationBook automationBook =
                new dev.voidcraft.domain.automation.ShipAutomationBook();
        ships.lifecycle().addLifecycleListener(automationBook);
        stationBus.register(new dev.voidcraft.domain.station.AutomationEditHandler(automationBook));
        // ADR-0132: the Captain's console claims, read at stage 6, with the flight token moving on a FLIGHT claim.
        // ADR-0137: the Computer Station's yielding claims too, refused unless the ship's computer works.
        dev.voidcraft.domain.station.ConsoleClaims consoleClaims =
                dev.voidcraft.domain.station.ConsoleClaims.composeOn(stationProtocol, stationBus, helmLeases,
                        matchSides, ship -> {
                            dev.voidcraft.bootstrap.computer.LumenRuntime computer = lumen;
                            return computer != null && computer.computers().statusOf(ship).availability()
                                    .operational();
                        });
        // Issue #43, ADR-0171 D4: the Helm's, Engineering's and the Captain's warp orders, judged by the warp runtime
        // composed later in start-up (read when the order drains; refused while it is not running).
        for (dev.voidcraft.domain.station.WarpCommandHandler handler : dev.voidcraft.domain.station.WarpCommandHandler
                .all(() -> Optional.ofNullable(warp))) {
            stationBus.register(handler);
        }
        // ADR-0186: the Helm's INTERCEPT, judged by the same runtime.
        stationBus.register(new dev.voidcraft.domain.station.InterceptCommandHandler(() -> Optional.ofNullable(warp)));
        stationBus.register(new dev.voidcraft.domain.station.SlipstreamCommandHandler(() -> Optional.ofNullable(warp)));
        // Issue #43, ADR-0171 D3: a ship in warp takes no flight, weapons, tractor or transporter command, but bubble
        // mates shoot and a guest past her break-in flies (the master plan's section 9); a tractor or a transport is
        // refused to her crew in words. Read when a command is dispatched, so the runtime composed later is asked.
        stationBus.useDomainHold((ship, domain) -> {
            dev.voidcraft.bootstrap.warp.WarpRuntime running = warp;
            boolean held = running != null && running.holds(ship, domain);
            if (held) {
                running.tellHeld(ship, domain);
            }
            return held;
        });
        stationBus.start();
        // Observers are reconciled against open station sessions every tick, and retiring one has
        // to clear every store keyed by it — not only the ledger. Both of these are server-side
        // stores whose growth a player controls by sitting down and standing up.
        SensorObserverSync sensorObservers = new SensorObserverSync(
                knowledge, stationProtocol, ships.directory(), SharePolicy.CREW);
        sensorObservers.addRetirementHook(discoveredSubsystems::forgetObserver);
        sensorObservers.addRetirementHook(targetDesignations::clear);
        sensorObservers.addRetirementHook(navTargets::clear);
        sensorObservers.addRetirementHook(observer -> locks.retire(observer, ships.tick()));
        sensorObservers.addRetirementHook(spoofProjections::retire);
        SensorTickDriver sensorDriver =
                new SensorTickDriver(sensorObservers, spoofOverlay, sensorSweep, knowledge);
        StationTickDriver stationDriver = new StationTickDriver(stationProtocol, stationBus);
        ships.lifecycle().addLifecycleListener(stationDriver);
        StationGateway stationGateway = new StationGateway(
                stations, stationProtocol, stationBus, ships.locator(), ships.state());
        stationGateway.useClaims(consoleClaims);
        // ADR-0087: ENGAGE ALL is a crew of two server seats that fights through the same station
        // commands a person presses, and yields either console to any crew member who takes it.
        dev.voidcraft.application.automation.EngageAllAutomation engageAll =
                new dev.voidcraft.application.automation.EngageAllAutomation(
                        new dev.voidcraft.application.automation.EngageAllAutomation.Ports(
                                stationGateway, stations, ships.directory(), ships.state(), knowledge, lockRegistry,
                                targetDesignations, navigableContacts, helm, weaponBanks, registry, engagementOrders,
                                fireResultLedger, matchSides,
                                // ADR-0187 D18: PURSUE and ENGAGE ALL follow a target through warp by her own
                                // scanner and drive, under her crew's switches; nothing while no warp runtime runs.
                                new dev.voidcraft.bootstrap.warp.WarpFollowPort(() -> warp, automationBook)),
                        discoveredSubsystems, targetSolutions);
        // ADR-0091: a course a pilot set keeps flying when they stand up; the keeper's seat yields it back
        // to the crew, and to ENGAGE ALL's own seat, with the course still flying.
        dev.voidcraft.application.automation.CourseKeeper courseKeeper =
                new dev.voidcraft.application.automation.CourseKeeper(
                        new dev.voidcraft.application.automation.CourseKeeper.Ports(
                                stationGateway, ships.directory(), knowledge, navigableContacts, helm,
                                ship -> automationBook.on(ship,
                                        dev.voidcraft.model.automation.AutomationSwitch.COURSE_KEEPER)));
        // ADR-0106: a ship shot at answers her attackers from her own Tactical console while nobody else fights her;
        // the crew, ENGAGE ALL and a kept course all outrank it.
        dev.voidcraft.application.automation.ReturnFireAutomation returnFire =
                new dev.voidcraft.application.automation.ReturnFireAutomation(
                        new dev.voidcraft.application.automation.ReturnFireAutomation.Ports(
                                stationGateway, stations, ships.directory(), ships.state(), knowledge, lockRegistry,
                                targetDesignations, weaponBanks, iff, engageAll,
                                // ADR-0147: never in a Fleet Battle (the owner's rule: no automation the crew did
                                // not trigger in a match), and off on any ship whose crew switched it off.
                                ship -> matchSides.owns(ship) ? Optional.of("a Fleet Battle holds the ship")
                                        : automationBook.on(ship,
                                                dev.voidcraft.model.automation.AutomationSwitch.RETURN_FIRE)
                                                ? Optional.empty()
                                                : Optional.of("her crew switched return fire off")));
        // ADR-0112: crew actors act only through server seats at their ship's consoles and the repair gate a tool
        // uses, and know only what their own seats are told. A crew seat's claim stands no automation down; a
        // player's claim stands down both.
        dev.voidcraft.application.crew.StationCrewActions crewActions =
                new dev.voidcraft.application.crew.StationCrewActions(stationGateway, repairActions, ships.directory());
        ContactProjector crewDisclosure = new ContactProjector(DecayPolicy.DEFAULT);
        dev.voidcraft.domain.crew.CrewSystem crewSystem = new dev.voidcraft.domain.crew.CrewSystem(
                dev.voidcraft.model.crew.CrewPolicy.standard(), dev.voidcraft.domain.crew.CrewRolePolicies.standard(),
                crewActions, new dev.voidcraft.application.crew.CrewViews(
                        stationGateway, ships.directory(), knowledge, crewDisclosure::projectContact));
        dev.voidcraft.application.crew.CrewTickDriver crewDriver = new dev.voidcraft.application.crew.CrewTickDriver(
                crewSystem, crewActions, new dev.voidcraft.application.crew.DamageControlCrewFeed(
                        decompression::last, hazards::last, repairs), ships.directory());
        ships.lifecycle().addLifecycleListener(crewDriver);
        stations.addListener(crewDriver);
        courseKeepers = courseKeeper;
        returnFires = returnFire;
        crews = crewDriver;
        BridgeAlertSystem bridgeAlertEntries = new BridgeAlertSystem(
                reactors, Optional.of(shieldPower), Optional.of(decompression), Optional.of(hazards));
        ShipConditionSystem.BreachCells breachCells = new ShipConditionSystem.BreachCells() {
            @Override
            public java.util.List<dev.voidcraft.model.space.BlockCell> first(
                    dev.voidcraft.model.ship.ShipKey ship, int limit) {
                return atmosphere.breachCells(ship, limit);
            }

            @Override
            public int count(dev.voidcraft.model.ship.ShipKey ship) {
                return atmosphere.breachCount(ship);
            }
        };
        ShipConditionSystem shipConditions = new ShipConditionSystem(new ShipConditionSystem.Sources(
                bridgeAlertEntries,
                propulsion::solutionOf,
                registry,
                Optional.of(conditionLedger),
                allocation::last,
                breachCells,
                shieldPower::last,
                reactors::last,
                repairs::destroyedBlockCells,
                ship -> interference.field().bandAgainstSuite(ship, ships.tick()),
                tractors::heldStrain).withCombat(combatStatus::record).withEnvironment(this::environmentReadout),
                () -> ships.tick().tick());
        allocation.attachLockInputs(combatStatus::status, shipConditions::level);
        shipConditions.attachLifeSupportLock(ship -> allocation.lifeSupportStatus(ship).active());
        BridgeAlertSystem bridgeAlerts = bridgeAlertEntries.withConditionLevel(shipConditions::level);
        BridgeStatusSourceImpl bridgeStatus = new BridgeStatusSourceImpl(
                reactors,
                helm,
                registry,
                bridgeAlerts,
                HullCameraPowerPort.ofAllocation(allocation),
                knowledge,
                targetDesignations,
                viewerSelections,
                Optional.of(navigableContacts));
        bridgeStatus.attachEngagements(engageAll);
        bridgeStatus.attachTargeting(targetSolutions);
        bridgeStatus.attachSensorSweep(sensorSweep);
        bridgeStatus.attachEmergencyPower(power.emergency());
        BridgeStationBridge.installEnvironmentViews(this::environmentReadout);
        // ADR-0147: the crew's own automation rules, pressed from server seats at the consoles their actions need and
        // yielding every console to anybody else; last in the chain, so every other automation is asked first.
        dev.voidcraft.bootstrap.automation.ShipAutomationReadings automationReadings =
                new dev.voidcraft.bootstrap.automation.ShipAutomationReadings(
                        new dev.voidcraft.bootstrap.automation.ShipAutomationReadings.Sources(shipAlerts,
                                shipConditions, combatStatus, shields, atmosphereGas, reactors, helm, engageAll,
                                returnFire, iff, registry, bridgeStatus));
        dev.voidcraft.application.automation.ShipAutomationRules automationRules =
                new dev.voidcraft.application.automation.ShipAutomationRules(
                        new dev.voidcraft.application.automation.ShipAutomationRules.Ports(stationGateway, stations,
                                ships.directory(), automationBook, automationReadings, matchSides, courseKeeper));
        stationGateway.useLeaseYield(crewActions.over(dev.voidcraft.application.station.LeaseYield.first(
                engageAll, courseKeeper, returnFire, automationRules)));
        dev.voidcraft.bootstrap.automation.AutomationConsoleProjector automationProjector =
                new dev.voidcraft.bootstrap.automation.AutomationConsoleProjector(
                        new dev.voidcraft.bootstrap.automation.AutomationConsoleProjector.Sources(automationBook,
                                automationRules, engageAll, returnFire, courseKeeper, helm, pointDefense, reactors,
                                matchSides, automationReadings,
                                () -> Optional.ofNullable(crews)
                                        .map(dev.voidcraft.application.crew.CrewTickDriver::crew),
                                ship -> Optional.ofNullable(lumen).map(computer -> computer.computers()
                                        .statusOf(ship))));
        BridgeStationBridge.installAutomationViews(ship -> automationProjector.view(ship, ships.tick()));
        // The ship computer names her breakers, doors and airlocks as the Automation Console's picker lists them.
        dev.voidcraft.adapter.fabric.computer.ComputerViews.installFixtures(ship -> {
            List<dev.voidcraft.adapter.fabric.computer.ComputerViews.Fixture> fixtures = new java.util.ArrayList<>();
            for (dev.voidcraft.model.automation.AutomationActionKind kind : List.of(
                    dev.voidcraft.model.automation.AutomationActionKind.DOOR,
                    dev.voidcraft.model.automation.AutomationActionKind.AIRLOCK,
                    dev.voidcraft.model.automation.AutomationActionKind.BREAKER)) {
                for (dev.voidcraft.model.space.BlockCell cell : automationReadings.cellsOf(ship, kind,
                        dev.voidcraft.adapter.fabric.computer.ComputerViews.MAX_PER_KIND)) {
                    automationReadings.componentAt(ship, cell, kind).ifPresent(key -> fixtures.add(
                            new dev.voidcraft.adapter.fabric.computer.ComputerViews.Fixture(kind, cell,
                                    key.value())));
                }
            }
            return fixtures;
        });
        // Issue #42 (ADR-0169 D7): a Helm seat's navigation map, projected from her ship's own charts.
        BridgeStationBridge.installNavMaps((ship, request) -> {
            dev.voidcraft.bootstrap.navigation.NavigationRuntime running = navigation;
            if (running == null) {
                throw new IllegalStateException("navigation is not running");
            }
            return running.map(ship, request);
        });
        // ADR-0148: a Defense Console's seat is shown its own ship's hull field report.
        dev.voidcraft.domain.hullfield.HullFieldSystem defenseFields = hullFields;
        // Plan section 5.8: the Defense console also sets the ship's transport inhibitors, so its report lists them.
        BridgeStationBridge.installDefenseViews(ship -> defenseFields == null ? Optional.empty()
                : defenseFields.report(ship).map(report -> report.withInhibitors(inhibitorRows(ship))));
        automationBooks = automationBook;
        automationEngines = automationRules;
        BridgeStationBridge.install(stationGateway, bridgeStatus);
        TacticalFleetChannel.install(new dev.voidcraft.bootstrap.bridge.TacticalFleetAccess(
                knowledge, iff, matchSides, bridgeStatus, ships::tick, (ship, player) -> {
                    var host = survivalOwnership;
                    return host != null && host.book().ownerOf(ship).filter(player::equals).isPresent();
                }, ship -> {
                    ScenarioManager manager = scenarioManager;
                    return manager == null ? "" : manager.active().stream()
                            .flatMap(run -> run.context().ships().stream())
                            .filter(vessel -> vessel.key().equals(ship))
                            .map(vessel -> vessel.name()).findFirst().orElse("");
                }));
        BridgeStationBridge.installClock(clock);
        // The orientation dialog measures reach to where a ship's block is now, through her live frame,
        // not to where the player stood when it opened: she may have flown a kilometre since.
        dev.voidcraft.adapter.fabric.orientation.OrientationRegistrations.PlacedBlockLocator placedBlocks =
                (dimension, placement) -> stationGateway.siteOfPlacedBlock(dimension, placement)
                        .flatMap(site -> {
                            var frame = ships.state().frameOf(site.ship());
                            return frame.isAvailable()
                                    ? Optional.of(frame.orElseThrow().toWorld(site.cell().centreInModel()))
                                    : Optional.empty();
                        });
        dev.voidcraft.adapter.fabric.orientation.OrientationRegistrations.installLocator(placedBlocks);
        // The appearance tool measures reach to a selection the same way.
        dev.voidcraft.adapter.fabric.appearance.AppearanceService.installLocator(placedBlocks);
        // Issue #281: a turbolift pad is read from the component index and ridden to through her
        // live frame, the same way; the gateway re-checks every ride on the server thread.
        dev.voidcraft.adapter.fabric.transit.TurboliftRegistrations.install(
                new dev.voidcraft.application.transit.TurboliftGateway(ships.locator(), ships.state(),
                        ships.blocks(), ships.proximity(), registry,
                        (ship, dimension, cell) -> dev.voidcraft.adapter.fabric.transit.TurboliftRegistrations
                                .labelAt(server, dimension, cell)));
        // Issue #39, ADR-0163: before any ship can activate, a transfer the last run left unresolved is fenced and its
        // owner proved from the live world. The ship it names is read from the journal on its own, so the promotion
        // gate fails closed: if the runtime cannot start, that ship stays fenced rather than resuming unproved.
        java.nio.file.Path planetWorld = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT);
        planetHeld = dev.voidcraft.bootstrap.planet.PlanetRecoveryGuard.inspectSelectedWorld(planetWorld).state()
                .flatMap(dev.voidcraft.model.planet.PlanetTransfer.JournalState::active)
                .map(record -> record.manifest().fenced().ship()).orElse(null);
        try {
            planet = dev.voidcraft.bootstrap.planet.PlanetRuntime.start(server, ships, registry, power,
                    (body, tick) -> {
                        dev.voidcraft.bootstrap.space.SpaceRuntime running = space;
                        return running == null ? java.util.Optional.empty() : running.planetGeometry(body, tick);
                    }, planetWorld);
        } catch (RuntimeException failure) {
            planet = null;
            LOGGER.error("Issue #39 planet transfers could not start; none will be admitted"
                    + (planetHeld == null ? "" : " and " + planetHeld + " stays fenced"), failure);
        }
        dev.voidcraft.bootstrap.planet.PlanetRuntime composedPlanets = planet;
        if (composedPlanets != null) {
            // Issue #41, ADR-0170: the production request path. Its switches, what it reads of a ship's condition and
            // engagement, where crew progress goes, and how every system that keeps ship state says it crosses.
            composedPlanets.useConfig(dev.voidcraft.bootstrap.planet.PlanetConfig.load(
                    net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir()));
            composedPlanets.useHooks(new dev.voidcraft.bootstrap.planet.PlanetRuntime.Hooks(
                    ship -> combatStatus.status(ship) == dev.voidcraft.model.combat.ShipCombatStatus.DESTROYED,
                    ship -> matchSides.sideOf(ship).isPresent()
                            ? Optional.of("she is fighting a match") : Optional.empty(),
                    dev.voidcraft.adapter.fabric.planet.PlanetTransitionPacket::send));
            // ADR-0181: ENTER ORBIT is flown. The interception reads her thrusters' acceleration from the Helm, flies
            // the Helm's INTERCEPT autopilot, and steps its prediction by each body's analytic speed bound.
            composedPlanets.useInterception(new dev.voidcraft.bootstrap.planet.PlanetRuntime.Interception() {
                @Override
                public java.util.OptionalDouble acceleration(dev.voidcraft.model.ship.ShipKey ship) {
                    return helm.interceptAcceleration(ship);
                }

                @Override
                public java.util.OptionalDouble speedBound(dev.voidcraft.model.celestial.CelestialKey body) {
                    dev.voidcraft.bootstrap.space.SpaceRuntime running = space;
                    return running == null ? java.util.OptionalDouble.empty() : running.centreSpeedBound(body);
                }

                @Override
                public boolean flying(dev.voidcraft.model.ship.ShipKey ship) {
                    return helm.autopilotOrderOf(ship).filter(order -> order.mode()
                            == dev.voidcraft.model.helm.AutopilotMode.INTERCEPT).isPresent();
                }

                @Override
                public void release(dev.voidcraft.model.ship.ShipKey ship, dev.voidcraft.model.time.TickStamp tick) {
                    helm.releaseIntercept(ship, tick);
                }

                @Override
                public boolean resume(dev.voidcraft.model.ship.ShipKey ship, long tokenId,
                        dev.voidcraft.model.time.TickStamp tick) {
                    return helm.resumeIntercept(ship, tokenId, tick);
                }
            });
            // ADR-0170 A6: /helm orbit asks for the body the ship is on or nearest to, not always Earth.
            dev.voidcraft.adapter.fabric.bridge.HelmChatCommands.useBodyResolver(composedPlanets::bodyFor);
            // ADR-0170 Amendment 1: an arrived hull is held still until her field holds every player she carries.
            composedPlanets.useCrewCarriage((player, ship) -> {
                dev.voidcraft.bootstrap.gravity.CrewGravityHook gravity = crewGravity;
                Optional<Long> engine = ships.engineIdFor(ship);
                return gravity != null && engine.isPresent()
                        && gravity.holding(player.getUUID()).equals(engine);
            }, player -> {
                dev.voidcraft.bootstrap.gravity.CrewGravityHook gravity = crewGravity;
                return gravity == null ? "no gravity hook" : gravity.judged(player.getUUID());
            }, (player, ship, feet) -> {
                dev.voidcraft.bootstrap.gravity.CrewGravityHook gravity = crewGravity;
                if (gravity != null) {
                    gravity.placed(player, ship, feet);
                }
            });
            composedPlanets.useHeldFeet((player, ship) -> {
                dev.voidcraft.bootstrap.gravity.CrewGravityHook gravity = crewGravity;
                Optional<Long> engine = ships.engineIdFor(ship);
                return gravity == null || engine.isEmpty() ? Optional.empty()
                        : gravity.heldFeet(player, engine.get());
            });
            dev.voidcraft.bootstrap.planet.PlanetCompatibility.register(composedPlanets.compatibility(),
                    new dev.voidcraft.bootstrap.planet.PlanetCompatibility.Sources(
                            // ADR-0181: the interception's own autopilot is how an orbit entry is flown, not a
                            // course a crossing would cut short.
                            ship -> helm.autopilotOrderOf(ship).filter(order -> order.mode()
                                    != dev.voidcraft.model.helm.AutopilotMode.OFF && order.mode()
                                    != dev.voidcraft.model.helm.AutopilotMode.INTERCEPT)
                                    .map(order -> order.mode().name()),
                            tractors::towing,
                            ship -> !tractors.heldBy(ship).isEmpty(),
                            ship -> {
                                dev.voidcraft.domain.transporter.TransportOperations ops = transportOperations;
                                return ops != null && ops.viewsOf(ship).stream()
                                        .anyMatch(view -> view.stage().isPresent());
                            }));
        }
        // Issue #43, ADR-0171: the warp drive. It reads committed state from every system it guards on, and the hull
        // moves it makes go through the adapter's fenced native move only after its journal entry is on disk.
        try {
            warp = dev.voidcraft.bootstrap.warp.WarpRuntime.start(server, ships,
                    new dev.voidcraft.bootstrap.presentation.WarpCoilProjection(server, ships),
                    new dev.voidcraft.bootstrap.presentation.WarpCoreProjection(server, ships),
                    new dev.voidcraft.bootstrap.presentation.WarpScannerProjection(server, ships),
                    new dev.voidcraft.bootstrap.warp.WarpRuntime.Sources(registry, allocation, reactors,
                            shipConditions, combatStatus, () -> {
                                dev.voidcraft.bootstrap.navigation.NavigationRuntime running = navigation;
                                return running == null ? Optional.empty() : Optional.of(running.service());
                            }, helm,
                            ship -> {
                                List<String> blockers = new java.util.ArrayList<>();
                                if (tractors.towing(ship) || !tractors.heldBy(ship).isEmpty()) {
                                    blockers.add("tractor link");
                                }
                                dev.voidcraft.domain.transporter.TransportOperations ops = transportOperations;
                                if (ops != null && ops.viewsOf(ship).stream()
                                        .anyMatch(view -> view.stage().isPresent())) {
                                    blockers.add("transport in flight");
                                }
                                // The owner's ruling (2026-11-22): a ship cannot go to warp while cloaked.
                                dev.voidcraft.domain.hullfield.HullFieldSystem fields = hullFields;
                                if (fields != null && fields.hidingMode(ship)
                                        == dev.voidcraft.model.hullfield.StealthMode.CLOAK) {
                                    blockers.add("cloak engaged");
                                }
                                return blockers;
                            },
                            ship -> matchSides.sideOf(ship).isPresent(),
                            stationProtocol::sessionsOf,
                            (ship, text) -> dev.voidcraft.bootstrap.warp.WarpCrewMessages.send(server, ships, ship,
                                    text),
                            ship -> shipAlerts.raise(ship, dev.voidcraft.model.alert.ShipAlertKind.MAN_OVERBOARD,
                                    Optional.empty(), dev.voidcraft.model.bridge.AlertLevel.CRITICAL,
                                    BridgeStationBridge.simulationTick(server.getTickCount())),
                            // ADR-0171 Amendment 5: the emergency override's typed alerts, at each kind's own level.
                            (ship, kind) -> shipAlerts.raise(ship, kind, Optional.empty(), kind.defaultLevel(),
                                    BridgeStationBridge.simulationTick(server.getTickCount()))),
                    server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT),
                    dev.voidcraft.bootstrap.warp.WarpConfig.load(
                            net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir()));
            dev.voidcraft.bootstrap.warp.WarpRuntime composedWarp = warp;
            // A ship deleted at warp ends her warp, in whatever state it is, for everyone told it began: seen live
            // (2026-12-28), a scenario stopped in transit left her crew told she was at warp until the game closed.
            ships.lifecycle().addLifecycleListener(transition -> {
                if (transition.to() == ShipLifecycleState.RETIRED) {
                    composedWarp.retired(transition.after().ship());
                }
            });
            dev.voidcraft.bootstrap.navigation.NavigationRuntime navigating = navigation;
            if (navigating != null) {
                // ADR-0169 D5's hook, as #43 was to supply it: each ship's star map plans with her own drive.
                navigating.service().useShipCosts(composedWarp::costsOf);
                // ADR-0181: a jump to an enterable body drops out on its track just outside its capture line.
                composedWarp.useCaptureRadius(body -> composedPlanets == null ? java.util.OptionalDouble.empty()
                        : composedPlanets.captureRadiusOf(body));
                // The owner's 2026-11-23 request: an in-system jump to a planet goes on into its orbit.
                composedWarp.useArrivalHook((ship, leg) -> dev.voidcraft.bootstrap.warp.WarpPlanetEntry.arrived(
                        server, navigating.service(), ship, leg, body -> composedPlanets != null
                                && composedPlanets.bindings().stream().anyMatch(b -> b.body().equals(body)),
                        (key, text) ->
                                dev.voidcraft.bootstrap.warp.WarpCrewMessages.send(server, ships, key, text)));
                // Issue #43: the star map marks where anyone fell out of her bubble.
                navigating.useOverboard(ship -> composedWarp.overboard().stream()
                        .filter(fallen -> fallen.ship().equals(ship))
                        .map(fallen -> new dev.voidcraft.replication.navigation.NavMapProjector.Overboard(
                                fallen.lane(), fallen.from(), fallen.permille(), fallen.name()))
                        .toList());
                // The master plan's section 8: the map's warp layer is what her own warp scanner reads.
                navigating.useWarpTraces(composedWarp::warpTraces);
            }
        } catch (RuntimeException failure) {
            warp = null;
            LOGGER.error("Issue #43 warp could not start; no ship will be armed", failure);
        }
        // Issue #37, ADR-0025: voidcraft:space's registry, residency and sky. A space.dat that will
        // not load leaves space off for this run and the file untouched, as every store below does.
        try {
            // ADR-0109 D11: a tracked vessel's ship is read through the Ship API ports only, here and nowhere else.
            dev.voidcraft.application.space.VesselPoses vesselPoses = new dev.voidcraft.application.space.VesselPoses(
                    ships.directory(), ships.state(), ships.blocks(),
                    dev.voidcraft.adapter.fabric.space.SpaceDimension.KEY);
            space = dev.voidcraft.bootstrap.space.SpaceRuntime.start(server,
                    new dev.voidcraft.bootstrap.space.SpaceRuntime.VesselShips() {
                        @Override
                        public Optional<ShipKey> aboard(net.minecraft.server.level.ServerPlayer player) {
                            return ships.shipCarrying(player);
                        }

                        @Override
                        public boolean exists(ShipKey ship) {
                            return vesselPoses.exists(ship);
                        }

                        @Override
                        public java.util.Map<ShipKey, dev.voidcraft.model.content.VesselPose> poses(
                                java.util.Collection<ShipKey> wanted) {
                            return vesselPoses.poses(wanted);
                        }
                    });
            // ADR-0169 D2: navigation reads the registry space booted, and the charts are built over it now.
            dev.voidcraft.bootstrap.space.SpaceRuntime booted = space;
            dev.voidcraft.domain.navigation.NavigationSpace bootedSpace = booted.navigationSpace();
            try {
                navigation.attach(() -> Optional.of(booted.registry()), () -> Optional.of(bootedSpace),
                        booted::lookOf);
                // ADR-0194: every sky names the galaxy its player stands in, from the charts.
                dev.voidcraft.domain.navigation.NavigationService charts = navigation.service();
                booted.useGalaxyAt(charts::galaxyAt);
            } catch (RuntimeException failure) {
                LOGGER.error("Voidcraft navigation could not attach to space; the Helm map shows no charts this run",
                        failure);
            }
            // ADR-0109 D7: a player's block change in a realized object marks it modified.
            dev.voidcraft.adapter.fabric.space.SpaceFootprintWatch.install((x, y, z) -> {
                dev.voidcraft.bootstrap.space.SpaceRuntime running = space;
                if (running != null) {
                    running.onBlockTouched(x, y, z);
                }
            });
            // Issue #414, ADR-0111: a vessel content declares with a spawn is built once, from its template, and
            // found again by its label after a restart. Production, not a developer command: only the two commands
            // that look at it and despawn it sit behind the developer flag. Its own failure to start leaves space
            // running: the sky, the content and the saves of space do not depend on it.
            dev.voidcraft.bootstrap.vessel.VesselRuntime vesselRuntime = null;
            try {
                vesselRuntime = dev.voidcraft.bootstrap.vessel.VesselRuntime.start(server,
                        server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("voidcraft"),
                        new dev.voidcraft.bootstrap.vessel.VesselRuntime.ShipPorts(ships.directory(), ships.state(),
                                ships.blocks()),
                        ships.construction(),
                        new dev.voidcraft.bootstrap.vessel.AtmosphereArrivalHold(atmosphereGas),
                        space.vesselBindings());
                vessels = vesselRuntime;
                space.onCatalog(vesselRuntime::onCatalog);
            } catch (RuntimeException failure) {
                vessels = null;
                if (vesselRuntime != null) {
                    try {
                        vesselRuntime.shutdown();
                    } catch (RuntimeException ignored) {
                        // The runtime that failed to start is being put away; its own failure is the one reported.
                    }
                }
                LOGGER.error("Voidcraft vessel spawning did not start; space runs without it this run", failure);
            }
        } catch (RuntimeException failure) {
            space = null;
            vessels = null;
            LOGGER.error("Voidcraft space did not start; voidcraft/space.dat was left in place and "
                    + "no sky will be sent this run", failure);
        }
        // ADR-0079: artificial gravity holds the crew to the deck while a served generator's field
        // reaches them; the rule is CrewGravityService's, the hook tells each client its own state.
        dev.voidcraft.bootstrap.presentation.EmissiveStateProjection glowProjection =
                new dev.voidcraft.bootstrap.presentation.EmissiveStateProjection(server, ships);
        emissive = glowProjection;
        // A stealthed ship's dents and collision effects are kept from everyone not aboard her (ADR-0148 D5).
        java.util.function.BiPredicate<ShipKey, java.util.UUID> hiddenFromPlayer = (ship, player) -> {
            var defense = hullFieldReplication;
            return defense != null && defense.hiddenFrom(ship, player);
        };
        dents = new dev.voidcraft.bootstrap.presentation.DentProjection(server, ships, damageState, hiddenFromPlayer);
        dev.voidcraft.domain.collision.CollisionCueBook cueBook = collisionCues;
        collisionEvents = cueBook == null ? null
                : new dev.voidcraft.bootstrap.presentation.CollisionEventProjection(server, ships, cueBook,
                        hiddenFromPlayer);
        ships.lifecycle().addLifecycleListener(transition -> {
            if (transition.to() == ShipLifecycleState.RETIRED) {
                glowProjection.forget(transition.after().ship());
            }
        });
        // ADR-0182 and ADR-0171 D2: a ship away in warp is in her corridor slot, and is drawn there by nobody.
        java.util.function.Predicate<dev.voidcraft.model.ship.ShipKey> awayInWarp = key -> {
            dev.voidcraft.bootstrap.warp.WarpRuntime drives = warp;
            return drives != null && dev.voidcraft.domain.farhull.FarHullSight.awayInWarp(
                    drives.recordOf(key).state());
        };
        // ADR-0148 D5: a warp event says where she is, and a client draws her there; one hidden from a player is
        // withheld from them.
        dev.voidcraft.bootstrap.warp.WarpRuntime warpDrives = warp;
        if (warpDrives != null) {
            warpDrives.hiddenFrom(hiddenFromPlayer);
        }
        // ADR-0187: the one exception to the corridor's blindness, the ships of a break-in shown to each other's crews.
        java.util.function.Supplier<dev.voidcraft.domain.farhull.FarHullSight.BreachView> breachHulls = () -> {
            dev.voidcraft.bootstrap.warp.WarpRuntime drives = warp;
            return drives == null ? dev.voidcraft.domain.farhull.FarHullSight.BreachView.NONE : drives.breachHulls();
        };
        farHulls = new dev.voidcraft.bootstrap.farhull.FarHullRuntime(server, ships, hiddenFromPlayer, awayInWarp,
                breachHulls, dev.voidcraft.bootstrap.farhull.FarHullConfig.load(
                        net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir()));
        // Issue #1002: distant terrain for players on this server (and on an integrated one opened to LAN).
        dev.voidcraft.adapter.fabric.terrain.RemoteTerrainService.install(
                new dev.voidcraft.adapter.fabric.terrain.RemoteTerrainService(server,
                        dev.voidcraft.adapter.fabric.terrain.RemoteTerrainService.Config.load(
                                net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir())));
        gravityServer = server;
        residencyShips = ships;
        crewGravity = new dev.voidcraft.bootstrap.gravity.CrewGravityHook(ships, ships,
                new dev.voidcraft.application.gravity.CrewGravityService(ships.state(), ships.blocks(),
                        new dev.voidcraft.domain.gravity.ArtificialGravity(registry,
                                dev.voidcraft.domain.gravity.GravityPowerPort.ofAllocation(allocation))));
        dev.voidcraft.domain.gravity.GravityPowerPort damperPower =
                dev.voidcraft.domain.gravity.GravityPowerPort.ofAllocation(allocation);
        dampers = new dev.voidcraft.domain.gravity.DamperBook(registry, damperPower,
                () -> collisionConfig().dampers(),
                dev.voidcraft.domain.gravity.DamperBook.TransientPort.proportionalTo(damperPower));
        dev.voidcraft.bootstrap.collision.ContactEpisodeRuntime crewEpisodes = contactEpisodes;
        if (crewEpisodes != null) {
            DamageProtectionRuntime crewProtection = protection;
            crewEffects = new dev.voidcraft.bootstrap.collision.CrewEffectsHook(crewEpisodes.book(),
                    this::collisionConfig, (target, provenance) -> {
                        var verdict = crewProtection.policy().evaluateContact(target, provenance);
                        return verdict.allowed() ? Optional.empty() : Optional.of(verdict.reason());
                    }, ships, () -> crewGravity,
                    new dev.voidcraft.domain.collision.CrewEffects(dampers, () -> dev.voidcraft.domain.collision
                            .CrewJolt.Ratings.DEFAULTS));
        }
        dev.voidcraft.bootstrap.gravity.CrewGravityHook placing = crewGravity;
        // ADR-0107: the air a player breathes is the compartment their head is in, judged by
        // ADR-0034's pressure and oxygen; outside every compartment, the dimension's own air.
        crewLifeSupport = new dev.voidcraft.bootstrap.lifesupport.CrewLifeSupportHook(ships,
                new dev.voidcraft.application.lifesupport.CrewAir(ships.state(),
                        new dev.voidcraft.application.lifesupport.CrewAir.Rooms() {
                            @Override
                            public Optional<dev.voidcraft.model.atmosphere.CompartmentLookup> lookup(
                                    ShipKey ship) {
                                // A published view exists from registration, empty until classified, and
                                // gas is VACUUM until reconciled: a review found both read as "no air" on
                                // a ship that had just loaded. Until the gas is reconciled, not known yet.
                                if (!atmosphereGas.reconciled(ship)) {
                                    return Optional.empty();
                                }
                                return atmosphere.published(ship)
                                        .map(dev.voidcraft.model.atmosphere.CompartmentPublishedView::lookup);
                            }

                            @Override
                            public Optional<dev.voidcraft.model.atmosphere.CompartmentAtmosphereStatus> status(
                                    ShipKey ship, dev.voidcraft.model.atmosphere.CompartmentId compartment) {
                                return atmosphereGas.status(ship, compartment);
                            }
                        }),
                placing::holds,
                // ADR-0107 D5: crew breathing a compartment's air use up its oxygen.
                (ship, breathed) -> atmosphereGas.respire(ship, breathed),
                // ADR-0109 D10: what the ion currents push a weightless player at a place.
                point -> {
                    dev.voidcraft.bootstrap.space.SpaceRuntime running = space;
                    return running == null ? dev.voidcraft.model.space.WorldVector.ZERO
                            : running.ionAcceleration(point);
                });
        dev.voidcraft.adapter.fabric.transit.TurboliftRegistrations.onArrival(
                (rider, arrived) -> placing.placed(rider, arrived.ship(), arrived.shipFeet()));
        // ADR-0129 D5: a player stood up from a chair is put on the deck through her live frame, and told the
        // ship-frame point exactly as a turbolift arrival is.
        dev.voidcraft.adapter.fabric.seat.SeatRegistrations.install(
                new dev.voidcraft.application.seat.SeatGateway(ships.locator(), ships.state(), ships.blocks()),
                (player, stand) -> placing.placed(player, stand.ship(), stand.shipFeet()));
        FireResultReplicationHook fireResults =
                new FireResultReplicationHook(server, ships, stationProtocol, fireResultLedger);
        BridgeStationBridge.installFireFeedback(fireResults);
        // ADR-0159: the Bug Recorder watches the gateway, the drain and the fire-result sink; it decides nothing.
        bugRecorder = new dev.voidcraft.bootstrap.bugreport.BugRecorderService(server, stationGateway, fireResults,
                () -> {
                    dev.voidcraft.bootstrap.scenario.ShipSpawnService spawns = spawnService;
                    return spawns == null ? java.util.List.of("no ship spawn service") : spawns.spawned();
                });
        BridgeStationBridge.installCourseKeeping(courseKeeper);
        // Issue #127: the breaker is the one placed power block whose presentation is not fixed
        // at placement, so its block entity needs the same kind of bootstrap-supplied read
        // callback a physical console does (ADR-0002 D1) — this is that seam for the registry.
        // Carries its own StationGateway reference (the same instance BridgeStationBridge holds)
        // rather than making a power block reach into the station package for a capability that
        // has nothing to do with bridge consoles.
        PowerBlockBridge.install(stationGateway, new PowerBlockStatusSourceImpl(registry));
        DecompressionReplicationHook decompressionReplication =
                new DecompressionReplicationHook(
                        server, ships, stationProtocol, decompression, hazards, Optional.of(repairs));
        // Issue #110: the bridge alert list and the station readouts now have a production caller.
        // The same committed state BridgeStatusSourceImpl encodes into the vanilla console arrays
        // also travels as a role-scoped Voidcraft packet, so what a seat may see is decided by the
        // server's permission table rather than by which block a player is standing at.
        // ADR-0061: the Captain's whole-ship systems display travels on the same entitlement frame,
        // projected from the systems the server already holds and nothing computed for it.
        ShipSystemsSources shipSystems = ShipSystemsWiring.sources(
                registry, shields, power, allocation, reactors, atmosphereGas, atmosphere,
                ships.directory(), ships.blocks(), damageState,
                ship -> repairs.destroyedBlockCells(ship).size(),
                // ADR-0158: and her polarization, emitters, cloaking devices, breach fields and stealth field.
                ShipSystemsWiring.defense(() -> hullFields)).withEnvironment(ship -> environmentReadout(ship).map(
                        readout -> new dev.voidcraft.contract.systems.SystemsEnvironment(
                                java.util.Arrays.stream(readout.words()).boxed().toList())));
        BridgeReadoutReplicationHook bridgeReadouts = new BridgeReadoutReplicationHook(
                server, ships, stationProtocol, bridgeAlerts, helm, registry, reactors, stations,
                shields, hazards, repairs, shieldPower, allocation, shipSystems,
                Optional.of(decompression), breachCells, Optional.of(shipConditions),
                Optional.of(navigableContacts), seatAim);
        // Issue #276 (tractor T4): the Tactical Tractor page's rows ride the seat's readiness report.
        bridgeReadouts.useTractors(tractors, SeatContacts.of(knowledge, targetDesignations),
                bridgeStatus::designatedTarget);
        // Issue #685 (E3): each Helm is answered with her hull's last collision for ten seconds.
        dev.voidcraft.replication.bridge.RecentImpacts helmImpacts = recentImpacts;
        if (helmImpacts != null) {
            bridgeReadouts.useImpacts(helmImpacts::of);
        }
        // Issue #685 (E3): each seated Helm is warned of what her own sensors hold and the ground along her velocity,
        // computed once a tick per ship whose Helm is answered; the ground probe loads no chunk.
        HullExtentSource helmExtent = HullExtentSource.ofShields(shieldSnapshots, NOMINAL_HULL_SIZE_METRES);
        dev.voidcraft.domain.collision.HelmCollisionWatch helmWatch = new dev.voidcraft.domain.collision
                .HelmCollisionWatch(ship -> helm.lastSample(ship).flatMap(sample -> {
                    var handle = ships.directory().resolve(ship);
                    if (!handle.isAvailable()) {
                        return Optional.empty();
                    }
                    return ships.state().frameOf(handle.orElseThrow()).value()
                            .map(frame -> new dev.voidcraft.domain.collision.HelmCollisionWatch.Own(frame.dimension(),
                                    sample.position(), sample.linearVelocityMetresPerSecond(),
                                    helmExtent.sizeMetres(ship).orElse(NOMINAL_HULL_SIZE_METRES) / 2));
                }),
                new dev.voidcraft.bootstrap.collision.SensedCollisionContacts(knowledge),
                new dev.voidcraft.bootstrap.collision.WorldTerrainProbe(server));
        bridgeReadouts.useWarnings(ship -> helmWatch.of(ship, server.getTickCount())
                .map(dev.voidcraft.replication.bridge.HelmWarnings::project));
        // Issue #682 (D6): Engineering reads each generator's damper as the inspector does.
        dev.voidcraft.domain.gravity.DamperBook damperRows = dampers;
        if (damperRows != null) {
            bridgeReadouts.useDampers(ship -> damperRows.view(ship, ships.tick().tick()).stream()
                    .map(row -> {
                        int pulse = dev.voidcraft.contract.bridge.DamperRowProjection.decis(row.capacity().pulse());
                        return new dev.voidcraft.contract.bridge.DamperRowProjection(row.generator().value(),
                                dev.voidcraft.contract.bridge.DamperRowProjection.decis(row.capacity().acceleration()),
                                pulse, Math.min(pulse,
                                        dev.voidcraft.contract.bridge.DamperRowProjection.decis(row.headroom())),
                                dev.voidcraft.contract.bridge.DamperRowProjection.permille(row.served()),
                                dev.voidcraft.contract.bridge.DamperRowProjection.permille(row.health()));
                    }).toList());
        }
        // Issue #161: the typed ship alerts, aggregated before they are projected, routed by the
        // station permission table, and delivered to seated crew and to crew standing aboard.
        ShipAlertReplicationHook shipAlertReplication = new ShipAlertReplicationHook(
                server, ships, stationProtocol, shipAlerts,
                new ShipAlertConditions(shipConditions));
        // ADR-0066: each ship's Tactical seat's own picture, shown on its main viewscreens to the
        // players standing where they can read them.
        TacticalPictureReplicationHook tacticalPictureReplication =
                new TacticalPictureReplicationHook(server, ships, bridgeStatus.displays());

        // Issue #157: the committed propulsion solution reaches a client as exhaust, and as
        // nothing else. The hook supplies the frame and the addresses; what may be published is
        // ThrusterPlumeProjector's decision and when it is published is
        // ThrusterPlumeCoordinator's, both of which are unit-tested without a server.
        ThrusterPlumeBroadcastHook thrusterPlumes =
                new ThrusterPlumeBroadcastHook(server, ships, propulsion::solutionOf);
        // ADR-0073: a committed tractor link reaches a client as a beam and as nothing else — no
        // ShipKey, force, power or fault. The hook is told each latch, mode change and end in P8 and
        // publishes in P10; what is shown is TractorBeamProjector's and when is TractorBeamCoordinator's.
        // Tractor v2: a hull let go with her own power on is heard switching her lamps back on.
        TractorBeamBroadcastHook tractorBeams = new TractorBeamBroadcastHook(server, ships, tractors,
                ship -> allocation.last(ship).map(view -> view.flows().values().stream()
                        .anyMatch(flow -> flow.generation() + flow.storageDischarge() > 0)).orElse(false));
        tractors.addLinkHook(tractorBeams);
        tractors.addGroupHook(tractorBeams);
        // The owner's Aeternum bug: an Operations console draws her emitters' cones from their states, which a client
        // forgets when nothing refreshes them, as on a cold ship. A ship with an Operations seat open on her is kept
        // fresh. Bounded by the active ships and their sessions.
        tractorBeams.watchFrom(() -> {
            List<ShipKey> watched = new java.util.ArrayList<>();
            for (var handle : ships.directory().activeShips()) {
                if (stationProtocol.sessionsOf(handle.ship()).stream().anyMatch(session -> !session.serverSeat()
                        && session.state() == dev.voidcraft.model.station.SessionState.OPEN
                        && session.role().equals(StationRoles.OPERATIONS))) {
                    watched.add(handle.ship());
                }
            }
            return watched;
        });

        // Issue #35's outstanding gap: ScienceProjector and ContactProjector were built and
        // unit-tested with no production caller. That caller is below; this lookup is hoisted here
        // because the decoy merge needs the same envelope. It reuses SensorSuiteIndex/SensorSweep's
        // own runtime rather than reading the registry a second time, so a ship's reported
        // "reachable tier", the depth its sweep just earned, and the depth a decoy can reach in its
        // plot are all the identical envelope.
        ScienceReplicationHook scienceReplication = new ScienceReplicationHook(
                server,
                knowledge,
                targetDesignations,
                targetSolutions,
                sensorEnvelopeOf,
                new ContactProjector(DecayPolicy.DEFAULT),
                new ScienceProjector(ScanThresholds.DEFAULT),
                TargetSolutionTuning.DEFAULT.analysisFreshTicks(),
                new LockProjector(),
                Optional.of(lockRegistry),
                // The band a crew is shown is measured off their own hull's suite, never off the
                // emitter. Reading the field rather than a stored number is what keeps the coarse
                // view and the exact one from drifting apart.
                ship -> interference.againstSuite(ship, ships.tick()),
                // Issue #156: how the hull's point-defense array is set, read from the same committed
                // component state setMode writes, so the Tactical readout can never disagree with
                // the mode a mount is actually in. Only a seat holding the WEAPONS domain is shown it.
                pointDefense::modeCounts);
        // Task #53: a server seat's report is the viewscreen's to show and no player's.
        scienceReplication.useServerSeats(sensorObservers::serverSeat);
        // ADR-0134: contact shells beside the reports. The only place a decoy is told apart is here, server-side: the
        // shape behind one of an observer's decoys is its launcher's, read from that observer's own projections.
        scienceReplication.useSubsystemMaps(discoveredSubsystems);
        scienceReplication.useTacticalWiring(discoveredSubsystems, power);
        scienceReplication.useSilhouettes(new ScienceReplicationHook.Silhouettes(hullSilhouettes,
                new dev.voidcraft.replication.sensor.HullSilhouetteReplicator(hullSilhouettes),
                new dev.voidcraft.domain.ewar.DecoyShapes(spoofProjections)::shapeOf));
        // ADR-0095 Amendment 1: a Helm seat's circle round a hull it was shown is drawn round that silhouette, a
        // decoy's borrowed one included, so ENGAGE ALL comes within her guns' reach of a capital hull's plating.
        if (dev.voidcraft.bootstrap.navigation.SilhouetteStandoffSwitch.enabled()) {
            navigableContacts.useOutlines(new dev.voidcraft.domain.sensor.silhouette.SilhouetteOutlines(hullSilhouettes,
                    new dev.voidcraft.domain.ewar.DecoyShapes(spoofProjections)::shapeOf));
        }
        // ADR-0136: the ship computer. Its read tools answer only from what each seat is sent, so every hook that
        // delivers a per-observer projection also hands it to the computer's tap.
        dev.voidcraft.bootstrap.computer.LumenRuntime lumenRuntime = dev.voidcraft.bootstrap.computer.LumenRuntime
                .start(server, lumenConfig, ships, stationGateway, stationProtocol.permissions(), matchSides,
                        registry, allocation, helm, engageAll, consoleClaims,
                        ship -> Optional.ofNullable(warp).map(drive -> drive.assess(ship)),
                        ship -> Optional.ofNullable(planet).flatMap(planets -> planets.latestProgress(ship)),
                        ship -> Optional.ofNullable(warp).flatMap(drive -> drive.scanOf(ship)),
                        ship -> Optional.ofNullable(warp).map(drive -> drive.chasePageOf(ship)));
        lumen = lumenRuntime;
        bridgeReadouts.useLumen(lumenRuntime.seats());
        // ADR-0141 D5: each ship computer's own seat reads what its consoles would show, to the computer's tap only.
        dev.voidcraft.application.computer.ShipComputerSeats shipComputerSeats = lumenRuntime.shipSeats();
        bridgeReadouts.useLumenSeats(session -> shipComputerSeats.ownsSession(session.key()), stationGateway::claimsOf,
                observer -> shipComputerSeats.ownsActor(new dev.voidcraft.model.actor.ActorKey(observer)));
        scienceReplication.useLumenSeats(observer -> shipComputerSeats.ownsObserver(observer.value()));
        // A seat that closes is not an online player, so its readouts' delivery cursors are never cleared by a send;
        // the seat that opens again comes back under the same actor, and an unchanged readout would never reach the
        // computer's emptied tap. Forget its cursors as a disconnect does: the next seat is sent everything afresh.
        shipComputerSeats.onEnded(seat -> bridgeReadouts.disconnect(seat.actor()));
        fireResults.useLumenSeats(shipComputerSeats::ownsSession);
        shipComputerSeats.onEnded(seat -> fireResults.disconnect(seat.actor()));
        // ADR-0141 D4: a ship a run builds is named to her crew by the name she was built under.
        dev.voidcraft.bootstrap.scenario.ScenarioContext.useShipNamer(lumenRuntime::nameShip);
        shipAlertReplication.useLumen(lumenRuntime.seats());
        scienceReplication.useLumen(lumenRuntime.seats());
        fireResults.useLumen(lumenRuntime.seats());

        // Issue #39: a ship named by an unresolved planet transfer is never promoted by the ordinary path; only the
        // transfer's own resume (after its owner is proved) activates it, and then with rebuilt indexes.
        ships.setIndexPublicationGate(handle -> {
            dev.voidcraft.bootstrap.planet.PlanetRuntime planets = planet;
            dev.voidcraft.model.ship.ShipKey held = planetHeld;
            boolean fenced = planets == null || !planets.usable() ? handle.ship().equals(held)
                    : planets.holds(handle.ship());
            return discovery.readyForActivation(handle) && !fenced;
        });
        ships.setTransferIndexPublicationGate(discovery::readyForActivation);
        ComponentTickDriver tickDriver = new ComponentTickDriver(
                discovery, DISCOVERY_CELL_BUDGET, OWNERSHIP_COMPONENT_BUDGET);

        // Issue #315, ADR-0124 D5: the per-ship records of a match a dead server left are removed before any per-ship
        // store loads them, so no store holds them in memory to write back; the crash sweep removes the ships.
        int matchRecordsPruned = 0;
        try {
            java.nio.file.Path voidcraftWorld = server.getWorldPath(LevelResource.ROOT).resolve("voidcraft");
            matchRecordsPruned = dev.voidcraft.bootstrap.match.MatchShipRecords.pruneLeftBy(
                    new dev.voidcraft.bootstrap.match.MatchArenaLedger.FileStore(
                            voidcraftWorld.resolve("match").resolve("arena-ledger.properties")),
                    dev.voidcraft.bootstrap.match.MatchShipRecords.files(voidcraftWorld, PER_SHIP_STORES));
        } catch (RuntimeException failed) {
            LOGGER.error("Voidcraft could not remove the per-ship records a dead match left", failed);
        }

        Path componentDirectory = server.getWorldPath(LevelResource.ROOT)
                .resolve("voidcraft")
                .resolve("components");
        AsyncComponentPersistence persistence = new AsyncComponentPersistence(
                new FileComponentStore(componentDirectory, new ComponentCodec(componentTypes)),
                PERSISTENCE_CAPTURE_BUDGET);
        try {
            persistence.loadAll(registry);
        } catch (RuntimeException corruptOrUnsupported) {
            LOGGER.error(
                    "Voidcraft component state in {} could not be loaded; the files were left in place",
                    componentDirectory,
                    corruptOrUnsupported);
        }
        Path shieldDirectory = server.getWorldPath(LevelResource.ROOT)
                .resolve("voidcraft")
                .resolve("shields");
        // chasestage: written on a thread of their own; the playtest's server thread waited 854 ms in one force.
        dev.voidcraft.persistence.shield.WriteBehindShieldStore shieldFiles =
                new dev.voidcraft.persistence.shield.WriteBehindShieldStore(
                        new FileShieldStore(shieldDirectory, new ShieldCodec()), LOGGER::error);
        writeBehind.add(shieldFiles);
        ShieldPersister shieldPersister = new ShieldPersister(shieldFiles);
        try {
            shieldPersister.loadAll(shields);
        } catch (RuntimeException corruptOrUnsupported) {
            LOGGER.error(
                    "Voidcraft shield state in {} could not be loaded; the files were left in place",
                    shieldDirectory,
                    corruptOrUnsupported);
        }
        try {
            Path configDirectory = environmentConfigDirectory == null
                    ? server.getWorldPath(LevelResource.ROOT).resolve("config")
                    : environmentConfigDirectory;
            environment = dev.voidcraft.bootstrap.environment.EnvironmentHost.open(
                    server.getWorldPath(LevelResource.ROOT),
                    configDirectory,
                    System.getProperty(dev.voidcraft.model.environment.EnvironmentSwitch.PROPERTY),
                    serverConfig.arena());
        } catch (RuntimeException failed) {
            LOGGER.error("Voidcraft environmental engine did not start; ships will not heat", failed);
            environment = null;
        }
        Path powerDirectory = server.getWorldPath(LevelResource.ROOT)
                .resolve("voidcraft")
                .resolve("power");
        // ADR-0089: encoded and written on its own thread; a capital hull's grid made every tick it
        // changed tens of milliseconds longer on the server thread.
        PowerPersister powerPersister = PowerPersister.offThread(
                new FilePowerStore(powerDirectory, new PowerCodec()), PowerPersister.DEFAULT_CAPTURE_INTERVAL);
        try {
            powerPersister.loadAll(power);
        } catch (RuntimeException corruptOrUnsupported) {
            LOGGER.error(
                    "Voidcraft power state in {} could not be loaded; the files were left in place",
                    powerDirectory,
                    corruptOrUnsupported);
        }
        Path allocationDirectory = server.getWorldPath(LevelResource.ROOT)
                .resolve("voidcraft")
                .resolve("power-alloc");
        dev.voidcraft.persistence.power.WriteBehindPowerAllocationStore allocationFiles =
                new dev.voidcraft.persistence.power.WriteBehindPowerAllocationStore(
                        new FilePowerAllocationStore(allocationDirectory, new PowerAllocationFrameCodec()),
                        LOGGER::error);
        writeBehind.add(allocationFiles);
        PowerAllocationPersister allocationPersister = new PowerAllocationPersister(allocationFiles);
        try {
            allocationPersister.loadAll(allocation);
        } catch (RuntimeException corruptOrUnsupported) {
            LOGGER.error(
                    "Voidcraft allocation state in {} could not be loaded; the files were left in place",
                    allocationDirectory,
                    corruptOrUnsupported);
        }
        Path reactorDirectory = server.getWorldPath(LevelResource.ROOT)
                .resolve("voidcraft")
                .resolve("reactor");
        dev.voidcraft.persistence.power.WriteBehindReactorStore reactorFiles =
                new dev.voidcraft.persistence.power.WriteBehindReactorStore(
                        new FileReactorStore(reactorDirectory, new ReactorFrameCodec()), LOGGER::error);
        writeBehind.add(reactorFiles);
        ReactorPersister reactorPersister = new ReactorPersister(reactorFiles);
        try {
            reactorPersister.loadAll(reactors);
        } catch (RuntimeException corruptOrUnsupported) {
            LOGGER.error(
                    "Voidcraft reactor state in {} could not be loaded; the files were left in place",
                    reactorDirectory,
                    corruptOrUnsupported);
        }
        Path damageDirectory = server.getWorldPath(LevelResource.ROOT)
                .resolve("voidcraft")
                .resolve("damage");
        AsyncDamagePersistence damagePersistence = new AsyncDamagePersistence(
                new FileDamageStore(damageDirectory, new DamageCodec()));
        try {
            damagePersistence.loadAll(damageState, new TickStamp(server.getTickCount()));
        } catch (RuntimeException corruptOrUnsupported) {
            LOGGER.error(
                    "Voidcraft damage state in {} could not be loaded; the files were left in place",
                    damageDirectory,
                    corruptOrUnsupported);
        }
        Path atmosphereDirectory = server.getWorldPath(LevelResource.ROOT)
                .resolve("voidcraft")
                .resolve("atmosphere");
        AtmospherePersister atmospherePersister = new AtmospherePersister(
                new FileAtmosphereStore(atmosphereDirectory, new AtmosphereCodec()));
        try {
            atmospherePersister.loadAll((file, failure) -> LOGGER.error(
                    "Voidcraft atmosphere file {} in {} could not be read; it was left in place "
                            + "and that ship rebuilds with no breaches",
                    file,
                    atmosphereDirectory,
                    failure));
        } catch (RuntimeException unreadableDirectory) {
            LOGGER.error(
                    "Voidcraft atmosphere state in {} could not be listed; the files were left "
                            + "in place",
                atmosphereDirectory,
                unreadableDirectory);
        }
        Path hazardDirectory = server.getWorldPath(LevelResource.ROOT)
                .resolve("voidcraft")
                .resolve("hazards");
        HazardPersister hazardPersister = new HazardPersister(
                new FileHazardStore(hazardDirectory, new HazardCodec()));
        try {
            hazardPersister.loadAll((file, failure) -> LOGGER.error(
                    "Voidcraft hazard file {} in {} could not be read; it was left in place",
                    file, hazardDirectory, failure));
        } catch (RuntimeException unreadableDirectory) {
            LOGGER.error("Voidcraft hazard state in {} could not be listed; files were left in place",
                    hazardDirectory, unreadableDirectory);
        }
        Path combatStatusDirectory = server.getWorldPath(LevelResource.ROOT)
                .resolve("voidcraft")
                .resolve("combat-status");
        CombatStatusPersister combatStatusPersister = new CombatStatusPersister(
                new FileCombatStatusStore(combatStatusDirectory, new CombatStatusCodec()));
        try {
            combatStatusPersister.loadAll((file, failure) -> LOGGER.error(
                    "Voidcraft combat status file {} in {} could not be read; it was left in place",
                    file, combatStatusDirectory, failure));
        } catch (RuntimeException unreadableDirectory) {
            LOGGER.error("Voidcraft combat status in {} could not be listed; files were left in place",
                    combatStatusDirectory, unreadableDirectory);
        }
        Path emergencyCableDirectory = server.getWorldPath(LevelResource.ROOT)
                .resolve("voidcraft")
                .resolve("emergency-cables");
        EmergencyCablePersister emergencyCablePersister = new EmergencyCablePersister(
                new FileEmergencyCableStore(emergencyCableDirectory, new EmergencyCableCodec()));
        try {
            emergencyCablePersister.loadAll((file, failure) -> LOGGER.error(
                    "Voidcraft emergency cable file {} in {} could not be read; it was left in place",
                    file, emergencyCableDirectory, failure));
        } catch (RuntimeException unreadableDirectory) {
            LOGGER.error("Voidcraft emergency cable state in {} could not be listed; files were left in place",
                    emergencyCableDirectory, unreadableDirectory);
        }
        Path repairTaskDirectory = server.getWorldPath(LevelResource.ROOT)
                .resolve("voidcraft")
                .resolve("repair-tasks");
        RepairTaskPersister repairTaskPersister = new RepairTaskPersister(
                new FileRepairTaskStore(repairTaskDirectory, new RepairTaskCodec()));
        try {
            repairTaskPersister.loadAll((file, failure) -> LOGGER.error(
                    "Voidcraft repair task file {} in {} could not be read; it was left in place",
                    file, repairTaskDirectory, failure));
            repairTaskPersister.reservePendingTaskIds(repairs);
        } catch (RuntimeException unreadableDirectory) {
            LOGGER.error("Voidcraft repair task state in {} could not be listed; files were left in place",
                    repairTaskDirectory, unreadableDirectory);
        }
        Path droneFleetDirectory = server.getWorldPath(LevelResource.ROOT)
                .resolve("voidcraft")
                .resolve("drone-fleets");
        dev.voidcraft.persistence.drone.DroneFleetPersister dronePersister =
                new dev.voidcraft.persistence.drone.DroneFleetPersister(
                        new dev.voidcraft.persistence.drone.FileDroneFleetStore(droneFleetDirectory,
                                new dev.voidcraft.persistence.drone.DroneFleetCodec()));
        try {
            dronePersister.loadAll(drones, (file, failure) -> LOGGER.error(
                    "Voidcraft drone fleet file {} in {} could not be read; it was left in place",
                    file, droneFleetDirectory, failure));
        } catch (RuntimeException unreadableDirectory) {
            drones.unreadableSaveDirectory();
            LOGGER.error("Voidcraft drone fleet state in {} could not be listed; files were left in place",
                    droneFleetDirectory, unreadableDirectory);
        }
        droneFleetPersister = dronePersister;
        Path crewDirectory = server.getWorldPath(LevelResource.ROOT)
                .resolve("voidcraft")
                .resolve("crew");
        dev.voidcraft.persistence.crew.CrewPersister crewSaves = new dev.voidcraft.persistence.crew.CrewPersister(
                new dev.voidcraft.persistence.crew.FileCrewStore(
                        crewDirectory, new dev.voidcraft.persistence.crew.CrewCodec()));
        try {
            crewSaves.loadAll((file, failure) -> LOGGER.error(
                    "Voidcraft crew state {} in {} could not be read; a ship's file is set aside under that name",
                    file, crewDirectory, failure));
            crewSaves.reservePending(crewSystem);
        } catch (RuntimeException unreadableDirectory) {
            LOGGER.error("Voidcraft crew state in {} could not be listed; files were left in place",
                    crewDirectory, unreadableDirectory);
        }
        crewPersister = crewSaves;
        // ADR-0147 D6: each ship's automation rules and switches, read straight into the book; the engine runs nothing
        // for a ship until she is active.
        Path automationDirectory = server.getWorldPath(LevelResource.ROOT)
                .resolve("voidcraft")
                .resolve("automation");
        dev.voidcraft.persistence.automation.AutomationPersister automationSaves =
                new dev.voidcraft.persistence.automation.AutomationPersister(automationDirectory,
                        new dev.voidcraft.persistence.automation.AutomationFileCodec());
        dev.voidcraft.domain.automation.ShipAutomationBook loadedBook = automationBooks;
        if (loadedBook != null) {
            try {
                int loaded = automationSaves.loadAll(loadedBook, (file, failure) -> LOGGER.error(
                        "Voidcraft automation file {} in {} could not be read; it was set aside and that ship starts"
                                + " with every switch on and no rules", file, automationDirectory, failure));
                if (loaded > 0) {
                    LOGGER.info("Voidcraft automation: {} ship(s) read from {}", loaded, automationDirectory);
                }
            } catch (RuntimeException unreadableDirectory) {
                LOGGER.error("Voidcraft automation state in {} could not be listed; files were left in place",
                        automationDirectory, unreadableDirectory);
            }
        }
        automationPersister = automationSaves;
        // Tractor v2 (plan section 1.4): each ship's tractor level, emitter switches and catch list.
        Path tractorDirectory = server.getWorldPath(LevelResource.ROOT).resolve("voidcraft").resolve("tractor");
        dev.voidcraft.persistence.tractor.TractorSettingsPersister tractorSaves =
                new dev.voidcraft.persistence.tractor.TractorSettingsPersister(tractorDirectory,
                        new dev.voidcraft.persistence.tractor.TractorSettingsFileCodec());
        try {
            int loaded = tractorSaves.loadAll(tractors, (file, failure) -> LOGGER.error(
                    "Voidcraft tractor settings file {} in {} could not be read; it was set aside and that ship's"
                            + " tractors start at their defaults", file, tractorDirectory, failure));
            if (loaded > 0) {
                LOGGER.info("Voidcraft tractor settings: {} ship(s) read from {}", loaded, tractorDirectory);
            }
        } catch (RuntimeException unreadableDirectory) {
            LOGGER.error("Voidcraft tractor settings in {} could not be listed; files were left in place",
                    tractorDirectory, unreadableDirectory);
        }
        tractorSettingsPersister = tractorSaves;
        tractorSettingsBook = tractors;
        // ADR-0148 D10: each ship's hull fields, staged until she is live; a file that cannot be read is set aside and
        // that ship trusts none of its fields (they remove themselves) and seals its durable breaches again.
        Path hullFieldDirectory = server.getWorldPath(LevelResource.ROOT)
                .resolve("voidcraft")
                .resolve("hull-fields");
        dev.voidcraft.persistence.hullfield.HullFieldPersister hullFieldSaves =
                new dev.voidcraft.persistence.hullfield.HullFieldPersister(hullFieldDirectory,
                        new dev.voidcraft.persistence.hullfield.HullFieldFileCodec());
        dev.voidcraft.domain.hullfield.HullFieldSystem loadingFields = hullFields;
        if (loadingFields != null) {
            try {
                int loaded = hullFieldSaves.loadAll(loadingFields::install, loadingFields::storedStateLost,
                        (file, failure) -> LOGGER.error("Voidcraft hull field file {} in {} could not be read; it was"
                                + " set aside, that ship's breach fields will remove themselves and its durable"
                                + " breaches are sealed again", file, hullFieldDirectory, failure));
                if (loaded > 0) {
                    LOGGER.info("Voidcraft hull fields: {} ship(s) read from {}", loaded, hullFieldDirectory);
                }
            } catch (RuntimeException unreadableDirectory) {
                LOGGER.error("Voidcraft hull field state in {} could not be listed; files were left in place",
                        hullFieldDirectory, unreadableDirectory);
            }
        }
        hullFieldPersister = hullFieldSaves;
        runtime = new RuntimeState(
                server, ships, registry, shields, shieldDriver, propulsion, flight, discovery,
                tickDriver, persistence, shieldPersister, power, powerDriver, powerPersister,
                allocation, allocationPersister, reactors, reactorPersister, powerExecutor,
                damageDriver, damagePersistence, stationDriver, stationGateway,
                new StationCommandDiagnostics(), weapons, atmosphere, atmosphereGas,
                atmosphereDriver, atmosphereDoorProjection, decompression, airlocks, hazards,
                decompressionReplication,
                bridgeReadouts, thrusterPlumes, hullImpactReplication,
                atmospherePersister, hazardPersister, compartmentExecutor,
                launchers,
                magazineAssociation,
                projectiles,
                nullstarDetonations,
                pointDefense,
                repairs,
                repairDriver,
                repairGateway,
                repairInventory,
                emergencyCables, emergencyCablePersister, repairTaskPersister,
                sensorDriver, knowledge, scienceReplication, protection,
                ewar, decoyLaunchers, decoyContacts, interference, spoofOverlay, spoofProjections,
                locks, iff, shipAlertReplication, tacticalPictureReplication, fireResults, tractors,
                tractorBeams, engageAll, combatStatus, combatStatusPersister);

        // Minecraft's explosion finalizer is a direct world-block mutation path. Install the
        // adapter only after the runtime has bound P3 frames, so any external blast enters the
        // same replay-fenced primary queue as beams and projectiles rather than bypassing it.
        VanillaExplosionIngressBridge.install(
                server, new ExternalExplosionIngress(
                        ships.locator(), ships.state(), ships.blocks(), damageDriver, shields.fieldLookup()),
                entityImpact);

        // ADR-0058's scenario building blocks: the production systems a scripted run acts through and the stage,
        // the few world operations no Voidcraft system owns. Composed whatever the dev-commands flag says, because
        // the match runtime (Issue #313, ADR-0122) builds its ships with them; the developer scenarios, hangars and
        // ship spawns that also use them are still composed only behind the flag, below.
        damage.addCommitObserver(scenarioDamage);
        damage.addSubmitObserver(scenarioDamage);
        scenarioDamage.diagnoseWith(handle -> ships.state().frameOf(handle).value());
        ShipPlates scenarioShips = ships.plates();
        ScenarioSystems scenarioSystems = new ScenarioSystems(
                stationGateway, stations, bridgeStatus, registry, power, allocation, reactors,
                shields, propulsion, projectileRegistry, knowledge, lockRegistry, repairs, shipAlerts,
                ships.directory(), ships.state(), ships.blocks(), protection, scenarioCrew,
                scenarioDamage, airlocks, ships::tick,
                new ShipBuildProgress(discovery, atmosphere, power), tractors, atmosphereGas, combatStatus,
                matchSides, shipRoomNames, new dev.voidcraft.bootstrap.scenario.PresetDroneCommissioner(
                        drones, registry, droneCargo::stockStarterLockers));
        FabricScenarioStage scenarioStage = new FabricScenarioStage(server, new ScenarioShipFactory() {
            @Override
            public ScenarioStage.PlateTicket spawnPlate(
                    DimensionKey dimension, int centreX, int centreY, int centreZ) {
                try {
                    var spawned = scenarioShips.spawn(dimension, new ShipPlatePlan(centreX, centreY,
                            centreZ));
                    return new ScenarioStage.PlateTicket(
                            spawned.engineShipId(), centreX, centreY, centreZ);
                } catch (ShipPlateException refused) {
                    throw new ScenarioStageException(refused.getMessage(), refused);
                }
            }

            @Override
            public Optional<ShipKey> shipOf(ScenarioStage.PlateTicket ticket) {
                for (var active : ships.directory().activeShips()) {
                    if (ships.engineIdFor(active.ship()).filter(id -> id == ticket.engineShipId())
                            .isPresent()) {
                        return Optional.of(active.ship());
                    }
                }
                return Optional.empty();
            }

            @Override
            public boolean nameShip(ShipKey ship, String name) {
                return ships.engineIdFor(ship).map(id -> scenarioShips.name(id, name)).orElse(false);
            }

            @Override
            public boolean holdStill(ShipKey ship, boolean still) {
                boolean done = ships.engineIdFor(ship).map(id -> scenarioShips.holdStill(id, still)).orElse(false);
                if (done && !still) {
                    // Issue #664 (B6): a scenario, spawn or drydock lets her go onto her pad or pylons.
                    dev.voidcraft.bootstrap.collision.SoftContactGrants.supported(ship,
                            dev.voidcraft.model.collision.ContactAuthorization.Cause.SPAWN_PAD);
                }
                return done;
            }

            @Override
            public boolean deleteShip(long engineShipId) {
                boolean gone = scenarioShips.delete(engineShipId);
                if (gone) {
                    // Issue #315: a ship deleted here is retired at once rather than after the six-hour window, so
                    // every per-ship store keyed by her is pruned before the next match.
                    ships.retireDeleted(engineShipId);
                }
                return gone;
            }

            @Override
            public boolean turnShip(ShipKey ship, double yawDegrees) {
                boolean turned = ships.engineIdFor(ship).map(id -> scenarioShips.turn(id, yawDegrees)).orElse(false);
                if (turned) {
                    // Issue #664 (B6): a turn in place is a teleport of her body: what she settles onto is recovery.
                    dev.voidcraft.bootstrap.collision.SoftContactGrants.recovery(ship,
                            dev.voidcraft.model.collision.ContactAuthorization.Cause.TELEPORTED);
                }
                return turned;
            }

            @Override
            public java.util.List<Long> shipsNamedWithPrefix(String prefix) {
                return scenarioShips.shipsNamedWithPrefix(prefix);
            }

            @Override
            public int engineShipCount() {
                return scenarioShips.shipCount();
            }

            @Override
            public boolean claimInUse(ScenarioStage.ShipyardClaim claim) {
                return scenarioShips.claimInUse(claim.minChunkX(), claim.minChunkZ());
            }

            @Override
            public Optional<ScenarioStage.ShipyardClaim> shipyardOf(long engineShipId) {
                return scenarioShips.claimOf(engineShipId).map(claim -> new ScenarioStage.ShipyardClaim(
                        claim.dimension(), claim.minChunkX(), claim.minChunkZ(), claim.maxChunkX(), claim.maxChunkZ()));
            }

            @Override
            public Optional<String> shipIntersecting(DimensionKey dimension, int minX, int minY, int minZ,
                    int maxX, int maxY, int maxZ) {
                return scenarioShips.shipIntersecting(dimension, minX, minY, minZ, maxX, maxY, maxZ);
            }

            @Override
            public boolean isShipyardChunk(DimensionKey dimension, int chunkX, int chunkZ) {
                return scenarioShips.isShipyardChunk(dimension, chunkX, chunkZ);
            }
        });
        // A scenario arena in voidcraft:space must not stand where a rock, station or wreck will be realized.
        scenarioStage.configureBuild(serverConfig.buildTuning());
        scenarioStage.contentGuard((dimension, region) -> {
            dev.voidcraft.bootstrap.space.SpaceRuntime runtime = space;
            return runtime == null ? java.util.Optional.empty() : runtime.contentIn(dimension, region);
        });
        // Issue #313, ADR-0122: the server's one match, composed in production. Its operator command, /vcmatch, has
        // its own permission node and needs no developer flag.
        // Issue #315, ADR-0124: the arena is fixed and checked once, a durable ledger lists what a match holds of the
        // world, and the crash sweep removes what a dead server left before the first match may start.
        try {
            java.nio.file.Path voidcraftWorld = server.getWorldPath(LevelResource.ROOT).resolve("voidcraft");
            var matchParticipants = new dev.voidcraft.adapter.fabric.match.FabricMatchParticipants(server,
                    voidcraftWorld.resolve("match").resolve("held-game-modes.properties"));
            matchRuntime = new dev.voidcraft.bootstrap.match.MatchRuntime(scenarioSystems, scenarioStage,
                    matchParticipants, serverConfig.arena(),
                    dev.voidcraft.bootstrap.match.MatchRuntime.STANDARD_STAGING,
                    serverConfig::definition,
                    new dev.voidcraft.bootstrap.match.MatchArenaLedger(
                            new dev.voidcraft.bootstrap.match.MatchArenaLedger.FileStore(
                                    voidcraftWorld.resolve("match").resolve("arena-ledger.properties"))),
                    dev.voidcraft.bootstrap.match.MatchShipRecords.files(voidcraftWorld, PER_SHIP_STORES));
            matchRuntime.defaultShipsPerSide(serverConfig.match().shipsPerSide());
            matchRuntime.recordsPrunedAtBoot(matchRecordsPruned);
            dev.voidcraft.domain.match.MatchLedger matchLedger = new dev.voidcraft.domain.match.MatchLedger(
                    (ship, mount) -> registry.get(mount, ship).value()
                            .flatMap(dev.voidcraft.model.component.ComponentRecord::extension)
                            .filter(dev.voidcraft.model.weapon.WeaponExtension.class::isInstance)
                            .map(extension -> ((dev.voidcraft.model.weapon.WeaponExtension) extension).kind()
                                    == dev.voidcraft.model.weapon.WeaponKind.SPINAL
                                            ? dev.voidcraft.model.match.MatchResults.Family.SPINAL
                                            : dev.voidcraft.model.match.MatchResults.Family.BEAM)
                            .orElse(dev.voidcraft.model.match.MatchResults.Family.OTHER),
                    key -> projectileRegistry.get(key).value());
            dev.voidcraft.bootstrap.match.MatchRuntime composed = matchRuntime;
            composed.observeWith(matchLedger, () -> composed.run().ifPresent(run -> {
                for (dev.voidcraft.bootstrap.scenario.ScenarioShip ship : run.context().ships()) {
                    for (var session : stationProtocol.sessionsOf(ship.key())) {
                        for (var lease : stationProtocol.leasesAt(session.station())) {
                            matchLedger.onLeaseGranted(lease, run.context().systems().directory().resolve(ship.key())
                                    .orElseThrow(), ships.tick());
                        }
                    }
                }
            }));
            damage.addOutcomeObserver(matchLedger);
            weapons.addShotObserver(matchLedger);
            launchers.addEffectHook(matchLedger);
            repairs.addCommitObserver(matchLedger::repaired);
            stationProtocol.addLeaseListener(matchLedger);
            matchRecords = new dev.voidcraft.persistence.match.MatchRecordStore(
                    server.getWorldPath(LevelResource.ROOT).resolve("voidcraft").resolve("matches"),
                    serverConfig.match().historyCount());
            dev.voidcraft.persistence.match.MatchRecordStore records = matchRecords;
            composed.resultsSink(report -> {
                if (!records.enqueue(report)) {
                    throw new IllegalStateException("match record was not queued: " + records.failure().orElse("full"));
                }
            }, count -> {
                List<String> lines = new java.util.ArrayList<>(records.history(count));
                records.failure().ifPresent(problem -> lines.add("Match record error: " + problem));
                return List.copyOf(lines);
            });
            PowerInspector adminPower = new PowerInspector(power, allocation);
            HelmInspector adminHelm = new HelmInspector(helm);
            PropulsionInspector adminPropulsion = new PropulsionInspector(propulsion);
            adminControl = new MatchAdminService(composed, matchParticipants, serverConfig.queue().minPlayers(),
                    serverConfig.queue().maxPlayers(), serverConfig.match().shipsPerSide(), locations::moveToLobby,
                    (ship, view) -> {
                        var handle = ships.directory().resolve(ship).value().orElseThrow(() ->
                                new dev.voidcraft.application.match.MatchRefusedException("Unknown ship " + ship));
                        return switch (view) {
                            case CONDITION -> DevInspections.condition(shipConditions, Optional.of(repairs), ship);
                            case FLIGHT -> DevInspections.flight(handle, adminHelm, ships.state(), helmCommands,
                                    adminPropulsion, propulsion, ships::lastFlightProbe);
                            case POWER -> DevInspections.power(adminPower, ship);
                        };
                    });
        } catch (RuntimeException failure) {
            adminControl = null;
            matchRuntime = null;
            LOGGER.error("Voidcraft match runtime did not start; /vcmatch is unavailable this run", failure);
        }
        // Issue #314, ADR-0123 D5: while a match holds the server, nobody breaks or places a block in its arena or on
        // one of its ships, whatever their game mode.
        dev.voidcraft.adapter.fabric.match.MatchBlockGuard.install(new dev.voidcraft.bootstrap.match.MatchBlockRule(
                () -> matchRuntime, matchSides, ships.locator()));
        guardProbeTargets = new dev.voidcraft.bootstrap.match.MatchGuardProbeTargets(server, () -> matchRuntime,
                matchSides, ships);
        // Issue #315: a match's crew entity that loads when no match of its own is running is removed as it loads.
        dev.voidcraft.adapter.fabric.match.MatchEntityGuard.install(dev.voidcraft.adapter.fabric.match.MatchEntityGuard
                .rule(dev.voidcraft.bootstrap.match.MatchRuntime.CREW_TAG, () -> {
                    dev.voidcraft.bootstrap.match.MatchRuntime running = matchRuntime;
                    return running == null ? "voidcraft.match.none" : running.crewTag();
                }));

        if (serverConfig.devCommands()) {
            devContext = new DevCommandContext(
                    registry,
                    new ComponentCommands(registry),
                    // The topology view, not the EMPTY one. `ComponentInspector` has always been
                    // able to report provenance, declared dependencies, queued consequences, and
                    // the retained causal chain; the composition root handed it
                    // ComponentTopologyView.EMPTY, so in-game `inspect component` could report
                    // none of them. Issue #130 made that gap load-bearing: a placed thruster's
                    // whole claim is that a block authored it, and `from=<block>@<cell>` is how a
                    // developer sees which one. IncrementalComponentDiscovery is that view and
                    // was already in scope here.
                    new ComponentInspector(
                            registry, discovery, ComponentInspector.DEFAULT_SHIP_LIMIT, 16, 16),
                    new CompartmentInspector(atmosphere, atmosphereGas),
                    new AirlockInspector(airlocks),
                    airlocks,
                    decompression,
                    new HazardInspector(hazards),
                    damageDriver,
                    ships.directory(),
                    ships.locator(),
                    ships.state(),
                    ships.blocks(),
                    powerCommands,
                    new PowerInspector(power, allocation),
                    allocationCommands,
                    reactorCommands,
                    new ReactorInspector(reactors),
                    shields,
                    new ShieldCommands(shields),
                    new ShieldInspector(shields),
                    shieldPower,
                    reactors.tuning(),
                    propulsionCommands,
                    new PropulsionInspector(propulsion),
                    helmCommands,
                    new HelmInspector(helm),
                    stations,
                    stationProtocol,
                    new StationInspector(stationProtocol, stations),
                    // Permissioned, unlike its neighbours: a lock row names the ship a lock is on.
                    // The suite is already behind the dev-commands property plus permission level
                    // 4, so it holds the capability outright; the per-read rate window and the
                    // audit ring still apply. See DevInspections#lock for the fixed principal and
                    // what it costs.
                    new PermissionedLockInspector(
                            lockRegistry,
                            observer -> knowledge.knowledgeOf(observer)
                                    .map(held -> held.context().ship()),
                            principal -> true,
                            LOCK_INSPECTION_LOCKS_PER_READ,
                            LOCK_INSPECTION_READS_PER_TICK,
                            LOCK_INSPECTION_MAX_PRINCIPALS,
                            LOCK_INSPECTION_AUDIT_CAPACITY),
                    ships::tick,
                    // The only dev-suite collaborator that reaches the engine rather than a Voidcraft
                    // system. It creates a ship the supported way and then stops: the ship reaches
                    // Voidcraft through `ships.reconcileLifecycle()` in startTick, on a later tick,
                    // exactly like one a player assembled by hand.
                    ships.plates()::spawn,
                    // The one link of the flight chain observed on the physics thread. A method
                    // reference rather than the ships themselves, so the dev suite holds nothing it
                    // could change them through.
                    ships::lastFlightProbe,
                    power,
                    atmosphere,
                    atmosphereGas,
                    propulsion,
                    // Issue #107: `fire` seats, leases, and submits through the same gateway a
                    // physical console uses, so the production bus and handler decide the shot.
                    stationGateway);
            devContext.attachCondition(shipConditions, repairs);
            devContext.attachCombatStatus(combatStatus);
            // Permissioned, like the lock inspector: a tractor row names the ship it holds. The suite is
            // behind the dev-commands property and permission level 4, so it holds the capability; the
            // per-read rate window and the audit ring still apply (DevInspections#tractor).
            devContext.attachTractors(tractors, new PermissionedTractorInspector(
                    tractors, principal -> true, TRACTOR_INSPECTION_EMITTERS_PER_READ,
                    LOCK_INSPECTION_READS_PER_TICK, LOCK_INSPECTION_MAX_PRINCIPALS, LOCK_INSPECTION_AUDIT_CAPACITY));
            devContext.attachNavigation(navigableContacts);
            devContext.attachEngagements(engageAll);
            devContext.attachCourseKeeper(courseKeeper);
            devContext.attachCrew(crewSystem);
            // ADR-0192: `inspect sensors` reads the sweep's live array state and the served watts.
            devContext.attachSensors(sensorSweep.runtime(), allocation);
            devContext.attachTargeting(new dev.voidcraft.bootstrap.devcommand.DevTargeting(
                    knowledge, targetDesignations));
            // ADR-0147: the ship automation, for `automation` and `inspect automation`.
            devContext.attachAutomation(automationBook, automationRules,
                    ship -> automationProjector.view(ship, ships.tick()));
            // ADR-0152: transporter installations, for `inspect transporter`.
            if (transportOperations != null) {
                devContext.attachTransporters(transportOperations);
                devContext.attachTransporterTickTimer(transporterTickTimer);
                // Permissioned, like the lock and tractor inspectors: an operation names its target (plan 13.5).
                devContext.attachTransporterInspector(
                        new dev.voidcraft.diagnostics.transporter.PermissionedTransporterInspector(transportOperations,
                                principal -> true, TRANSPORTER_INSPECTION_OPERATIONS_PER_READ,
                                LOCK_INSPECTION_READS_PER_TICK, LOCK_INSPECTION_MAX_PRINCIPALS,
                                LOCK_INSPECTION_AUDIT_CAPACITY));
            }
            if (transportWindows != null) {
                devContext.attachTransportWindows(transportWindows);
            }
            if (personnelSensing != null) {
                devContext.attachPersonnelSensing(personnelSensing);
            }
            if (captainAuthorizations != null && brigFields != null) {
                devContext.attachInvoluntary(captainAuthorizations, brigFields);
            }
            // ADR-0148: hull fields, for `defense` and `inspect defense`.
            if (hullFields != null && hullFieldReplication != null) {
                devContext.attachDefense(hullFields, hullFieldReplication);
            }
            // Issue #661: the hull surface index, for `surface` and `inspect surface`.
            if (hullSurfaces != null) {
                devContext.attachSurfaceIndex(hullSurfaces);
            }
            // ADR-0076: hangar bays, shuttles and escape pods. Bays are registered by the scenario
            // that built their carrier; a console reaches the service through the application-level
            // HangarControl, and every request re-checks this flag and the player's permission.
            dev.voidcraft.bootstrap.scenario.HangarService hangars =
                    new dev.voidcraft.bootstrap.scenario.HangarService(scenarioSystems, scenarioStage,
                            ships.locator(), ships.proximity(), serverConfig::devCommands,
                            player -> {
                                net.minecraft.server.level.ServerPlayer online =
                                        server.getPlayerList().getPlayer(player);
                                return online != null && online.hasPermissions(4);
                            });
            hangarService = hangars;
            // ADR-0081 D3: a bay's dock cell is where a DOCK tractor beam from its carrier leads its craft.
            scenarioSystems.tractors().useDocks(hangars);
            dev.voidcraft.adapter.fabric.hangar.HangarRegistrations.install(hangars);
            // The warp scenarios order her through the developer commands' own station pipeline, composed below.
            java.util.concurrent.atomic.AtomicReference<DevCommandGatewayImpl> orders =
                    new java.util.concurrent.atomic.AtomicReference<>();
            dev.voidcraft.bootstrap.scenario.WarpScenario.Orders warpOrders =
                    new dev.voidcraft.bootstrap.scenario.WarpScenario.Orders() {
                        @Override
                        public java.util.List<String> navigation(String request) {
                            return orders.get().nav(request);
                        }

                        @Override
                        public java.util.List<String> drive(String request) {
                            return orders.get().scenarioWarp(request);
                        }

                        @Override
                        public dev.voidcraft.model.warp.Warp.Progress progress(ShipKey ship) {
                            return warp == null ? dev.voidcraft.model.warp.Warp.Progress.idle()
                                    : warp.progressOf(ship);
                        }

                        @Override
                        public dev.voidcraft.model.warp.Warp.Progress readiness(ShipKey ship) {
                            return warp == null ? dev.voidcraft.model.warp.Warp.Progress.idle()
                                    : warp.assess(ship);
                        }

                        @Override
                        public Optional<dev.voidcraft.model.space.WorldPoint> arrival(ShipKey ship) {
                            return warp == null ? Optional.empty() : warp.arrivalOf(ship);
                        }

                        @Override
                        public Optional<dev.voidcraft.model.space.WorldVector> lane(String from, String to) {
                            return warp == null ? Optional.empty() : warp.laneDirection(celestial(from),
                                    celestial(to));
                        }

                        @Override
                        public java.util.OptionalInt scanHandle(ShipKey observer, ShipKey target) {
                            return warp == null ? java.util.OptionalInt.empty() : warp.scanHandle(observer, target);
                        }

                        @Override
                        public dev.voidcraft.model.warp.Warp.ChaseJoin chase(ShipKey chaser) {
                            return warp == null ? dev.voidcraft.model.warp.Warp.ChaseJoin.NONE
                                    : warp.chaseOf(chaser);
                        }

                        @Override
                        public dev.voidcraft.model.warp.Warp.Refusal chaseWhy(ShipKey chaser) {
                            return warp == null ? dev.voidcraft.model.warp.Warp.Refusal.NONE : warp.chaseWhy(chaser);
                        }

                        @Override
                        public java.util.OptionalInt tearIn(ShipKey chaser) {
                            return warp == null ? java.util.OptionalInt.empty() : warp.chaseTearIn(chaser);
                        }

                        @Override
                        public dev.voidcraft.model.warp.Warp.Refusal chaseOutrun(ShipKey chaser) {
                            return warp == null ? dev.voidcraft.model.warp.Warp.Refusal.NONE
                                    : warp.chaseOutrun(chaser);
                        }

                        @Override
                        public java.util.OptionalDouble laneMetres(String from, String to) {
                            return warp == null ? java.util.OptionalDouble.empty()
                                    : warp.laneMetres(celestial(from), celestial(to));
                        }

                        @Override
                        public java.util.OptionalDouble secondsPerLightYear() {
                            return warp == null ? java.util.OptionalDouble.empty()
                                    : java.util.OptionalDouble.of(warp.secondsPerLightYear());
                        }

                        @Override
                        public Optional<dev.voidcraft.model.space.WorldPoint> where(ShipKey ship) {
                            return warp == null ? Optional.empty() : warp.whereIs(ship);
                        }

                        @Override
                        public void flyAt(ShipKey ship, java.util.OptionalDouble secondsPerLightYear) {
                            if (warp != null) {
                                warp.flyAt(ship, secondsPerLightYear);
                            }
                        }

                        @Override
                        public boolean helmAttended(ShipKey ship) {
                            return stationGateway.sessionsOn(ship).stream().anyMatch(session -> session.role()
                                    .equals(dev.voidcraft.model.station.StationRoles.HELM)
                                    && session.access() != dev.voidcraft.model.station.StationAccessMode.SERVER
                                    && session.state() == dev.voidcraft.model.station.SessionState.OPEN);
                        }

                        @Override
                        public boolean playerAboard(ShipKey ship) {
                            return server.getPlayerList().getPlayers().stream().anyMatch(player -> !player.isSpectator()
                                    && ships.shipCarrying(player).filter(ship::equals).isPresent());
                        }

                        @Override
                        public int setFactor(ShipKey ship) {
                            return warp == null ? 0 : warp.recordOf(ship).factor();
                        }

                        private dev.voidcraft.model.celestial.CelestialKey celestial(String key) {
                            int colon = key.indexOf(':');
                            return new dev.voidcraft.model.celestial.CelestialKey(key.substring(0, colon),
                                    key.substring(colon + 1));
                        }
                    };
            ScenarioManager scenarios = new ScenarioManager(ScenarioCatalog.builtIn(hangars)
                    .register(new dev.voidcraft.bootstrap.scenario.WarpScenario(false,
                            dev.voidcraft.model.warp.Warp.Kind.NORMAL, warpOrders))
                    .register(new dev.voidcraft.bootstrap.scenario.WarpScenario(true,
                            dev.voidcraft.model.warp.Warp.Kind.NORMAL, warpOrders))
                    .register(new dev.voidcraft.bootstrap.scenario.WarpScenario(false,
                            dev.voidcraft.model.warp.Warp.Kind.TRANSWARP, warpOrders))
                    .register(new dev.voidcraft.bootstrap.scenario.WarpScenario(true,
                            dev.voidcraft.model.warp.Warp.Kind.TRANSWARP, warpOrders))
                    .register(new dev.voidcraft.bootstrap.scenario.WarpScenario(false,
                            dev.voidcraft.model.warp.Warp.Kind.RIPTIDE, warpOrders))
                    .register(new dev.voidcraft.bootstrap.scenario.WarpScenario(true,
                            dev.voidcraft.model.warp.Warp.Kind.RIPTIDE, warpOrders))
                    // ADR-0194: across the void to Andromeda by Transwarp, shortened for looking, and in full.
                    .register(new dev.voidcraft.bootstrap.scenario.WarpScenario(false,
                            dev.voidcraft.model.warp.Warp.Kind.TRANSWARP, warpOrders,
                            dev.voidcraft.bootstrap.scenario.WarpScenario.Course.ANDROMEDA))
                    .register(new dev.voidcraft.bootstrap.scenario.WarpScenario(false,
                            dev.voidcraft.model.warp.Warp.Kind.TRANSWARP, warpOrders,
                            dev.voidcraft.bootstrap.scenario.WarpScenario.Course.ANDROMEDA_FULL))
                    // ADR-0187: the chase, from a chaser's bridge, from the quarry's, and flown by the player, by each
                    // drive.
                    .register(new dev.voidcraft.bootstrap.scenario.ChaseScenario(
                            dev.voidcraft.bootstrap.scenario.ChaseScenario.Mode.CHASER,
                            dev.voidcraft.model.warp.Warp.Kind.NORMAL, warpOrders))
                    .register(new dev.voidcraft.bootstrap.scenario.ChaseScenario(
                            dev.voidcraft.bootstrap.scenario.ChaseScenario.Mode.QUARRY,
                            dev.voidcraft.model.warp.Warp.Kind.NORMAL, warpOrders))
                    .register(new dev.voidcraft.bootstrap.scenario.ChaseScenario(
                            dev.voidcraft.bootstrap.scenario.ChaseScenario.Mode.FLY,
                            dev.voidcraft.model.warp.Warp.Kind.NORMAL, warpOrders))
                    .register(new dev.voidcraft.bootstrap.scenario.ChaseScenario(
                            dev.voidcraft.bootstrap.scenario.ChaseScenario.Mode.CHASER,
                            dev.voidcraft.model.warp.Warp.Kind.TRANSWARP, warpOrders))
                    .register(new dev.voidcraft.bootstrap.scenario.ChaseScenario(
                            dev.voidcraft.bootstrap.scenario.ChaseScenario.Mode.QUARRY,
                            dev.voidcraft.model.warp.Warp.Kind.TRANSWARP, warpOrders))
                    .register(new dev.voidcraft.bootstrap.scenario.ChaseScenario(
                            dev.voidcraft.bootstrap.scenario.ChaseScenario.Mode.FLY,
                            dev.voidcraft.model.warp.Warp.Kind.TRANSWARP, warpOrders))
                    .register(new dev.voidcraft.bootstrap.scenario.ChaseScenario(
                            dev.voidcraft.bootstrap.scenario.ChaseScenario.Mode.CHASER,
                            dev.voidcraft.model.warp.Warp.Kind.RIPTIDE, warpOrders))
                    .register(new dev.voidcraft.bootstrap.scenario.ChaseScenario(
                            dev.voidcraft.bootstrap.scenario.ChaseScenario.Mode.QUARRY,
                            dev.voidcraft.model.warp.Warp.Kind.RIPTIDE, warpOrders))
                    .register(new dev.voidcraft.bootstrap.scenario.ChaseScenario(
                            dev.voidcraft.bootstrap.scenario.ChaseScenario.Mode.FLY,
                            dev.voidcraft.model.warp.Warp.Kind.RIPTIDE, warpOrders)),
                    scenarioSystems, scenarioStage);
            scenarioManager = scenarios;
            // /voidcraftdev ship spawn: a whole ship built beside the player, apart from any scenario.
            dev.voidcraft.bootstrap.scenario.ShipSpawnService spawns =
                    new dev.voidcraft.bootstrap.scenario.ShipSpawnService(scenarioSystems, scenarioStage, hangars);
            spawnService = spawns;
            // ADR-0120 D7, ADR-0122: one battlefield per server. A match and a developer scenario or spawn never stand
            // side by side, whichever was started first.
            dev.voidcraft.bootstrap.match.MatchRuntime composedMatch = matchRuntime;
            if (composedMatch != null) {
                scenarios.exclusiveWith(composedMatch::holding);
                spawns.exclusiveWith(composedMatch::holding);
                composedMatch.exclusiveWith(() -> scenarios.holding().or(spawns::holding));
            }
            collisionRange = new dev.voidcraft.bootstrap.collision.CollisionRange(
                    ships.collisionRangeBodies(),
                    java.nio.file.Path.of("../build/reports/runtime/collision-range"), collisionWitnesses::latest);
            collisionRange.shieldControl((ship, up) -> {
                var applied = shieldPower.setEnabled(dev.voidcraft.domain.shield.ShieldCommandOrigin.SERVER, ship, up);
                return applied.isAvailable() ? "up=" + up
                        : "refused=" + applied.fault().map(Object::toString).orElse("unknown");
            });
            if (environment != null) {
                devContext.useEnvironment(environment::report);
            }
            DevCommandGatewayImpl devGateway =
                    new DevCommandGatewayImpl(devContext, new ScenarioControl(scenarios), hangars, spawns, clock);
            devGateway.attachCollision(collisionRange);
            devGateway.attachContactEpisodes(() -> contactEpisodes);
            if (collisionConfig != null) {
                devGateway.attachCollisionConfig(collisionConfig);
            }
            devGateway.attachPlanet(() -> planet);
            devGateway.attachNavigation(() -> navigation);
            devGateway.attachWarp(() -> warp);
            devGateway.attachSurvey(() -> survey);
            dev.voidcraft.bootstrap.survey.SurveyLumenRead.install((ship, limit) -> Optional.ofNullable(survey)
                    .flatMap(dev.voidcraft.bootstrap.survey.SpaceSurveyRuntime::service)
                    .map(service -> service.report(ship, limit)));
            orders.set(devGateway);
            spaceRelocation = new dev.voidcraft.bootstrap.shipmove.DevSpaceRelocation(server, ships,
                    ship -> matchSides.sideOf(ship).isPresent());
            devGateway.attachSpaceRelocation(spaceRelocation);
            DevCommandBridge.install(devGateway);
        }
    }

    /** What each whole tick costs, for {@code space stats} and the match's tick lines; the server thread's alone. */
    private final ServerTickMeter tickMeter = new ServerTickMeter();

    /** A line for each tick over {@code -Dvoidcraft.slowTickLog} ms, by phase; {@code null} unless asked for. */
    private final SlowTickLog slowTicks =
            SlowTickLog.fromProperty(LoggerFactory.getLogger("voidcraft/slow-tick")::info);
    private final ProfileSession profiles = new ProfileSession(System::nanoTime);
    private final WorkLedger timing = profiles.work();
    /**
     * The tick overlay's marks from the ship engine: the server's whole tick opens and closes round the engine's own
     * work before the start-of-tick callback and after the end-of-tick one, and each of the engine's server-tick
     * calls is its own time, but for Voidcraft's work inside it (docs/tps-profiler.md, "Measurement boundary").
     */
    private final dev.voidcraft.model.profile.EngineProbe engineTime = new dev.voidcraft.model.profile.EngineProbe() {
        @Override
        public void tickOpened() {
            profiles.open();
        }

        @Override
        public void tickClosed() {
            closeProfiledTick();
        }

        @Override
        public void engineEnter() {
            timing.engineEnter();
        }

        @Override
        public void engineLeave() {
            timing.engineLeave();
        }

        @Override
        public void voidcraftEnter() {
            timing.enter(null, TickWork.SHIP_ENGINE);
        }

        @Override
        public void voidcraftLeave() {
            timing.leave();
        }
    };
    /** The end-of-tick callback's cost and server, kept for {@link #closeProfiledTick} when the engine marks edges. */
    private Optional<dev.voidcraft.bootstrap.match.ServerTickCost> profiledCost = Optional.empty();
    private MinecraftServer profiledServer;
    /** The tick overlay's ship names: each engine label, read only when a frame is published (ADR-0141 D4). */
    private final dev.voidcraft.diagnostics.profile.ShipLabels profileLabels =
            new dev.voidcraft.diagnostics.profile.ShipLabels() {
                @Override
                public String slug(dev.voidcraft.model.ship.ShipHandle ship) {
                    RuntimeState active = runtime;
                    return active == null ? "" : active.ships().nameOf(ship.ship()).orElse("");
                }

                @Override
                public java.util.Collection<String> scenarios() {
                    ScenarioManager manager = scenarioManager;
                    return manager == null ? java.util.List.of() : manager.names();
                }
            };

    private void startTick(MinecraftServer server) {
        if (slowTicks == null) {
            startTickWork(server);
            return;
        }
        slowTicks.serverTickStarted();
        try {
            startTickWork(server);
        } finally {
            slowTicks.voidcraftStartDone();
        }
    }

    private void startTickWork(MinecraftServer server) {
        tickMeter.start();
        profiles.start();
        try {
            runStartTick(server);
        } finally {
            timing.outside();
        }
    }

    private void runStartTick(MinecraftServer server) {
        collisionWorkNanos = 0;
        timing.next(0, TickWork.SCHEDULER);
        var match = matchRuntime;
        if (match != null) {
            match.recordOverloadWarning(((dev.voidcraft.adapter.fabric.match.mixin.MinecraftServerOverloadAccessor)
                    server).voidcraft$lastOverloadWarning());
        }
        timing.unassigned();
        RuntimeState active = runtime;
        if (active == null || active.server() != server) {
            return;
        }
        // ADR-0059: below 1.0 the whole P0 to P10 pipeline runs only on the server ticks the
        // clock admits, so every Voidcraft system slows together and none of them is split. Vanilla
        // ticking, players, networking and the Valkyrien Skies physics thread are untouched; the
        // physics thread keeps applying the last actuator frame until P10 publishes the next.
        timing.next(0, TickWork.SCHEDULER);
        SimulationClock clock = simulationClock;
        SimulationTimescaleBroadcast broadcast = timescaleBroadcast;
        if (clock != null && broadcast != null) {
            // Presentation only: a client paces its projectile interpolation by it (ADR-0059 D5).
            broadcast.publish(server, clock.scale().thousandths());
        }
        timing.unassigned();
        if (clock != null && !clock.advance()) {
            // Vanilla TNT and VS physics continue on skipped simulation ticks. Keep the bubble
            // index and the damage admission frame aligned with their current physical placement
            // before entity ticks run; do not advance any shield or damage simulation work.
            timing.next(0, TickWork.SHIELDS);
            active.shields().refreshExternalFrames(active.ships().directory(), active.ships().state());
            timing.next(0, TickWork.DAMAGE);
            active.damageDriver().refreshExternalFrames();
            timing.unassigned();
            return;
        }
        timing.next(0, TickWork.SAVED_STATE);
        active.persistence().drain(active.registry(), failure ->
                LOGGER.error("asynchronous Voidcraft component persistence failed", failure));
        timing.next(0, TickWork.DAMAGE_SAVE);
        active.damagePersistence().drain(active.damageDriver().state(), failure ->
                LOGGER.error("asynchronous Voidcraft damage persistence failed", failure));
        timing.next(0, TickWork.LIFECYCLE);
        active.ships().beginTick(clock == null
                ? server.getTickCount()
                : clock.simulationTick(server.getTickCount()));
        active.ships().reconcileLifecycle();
        timing.unassigned();
        dev.voidcraft.bootstrap.planet.PlanetRuntime planets = planet;
        if (planets != null) {
            timing.next(0, TickWork.PLANETS);
            planets.p0(active.ships().tick());
            timing.unassigned();
        }
        timing.next(1, TickWork.PHYSICS_INGEST);
        active.flight().ingestPhysics(active.ships().directory(), active.ships().physics());
        timing.next(1, TickWork.COLLISION_INGEST);
        var collisionSettings = collisionConfig();
        var collisionTimer = contactEpisodes;
        long collisionStart = System.nanoTime();
        active.ships().watchCollisions(collisionSettings.dimensions());
        if (collisionWitnesses != null) {
            collisionWitnesses.ingest();
        }
        if (collisionTimer != null) {
            collisionWorkNanos += System.nanoTime() - collisionStart;
        }
        timing.next(2, TickWork.STRUCTURE);
        active.tickDriver().applyStructureEvents(active.ships().tick());
        timing.unassigned();
        // P2: the compartment mirror catches up with the blocks discovery just observed, and
        // persisted breaches are staged onto whichever ships have become tracked since.
        timing.next(2, TickWork.SAVED_STATE);
        active.atmospherePersister().installPending(active.atmosphere(), active.atmosphereGas());
        active.hazardPersister().installPending(active.hazards());
        active.combatStatusPersister().installPending(active.combatStatus());
        active.emergencyCablePersister().installPending(
                active.emergencyCables(), active.ships().directory().activeShips(), active.ships().tick());
        active.repairTaskPersister().installPending(active.repairs(), active.ships().directory().activeShips());
        dev.voidcraft.application.crew.CrewTickDriver crew = crews;
        dev.voidcraft.persistence.crew.CrewPersister crewSaves = crewPersister;
        if (crew != null && crewSaves != null) {
            // ADR-0112 D10: a ship's saved crew and work come back once she is active again.
            crewSaves.installPending(crew.crew(), active.ships().directory().activeShips(), active.ships().tick());
        }
        timing.next(2, TickWork.ATMOSPHERE);
        active.atmosphereDriver().applyStructureEvents(active.ships().tick());
        timing.unassigned();
        // The published topology outbox has no polling production consumer. Retire published
        // entries after the direct structure listeners and P2 consumers ran, before damage needs
        // an exact-region reservation. Otherwise its 64 slots fill permanently during barrages.
        timing.next(2, TickWork.STRUCTURE);
        active.tickDriver().acknowledgePublishedInvalidations();
        timing.next(2, TickWork.DOORS);
        active.atmosphereDoorProjection().sync(active.ships().directory().activeShips());
        timing.next(3, TickWork.STATIONS);
        active.stationDriver().bind(active.ships().directory());
        // The drain stage's own answers. Stages 5 to 10 — identity, lease, context, and the
        // subsystem's own refusal — decide here, a tick after a console reported its submit
        // acknowledgement, so this list is the only place those refusals exist at all.
        var drained = active.stationDriver().ingest(active.ships().tick());
        active.stationCommandDiagnostics().report(drained);
        dev.voidcraft.bootstrap.bugreport.BugRecorderService recorder = bugRecorder;
        if (recorder != null) {
            recorder.drained(drained);
        }
        transporterDiagnostics.commands(drained);
        // ADR-0067: a fire or launch the pipeline refused at stages 5 to 9 is answered to its seat.
        active.fireResults().ledger().observeDrain(drained, active.ships().tick());
        DevCommandContext dev = devContext;
        if (dev != null) {
            // Issue #107: a developer fire command learns here what stages 5 to 10 and the handler
            // decided, which is the only place that answer exists.
            dev.stationCommands().report(active.stationGateway(), drained, active.ships().tick(), courseKeeping());
        }
        timing.unassigned();
        ScenarioManager scenarios = scenarioManager;
        if (scenarios != null) {
            // ADR-0058: a scenario's crews renew their seats and press their keys here, in P3 after
            // the drain, reading last tick's committed state; what they submit drains next tick,
            // exactly as a console's presses do.
            timing.next(3, TickWork.SCENARIO);
            scenarios.tick(drained);
            timing.unassigned();
        }
        dev.voidcraft.bootstrap.match.MatchRuntime matchTick = matchRuntime;
        if (matchTick != null) {
            // Issue #313: the match advances where a scenario does, reading last tick's committed state; idle, it
            // costs one field read.
            timing.next(3, TickWork.MATCH);
            matchTick.tick(drained);
            timing.unassigned();
        }
        dev.voidcraft.bootstrap.scenario.HangarService hangars = hangarService;
        if (hangars != null) {
            // ADR-0076: a launch or recovery advances here, after the scenario that registered its
            // bay, reading last tick's committed state as a scenario step does.
            timing.next(3, TickWork.HANGARS);
            hangars.tick();
            timing.unassigned();
        }
        dev.voidcraft.bootstrap.scenario.ShipSpawnService spawns = spawnService;
        if (spawns != null) {
            // A spawned ship's build advances here, as a scenario's does; its setup engineer's
            // presses drain next tick like any seat's.
            timing.next(3, TickWork.SPAWNING);
            spawns.tick(drained);
            timing.unassigned();
        }
        dev.voidcraft.bootstrap.vessel.VesselRuntime vesselRuntime = vessels;
        if (vesselRuntime != null) {
            // Issue #414: the ledger's completions and the vessel build's phases, beside the scenario framework's
            // steps; its block commits wait for P8 in endTick.
            timing.next(3, TickWork.VESSELS);
            vesselRuntime.tick();
            timing.unassigned();
        }
        // ADR-0087: ENGAGE ALL reads what the drain answered its seats and the orders it applied, and
        // presses its keys; what it submits drains next tick, as a console's presses do.
        timing.next(3, TickWork.ENGAGE_ALL);
        active.engageAll().tick(drained, active.ships().tick());
        timing.unassigned();
        dev.voidcraft.bootstrap.computer.LumenRuntime computer = lumen;
        if (computer != null) {
            // ADR-0136 D6: a computer action's answer is the drain's, read here like every seat's.
            timing.next(3, TickWork.COMPUTER);
            computer.observeDrain(drained, active.ships().tick());
            computer.tick(active.ships().tick());
            timing.unassigned();
        }
        dev.voidcraft.application.automation.CourseKeeper keeper = courseKeepers;
        if (keeper != null) {
            // ADR-0091: every kept course's seat renewed, a lost target selected again.
            timing.next(3, TickWork.COURSE_KEEPER);
            keeper.tick(active.ships().tick());
            timing.unassigned();
        }
        dev.voidcraft.application.automation.ReturnFireAutomation answering = returnFires;
        if (answering != null) {
            // ADR-0106: after ENGAGE ALL, so a ship it has just taken is not also answered.
            timing.next(3, TickWork.RETURN_FIRE);
            answering.tick(active.ships().tick());
            timing.unassigned();
        }
        dev.voidcraft.application.automation.ShipAutomationRules automation = automationEngines;
        if (automation != null) {
            // ADR-0147: the crew's own rules, after every other automation so a rule never races one for a console,
            // and before the crew framework, which ADR-0112 D8 puts after every automation seat.
            timing.next(3, TickWork.AUTOMATION);
            automation.tick(drained, active.ships().tick());
            timing.unassigned();
        }
        if (crew != null) {
            // ADR-0112 D8: after every automation seat, so a crew seat never races one for a console; before the
            // repair gate advances, so a repair a crew actor starts here advances this tick.
            timing.next(3, TickWork.CREW);
            crew.tick(drained, active.ships().tick());
            timing.unassigned();
        }
        dev.voidcraft.bootstrap.atmosphere.CrewDoorHook doorHook = crewDoors;
        if (doorHook != null) {
            // P3, before the door motors declare below: a crew member's hand on a door, queued since the
            // last tick, and every walk-up, reach the same door intake Damage Control's key does.
            timing.next(3, TickWork.DOORS);
            doorHook.tick(server, active.ships().tick());
            timing.unassigned();
        }
        timing.next(3, TickWork.DOORS);
        active.atmosphereDoorProjection().sync(active.ships().directory().activeShips());
        timing.next(3, TickWork.REPAIR);
        active.repairGateway().drain(active.ships().tick());
        active.repairDriver().advance(active.ships().tick());
        timing.next(3, TickWork.SHIELDS);
        active.shields().bindActiveFrames(
                active.ships().directory(), active.ships().state(), active.ships().tick());
        timing.next(3, TickWork.DAMAGE);
        active.damageDriver().begin(active.ships().tick());
        timing.unassigned();
        dev.voidcraft.domain.hullfield.ExteriorShellService exteriorScans = hullShells;
        if (exteriorScans != null) {
            // ADR-0148 D2: the bounded exterior scans of hulls carrying an emitter, within their section budget.
            timing.next(3, TickWork.EXTERIOR_SCAN);
            exteriorScans.tick(active.ships().tick());
            timing.unassigned();
        }
        dev.voidcraft.domain.surface.HullSurfaceIndex surfaces = hullSurfaces;
        if (surfaces != null) {
            // Issue #661: P3, before P7's contact work, re-read what last tick's commits changed, then first reads.
            timing.next(3, TickWork.SURFACE_INDEX);
            surfaces.tick(active.ships().tick());
            timing.unassigned();
        }
        dev.voidcraft.bootstrap.collision.ContactEpisodeRuntime episodeBook = contactEpisodes;
        if (collisionWitnesses != null) {
            timing.next(3, TickWork.COLLISIONS);
            long collisionP3Start = System.nanoTime();
            if (episodeBook != null) {
                episodeBook.watch(collisionWitnesses);
            }
            collisionWitnesses.discover(active.ships().tick(), collisionSettings, System.nanoTime());
            if (episodeBook != null) {
                // Issue #647: right after the witness, before P7. Only active ships are resident.
                java.util.Set<ShipKey> resident = new java.util.HashSet<>();
                for (var ship : active.ships().directory().activeShips()) {
                    resident.add(ship.ship());
                }
                try {
                    episodeBook.observe(collisionWitnesses.latest(), active.ships().tick().tick(), collisionSettings,
                            resident::contains);
                } catch (RuntimeException failure) {
                    // Fail closed, as when the store cannot open: no book for the rest of the run, and nothing dealt.
                    LOGGER.error("Voidcraft contact episodes failed and are off for this run", failure);
                    contactEpisodes = null;
                    groundCrash = null;
                    shipCrash = null;
                    kineticShields = null;
                }
            }
            if (episodeBook != null) {
                collisionWorkNanos += System.nanoTime() - collisionP3Start;
            }
            timing.unassigned();
        }
        dev.voidcraft.domain.hullfield.HullFieldSystem demandingFields = hullFields;
        for (var ship : active.ships().directory().activeShips()) {
            timing.next(3, TickWork.SHIELDS, ship);
            active.shieldDriver().declareDemand(ship, active.ships().tick());
            timing.unassigned();
            dev.voidcraft.bootstrap.environment.EnvironmentHost demandingEnvironment = environment;
            if (demandingEnvironment != null) {
                // P3, before P5: a raised shield face reserves the watts its thermal block costs.
                timing.next(3, TickWork.ENVIRONMENT, ship);
                demandingEnvironment.reserve(ship, active.shields(), active.allocation(), active.registry());
                timing.unassigned();
            }
            if (demandingFields != null) {
                // P3, before P5: hull field emitters and cloaking devices reserve this tick's watts (ADR-0148).
                timing.next(3, TickWork.HULL_FIELDS, ship);
                demandingFields.declareDemand(ship, active.ships().tick());
                timing.unassigned();
            }
            timing.next(3, TickWork.WEAPONS, ship);
            active.weapons().declareDemand(ship, active.ships().tick());
            timing.unassigned();
            dev.voidcraft.domain.weapon.personal.ArmoryChargingSystem demandingArmory = armoryCharging;
            if (demandingArmory != null) {
                // P3, before P5: armory racks reserve the watts what they hold needs (ADR-0149).
                timing.next(3, TickWork.ARMORY, ship);
                demandingArmory.declareDemand(ship, active.ships().tick());
                timing.unassigned();
            }
            dev.voidcraft.domain.transporter.TransportOperations demandingTransporters = transportOperations;
            dev.voidcraft.domain.transporter.TransportWindows closingWindows = transportWindows;
            if (closingWindows != null) {
                // P3: every transport window that has run its time raises its region again (ADR-0156).
                timing.next(3, TickWork.TRANSPORTER);
                closingWindows.close(active.ships().tick().tick());
                dev.voidcraft.domain.transporter.TransportOperations ops = transportOperations;
                if (ops != null) {
                    // P3: a window opened for a transport closes when that transport ends (plan section 12.3).
                    long now = active.ships().tick().tick();
                    closingWindows.closeEnded((owner, core) -> {
                        Optional<dev.voidcraft.domain.transporter.TransportOperations.OperationView> view =
                                ops.viewOf(owner, core, now);
                        return view.isPresent() ? view.get().stage() : Optional.empty();
                    }, now);
                }
                dev.voidcraft.domain.transporter.TransportWindowRequests requests = transportWindowRequests;
                if (requests != null) {
                    requests.tick(active.ships().tick().tick());
                }
                timing.unassigned();
            }
            dev.voidcraft.bootstrap.warp.WarpRuntime demandingWarp = warp;
            if (demandingWarp != null) {
                // P3, before P5: warp coils reserve the watts the drive asked for (ADR-0171).
                timing.next(3, TickWork.WARP, ship);
                demandingWarp.declareDemand(ship);
                timing.unassigned();
            }
            if (demandingTransporters != null) {
                // P3, before P5: transporter cores and pattern buffers reserve the watts their operation needs.
                timing.next(3, TickWork.TRANSPORTER, ship);
                long demandStart = System.nanoTime();
                demandingTransporters.declareDemand(ship);
                transporterTickTimer.add(System.nanoTime() - demandStart);
                timing.unassigned();
            }
            // P3, before P5: life support reserves its watts so the allocation solve decides
            // whether they arrive. Declaring after the solve would read last tick's answer.
            timing.next(3, TickWork.LIFE_SUPPORT, ship);
            active.atmosphereDriver().declareLifeSupportDemand(ship, active.ships().tick());
            timing.next(3, TickWork.DECOMPRESSION, ship);
            active.decompression().declareBulkheadDemand(ship, active.ships().tick());
            timing.unassigned();
            // P3, alongside the door motors it will later ask to move: a cycling lock reserves its
            // pump watts so the same allocation solve decides whether the cycle advances or stalls.
            timing.next(3, TickWork.AIRLOCKS, ship);
            active.airlocks().declareDemand(ship, active.ships().tick());
            timing.unassigned();
            if (droneBayPower != null) {
                timing.next(3, TickWork.DRONES, ship);
                droneBayPower.declareDemand(ship);
                timing.unassigned();
            }
            timing.next(3, TickWork.LAUNCHERS, ship);
            active.launchers().declareDemand(ship, active.ships().tick());
            timing.next(3, TickWork.POINT_DEFENSE, ship);
            active.pointDefense().declareDemand(ship, active.ships().tick());
            timing.unassigned();
            // P3, and deliberately not the same thing the weapons above are doing. An emitter
            // draws continuously like a sensor array, so PowerAllocationSystem derives its load
            // from the type catalog itself rather than being pushed one; this publishes the
            // per-emitter figure that derivation is checked against, and a diagnostic reads.
            // Nothing downstream consumes the return value, which is why it is not assigned.
            timing.next(3, TickWork.EWAR, ship);
            active.ewar().declareDemand(ship.ship(), active.ships().tick());
            timing.unassigned();
        }
        // P3, before P5: every engaged or engaging tractor emitter reserves its watts (ADR-0072 D5).
        timing.next(3, TickWork.TRACTORS);
        active.tractors().declareDemand(active.ships().tick());
        timing.next(3, TickWork.HELM);
        active.flight().bind(active.ships().directory(), active.ships().state());
        timing.unassigned();
        // P3, after the flight bind: both ships of every tractor link are pinned to the same physics view
        // propulsion just bound, so the tractor half and the thruster half of one frame agree (ADR-0002 G5).
        timing.next(3, TickWork.TRACTORS);
        active.tractors().bind(active.ships().directory(), active.flight().pinned(active.ships().state()));
        timing.unassigned();
    }

    /**
     * The end of the tick, and the wall time the whole tick took from {@link #startTick}: vanilla tallies its own tick
     * times before this event, so only this measure includes what Voidcraft does here (ADR-0109 D12).
     */
    private void endTick(MinecraftServer server) {
        if (slowTicks != null) {
            slowTicks.voidcraftEndStarted();
        }
        timing.unassigned();
        try {
            runEndTick(server);
            timing.next(10, TickWork.COLLISIONS);
            if (collisionRange != null) { collisionRange.tick(); }
            timing.next(10, TickWork.SPACE);
            if (spaceRelocation != null) { spaceRelocation.tick(); }
            timing.unassigned();
        } finally {
            timing.unassigned();
            dev.voidcraft.bootstrap.space.SpaceRuntime spaceRuntime = space;
            Optional<dev.voidcraft.bootstrap.match.ServerTickCost> tickCost = tickMeter.read();
            long wholeTick = tickCost.map(dev.voidcraft.bootstrap.match.ServerTickCost::wallNanos).orElse(-1L);
            var collisionTimer = contactEpisodes;
            if (collisionTimer != null && wholeTick >= 0L) {
                collisionTimer.recordTick(collisionWorkNanos, wholeTick);
            }
            if (spaceRuntime != null && wholeTick >= 0L) {
                spaceRuntime.recordWholeTick(wholeTick);
            }
            dev.voidcraft.bootstrap.planet.PlanetRuntime planetTicks = planet;
            if (planetTicks != null && wholeTick >= 0L) {
                planetTicks.recordWholeTick(wholeTick);
            }
            dev.voidcraft.bootstrap.match.MatchRuntime matchTicks = matchRuntime;
            if (matchTicks != null) {
                // Issue #313: every staging tick of the whole server is measured against its 1,000 ms budget.
                tickCost.ifPresent(matchTicks::recordWholeTick);
            }
            dev.voidcraft.bootstrap.bugreport.BugRecorderService recorder = bugRecorder;
            if (recorder != null) {
                recorder.endTick();
            }
            if (slowTicks != null) {
                slowTicks.serverTickEnded(server.getTickCount(),
                        tickCost.map(dev.voidcraft.bootstrap.match.ServerTickCost::gcMillis).orElse(0L),
                        tickCost.map(dev.voidcraft.bootstrap.match.ServerTickCost::cpuNanos).orElse(-1L));
            }
            if (profiles.edged()) {
                // The engine's work after this callback is in this tick too: closeProfiledTick ends it. Until then
                // the time is Minecraft's, but for what the engine marks as its own.
                timing.outside();
                profiledCost = tickCost;
                profiledServer = server;
            } else {
                tickCost.ifPresent(cost -> profiles.end(cost.wallNanos(), cost.cpuNanos(), cost.gcMillis(),
                        id -> profileServer.allowed(server, id), profileServer.aggregate(), profileLabels,
                        (id, frame) -> profileServer.send(server, id, frame)));
            }
        }
    }

    /**
     * The server's whole tick has ended: the profiler's tick is its wall, from the engine's first mark to its last,
     * with the CPU and collection time the end-of-tick callback measured. A tick whose end-of-tick callback never ran,
     * or whose meter was not started, is not counted, as without the marks.
     */
    private void closeProfiledTick() {
        long wall = profiles.close();
        MinecraftServer server = profiledServer;
        Optional<dev.voidcraft.bootstrap.match.ServerTickCost> cost = profiledCost;
        profiledServer = null;
        profiledCost = Optional.empty();
        if (wall < 0 || server == null || cost.isEmpty()) {
            return;
        }
        profiles.end(wall, cost.get().cpuNanos(), cost.get().gcMillis(),
                id -> profileServer.allowed(server, id), profileServer.aggregate(), profileLabels,
                (id, frame) -> profileServer.send(server, id, frame));
    }

    private void runEndTick(MinecraftServer server) {
        RuntimeState active = runtime;
        if (active == null || active.server() != server) {
            return;
        }
        // ADR-0129: every seated player, every server tick, ahead of the slow-motion gate: standing up and the
        // seat's failsafe never wait for a slowed simulation.
        timing.next(3, TickWork.SEATS);
        dev.voidcraft.adapter.fabric.seat.SeatService.tick(server);
        timing.unassigned();
        dev.voidcraft.bootstrap.transporter.InhibitorFieldNotices inhibitorNotices = inhibitorFieldNotices;
        if (inhibitorNotices != null) {
            // Plan section 5.8: the room a player stands in, told when its field changes; presentation only.
            timing.next(3, TickWork.TRANSPORTER);
            inhibitorNotices.tick(server.getTickCount());
            timing.unassigned();
        }
        dev.voidcraft.domain.transporter.TransportBeacons beaconsNow = transportBeacons;
        if (beaconsNow != null) {
            // Plan section 5.9: a world beacon runs down in real time; every beacon's look follows its cell.
            timing.next(3, TickWork.BEACONS);
            beaconsNow.tickWorld();
            dev.voidcraft.bootstrap.presentation.BeaconSignalProjection signals = beaconSignals;
            if (signals != null) {
                signals.tick(beaconsNow, server.getTickCount());
            }
            timing.unassigned();
        }
        dev.voidcraft.domain.sensor.silhouette.AppearanceShellService shellService = appearanceShells;
        if (shellService != null) {
            // ADR-0154 D3: a few sections a tick of the hulls an operator asked about, on the server thread.
            timing.next(3, TickWork.SILHOUETTES);
            shellService.tick(new dev.voidcraft.model.time.TickStamp(server.getTickCount()));
            timing.unassigned();
        }
        // Every server tick, ahead of the slow-motion gate: players move at full speed under
        // ADR-0059, and the field that holds them has to follow them at the same speed.
        dev.voidcraft.bootstrap.gravity.CrewGravityHook gravityHook = crewGravity;
        if (gravityHook != null) {
            timing.next(3, TickWork.GRAVITY);
            gravityHook.tick(server);
            timing.unassigned();
        }
        // ADR-0107, after crew gravity so it sees who the field holds this tick.
        dev.voidcraft.bootstrap.lifesupport.CrewLifeSupportHook lifeSupportHook = crewLifeSupport;
        if (lifeSupportHook != null) {
            timing.next(3, TickWork.LIFE_SUPPORT);
            lifeSupportHook.tick(server);
            timing.unassigned();
        }
        // ADR-0148, every server tick ahead of the slow-motion gate: who is aboard follows players at full speed, and a
        // cloaked ship's crew must never lose sight of her because the simulation is slowed.
        dev.voidcraft.bootstrap.defense.HullFieldReplicationHook defenseReplication = hullFieldReplication;
        if (defenseReplication != null) {
            timing.next(3, TickWork.DEFENSE_NETWORK);
            defenseReplication.tick(server.getTickCount());
            timing.unassigned();
        }
        // Issue #37, ADR-0025 D6: every player in voidcraft:space is sent the sky they are owed,
        // from the positions the server holds. Every server tick, like crew gravity: a sky
        // follows the player, not the slow-motion gate.
        dev.voidcraft.bootstrap.space.SpaceRuntime spaceRuntime = space;
        if (spaceRuntime != null) {
            timing.next(3, TickWork.SPACE);
            spaceRuntime.tick(active.ships().directory(), active.ships().state());
            timing.unassigned();
        }
        // Issue #42 (ADR-0169): once a second, rebuild the catalog if the registry moved, survey every active ship
        // from the server's own position for her, check every confirmed route, and save what changed.
        dev.voidcraft.bootstrap.navigation.NavigationRuntime navigationRuntime = navigation;
        if (navigationRuntime != null && server.getTickCount() % dev.voidcraft.bootstrap.navigation.NavigationRuntime
                .PASS_TICKS == 0) {
            timing.next(3, TickWork.NAVIGATION);
            java.util.List<ShipKey> activeKeys = new java.util.ArrayList<>();
            for (var handle : active.ships().directory().activeShips()) {
                activeKeys.add(handle.ship());
            }
            navigationRuntime.tick(server.getTickCount(), activeKeys);
            timing.unassigned();
        }
        // Plan 8.2 (ADR-0184): once a second, every active ship's instruments survey the space objects near her.
        dev.voidcraft.bootstrap.survey.SpaceSurveyRuntime surveyRuntime = survey;
        if (surveyRuntime != null && server.getTickCount() % dev.voidcraft.bootstrap.survey.SpaceSurveyRuntime
                .PASS_TICKS == 0) {
            timing.next(3, TickWork.SENSORS);
            java.util.List<ShipKey> surveyed = new java.util.ArrayList<>();
            for (var handle : active.ships().directory().activeShips()) {
                surveyed.add(handle.ship());
            }
            surveyRuntime.tick(server.getTickCount(), surveyed);
            timing.unassigned();
        }
        // ADR-0193: right after it, every ship in warp surveys the end of her lane from the charts; her crew are told.
        dev.voidcraft.bootstrap.survey.WarpSurveyRuntime aheadRuntime = warpSurvey;
        if (aheadRuntime != null && surveyRuntime != null && navigationRuntime != null
                && server.getTickCount() % dev.voidcraft.bootstrap.survey.WarpSurveyRuntime.PASS_TICKS == 0) {
            timing.next(3, TickWork.SENSORS);
            try {
                java.util.Map<ShipKey, List<java.util.UUID>> crews = new java.util.HashMap<>();
                for (net.minecraft.server.level.ServerPlayer player : server.getPlayerList().getPlayers()) {
                    active.ships().shipCarrying(player).ifPresent(ship -> crews
                            .computeIfAbsent(ship, ignored -> new java.util.ArrayList<>()).add(player.getUUID()));
                }
                dev.voidcraft.bootstrap.survey.SensorsConfig sensing = surveyRuntime.config();
                aheadRuntime.tick(navigationRuntime.service(), server.getTickCount(), sensing.spaceSensing()
                        && sensing.surveyFromAfar() && surveyRuntime.service().isPresent(), crews,
                        (id, bytes) -> dev.voidcraft.adapter.fabric.warp.WarpPackets.sendSurvey(
                                server.getPlayerList().getPlayer(id), bytes));
            } catch (RuntimeException failure) {
                LOGGER.error("Voidcraft warp survey failed; it runs again next second", failure);
            }
            timing.unassigned();
        }
        dev.voidcraft.bootstrap.presentation.DentProjection dentProjection = dents;
        if (dentProjection != null) {
            timing.next(3, TickWork.VISUALS);
            dentProjection.tick();
            timing.unassigned();
        }
        dev.voidcraft.bootstrap.farhull.FarHullRuntime farHullRuntime = farHulls;
        if (farHullRuntime != null) {
            timing.next(3, TickWork.FAR_HULLS);
            farHullRuntime.tick();
            timing.unassigned();
        }
        var remoteTerrain = dev.voidcraft.adapter.fabric.terrain.RemoteTerrainService.running();
        if (remoteTerrain != null) {
            timing.next(3, TickWork.REMOTE_TERRAIN);
            remoteTerrain.tick();
            timing.unassigned();
        }
        dev.voidcraft.bootstrap.scenario.ShipSpawnService gallerySpawns = spawnService;
        if (gallerySpawns != null && farHullGallery.building()) {
            timing.next(3, TickWork.FAR_HULL_GALLERY);
            farHullGallery.tick(new dev.voidcraft.bootstrap.farhull.FarHullGallery.Spawns() {
                @Override
                public int start(String kind, DimensionKey dimension, dev.voidcraft.model.space.WorldPoint origin,
                        float yaw, Optional<java.util.UUID> player) {
                    return gallerySpawns.start(kind, dimension, origin, yaw, player);
                }

                @Override
                public Optional<dev.voidcraft.bootstrap.farhull.FarHullGallery.Standing> standing(int number) {
                    return gallerySpawns.standing(number).map(each ->
                            new dev.voidcraft.bootstrap.farhull.FarHullGallery.Standing(each.stands(), each.why()));
                }
            });
            timing.unassigned();
        }
        dev.voidcraft.bootstrap.presentation.CollisionEventProjection collisionEventSender = collisionEvents;
        if (collisionEventSender != null) {
            timing.next(3, TickWork.VISUALS);
            collisionEventSender.tick();
            timing.unassigned();
        }
        SimulationClock clock = simulationClock;
        if (clock != null && !clock.steppedThisTick()) {
            timing.skippedSolve();
            return;
        }
        timing.next(4, TickWork.POWER_TOPOLOGY);
        active.powerDriver().publishTopology();
        timing.next(4, TickWork.ATMOSPHERE_TOPOLOGY);
        active.atmosphereDriver().publishTopology();
        timing.unassigned();
        java.util.ArrayList<dev.voidcraft.domain.environment.EnvironmentRuntime.ShipPose> environmentPoses =
                new java.util.ArrayList<>();
        for (var ship : active.ships().directory().activeShips()) {
            // P5, then the one consequence a committed allocation has for physical repair work:
            // a temporary cable that spends its overload budget is marked here and burns out in
            // P8 beside the expiring ones.
            timing.next(5, TickWork.POWER, ship);
            java.util.Optional<dev.voidcraft.model.power.PowerAllocationView> environmentAllocation =
                    active.powerDriver().solvePower(ship, active.ships().tick());
            environmentAllocation.ifPresent(allocation -> active.repairDriver().observePowerOverload(allocation));
            timing.unassigned();
            dev.voidcraft.bootstrap.environment.EnvironmentHost reactorHeat = environment;
            if (reactorHeat != null) {
                // P5, before the thermal step: last sample's hull heat, which the cooling loop rejects.
                timing.next(5, TickWork.THERMAL, ship);
                active.powerDriver().setExternalHeat(ship.ship(), reactorHeat.ambientHeat(ship.ship()));
                timing.unassigned();
            }
            timing.next(5, TickWork.THERMAL, ship);
            var thermal = active.powerDriver().solveThermal(ship, active.ships().tick());
            timing.unassigned();
            dev.voidcraft.bootstrap.presentation.EmissiveStateProjection glow = emissive;
            if (glow != null) {
                timing.next(5, TickWork.VISUALS, ship);
                glow.project(ship, thermal, active.powerDriver().published(ship.ship()));
                timing.unassigned();
            }
            timing.next(6, TickWork.SHIELDS, ship);
            active.shieldDriver().step(ship, active.ships().tick());
            timing.unassigned();
            dev.voidcraft.bootstrap.environment.EnvironmentHost heatingPose = environment;
            if (heatingPose != null) {
                dev.voidcraft.bootstrap.planet.PlanetRuntime surfaces = planet;
                timing.next(6, TickWork.ENVIRONMENT, ship);
                heatingPose.surveyHull(
                        ship, active.ships().blocks(), environmentMaterials, active.ships().tick().tick());
                heatingPose.measure(ship, environmentAllocation, active.ships().state(),
                                (dimension, height) -> surfaces == null ? java.util.Optional.empty()
                                        : surfaces.bodyOfAir(dimension, height))
                        .map(pose -> dev.voidcraft.bootstrap.environment.EnvironmentHost.cooled(
                                pose, active.reactors().last(ship.ship())))
                        .ifPresent(environmentPoses::add);
                timing.unassigned();
            }
            dev.voidcraft.domain.hullfield.HullFieldSystem steppingFields = hullFields;
            if (steppingFields != null) {
                // P6, after the shields: charge, heat, breach field timers and the stealth field, against the watts P5
                // served (ADR-0148).
                timing.next(6, TickWork.HULL_FIELDS, ship);
                steppingFields.step(ship, active.ships().tick());
                timing.unassigned();
            }
            timing.next(6, TickWork.WEAPONS, ship);
            active.weapons().solve(ship, active.ships().tick());
            timing.unassigned();
            dev.voidcraft.domain.weapon.personal.ArmoryChargingSystem chargingArmory = armoryCharging;
            if (chargingArmory != null) {
                // P6, after P5: racks store what the network actually served them (ADR-0149).
                timing.next(6, TickWork.ARMORY, ship);
                chargingArmory.solve(ship, active.ships().tick());
                timing.unassigned();
            }
            dev.voidcraft.bootstrap.warp.WarpRuntime steppingWarp = warp;
            if (steppingWarp != null) {
                // P6, after P5: each ship's warp drive one tick further, against the watts P5 served (ADR-0171).
                timing.next(6, TickWork.WARP, ship);
                steppingWarp.step(ship, active.ships().tick());
                timing.unassigned();
            }
            dev.voidcraft.domain.transporter.TransportOperations steppingTransporters = transportOperations;
            if (steppingTransporters != null) {
                // P6, after P5: each installation OFFLINE or IDLE by what was served, its core cooled, and each
                // operation one tick further along its stage machine (ADR-0152).
                timing.next(6, TickWork.TRANSPORTER, ship);
                long stepStart = System.nanoTime();
                steppingTransporters.step(ship, active.ships().tick().tick());
                transporterTickTimer.add(System.nanoTime() - stepStart);
                dev.voidcraft.bootstrap.presentation.TransporterConditionProjection looks = transporterLooks;
                if (looks != null) {
                    looks.project(ship, steppingTransporters.looksOf(ship.ship()));
                }
                timing.unassigned();
            }
            // P6, after P5: reconcile gas onto the published topology, then advance the awake part
            // of the ship against the watts life support actually received.
            timing.next(6, TickWork.ATMOSPHERE, ship);
            active.atmosphereDriver().solveAtmosphere(ship, active.ships().tick());
            timing.next(6, TickWork.DECOMPRESSION, ship);
            active.decompression().solve(ship, active.ships().tick());
            timing.unassigned();
            // P6, after the door decisions it reads: the cycle advances against this tick's
            // committed apertures and this tick's gas, and stages any door movement it wants for
            // the next tick's decision.
            timing.next(6, TickWork.AIRLOCKS, ship);
            active.airlocks().solve(ship, active.ships().tick());
            timing.next(6, TickWork.HAZARDS, ship);
            active.hazards().solve(ship.ship(), active.ships().tick());
            timing.next(6, TickWork.MAGAZINES, ship);
            active.magazineAssociation().reconcile(ship, active.ships().tick());
            timing.next(6, TickWork.LAUNCHERS, ship);
            active.launchers().solve(ship, active.ships().tick());
            timing.next(6, TickWork.POINT_DEFENSE, ship);
            active.pointDefense().solve(ship, active.ships().tick());
            timing.unassigned();
            // P6, after P5: an emitter's heat and its thermal trip are advanced against the watts
            // it actually received, and a decoy launcher that is powered, cool and off cooldown
            // puts its projections into the belief of whoever can see this hull.
            timing.next(6, TickWork.EWAR, ship);
            active.ewar().solve(ship.ship(), active.ships().tick());
            timing.next(6, TickWork.DECOYS, ship);
            active.decoyLaunchers().launch(ship.ship(), active.ships().tick());
            timing.unassigned();
        }
        dev.voidcraft.bootstrap.environment.EnvironmentHost heating = environment;
        if (heating != null && spaceRuntime != null) {
            timing.next(6, TickWork.ENVIRONMENT);
            heating.sample(
                    environmentPoses,
                    spaceRuntime.registry(),
                    active.ships().tick().tick(),
                    spaceRuntime.celestialTickNow(),
                    dev.voidcraft.model.space.SectorLayout.standard());
            heating.conduct(environmentPoses, active.ships().tick().tick(),
                    ship -> active.atmosphereDriver().published(ship));
            timing.unassigned();
        }
        // P6, after P5 served the emitters and before the flight solve: every tractor link's spring,
        // reel, range, arc, strain and heat, and its two wrenches into the ledger P10 publishes.
        timing.next(6, TickWork.TRACTORS);
        active.tractors().solve(active.ships().tick());
        timing.next(6, TickWork.HELM);
        active.flight().solve(active.ships().directory(), active.ships().tick());
        timing.unassigned();
        // P7, after allocation and shields have both settled this tick and before any guided round
        // asks for a lock: an array's power is read from the allocation above, a target's shield
        // state from the bank above, and the projectile loop below now steers by the knowledge this
        // produces rather than by raw distance.
        // P7, before the sweep: the field every consumer reads for the rest of this tick is
        // published, and barrage jamming installs its effects into the overlay the sweep applies.
        // Installing after the sweep would leave every effect a tick late, which on a contact that
        // decays in seconds is the difference between jamming and nearly jamming.
        timing.next(7, TickWork.INTERFERENCE);
        active.interference().publish(active.ewar().buildField(active.ships().tick()));
        active.ewar().installSpoofEffects(active.spoofOverlay(), active.ships().tick());
        timing.unassigned();
        // P7, before the sweep: the relation every observation this tick is assessed against is
        // rebuilt from the live locks, designations and crews, and stale attacks are forgotten.
        timing.next(7, TickWork.IFF);
        active.iff().refresh(active.ships().tick());
        timing.next(7, TickWork.SENSORS);
        active.sensorDriver().tick(active.ships().tick());
        timing.unassigned();
        // P7, after the sweep and after the share pass inside it: every live decoy is merged into
        // the belief of the seat that holds it, through the same ledger ingress a real return uses.
        // Before locks, so fire control can lock a decoy on the tick it appears, exactly as it
        // would a hull.
        timing.next(7, TickWork.DECOYS);
        active.decoyContacts().merge(active.ships().tick());
        timing.unassigned();
        // P7, after the sweep and before any guided round asks for a lock: locks advance on the
        // knowledge this tick produced and the interference published above, so a launcher
        // resolving below and a projectile steering below both read the same tick's answer.
        timing.next(7, TickWork.LOCKS);
        active.locks().tick(active.ships().tick());
        active.spoofProjections().expire(active.ships().tick());
        timing.unassigned();
        for (var ship : active.ships().directory().activeShips()) {
            timing.next(7, TickWork.WEAPONS, ship);
            active.weapons().resolveFire(ship, active.ships().tick());
            timing.next(7, TickWork.LAUNCHERS, ship);
            active.fireResults().ledger().launched(
                    active.launchers().resolveLaunches(ship, active.ships().tick()), active.ships().tick());
            timing.unassigned();
        }
        dev.voidcraft.bootstrap.weapon.FlakTurretPresentation turretLooks = flakTurrets;
        if (turretLooks != null) {
            // Issue #716, after this tick's locks and shots: where each flak turret is laying, only when it changed.
            timing.next(7, TickWork.VISUALS);
            turretLooks.tick(server.getTickCount());
            timing.unassigned();
        }
        dev.voidcraft.bootstrap.weapon.FlakImpactPresentation impactLooks = flakImpacts;
        if (impactLooks != null) {
            // Issue #716 Stage 6: this tick's committed flak hits, once their shield anchors are in.
            timing.next(7, TickWork.VISUALS);
            impactLooks.tick();
            timing.unassigned();
        }
        dev.voidcraft.domain.weapon.personal.PersonalWeaponSystem resolvingPersonal = personalWeapons;
        if (resolvingPersonal != null) {
            // P7, beside the ship weapons and before the damage queue resolves: handheld shots paid for since the last
            // tick meet fields, hulls, bodies and terrain by the same rules a ship's beam does (ADR-0149).
            timing.next(7, TickWork.PERSONAL_WEAPONS);
            resolvingPersonal.resolve();
            timing.unassigned();
        }
        dev.voidcraft.domain.transporter.TransportOperations resolvingTransports = transportOperations;
        if (resolvingTransports != null) {
            // P7: every transport at its commit tick re-validates its passengers and destination; nothing moves yet.
            for (var ship : active.ships().directory().activeShips()) {
                timing.next(7, TickWork.TRANSPORTER, ship);
                long resolveStart = System.nanoTime();
                resolvingTransports.resolve(ship, active.ships().tick().tick());
                transporterTickTimer.add(System.nanoTime() - resolveStart);
                timing.unassigned();
            }
        }
        // P7, after the locks advanced and beside the weapons: pending tractor engages are resolved and
        // held beams' lines re-checked, within the server-wide budget. Staged only; P8 commits.
        timing.next(7, TickWork.TRACTORS);
        active.tractors().resolve(active.ships().directory(), active.ships().tick());
        timing.unassigned();
        // Dimension-scoped, not ship-scoped, and once per tick: ProjectileRegistry's own javadoc is
        // explicit that a live projectile carries no owning ship's frame to key off, so every loaded
        // dimension is advanced exactly once regardless of how many ships are active in it. Mirrors
        // the engine adapter's own server.getAllLevels() enumeration (the only existing
        // per-dimension iteration in this codebase) rather than inventing a second one.
        timing.next(7, TickWork.PROJECTILES);
        for (ServerLevel level : server.getAllLevels()) {
            active.projectiles().tick(dimensionKeyOf(level), active.ships().tick());
        }
        timing.unassigned();
        // ADR-0151: after every round has moved and before the damage drain, so this tick's Nullstar
        // corridor and splash pulses resolve this tick.
        timing.next(7, TickWork.NULLSTAR);
        active.nullstarDetonations().tick(active.ships().tick());
        timing.unassigned();
        // Point defense's own engage() javadoc requires this to run after the dimension-wide
        // projectile tick above, so a mount's target selection reads this tick's current projectile
        // positions rather than last tick's stale ones.
        for (var ship : active.ships().directory().activeShips()) {
            timing.next(7, TickWork.POINT_DEFENSE, ship);
            active.pointDefense().engage(ship, active.ships().tick());
            timing.unassigned();
        }
        dev.voidcraft.domain.collision.GroundCrashDriver crashes = groundCrash;
        dev.voidcraft.domain.collision.ShipCrashDriver rams = shipCrash;
        if (crashes != null) {
            // P7, before the damage queue resolves: one bounded crush slice per crashed hull is planned and admitted.
            timing.next(7, TickWork.COLLISIONS);
            crashes.resolve(active.ships().tick());
            timing.unassigned();
        }
        if (rams != null) {
            timing.next(7, TickWork.COLLISIONS);
            rams.resolve(active.ships().tick());
            timing.unassigned();
        }
        dev.voidcraft.bootstrap.environment.EnvironmentHost hullHeat = environment;
        if (hullHeat != null) {
            // P7, before the damage queue resolves: a damage-band hull takes one environmental ray.
            for (var ship : active.ships().directory().activeShips()) {
                timing.next(7, TickWork.ENVIRONMENT, ship);
                hullHeat.submitHull(ship, active.ships().state(), active.damageDriver(), active.ships().tick());
                timing.unassigned();
            }
        }
        timing.next(7, TickWork.DAMAGE);
        active.damageDriver().resolve();
        timing.next(8, TickWork.DAMAGE);
        active.damageDriver().commit();
        timing.unassigned();
        if (crashes != null) {
            // P8, beside the damage commit: the admitted crush slices commit and settle their episodes' ledgers.
            timing.next(8, TickWork.COLLISIONS);
            crashes.commit(active.ships().tick());
            timing.unassigned();
        }
        if (rams != null) {
            timing.next(8, TickWork.COLLISIONS);
            rams.commit(active.ships().tick());
            timing.unassigned();
        }
        dev.voidcraft.domain.collision.KineticShieldBarrier barrier = kineticShields;
        if (barrier != null) {
            // P8, after the damage commit: bubble contacts spend their faces against the same bank revision the
            // weapons just committed against, and stage the impulses P10 publishes.
            timing.next(8, TickWork.SHIELDS);
            barrier.step(active.ships().tick());
            timing.unassigned();
        }
        dev.voidcraft.bootstrap.collision.CrewEffectsHook crewJolts = crewEffects;
        if (crewJolts != null) {
            // Issue #681 (D5): after the commit, so only admitted pulses reach the crew.
            timing.next(8, TickWork.CREW_JOLTS);
            crewJolts.tick(server, active.ships().tick().tick());
            timing.unassigned();
        }
        // After the commit, so a hit resolved this tick is answered before its correlation expires.
        timing.next(8, TickWork.FIRE_RESULTS);
        active.fireResults().ledger().endTick(active.ships().tick());
        timing.unassigned();
        for (var ship : active.ships().directory().activeShips()) {
            timing.next(8, TickWork.DECOMPRESSION, ship);
            active.decompression().commit(ship, active.ships().tick());
            timing.next(8, TickWork.AIRLOCKS, ship);
            active.airlocks().commit(ship, active.ships().tick());
            timing.next(8, TickWork.HAZARDS, ship);
            active.hazards().commitComponentDamage(ship.ship(), active.ships().tick());
            active.hazards().commitBlockDamage(ship.ship());
            timing.unassigned();
            if (repairDrones != null) {
                timing.next(8, TickWork.DRONES, ship);
                repairDrones.commitHeatDamage(ship.ship(),
                        cell -> active.hazards().damagesMachineryAt(ship.ship(), cell));
                timing.unassigned();
            }
        }
        timing.next(8, TickWork.REPAIR);
        active.repairDriver().commit(active.ships().tick());
        timing.unassigned();
        dev.voidcraft.bootstrap.vessel.VesselRuntime vesselRuntime = vessels;
        if (vesselRuntime != null) {
            // ADR-0006 D5: a vessel's hull is committed in P8, where a repair is, within its per-tick budget.
            timing.next(8, TickWork.VESSELS);
            vesselRuntime.commit();
            timing.unassigned();
        }
        timing.next(8, TickWork.REPAIR);
        active.repairDriver().expireEmergencyCables(active.ships().tick());
        timing.unassigned();
        // P8, after the commit: a breach reaches the mirror on the tick it was blown rather than
        // the next one, so P4 publishes a vented room one tick sooner.
        timing.next(8, TickWork.ATMOSPHERE);
        active.atmosphereDriver().applyCommittedMutations(active.ships().tick());
        timing.unassigned();
        dev.voidcraft.domain.hullfield.HullFieldSystem committingFields = hullFields;
        if (committingFields != null) {
            // P8, after the damage commit told it every hull block destroyed and atmosphere minted the breaches: holes
            // become breach fields, and field blocks are written through the Ship API within their budget (ADR-0148).
            timing.next(8, TickWork.HULL_FIELDS);
            committingFields.commit(active.ships().tick());
            timing.unassigned();
        }
        timing.next(8, TickWork.OWNERSHIP);
        active.tickDriver().commitOwnership(active.ships().tick());
        timing.unassigned();
        dev.voidcraft.bootstrap.planet.PlanetRuntime committingPlanets = planet;
        if (committingPlanets != null) {
            // P8: Issue #39's approach regions, hull census and the one native planet transfer.
            timing.next(8, TickWork.PLANETS);
            committingPlanets.p8(active.ships().tick());
            timing.unassigned();
        }
        dev.voidcraft.bootstrap.warp.WarpRuntime committingWarp = warp;
        if (committingWarp != null) {
            // P8: warp moves whose journal entries are on disk, settled moves, bubble riders, recovery (ADR-0171).
            timing.next(8, TickWork.WARP);
            committingWarp.p8(active.ships().tick());
            timing.unassigned();
        }
        dev.voidcraft.domain.transporter.TransportOperations committingTransports = transportOperations;
        if (committingTransports != null) {
            // P8: each resolved transport moves its passengers, each at most once (ADR-0152, plan section 19.2).
            for (var ship : active.ships().directory().activeShips()) {
                timing.next(8, TickWork.TRANSPORTER, ship);
                long commitStart = System.nanoTime();
                committingTransports.commit(ship, active.ships().tick().tick());
                // P8: each inhibitor mode a console asked for this tick is written onto its component (plan 5.8).
                committingTransports.installations().inhibitors().commit(ship.ship(), active.ships().tick());
                transporterTickTimer.add(System.nanoTime() - commitStart);
                timing.unassigned();
            }
            timing.next(8, TickWork.DIAGNOSTICS);
            transporterTickTimer.endTick();
            transporterDiagnostics.stages(committingTransports, active.ships().directory().activeShips(),
                    active.ships().tick().tick());
            timing.unassigned();
            dev.voidcraft.domain.transporter.TransportRecallService recalling = transportRecalls;
            if (recalling != null) {
                timing.next(8, TickWork.TRANSPORTER);
                recalling.tick(active.ships().tick().tick());
                timing.unassigned();
            }
            dev.voidcraft.domain.transporter.BrigFields cages = brigFields;
            if (cages != null) {
                // After P8's arrivals: each cage whose time, power or receiver is gone drops (plan section 5.12).
                for (var ship : active.ships().directory().activeShips()) {
                    timing.next(8, TickWork.TRANSPORTER, ship);
                    cages.step(ship, active.ships().tick().tick());
                    timing.unassigned();
                }
            }
            dev.voidcraft.bootstrap.transporter.InvoluntaryWarningsServer warning = involuntaryWarnings;
            if (warning != null) {
                timing.next(8, TickWork.TRANSPORTER);
                warning.tick(active.ships().tick().tick());
                timing.unassigned();
            }
            timing.next(8, TickWork.PERSISTENCE);
            saveCommunicators(active.ships().tick().tick(), false);
            saveBeacons(active.ships().tick().tick(), false);
            saveRoomNames(active.ships().tick().tick(), false);
            timing.unassigned();
            dev.voidcraft.domain.transporter.TransportSiteCatalog sites = transportSites;
            if (sites != null) {
                // After P8: this tick's share of the landing-site walks (ADR-0152 Amendment 7, plan section 7.3).
                timing.next(8, TickWork.TRANSPORTER);
                sites.tick(active.ships().tick().tick());
                timing.unassigned();
            }
            dev.voidcraft.domain.transporter.PersonnelSensing sensing = personnelSensing;
            dev.voidcraft.bootstrap.transporter.FabricPersonnelSensing sensingPorts = personnelSensingPorts;
            dev.voidcraft.domain.transporter.InteriorDisclosure disclosure = interiorDisclosure;
            if (sensing != null && sensingPorts != null && disclosure != null) {
                // After P8's moves: who stands where this tick is a visit, then every held scan measures (ADR-0155).
                timing.next(8, TickWork.TRANSPORTER);
                sensingPorts.recordVisits(disclosure, active.ships().tick().tick());
                sensing.step(active.ships().tick().tick());
                timing.unassigned();
            }
            dev.voidcraft.application.transporter.TransportCycleBroadcaster cycles = transportCycles;
            if (cycles != null) {
                // After P8's moves: every running transport's anchors again, read from this tick's frames.
                timing.next(8, TickWork.TRANSPORTER);
                cycles.tick(active.ships().tick().tick());
                timing.unassigned();
            }
        }
        for (var ship : active.ships().directory().activeShips()) {
            timing.next(8, TickWork.THERMAL, ship);
            active.powerDriver().commitThermal(ship, active.ships().tick());
            timing.next(8, TickWork.SHIELDS, ship);
            active.shieldDriver().commit(ship, active.ships().tick());
            timing.unassigned();
            dev.voidcraft.bootstrap.environment.EnvironmentHost striking = environment;
            if (striking != null) {
                // P8: a due thermal band takes health from sensors, computers, then life support.
                timing.next(8, TickWork.ENVIRONMENT, ship);
                striking.harm(ship, active.registry(), active.ships().tick());
                timing.unassigned();
            }
        }
        dev.voidcraft.bootstrap.environment.EnvironmentHost radiating = environment;
        if (radiating != null) {
            timing.next(8, TickWork.ENVIRONMENT);
            long simulation = active.ships().tick().tick();
            for (net.minecraft.server.level.ServerPlayer player : active.server().getPlayerList().getPlayers()) {
                if (player.isSpectator()) {
                    continue;
                }
                float amount = radiating.crewStrike(player.getUUID(), active.ships().shipCarrying(player), simulation);
                if (amount > 0.0f) {
                    player.hurt(player.damageSources().generic(), amount);
                }
            }
            timing.unassigned();
        }
        // P8, after the damage commit: tractor latches and breaks become state, a breaking link's ledger
        // entries are cleared before P10 can publish them, heat is written back, and alerts are raised.
        timing.next(8, TickWork.TRACTORS);
        active.tractors().commit(active.ships().tick());
        timing.next(8, TickWork.HELM);
        active.flight().commit(active.ships().directory(), active.ships().tick());
        timing.unassigned();
        // Issue #312, after every commit of the tick and before it is saved or published: whether each
        // ship whose state changed is still in the fight.
        timing.next(8, TickWork.COMBAT_STATUS);
        java.util.List<ShipKey> activeKeys = new java.util.ArrayList<>();
        for (var ship : active.ships().directory().activeShips()) {
            activeKeys.add(ship.ship());
        }
        active.combatStatus().tick(active.ships().tick().tick(), activeKeys);
        timing.next(8, TickWork.PERSISTENCE);
        active.persistence().capture(active.registry());
        timing.next(8, TickWork.DAMAGE_SAVE);
        active.damagePersistence().capture(active.damageDriver().state());
        timing.next(8, TickWork.PERSISTENCE);
        active.shieldPersister().saveDirty(active.shields(), failure -> LOGGER.error(
                "Voidcraft shield {} failed for {}; pending state retained, retry in {} ticks",
                failure.operation(), failure.ship(), failure.retryAfterCalls(), failure.cause()));
        // Every save below keeps its state dirty when its write fails, so the guard only has to keep the
        // failure out of the tick and back it off; a Windows replace refusal must not end the server.
        persistenceGuard.tick();
        timing.next(8, TickWork.POWER_SAVE);
        persistenceGuard.run("power network state", () -> active.powerPersister().saveDirty(active.power()));
        persistenceGuard.run("power allocation state",
                () -> active.allocationPersister().saveDirty(active.allocation()));
        active.reactorPersister().saveDirty(active.reactors(), failure -> LOGGER.error(
                "Voidcraft reactor {} failed for {}; pending state retained, retry in {} ticks",
                failure.operation(), failure.ship(), failure.retryAfterCalls(), failure.cause()));
        timing.next(8, TickWork.PERSISTENCE);
        persistenceGuard.run("atmosphere state",
                () -> active.atmospherePersister().saveDirty(active.atmosphere(), active.atmosphereGas()));
        persistenceGuard.run("hazard state", () -> active.hazardPersister().saveDirty(active.hazards()));
        persistenceGuard.run("combat status",
                () -> active.combatStatusPersister().saveDirty(active.combatStatus()));
        persistenceGuard.run("emergency cable state", () -> active.emergencyCablePersister()
                .saveDirty(active.emergencyCables(), active.ships().tick()));
        persistenceGuard.run("repair task state", () -> active.repairTaskPersister().saveDirty(active.repairs()));
        persistenceGuard.run("drone fleet state", this::saveDroneFleets);
        timing.unassigned();
        dev.voidcraft.application.crew.CrewTickDriver crew = crews;
        dev.voidcraft.persistence.crew.CrewPersister crewSaves = crewPersister;
        if (crew != null && crewSaves != null) {
            timing.next(8, TickWork.CREW_SAVE);
            persistenceGuard.run("crew state", () -> crewSaves.saveDirty(crew.crew(), active.ships().tick()));
            timing.unassigned();
        }
        dev.voidcraft.persistence.hullfield.HullFieldPersister hullFieldSaves = hullFieldPersister;
        dev.voidcraft.domain.hullfield.HullFieldSystem savedFields = hullFields;
        if (hullFieldSaves != null && savedFields != null && active.ships().tick().tick() % 20L == 0L) {
            // ADR-0148 D10: at most once a second, every ship whose hull fields changed, and retired ships deleted.
            try {
                timing.next(8, TickWork.PERSISTENCE);
                hullFieldSaves.save(savedFields.drainDirty(), savedFields.drainRetired());
                for (String unwritten : hullFieldSaves.drainFailures()) {
                    LOGGER.error("Voidcraft hull field state of {} could not be saved", unwritten);
                }
                timing.unassigned();
            } catch (RuntimeException failure) {
                LOGGER.error("Voidcraft hull field state could not be saved; it is tried again next change", failure);
            }
        }
        dev.voidcraft.bootstrap.collision.ContactEpisodeRuntime savedEpisodes = contactEpisodes;
        if (savedEpisodes != null) {
            timing.next(8, TickWork.PERSISTENCE);
            long collisionPersistStart = System.nanoTime();
            // Issue #647: changed contact episode shards, at most once every 20 simulation ticks.
            try {
                savedEpisodes.persist(active.ships().tick().tick());
            } catch (RuntimeException failure) {
                LOGGER.error("Voidcraft contact episodes could not be saved; tried again next write", failure);
            }
            collisionWorkNanos += System.nanoTime() - collisionPersistStart;
            timing.unassigned();
        }
        dev.voidcraft.persistence.automation.AutomationPersister automationSaves = automationPersister;
        dev.voidcraft.domain.automation.ShipAutomationBook automationBook = automationBooks;
        if (automationSaves != null && automationBook != null && (!automationBook.dirtyShips().isEmpty()
                || !automationBook.retiredShips().isEmpty())) {
            try {
                timing.next(8, TickWork.PERSISTENCE);
                automationSaves.saveDirty(automationBook);
                timing.unassigned();
            } catch (RuntimeException failure) {
                LOGGER.error("Voidcraft automation state could not be saved; it is tried again next change", failure);
            }
        }
        dev.voidcraft.persistence.tractor.TractorSettingsPersister tractorSaves = tractorSettingsPersister;
        TractorSystem tractorBook = tractorSettingsBook;
        if (tractorSaves != null && tractorBook != null && (!tractorBook.dirtySettings().isEmpty()
                || !tractorBook.retiredSettings().isEmpty())) {
            try {
                var saved = tractorSaves.saveDirty(tractorBook);
                if (!saved.failures().isEmpty()) {
                    LOGGER.warn("Voidcraft tractor settings of {} could not be written; tried again next save",
                            saved.failures());
                }
            } catch (RuntimeException failure) {
                LOGGER.error("Voidcraft tractor settings could not be saved; tried again next change", failure);
            }
        }
        if (droneProjection != null && repairDrones != null) {
            timing.next(9, TickWork.DRONE_NETWORK);
            droneProjection.tick(server, active.ships(), repairDrones);
            timing.unassigned();
        }
        timing.next(9, TickWork.GAS_NETWORK);
        active.decompressionReplication().publish(active.ships().directory().activeShips());
        timing.unassigned();
        // Issue #110's bridge readouts, published in the same phase and on the same terms: the
        // frame is every seated, online crew member, and the coordinator decides which of them
        // are actually owed bytes this tick.
        // Science goes first so the bridge readout and the Tactical armament report can hold back
        // for one tick any seat it just sent a report to: each channel fits ADR-0003's per-tick
        // ceiling on its own, and Issue #162 measured that all three at their widest together do
        // not.
        timing.next(9, TickWork.SCIENCE_NETWORK);
        Set<Long> reports = active.scienceReplication().publish(active.ships().tick());
        timing.next(9, TickWork.TACTICAL_NETWORK);
        Set<Long> sentScience = TacticalFleetChannel.publish(server, reports);
        timing.next(9, TickWork.BRIDGE_NETWORK);
        active.bridgeReadouts().publish(
                active.ships().directory().activeShips(), active.ships().tick(), sentScience);
        timing.unassigned();
        // Issue #161's alerts, after the commit and beside the readouts they complement.
        timing.next(9, TickWork.ALERT_NETWORK);
        active.shipAlerts().publish(active.ships().directory().activeShips(), active.ships().tick());
        timing.unassigned();
        // ADR-0066: the bridge tactical picture, after the Science reports it is taken from, holding
        // back any reader who was just sent their own report.
        timing.next(9, TickWork.TACTICAL_NETWORK);
        active.tacticalPictures().publish(active.ships().directory().activeShips(),
                active.scienceReplication().tacticalPictures(), active.ships().tick(), sentScience);
        timing.next(10, TickWork.PHYSICS_PUBLISH);
        dev.voidcraft.domain.ship.ShipPhysicsPort physics = active.ships().physics();
        dev.voidcraft.bootstrap.scenario.ScenarioManager scenarios = scenarioManager;
        dev.voidcraft.bootstrap.scenario.ShipSpawnService spawns = spawnService;
        dev.voidcraft.bootstrap.match.MatchRuntime matchFrames = matchRuntime;
        if (scenarios != null || spawns != null || matchFrames != null) {
            physics = new ScenarioPhysicsPort(physics, frame -> {
                if (scenarios != null) {
                    scenarios.beforeActuatorFrame(frame);
                }
                if (matchFrames != null) {
                    matchFrames.beforeActuatorFrame(frame);
                }
                if (spawns != null) {
                    spawns.beforeActuatorFrame(frame);
                }
            });
        }
        active.flight().publish(physics, active.ships().directory(), active.ships().tick());
        timing.unassigned();
        // P10, after the actuator frame: a client is told what the tick's committed solution is
        // visibly doing — which nozzles are lit and how hard — on its own coalesced, rate-limited
        // cadence rather than every tick.
        timing.next(10, TickWork.EFFECTS_NETWORK);
        active.thrusterPlumes().publish(
                active.ships().directory().activeShips(), active.ships().tick());
        timing.unassigned();
        dev.voidcraft.bootstrap.planet.PlanetRuntime persistingPlanets = planet;
        if (persistingPlanets != null) {
            // P10: Issue #39's acknowledged journal writes, completion and quarantine.
            timing.next(10, TickWork.PLANETS);
            persistingPlanets.p10(active.ships().tick());
            timing.unassigned();
        }
        dev.voidcraft.bootstrap.warp.WarpRuntime persistingWarp = warp;
        if (persistingWarp != null) {
            // P10: the warp drive saves what changed and its clock advances (ADR-0171 D5).
            timing.next(10, TickWork.WARP);
            persistingWarp.p10();
            timing.unassigned();
        }
        // P10, after the P8 commit told it every latch and end: each towing ship's beams, on the
        // tractor cadence (immediate on a transition, a band change at most every 4 ticks, a keep-alive).
        timing.next(10, TickWork.EFFECTS_NETWORK);
        active.tractorBeams().publish(active.ships().tick());
        timing.unassigned();
        // P10, after the damage commit above: a hull hit reaches a client as a located spark, once,
        // the tick it first appears in DamagePipeline#lastCommit().
        timing.next(10, TickWork.EFFECTS_NETWORK);
        active.hullImpactReplication().publish(active.ships().directory().activeShips());
        timing.unassigned();
        // ADR-0067: each seat's fire results, change-only, the tick they were decided.
        timing.next(10, TickWork.FIRE_RESULTS);
        active.fireResults().publish(active.ships().directory().activeShips());
        timing.unassigned();
        // P10: a breaker or the life support lock changed: its sound, and a prompt power panel report.
        dev.voidcraft.bootstrap.power.PowerCueProjection cues = powerCues;
        dev.voidcraft.bootstrap.power.PowerCueProjection.Sink cueSink = powerCueSink;
        if (cues != null && cueSink != null) {
            timing.next(10, TickWork.EFFECTS_NETWORK);
            cues.publish(cueSink, active.power(), active.allocation(), active.ships().directory().activeShips());
            timing.unassigned();
        }
    }

    private void stopRuntime(MinecraftServer server) {
        profiles.reset();
        if (collisionRange != null) { collisionRange.shutdown(); collisionRange = null; }
        if (spaceRelocation != null) { spaceRelocation.shutdown(); spaceRelocation = null; }
        collisionWitnesses = null;
        dev.voidcraft.bootstrap.collision.ContactEpisodeRuntime stoppingEpisodes = contactEpisodes;
        contactEpisodes = null;
        groundCrash = null;
        shipCrash = null;
        kineticShields = null;
        if (stoppingEpisodes != null) {
            try {
                stoppingEpisodes.writeAll(stoppingEpisodes.book().snapshot().tick());
            } catch (RuntimeException failure) {
                LOGGER.error("Voidcraft contact episodes did not flush during shutdown", failure);
            }
        }
        adminControl = null;
        dev.voidcraft.bootstrap.bugreport.BugRecorderService stoppingRecorder = bugRecorder;
        bugRecorder = null;
        if (stoppingRecorder != null) {
            stoppingRecorder.shutdown();
        }
        dev.voidcraft.bootstrap.computer.LumenRuntime stoppingComputer = lumen;
        lumen = null;
        if (stoppingComputer != null) {
            stoppingComputer.stop();
        } else {
            dev.voidcraft.adapter.fabric.computer.LumenBridge.uninstall();
        }
        RuntimeState active = runtime;
        if (active == null || active.server() != server) {
            // A start that failed before `runtime` was assigned still installed the static bridges,
            // and an integrated client starts a second world in the same JVM. Clearing them here as
            // well as below is what stops world two's consoles binding into world one's registry.
            DevCommandBridge.uninstall();
            BridgeStationBridge.uninstall();
            dev.voidcraft.adapter.fabric.computer.ComputerViews.uninstall();
            PowerBlockBridge.uninstall();
            RepairInteractionBridge.uninstall();
            dev.voidcraft.adapter.fabric.transit.TurboliftRegistrations.clear();
            dev.voidcraft.adapter.fabric.seat.SeatRegistrations.uninstall();
            dev.voidcraft.adapter.fabric.hangar.HangarRegistrations.clear();
            matchRuntime = null;
            crewGravity = null;
            dampers = null;
            crewEffects = null;
            gravityServer = null;
            residencyShips = null;
            emissive = null;
            dents = null;
            dev.voidcraft.bootstrap.farhull.FarHullRuntime stoppingFarHulls = farHulls;
            if (stoppingFarHulls != null) {
                stoppingFarHulls.shutdown();
            }
            farHulls = null;
            var stoppingTerrain = dev.voidcraft.adapter.fabric.terrain.RemoteTerrainService.running();
            if (stoppingTerrain != null) {
                stoppingTerrain.stop();
            }
            collisionEvents = null;
            flakTurrets = null;
            flakImpacts = null;
            dev.voidcraft.bootstrap.lifesupport.CrewLifeSupportHook stoppingLifeSupport = crewLifeSupport;
            crewLifeSupport = null;
            if (stoppingLifeSupport != null) {
                // Fabric's SERVER_STOPPING runs before the player list is saved, so this lands. Guarded
                // like every flush here, so a failure cannot skip the static cleanup below.
                try {
                    stoppingLifeSupport.flushAll();
                } catch (RuntimeException failure) {
                    LOGGER.error("Voidcraft life support did not flush suit tanks during shutdown", failure);
                }
            }
            dev.voidcraft.bootstrap.ownership.SurvivalOwnershipHost stoppingOwnership = survivalOwnership;
            survivalOwnership = null;
            shipEngine.watchAssemblies(null);
            dev.voidcraft.adapter.fabric.ownership.OwnedHullGuard.install(null);
            if (stoppingOwnership != null) {
                try {
                    stoppingOwnership.flush();
                } catch (RuntimeException failure) {
                    LOGGER.error("Voidcraft ownership did not flush during shutdown", failure);
                }
            }
            dev.voidcraft.adapter.fabric.space.SpaceWeightless.clear();
            crewDoors = null;
            courseKeepers = null;
            returnFires = null;
            crews = null;
            crewPersister = null;
            automationBooks = null;
            automationEngines = null;
            automationPersister = null;
            tractorSettingsPersister = null;
            tractorSettingsBook = null;
            hullFields = null;
            hullFieldReplication = null;
            inhibitorFieldNotices = null;
            appearanceShells = null;
            saveBeacons(0, true);
            transportBeacons = null;
            beaconStore = null;
            beaconSignals = null;
            beaconsSaved = Long.MIN_VALUE;
            dev.voidcraft.adapter.fabric.transporter.TransportBeaconAuthority.install(null);
            personalWeapons = null;
            armoryCharging = null;
            transporters = null;
            transporterLooks = null;
            transportOperations = null;
            transportCycles = null;
            saveCommunicators(0, true);
            saveRoomNames(0, true);
            roomNameStore = null;
            transportRecalls = null;
            communicatorRegistry = null;
            communicatorStore = null;
            communicatorsSaved = -1;
            dev.voidcraft.adapter.fabric.transporter.TransporterCommunicators.clear();
            dev.voidcraft.bootstrap.transporter.TransporterLumenStatus.clear();
            dev.voidcraft.bootstrap.survey.SurveyLumenRead.clear();
            transportSites = null;
            transportWindows = null;
            transportWindowRequests = null;
            personnelSensing = null;
            personnelSensingPorts = null;
            interiorDisclosure = null;
            transporterConsoleSource = null;
            captainAuthorizations = null;
            brigFields = null;
            involuntaryWarnings = null;
            dev.voidcraft.adapter.fabric.transporter.BrigFieldAuthority.reset();
            dev.voidcraft.adapter.fabric.transporter.TransporterConsoles.clear();
            dev.voidcraft.persistence.transporter.FileTransportJournal closingJournal = transportJournal;
            transportJournal = null;
            if (closingJournal != null) {
                closingJournal.close();
            }
            dev.voidcraft.adapter.fabric.personal.PersonalWeaponServer.clear();
            dev.voidcraft.adapter.fabric.personal.PersonalCombatRegistrations.resetReach();
            dev.voidcraft.adapter.fabric.defense.ExteriorVisibility.reset();
            hullShells = null;
            hullSurfaces = null;
            hullFieldPersister = null;
            droneProjection = null;
            repairDrones = null;
            survivalDroneBays = null;
            droneBayPower = null;
            droneBayMachinery = null;
            dev.voidcraft.adapter.fabric.drone.DroneConsoleNetwork.clear();
            dev.voidcraft.adapter.fabric.power.PowerPanelNetwork.clear();
            powerCueSink = null;
            powerCues = null;
            droneFleetPersister = null;
            dev.voidcraft.adapter.fabric.defense.BreachFieldAuthority.reset();
            dev.voidcraft.bootstrap.planet.PlanetRuntime stoppingPlanet = planet;
            planet = null;
            if (stoppingPlanet != null) {
                stoppingPlanet.stop();
            }
            dev.voidcraft.bootstrap.warp.WarpRuntime stoppingWarp = warp;
            warp = null;
            if (stoppingWarp != null) {
                stoppingWarp.shutdown();
            }
            dev.voidcraft.bootstrap.navigation.NavigationRuntime stoppingNavigation = navigation;
            navigation = null;
            if (stoppingNavigation != null) {
                try {
                    stoppingNavigation.stop();
                } catch (RuntimeException failure) {
                    LOGGER.error("Voidcraft navigation did not save on stop", failure);
                }
            }
            dev.voidcraft.bootstrap.survey.SpaceSurveyRuntime stoppingSurvey = survey;
            survey = null;
            if (stoppingSurvey != null) {
                try {
                    stoppingSurvey.stop();
                } catch (RuntimeException failure) {
                    LOGGER.error("Voidcraft survey did not save on stop", failure);
                }
            }
            dev.voidcraft.bootstrap.space.SpaceRuntime stoppingSpace = space;
            space = null;
            dev.voidcraft.bootstrap.vessel.VesselRuntime stoppingVessels = vessels;
            vessels = null;
            if (stoppingVessels != null) {
                stoppingVessels.shutdown();
            }
            if (stoppingSpace != null) {
                stoppingSpace.stop();
            }
            dev.voidcraft.adapter.fabric.space.SpaceFootprintWatch.install(null);
            dev.voidcraft.adapter.fabric.atmosphere.AtmosphereDoorBlock.installUseHandler(null);
            VanillaExplosionIngressBridge.uninstall();
            dev.voidcraft.adapter.fabric.match.MatchBlockGuard.install(null);
            guardProbeTargets = null;
            dev.voidcraft.adapter.fabric.match.MatchEntityGuard.install(null);
            return;
        }
        try {
            // Seated players stand first, while the station gateway and the seat gateway are still installed: the
            // player list is saved after SERVER_STOPPING, and a player saved in a seat that is not persisted would
            // come back wherever the seat entity was rather than on the deck (ADR-0129 D4).
            try {
                dev.voidcraft.adapter.fabric.seat.SeatService.standAll(server, "the server is stopping");
            } catch (RuntimeException failed) {
                LOGGER.error("Voidcraft could not stand seated players up during shutdown", failed);
            }
            dev.voidcraft.bootstrap.match.MatchRuntime stoppingMatch = matchRuntime;
            matchRuntime = null;
            if (stoppingMatch != null) {
                try {
                    stoppingMatch.shutdown();
                } catch (RuntimeException failed) {
                    LOGGER.error("Voidcraft match cleanup failed during shutdown", failed);
                }
            }
            dev.voidcraft.persistence.match.MatchRecordStore records = matchRecords;
            matchRecords = null;
            if (records != null) {
                try {
                    records.close();
                    records.failure().ifPresent(problem -> LOGGER.error("Voidcraft match records: {}", problem));
                } catch (RuntimeException failed) {
                    LOGGER.error("Voidcraft match record writer failed during shutdown", failed);
                }
            }
            ScenarioManager scenarios = scenarioManager;
            scenarioManager = null;
            if (scenarios != null) {
                try {
                    scenarios.shutdown();
                } catch (RuntimeException failed) {
                    LOGGER.error("Voidcraft scenario cleanup failed during shutdown", failed);
                }
            }
            dev.voidcraft.bootstrap.scenario.HangarService hangars = hangarService;
            hangarService = null;
            if (hangars != null) {
                try {
                    hangars.shutdown();
                } catch (RuntimeException failed) {
                    LOGGER.error("Voidcraft hangar cleanup failed during shutdown", failed);
                }
            }
            dev.voidcraft.bootstrap.scenario.ShipSpawnService spawns = spawnService;
            spawnService = null;
            if (spawns != null) {
                try {
                    spawns.shutdown();
                } catch (RuntimeException failed) {
                    LOGGER.error("Voidcraft spawned-ship cleanup failed during shutdown", failed);
                }
            }
            devContext = null;
            DevCommandBridge.uninstall();
            active.repairs().interruptAll(RepairFaultCode.INTERRUPTED);
            active.flight().beginQuiesce();
            active.persistence().flush(active.registry(), failure ->
                    LOGGER.error("Voidcraft component persistence did not flush during shutdown", failure));
            active.shieldPersister().flush(active.shields(), failure -> LOGGER.error(
                    "Voidcraft shield {} did not flush for {} during shutdown; pending state was not saved",
                    failure.operation(), failure.ship(), failure.cause()));
            persistenceGuard.flush("power network state", () -> active.powerPersister().flush(active.power()));
            persistenceGuard.flush("power allocation state",
                    () -> active.allocationPersister().flush(active.allocation()));
            active.reactorPersister().flush(active.reactors(), failure -> LOGGER.error(
                    "Voidcraft reactor {} did not flush for {} during shutdown; pending state was not saved",
                    failure.operation(), failure.ship(), failure.cause()));
            persistenceGuard.flush("emergency cable state", () -> active.emergencyCablePersister()
                    .saveDirty(active.emergencyCables(), active.ships().tick()));
        } finally {
            try {
                // In the finally, and for the same reason damage is: ADR-0033 D4 makes breach
                // cells the one piece of atmosphere state nothing can reconstruct, and every
                // saveDirty above it writes to a disk that can be full or read-only. Giving the
                // only non-reconstructible state weaker shutdown protection than the
                // reconstructible state above it was backwards. Found by independent review.
                active.atmospherePersister().saveDirty(active.atmosphere(), active.atmosphereGas());
            } catch (RuntimeException failure) {
                LOGGER.error(
                        "Voidcraft atmosphere persistence did not flush during shutdown", failure);
            }
            try {
                active.hazardPersister().saveDirty(active.hazards());
            } catch (RuntimeException failure) {
                LOGGER.error("Voidcraft hazard persistence did not flush during shutdown", failure);
            }
            try {
                active.combatStatusPersister().saveDirty(active.combatStatus());
            } catch (RuntimeException failure) {
                LOGGER.error("Voidcraft combat status persistence did not flush during shutdown", failure);
            }
            try {
                active.repairTaskPersister().saveDirty(active.repairs());
            } catch (RuntimeException failure) {
                LOGGER.error("Voidcraft repair task persistence did not flush during shutdown", failure);
            }
            try {
                saveDroneFleets();
            } catch (RuntimeException failure) {
                LOGGER.error("Voidcraft drone fleet persistence did not flush during shutdown", failure);
            }
            // chasestage: after every flush above has handed its last states over, the threads write them and stop.
            writeBehind.closeAll();
            try {
                dev.voidcraft.application.crew.CrewTickDriver crew = crews;
                dev.voidcraft.persistence.crew.CrewPersister crewSaves = crewPersister;
                if (crew != null && crewSaves != null) {
                    crewSaves.saveAll(crew.crew(), active.ships().tick());
                }
            } catch (RuntimeException failure) {
                LOGGER.error("Voidcraft crew persistence did not flush during shutdown", failure);
            }
            try {
                dev.voidcraft.bootstrap.environment.EnvironmentHost heating = environment;
                if (heating != null) {
                    heating.save();
                }
            } catch (RuntimeException failure) {
                LOGGER.error("Voidcraft environmental state did not flush during shutdown", failure);
            }
            try {
                dev.voidcraft.persistence.automation.AutomationPersister automationSaves = automationPersister;
                dev.voidcraft.domain.automation.ShipAutomationBook automationBook = automationBooks;
                if (automationSaves != null && automationBook != null) {
                    automationSaves.saveAll(automationBook);
                }
            } catch (RuntimeException failure) {
                LOGGER.error("Voidcraft automation persistence did not flush during shutdown", failure);
            }
            try {
                dev.voidcraft.persistence.tractor.TractorSettingsPersister tractorSaves = tractorSettingsPersister;
                TractorSystem tractorBook = tractorSettingsBook;
                if (tractorSaves != null && tractorBook != null) {
                    var saved = tractorSaves.saveAll(tractorBook);
                    if (!saved.failures().isEmpty()) {
                        LOGGER.error("Voidcraft tractor settings of {} did not flush during shutdown",
                                saved.failures());
                    }
                }
            } catch (RuntimeException failure) {
                LOGGER.error("Voidcraft tractor settings did not flush during shutdown", failure);
            }
            try {
                dev.voidcraft.persistence.hullfield.HullFieldPersister hullFieldSaves = hullFieldPersister;
                dev.voidcraft.domain.hullfield.HullFieldSystem flushedFields = hullFields;
                if (hullFieldSaves != null && flushedFields != null) {
                    java.util.List<dev.voidcraft.model.hullfield.HullFieldSnapshot> every = new java.util.ArrayList<>();
                    for (ShipKey ship : flushedFields.ships()) {
                        flushedFields.snapshot(ship).ifPresent(every::add);
                    }
                    hullFieldSaves.save(every, flushedFields.drainRetired());
                    for (String unwritten : hullFieldSaves.drainFailures()) {
                        LOGGER.error("Voidcraft hull field state of {} could not be saved at shutdown", unwritten);
                    }
                }
            } catch (RuntimeException failure) {
                LOGGER.error("Voidcraft hull field persistence did not flush during shutdown", failure);
            }
            try {
                // Damage must still get its bounded final flush when an unrelated store above is
                // full or corrupt; otherwise a clean stop can resurrect already-committed work.
                active.damagePersistence().flush(active.damageDriver().state(), failure ->
                        LOGGER.error(
                                "Voidcraft damage persistence did not flush during shutdown",
                                failure));
            } catch (RuntimeException failure) {
                LOGGER.error("Voidcraft damage persistence shutdown failed", failure);
            }
            try {
                active.powerExecutor().close();
            } catch (RuntimeException failure) {
                LOGGER.error("Voidcraft power executor shutdown failed", failure);
            }
            try {
                active.compartmentExecutor().close();
            } catch (RuntimeException failure) {
                LOGGER.error("Voidcraft compartment executor shutdown failed", failure);
            }
            // In a finally, because every save above writes to disk and a disk that is full or
            // read-only would otherwise throw past this line and leave a dead StationGateway
            // installed as a static for the rest of the JVM's life.
            BridgeStationBridge.uninstall();
            dev.voidcraft.adapter.fabric.computer.ComputerViews.uninstall();
            PowerBlockBridge.uninstall();
            RepairInteractionBridge.uninstall();
            dev.voidcraft.adapter.fabric.transit.TurboliftRegistrations.clear();
            dev.voidcraft.adapter.fabric.seat.SeatRegistrations.uninstall();
            dev.voidcraft.adapter.fabric.hangar.HangarRegistrations.clear();
            crewGravity = null;
            dampers = null;
            crewEffects = null;
            gravityServer = null;
            residencyShips = null;
            emissive = null;
            dents = null;
            dev.voidcraft.bootstrap.farhull.FarHullRuntime stoppingFarHulls = farHulls;
            if (stoppingFarHulls != null) {
                stoppingFarHulls.shutdown();
            }
            farHulls = null;
            var stoppingTerrain = dev.voidcraft.adapter.fabric.terrain.RemoteTerrainService.running();
            if (stoppingTerrain != null) {
                stoppingTerrain.stop();
            }
            collisionEvents = null;
            flakTurrets = null;
            flakImpacts = null;
            dev.voidcraft.bootstrap.lifesupport.CrewLifeSupportHook stoppingLifeSupport = crewLifeSupport;
            crewLifeSupport = null;
            if (stoppingLifeSupport != null) {
                // Fabric's SERVER_STOPPING runs before the player list is saved, so this lands. Guarded
                // like every flush here, so a failure cannot skip the static cleanup below.
                try {
                    stoppingLifeSupport.flushAll();
                } catch (RuntimeException failure) {
                    LOGGER.error("Voidcraft life support did not flush suit tanks during shutdown", failure);
                }
            }
            dev.voidcraft.bootstrap.ownership.SurvivalOwnershipHost stoppingOwnership = survivalOwnership;
            survivalOwnership = null;
            shipEngine.watchAssemblies(null);
            dev.voidcraft.adapter.fabric.ownership.OwnedHullGuard.install(null);
            if (stoppingOwnership != null) {
                try {
                    stoppingOwnership.flush();
                } catch (RuntimeException failure) {
                    LOGGER.error("Voidcraft ownership did not flush during shutdown", failure);
                }
            }
            dev.voidcraft.adapter.fabric.space.SpaceWeightless.clear();
            crewDoors = null;
            courseKeepers = null;
            returnFires = null;
            crews = null;
            crewPersister = null;
            automationBooks = null;
            automationEngines = null;
            automationPersister = null;
            tractorSettingsPersister = null;
            tractorSettingsBook = null;
            hullFields = null;
            hullFieldReplication = null;
            inhibitorFieldNotices = null;
            appearanceShells = null;
            saveBeacons(0, true);
            transportBeacons = null;
            beaconStore = null;
            beaconSignals = null;
            beaconsSaved = Long.MIN_VALUE;
            dev.voidcraft.adapter.fabric.transporter.TransportBeaconAuthority.install(null);
            personalWeapons = null;
            armoryCharging = null;
            transporters = null;
            transporterLooks = null;
            transportOperations = null;
            transportCycles = null;
            saveCommunicators(0, true);
            saveRoomNames(0, true);
            roomNameStore = null;
            transportRecalls = null;
            communicatorRegistry = null;
            communicatorStore = null;
            communicatorsSaved = -1;
            dev.voidcraft.adapter.fabric.transporter.TransporterCommunicators.clear();
            dev.voidcraft.bootstrap.transporter.TransporterLumenStatus.clear();
            dev.voidcraft.bootstrap.survey.SurveyLumenRead.clear();
            transportSites = null;
            transportWindows = null;
            transportWindowRequests = null;
            personnelSensing = null;
            personnelSensingPorts = null;
            interiorDisclosure = null;
            transporterConsoleSource = null;
            captainAuthorizations = null;
            brigFields = null;
            involuntaryWarnings = null;
            dev.voidcraft.adapter.fabric.transporter.BrigFieldAuthority.reset();
            dev.voidcraft.adapter.fabric.transporter.TransporterConsoles.clear();
            dev.voidcraft.persistence.transporter.FileTransportJournal closingJournal = transportJournal;
            transportJournal = null;
            if (closingJournal != null) {
                closingJournal.close();
            }
            dev.voidcraft.adapter.fabric.personal.PersonalWeaponServer.clear();
            dev.voidcraft.adapter.fabric.personal.PersonalCombatRegistrations.resetReach();
            dev.voidcraft.adapter.fabric.defense.ExteriorVisibility.reset();
            hullShells = null;
            hullSurfaces = null;
            hullFieldPersister = null;
            droneProjection = null;
            repairDrones = null;
            survivalDroneBays = null;
            droneBayPower = null;
            droneBayMachinery = null;
            dev.voidcraft.adapter.fabric.drone.DroneConsoleNetwork.clear();
            dev.voidcraft.adapter.fabric.power.PowerPanelNetwork.clear();
            powerCueSink = null;
            powerCues = null;
            droneFleetPersister = null;
            dev.voidcraft.adapter.fabric.defense.BreachFieldAuthority.reset();
            dev.voidcraft.bootstrap.planet.PlanetRuntime stoppingPlanet = planet;
            planet = null;
            if (stoppingPlanet != null) {
                stoppingPlanet.stop();
            }
            dev.voidcraft.bootstrap.warp.WarpRuntime stoppingWarp = warp;
            warp = null;
            if (stoppingWarp != null) {
                stoppingWarp.shutdown();
            }
            dev.voidcraft.bootstrap.survey.SpaceSurveyRuntime stoppingSurvey = survey;
            survey = null;
            if (stoppingSurvey != null) {
                try {
                    stoppingSurvey.stop();
                } catch (RuntimeException failure) {
                    LOGGER.error("Voidcraft survey did not save on stop", failure);
                }
            }
            dev.voidcraft.bootstrap.space.SpaceRuntime stoppingSpace = space;
            space = null;
            dev.voidcraft.bootstrap.vessel.VesselRuntime stoppingVessels = vessels;
            vessels = null;
            if (stoppingVessels != null) {
                stoppingVessels.shutdown();
            }
            if (stoppingSpace != null) {
                stoppingSpace.stop();
            }
            dev.voidcraft.adapter.fabric.space.SpaceFootprintWatch.install(null);
            dev.voidcraft.adapter.fabric.atmosphere.AtmosphereDoorBlock.installUseHandler(null);
            VanillaExplosionIngressBridge.uninstall();
            dev.voidcraft.adapter.fabric.match.MatchBlockGuard.install(null);
            guardProbeTargets = null;
            dev.voidcraft.adapter.fabric.match.MatchEntityGuard.install(null);
            simulationClock = null;
            recentImpacts = null;
            timescaleBroadcast = null;
            runtime = null;
        }
    }

    /**
     * A loaded level's dimension identity, translated to Voidcraft's own {@link DimensionKey}.
     *
     * <p>Mirrors the engine adapter's own identical {@code ResourceLocation} read;
     * that method is private to a different module and this one has no ship to look an engine
     * dimension id up against in the first place — {@link ProjectileSystem#tick} needs every loaded
     * dimension, not one ship's dimension, so it reads {@link ServerLevel#dimension()} directly.
     */
    /** A ship's block extent, when she resolves and her extent can be read. */
    /**
     * Whether a place is open space for an involuntary transport's exterior slot (ADR-0156 D5): its two body cells are
     * loaded air, and no ship's bounds reach it.
     */
    /**
     * Issue #42 (ADR-0169 D5): where the server holds a ship, as a route origin. In {@code voidcraft:space}, the
     * system her position is in; in a planet binding's surface world, inside one of its charts, that planet; anywhere
     * else, or not loaded, none. Read from the Ship API's frame, never from a client.
     */
    private Optional<dev.voidcraft.domain.navigation.RouteOrigin> navigationOrigin(ShipApi ships, ShipKey ship,
            long tick) {
        Optional<dev.voidcraft.model.ship.ShipHandle> handle = ships.directory().resolve(ship).value();
        if (handle.isEmpty()) {
            return Optional.empty();
        }
        Optional<dev.voidcraft.model.space.ShipFrame> frame = ships.state().frameOf(handle.get()).value();
        dev.voidcraft.bootstrap.navigation.NavigationRuntime running = navigation;
        if (frame.isEmpty() || running == null) {
            return Optional.empty();
        }
        if (frame.get().dimension().equals(dev.voidcraft.adapter.fabric.space.SpaceDimension.KEY)) {
            // Issue #43: a hull in a warp corridor slot is, for navigation, where she has reached along her lane.
            dev.voidcraft.bootstrap.warp.WarpRuntime drive = warp;
            dev.voidcraft.model.space.WorldPoint at = drive == null ? frame.get().worldAnchor()
                    : drive.lanePositionOf(ship).orElse(frame.get().worldAnchor());
            return dev.voidcraft.domain.navigation.RouteOrigin.inSpace(running.service().catalog(), running.space(),
                    at, tick);
        }
        dev.voidcraft.bootstrap.planet.PlanetRuntime planets = planet;
        if (planets == null) {
            return Optional.empty();
        }
        for (dev.voidcraft.model.planet.PlanetBinding binding : planets.bindings()) {
            if (binding.addressAt(frame.get().dimension(), frame.get().worldAnchor()).isPresent()) {
                return Optional.of(new dev.voidcraft.domain.navigation.RouteOrigin.OnSurface(binding.body()));
            }
        }
        return Optional.empty();
    }

    private static boolean openSpace(MinecraftServer server, ShipApi ships, DimensionKey dimension,
            dev.voidcraft.model.space.WorldPoint at) {
        ServerLevel level = server.getLevel(net.minecraft.resources.ResourceKey.create(
                net.minecraft.core.registries.Registries.DIMENSION,
                new ResourceLocation(dimension.namespace(), dimension.path())));
        if (level == null) {
            return false;
        }
        net.minecraft.core.BlockPos feet = net.minecraft.core.BlockPos.containing(at.x(), at.y(), at.z());
        if (!level.isLoaded(feet) || !level.getBlockState(feet).isAir() || !level.getBlockState(feet.above()).isAir()) {
            return false;
        }
        var near = ships.locator().shipsIntersecting(new dev.voidcraft.model.space.WorldAabb(dimension,
                new dev.voidcraft.model.space.WorldPoint(at.x() - 1, at.y() - 1, at.z() - 1),
                new dev.voidcraft.model.space.WorldPoint(at.x() + 1, at.y() + 2, at.z() + 1)));
        return near.isAvailable() && near.orElseThrow().isEmpty();
    }

    private static Optional<dev.voidcraft.model.space.BlockRegion> extentOf(ShipApi ships, ShipKey ship) {
        var handle = ships.directory().resolve(ship);
        if (!handle.isAvailable()) {
            return Optional.empty();
        }
        var extent = ships.blocks().extentOf(handle.orElseThrow());
        return extent.isAvailable() ? Optional.of(extent.orElseThrow()) : Optional.empty();
    }

    /**
     * Plan 8.2 (ADR-0184): every ship's survey log, restored now, and the pass over her own instruments, which reads
     * space content through the space runtime once it has booted and tells the crew aboard of an anomaly found.
     */
    private void composeSurvey(MinecraftServer server, ShipApi ships, ComponentRegistry registry,
            SensorSuiteIndex suites,
            SensorSweep sweep, SensorPowerPort power) {
        dev.voidcraft.bootstrap.survey.SensorsConfig sensors = dev.voidcraft.bootstrap.survey.SensorsConfig.load(
                net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir());
        if (sensors.spaceSensing()) {
            LOGGER.info("Voidcraft scanning in space: cross-system {}, anomaly detection {}, survey from afar {} ({})",
                    sensors.crossSystem(), sensors.anomalyDetection(), sensors.surveyFromAfar(), sensors.origin());
        } else {
            LOGGER.warn("Voidcraft scanning in space is off: {}", sensors.origin());
        }
        dev.voidcraft.bootstrap.survey.SpaceSurveyRuntime runtime = new dev.voidcraft.bootstrap.survey
                .SpaceSurveyRuntime(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                        .resolve("voidcraft"));
        runtime.start();
        runtime.useConfig(sensors);
        if (sensors.spaceSensing()) {
            runtime.useService(new dev.voidcraft.domain.survey.SpaceSurveyService(registry, suites, sweep::runtime,
                    power, ship -> ships.directory().resolve(ship).value()
                            .flatMap(handle -> ships.state().frameOf(handle).value())
                            .filter(frame -> frame.dimension().equals(
                                    dev.voidcraft.adapter.fabric.space.SpaceDimension.KEY)),
                    (at, radius, limit) -> {
                        dev.voidcraft.bootstrap.space.SpaceRuntime running = space;
                        return running == null ? java.util.List.of() : running.surveyCandidates(at, radius, limit);
                    },
                    new dev.voidcraft.domain.survey.SpaceSurveyPass.Facts() {
                        @Override
                        public dev.voidcraft.model.survey.SurveyFact realized(
                                dev.voidcraft.model.content.SpaceObject object) {
                            dev.voidcraft.bootstrap.space.SpaceRuntime running = space;
                            return running == null ? dev.voidcraft.model.survey.SurveyFact.UNKNOWN
                                    : dev.voidcraft.model.survey.SurveyFact.of(running.structureReady(object.key()));
                        }

                        @Override
                        public dev.voidcraft.model.survey.SurveyFact lifeSigns(
                                dev.voidcraft.model.content.SpaceObject object) {
                            return dev.voidcraft.model.survey.SurveyFact.of(anyoneWithin(server, object));
                        }
                    },
                    ship -> crewActorsAboard(server, ship),
                    (player, anomaly) -> {
                        dev.voidcraft.bootstrap.space.SpaceRuntime running = space;
                        if (running != null) {
                            running.discoverBySensor(player, anomaly);
                        }
                    },
                    runtime.log(),
                    new dev.voidcraft.domain.survey.SpaceSurveyService.Settings(ScanThresholds.DEFAULT,
                            dev.voidcraft.bootstrap.survey.CorridorBlindness::contains, sensors::anomalyDetection,
                            dev.voidcraft.bootstrap.survey.SpaceSurveyRuntime.SHIPS_PER_PASS,
                            dev.voidcraft.bootstrap.survey.SpaceSurveyRuntime.OBJECTS_PER_SHIP)));
        }
        ships.lifecycle().addLifecycleListener(transition -> {
            if (transition.to() == ShipLifecycleState.RETIRED) {
                runtime.retired(transition.after().ship());
            }
        });
        survey = runtime;
        // ADR-0193 (master plan R10): a ship in warp surveys the end of her lane from the charts. It reads the warp
        // through these two answers and never writes warp state.
        warpSurvey = new dev.voidcraft.bootstrap.survey.WarpSurveyRuntime(new dev.voidcraft.domain.survey
                .WarpSurveyPass(runtime.log(), warpsForTheSurvey(), new dev.voidcraft.domain.survey.WarpSurveyPass
                        .Instruments() {
                    @Override
                    public java.util.Map<dev.voidcraft.model.survey.SurveyInstrument,
                            dev.voidcraft.model.component.ComponentGrade> working(ShipKey ship) {
                        return runtime.service().map(service -> service.chartingGrades(ship))
                                .orElse(java.util.Map.of());
                    }

                    @Override
                    public dev.voidcraft.model.survey.SurveyAheadStatus blindness(ShipKey ship) {
                        return runtime.service().map(service -> service.chartingBlindness(ship))
                                .orElse(dev.voidcraft.model.survey.SurveyAheadStatus.NO_SCANNER);
                    }
                }));
    }

    /** ADR-0193: what the warp holds, read only: the ships it holds and where one in transit with a leg is. */
    private dev.voidcraft.domain.survey.WarpSurveyPass.Warps warpsForTheSurvey() {
        return new dev.voidcraft.domain.survey.WarpSurveyPass.Warps() {
            @Override
            public java.util.Collection<ShipKey> ships() {
                dev.voidcraft.bootstrap.warp.WarpRuntime running = warp;
                return running == null ? List.of() : running.ships();
            }

            @Override
            public Optional<dev.voidcraft.domain.survey.WarpSurveyPass.Underway> underway(ShipKey ship) {
                dev.voidcraft.bootstrap.warp.WarpRuntime running = warp;
                dev.voidcraft.bootstrap.navigation.NavigationRuntime charts = navigation;
                if (running == null || charts == null) {
                    return Optional.empty();
                }
                dev.voidcraft.domain.warp.WarpRecord record = running.recordOf(ship);
                if (record.state() != dev.voidcraft.model.warp.Warp.State.TRANSIT || record.leg().isEmpty()) {
                    return Optional.empty();
                }
                dev.voidcraft.domain.warp.WarpLeg leg = record.leg().get();
                Optional<dev.voidcraft.model.celestial.CelestialKey> toward =
                        charts.service().catalog().systemOf(leg.to());
                Optional<dev.voidcraft.model.space.WorldPoint> arrival = running.arrivalOf(ship);
                if (toward.isEmpty() || arrival.isEmpty()) {
                    return Optional.empty();
                }
                return Optional.of(new dev.voidcraft.domain.survey.WarpSurveyPass.Underway(leg.lane(), toward.get(),
                        arrival.get(), dev.voidcraft.domain.warp.WarpMachine.reachedAt(record, running.clock())));
            }
        };
    }

    /** Whether any player stands inside a space structure's bounds, with a deck's margin: its life signs. */
    private static boolean anyoneWithin(MinecraftServer server, dev.voidcraft.model.content.SpaceObject object) {
        double reach = object.radiusMetres() + 8.0;
        for (net.minecraft.server.level.ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!player.level().dimension().location().equals(dev.voidcraft.adapter.fabric.space.SpaceDimension.ID)
                    || player.isSpectator()) {
                continue;
            }
            double dx = player.getX() - object.position().x();
            double dy = player.getY() - object.position().y();
            double dz = player.getZ() - object.position().z();
            if (dx * dx + dy * dy + dz * dz <= reach * reach) {
                return true;
            }
        }
        return false;
    }

    /** The players the server counts aboard a ship, by actor (ADR-0148's occupancy). */
    private java.util.List<dev.voidcraft.model.actor.ActorKey> crewActorsAboard(MinecraftServer server,
            ShipKey ship) {
        dev.voidcraft.bootstrap.defense.HullFieldReplicationHook occupancy = hullFieldReplication;
        if (occupancy == null) {
            return java.util.List.of();
        }
        java.util.List<dev.voidcraft.model.actor.ActorKey> aboard = new java.util.ArrayList<>();
        for (net.minecraft.server.level.ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (occupancy.aboard(player.getUUID()).filter(ship::equals).isPresent()) {
                aboard.add(ActorKeys.fromUuid(player.getUUID()));
            }
        }
        return aboard;
    }

    /** Where each player the server counts aboard a ship stands, in her model space (ADR-0152 Amendment 9). */
    private java.util.List<dev.voidcraft.model.space.ModelPoint> crewAboard(MinecraftServer server,
            dev.voidcraft.bootstrap.transporter.FabricTransportPassengers passengers, ShipApi ships,
            ShipKey ship) {
        dev.voidcraft.bootstrap.defense.HullFieldReplicationHook occupancy = hullFieldReplication;
        var handle = ships.directory().resolve(ship);
        if (occupancy == null || !handle.isAvailable()) {
            return java.util.List.of();
        }
        java.util.List<dev.voidcraft.model.space.ModelPoint> aboard = new java.util.ArrayList<>();
        for (net.minecraft.server.level.ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (occupancy.aboard(player.getUUID()).filter(ship::equals).isPresent()) {
                passengers.find(player.getUUID(), handle.orElseThrow()).ifPresent(found -> aboard.add(found.feet()));
            }
        }
        return aboard;
    }

    /** Saves the communicator registry when it changed, at most once a second unless forced (a shutdown). */
    private void saveRoomNames(long tick, boolean force) {
        dev.voidcraft.domain.transporter.ShipRoomNames names = shipRoomNames;
        dev.voidcraft.persistence.transporter.FileRoomNameStore store = roomNameStore;
        if (store == null || names.revision() == roomNamesSaved || !force && tick % 20 != 0) {
            return;
        }
        try {
            store.save(names.entries());
            roomNamesSaved = names.revision();
        } catch (java.io.IOException failure) {
            LOGGER.warn("The named rooms could not be saved: {}", failure.toString());
        }
    }

    /**
     * Saves the transport beacons: within a second of a world beacon being placed, removed or running dry, and every
     * thirty seconds for the ship beacons' cells, which move every tick.
     */
    private void saveBeacons(long tick, boolean force) {
        dev.voidcraft.domain.transporter.TransportBeacons beacons = transportBeacons;
        dev.voidcraft.persistence.transporter.FileBeaconStore store = beaconStore;
        if (beacons == null || store == null) {
            return;
        }
        boolean changed = beacons.version() != beaconsSaved;
        if (!force && !(changed && tick % 20 == 0) && tick % 600 != 0) {
            return;
        }
        try {
            store.save(beacons.worldSnapshot(), beacons.shipCellSnapshot());
            beaconsSaved = beacons.version();
        } catch (java.io.IOException failure) {
            LOGGER.warn("The transport beacons could not be saved: {}", failure.toString());
        }
    }

    private void saveCommunicators(long tick, boolean force) {
        dev.voidcraft.domain.transporter.CommunicatorRegistry registry = communicatorRegistry;
        dev.voidcraft.persistence.transporter.FileCommunicatorStore store = communicatorStore;
        if (registry == null || store == null || registry.revision() == communicatorsSaved) {
            return;
        }
        if (!force && tick % 20 != 0) {
            return;
        }
        try {
            store.save(registry.entries());
            communicatorsSaved = registry.revision();
        } catch (java.io.IOException failure) {
            LOGGER.warn("The communicator registry could not be saved: {}", failure.toString());
        }
    }

    private static DimensionKey dimensionKeyOf(ServerLevel level) {
        ResourceLocation location = level.dimension().location();
        return new DimensionKey(location.getNamespace(), location.getPath());
    }

    /**
     * The shield balance this server runs, chosen by {@value #SHIELD_TUNING_PROPERTY}.
     *
     * <p>An unknown name falls back to the standard balance and says so, rather than refusing to
     * start a server over a typo in a balance setting.
     */
    static ShieldTuning shieldTuning() {
        return shieldTuning(System.getProperty(SHIELD_TUNING_PROPERTY, ShieldTuning.STANDARD_PROFILE));
    }

    private static ShieldTuning shieldTuning(String requested) {
        Optional<ShieldTuning> named = ShieldTuning.named(requested);
        if (named.isEmpty()) {
            LOGGER.warn("Unknown shield tuning profile '{}' (-D{}); using '{}'. Known profiles: {}, {}",
                    requested, SHIELD_TUNING_PROPERTY, ShieldTuning.STANDARD_PROFILE,
                    ShieldTuning.STANDARD_PROFILE, ShieldTuning.ISSUE_21_PROFILE);
            return ShieldTuning.defaults();
        }
        LOGGER.info("Shield tuning profile '{}': {} watt-ticks and {} W of recharge per emitter",
                requested, named.get().perEmitterCapacityWattTicks(), named.get().perEmitterRechargeWatts());
        return named.get();
    }

    private static RepairInventoryPort inventoryPort(FabricRepairInventory inventory) {
        FabricRepairInventory source = Objects.requireNonNull(inventory, "inventory");
        return new RepairInventoryPort() {
            @Override
            public Optional<RepairReservation> reserve(
                    RepairActionKey action, RepairToolId tool, RepairMaterial material) {
                return source.reserve(action, tool, material);
            }

            @Override
            public Optional<RepairReservation> reserve(
                    RepairActionKey action, RepairToolId tool, java.util.List<RepairMaterial> materials) {
                return source.reserve(action, tool, materials);
            }

            @Override
            public void consume(RepairReservation reservation) {
                source.consume(reservation);
            }

            @Override
            public void refund(RepairReservation reservation) {
                source.refund(reservation);
            }
        };
    }

    private record RuntimeState(
            MinecraftServer server,
            ShipWorld ships,
            ComponentRegistry registry,
            ShieldSystem shields,
            ShieldTickDriver shieldDriver,
            PropulsionSystem propulsion,
            FlightTickDriver flight,
            IncrementalComponentDiscovery discovery,
            ComponentTickDriver tickDriver,
            AsyncComponentPersistence persistence,
            ShieldPersister shieldPersister,
            PowerNetworkSystem power,
            PowerTickDriver powerDriver,
            PowerPersister powerPersister,
            PowerAllocationSystem allocation,
            PowerAllocationPersister allocationPersister,
            ReactorThermalSystem reactors,
            ReactorPersister reactorPersister,
            ThreadPoolJobExecutor powerExecutor,
            DamageTickDriver damageDriver,
            AsyncDamagePersistence damagePersistence,
            StationTickDriver stationDriver,
            StationGateway stationGateway,
            StationCommandDiagnostics stationCommandDiagnostics,
            WeaponSystem weapons,
            CompartmentTopologySystem atmosphere,
            CompartmentAtmosphereSystem atmosphereGas,
            AtmosphereTickDriver atmosphereDriver,
            AtmosphereDoorStateProjection atmosphereDoorProjection,
            DecompressionSystem decompression,
            AirlockSystem airlocks,
            HazardSystem hazards,
            DecompressionReplicationHook decompressionReplication,
            BridgeReadoutReplicationHook bridgeReadouts,
            ThrusterPlumeBroadcastHook thrusterPlumes,
            HullImpactBroadcastHook hullImpactReplication,
            AtmospherePersister atmospherePersister,
            HazardPersister hazardPersister,
            ThreadPoolCompartmentJobExecutor compartmentExecutor,
            LauncherSystem launchers,
            LauncherMagazineAssociationSystem magazineAssociation,
            ProjectileSystem projectiles,
            dev.voidcraft.domain.weapon.NullstarDetonationSystem nullstarDetonations,
            PointDefenseSystem pointDefense,
            RepairSystem repairs,
            RepairTickDriver repairDriver,
            FabricRepairGateway repairGateway,
            FabricRepairInventory repairInventory,
            EmergencyCableSystem emergencyCables,
            EmergencyCablePersister emergencyCablePersister,
            RepairTaskPersister repairTaskPersister,
            SensorTickDriver sensorDriver,
            KnowledgeLedger knowledge,
            ScienceReplicationHook scienceReplication,
            DamageProtectionRuntime protection,
            EwarSystem ewar,
            DecoyLauncher decoyLaunchers,
            DecoyContactMerge decoyContacts,
            LiveInterferenceIndex interference,
            SpoofOverlay spoofOverlay,
            SpoofProjectionStore spoofProjections,
            LockSystem locks,
            IffAssessor iff,
            ShipAlertReplicationHook shipAlerts,
            TacticalPictureReplicationHook tacticalPictures,
            FireResultReplicationHook fireResults,
            TractorSystem tractors,
            TractorBeamBroadcastHook tractorBeams,
            dev.voidcraft.application.automation.EngageAllAutomation engageAll,
            ShipCombatStatusSystem combatStatus,
            CombatStatusPersister combatStatusPersister) {
    }

    private void arrivedForHullFields(net.minecraft.server.level.ServerPlayer player) {
        dev.voidcraft.bootstrap.defense.HullFieldReplicationHook defense = hullFieldReplication;
        if (defense == null) {
            return;
        }
        try {
            defense.onArrived(player);
        } catch (RuntimeException failure) {
            LOGGER.error("ADR-0148: could not tell {} which ships are hidden", player.getGameProfile().getName(),
                    failure);
        }
    }


    /**
     * The ship's transport inhibitors as the Defense console lists them (plan section 5.8), in key order.
     *
     * @param ship the ship
     * @return its rows, empty before the transporter system exists
     */
    private List<dev.voidcraft.model.hullfield.HullFieldReport.Inhibitor> inhibitorRows(ShipKey ship) {
        dev.voidcraft.domain.transporter.TransporterSystem system = transporters;
        if (system == null) {
            return List.of();
        }
        List<dev.voidcraft.model.hullfield.HullFieldReport.Inhibitor> rows = new java.util.ArrayList<>();
        for (dev.voidcraft.model.component.ComponentRecord inhibitor : system.inhibitorsOf(ship)) {
            rows.add(new dev.voidcraft.model.hullfield.HullFieldReport.Inhibitor(inhibitor.placement().cell(),
                    inhibitor.grade(), dev.voidcraft.domain.transporter.InhibitorFields.modeOf(inhibitor),
                    system.inhibitors().working(ship, inhibitor),
                    system.inhibitors().roomsOf(ship, inhibitor.key()).size()));
        }
        return rows;
    }

    /** Writes every changed drone fleet and deletes retired ships' fleets; a no-op while no server runs. */
    private void saveDroneFleets() {
        dev.voidcraft.domain.drone.RepairDroneSystem fleetSystem = repairDrones;
        dev.voidcraft.persistence.drone.DroneFleetPersister saves = droneFleetPersister;
        if (fleetSystem != null && saves != null) {
            saves.saveDirty(fleetSystem);
        }
    }
}
