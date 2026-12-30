package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.application.damage.DamageTickDriver;
import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.diagnostics.atmosphere.AirlockInspector;
import dev.voidcraft.diagnostics.atmosphere.CompartmentInspector;
import dev.voidcraft.diagnostics.component.ComponentInspector;
import dev.voidcraft.diagnostics.helm.HelmInspector;
import dev.voidcraft.diagnostics.hazard.HazardInspector;
import dev.voidcraft.diagnostics.lock.PermissionedLockInspector;
import dev.voidcraft.domain.helm.HelmCommands;
import dev.voidcraft.diagnostics.power.PowerInspector;
import dev.voidcraft.diagnostics.power.ReactorInspector;
import dev.voidcraft.diagnostics.propulsion.PropulsionInspector;
import dev.voidcraft.diagnostics.shield.ShieldInspector;
import dev.voidcraft.diagnostics.station.StationInspector;
import dev.voidcraft.domain.atmosphere.AirlockSystem;
import dev.voidcraft.domain.atmosphere.CompartmentAtmosphereSystem;
import dev.voidcraft.domain.atmosphere.CompartmentTopologySystem;
import dev.voidcraft.domain.atmosphere.DoorOverridePort;
import dev.voidcraft.domain.component.ComponentCommands;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerAllocationCommands;
import dev.voidcraft.domain.power.PowerCommands;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.ReactorCommands;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.shield.ShieldCommands;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Everything the developer command suite needs to reach the live, authoritative systems one
 * running server just composed.
 *
 * <p>This is a plain bundle, not a service locator: every field is a real collaborator the
 * production tick loop already uses (see {@code VoidcraftBootstrap#startRuntime}), and this class
 * adds no behaviour of its own beyond holding references and the one thing none of those systems
 * owns — a small in-memory ledger of which components and stations a dev fixture installed, so
 * {@code fixture remove} can undo exactly what {@code fixture install} did.
 *
 * <p>Built once per server start, alongside every other composed system, and discarded on
 * shutdown. Nothing here is persisted: a dev fixture does not survive a restart, which is the
 * correct behaviour for throwaway test state.
 */
public final class DevCommandContext {

    private final ComponentRegistry registry;
    private final ComponentCommands componentCommands;
    private final ComponentInspector componentInspector;
    private final CompartmentInspector compartmentInspector;
    private final AirlockInspector airlockInspector;
    private final AirlockSystem airlocks;
    private final DoorOverridePort doorOverride;
    private final HazardInspector hazardInspector;
    private final DamageTickDriver damageDriver;
    private final ShipDirectory shipDirectory;
    private final ShipLocatorPort shipLocator;
    private final ShipStatePort shipState;
    private final ShipBlockPort shipBlocks;
    private final PowerCommands powerCommands;
    private final PowerInspector powerInspector;
    private final PowerAllocationCommands allocationCommands;
    private final ReactorCommands reactorCommands;
    private final ReactorInspector reactorInspector;
    private final ShieldSystem shields;
    private final ShieldCommands shieldCommands;
    private final ShieldInspector shieldInspector;
    private final ShieldPowerSystem shieldPower;
    private final ReactorTuning reactorTuning;
    private final PropulsionCommands propulsionCommands;
    private final PropulsionInspector propulsionInspector;
    private final HelmCommands helmCommands;
    private final HelmInspector helmInspector;
    private final StationRegistry stations;
    private final StationProtocol stationProtocol;
    private final StationInspector stationInspector;
    private final PermissionedLockInspector lockInspector;
    private final Supplier<TickStamp> tickSupplier;
    private final DevShipSpawner shipSpawner;
    private final DevFlightProbeSource flightProbes;
    private final PowerNetworkSystem powerTopology;
    private final CompartmentTopologySystem compartmentTopology;
    private final CompartmentAtmosphereSystem compartmentGas;
    private final PropulsionSystem propulsion;
    private final StationGateway stationGateway;
    private final DevFixtureRegistry fixtures = new DevFixtureRegistry();
    private final DevStationCommands stationCommands = new DevStationCommands();
    private dev.voidcraft.domain.condition.ShipConditionSystem conditions;
    private dev.voidcraft.domain.combat.ShipCombatStatusSystem combatStatus;
    private dev.voidcraft.domain.repair.RepairSystem repairs;
    private dev.voidcraft.domain.tractor.TractorSystem tractors;
    private dev.voidcraft.diagnostics.tractor.PermissionedTractorInspector tractorInspector;
    private dev.voidcraft.domain.navigation.NavigableContacts navigation;
    private dev.voidcraft.application.automation.EngageAllAutomation engagements;
    private dev.voidcraft.domain.automation.ShipAutomationBook automationBook;
    private dev.voidcraft.application.automation.ShipAutomationRules automationRules;
    private java.util.function.Function<dev.voidcraft.model.ship.ShipKey,
            dev.voidcraft.contract.automation.AutomationConsoleView> automationViews;
    private dev.voidcraft.application.automation.CourseKeeper courseKeeper;
    private dev.voidcraft.domain.hullfield.HullFieldSystem hullFields;
    private dev.voidcraft.domain.surface.HullSurfaceIndex surfaceIndex;
    private dev.voidcraft.domain.transporter.TransportOperations transporters;
    private dev.voidcraft.bootstrap.transporter.TransporterTickTimer transporterTickTimer;
    private dev.voidcraft.diagnostics.transporter.PermissionedTransporterInspector transporterInspector;
    private dev.voidcraft.domain.transporter.TransportWindows transportWindows;
    private dev.voidcraft.domain.transporter.PersonnelSensing personnelSensing;
    private dev.voidcraft.domain.transporter.CaptainAuthorizations captainAuthorizations;
    private dev.voidcraft.domain.transporter.BrigFields brigFields;
    private dev.voidcraft.bootstrap.defense.HullFieldReplicationHook hullFieldReplication;
    private dev.voidcraft.domain.crew.CrewSystem crew;
    /** The sweep's live array state, for {@code inspect sensors} (ADR-0192); null until attached. */
    private dev.voidcraft.domain.sensor.SensorArrayRuntime sensorRuntime;
    private DevTargeting targeting;
    /** The last allocation solve, for {@code inspect sensors}' served watts; null until attached. */
    private dev.voidcraft.domain.power.PowerAllocationSystem sensorAllocation;
    private java.util.function.Function<dev.voidcraft.model.ship.ShipKey, String> environmentReport =
            ship -> "environment is not running";

    public DevCommandContext(
            ComponentRegistry registry,
            ComponentCommands componentCommands,
            ComponentInspector componentInspector,
            CompartmentInspector compartmentInspector,
            AirlockInspector airlockInspector,
            AirlockSystem airlocks,
            DoorOverridePort doorOverride,
            HazardInspector hazardInspector,
            DamageTickDriver damageDriver,
            ShipDirectory shipDirectory,
            ShipLocatorPort shipLocator,
            ShipStatePort shipState,
            ShipBlockPort shipBlocks,
            PowerCommands powerCommands,
            PowerInspector powerInspector,
            PowerAllocationCommands allocationCommands,
            ReactorCommands reactorCommands,
            ReactorInspector reactorInspector,
            ShieldSystem shields,
            ShieldCommands shieldCommands,
            ShieldInspector shieldInspector,
            ShieldPowerSystem shieldPower,
            ReactorTuning reactorTuning,
            PropulsionCommands propulsionCommands,
            PropulsionInspector propulsionInspector,
            HelmCommands helmCommands,
            HelmInspector helmInspector,
            StationRegistry stations,
            StationProtocol stationProtocol,
            StationInspector stationInspector,
            PermissionedLockInspector lockInspector,
            Supplier<TickStamp> tickSupplier,
            DevShipSpawner shipSpawner,
            DevFlightProbeSource flightProbes,
            PowerNetworkSystem powerTopology,
            CompartmentTopologySystem compartmentTopology,
            CompartmentAtmosphereSystem compartmentGas,
            PropulsionSystem propulsion,
            StationGateway stationGateway) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.componentCommands = Objects.requireNonNull(componentCommands, "componentCommands");
        this.componentInspector = Objects.requireNonNull(componentInspector, "componentInspector");
        this.compartmentInspector =
                Objects.requireNonNull(compartmentInspector, "compartmentInspector");
        this.airlockInspector = Objects.requireNonNull(airlockInspector, "airlockInspector");
        this.airlocks = Objects.requireNonNull(airlocks, "airlocks");
        this.doorOverride = Objects.requireNonNull(doorOverride, "doorOverride");
        this.hazardInspector = Objects.requireNonNull(hazardInspector, "hazardInspector");
        this.damageDriver = Objects.requireNonNull(damageDriver, "damageDriver");
        this.shipDirectory = Objects.requireNonNull(shipDirectory, "shipDirectory");
        this.shipLocator = Objects.requireNonNull(shipLocator, "shipLocator");
        this.shipState = Objects.requireNonNull(shipState, "shipState");
        this.shipBlocks = Objects.requireNonNull(shipBlocks, "shipBlocks");
        this.powerCommands = Objects.requireNonNull(powerCommands, "powerCommands");
        this.powerInspector = Objects.requireNonNull(powerInspector, "powerInspector");
        this.allocationCommands = Objects.requireNonNull(allocationCommands, "allocationCommands");
        this.reactorCommands = Objects.requireNonNull(reactorCommands, "reactorCommands");
        this.reactorInspector = Objects.requireNonNull(reactorInspector, "reactorInspector");
        this.shields = Objects.requireNonNull(shields, "shields");
        this.shieldCommands = Objects.requireNonNull(shieldCommands, "shieldCommands");
        this.shieldInspector = Objects.requireNonNull(shieldInspector, "shieldInspector");
        this.shieldPower = Objects.requireNonNull(shieldPower, "shieldPower");
        this.reactorTuning = Objects.requireNonNull(reactorTuning, "reactorTuning");
        this.propulsionCommands = Objects.requireNonNull(propulsionCommands, "propulsionCommands");
        this.propulsionInspector = Objects.requireNonNull(propulsionInspector, "propulsionInspector");
        this.helmCommands = Objects.requireNonNull(helmCommands, "helmCommands");
        this.helmInspector = Objects.requireNonNull(helmInspector, "helmInspector");
        this.stations = Objects.requireNonNull(stations, "stations");
        this.stationProtocol = Objects.requireNonNull(stationProtocol, "stationProtocol");
        this.stationInspector = Objects.requireNonNull(stationInspector, "stationInspector");
        this.lockInspector = Objects.requireNonNull(lockInspector, "lockInspector");
        this.tickSupplier = Objects.requireNonNull(tickSupplier, "tickSupplier");
        this.shipSpawner = Objects.requireNonNull(shipSpawner, "shipSpawner");
        this.flightProbes = Objects.requireNonNull(flightProbes, "flightProbes");
        this.powerTopology = Objects.requireNonNull(powerTopology, "powerTopology");
        this.compartmentTopology = Objects.requireNonNull(compartmentTopology, "compartmentTopology");
        this.compartmentGas = Objects.requireNonNull(compartmentGas, "compartmentGas");
        this.propulsion = Objects.requireNonNull(propulsion, "propulsion");
        this.stationGateway = Objects.requireNonNull(stationGateway, "stationGateway");
    }

    /**
     * Attaches ADR-0068's one ship condition and the repair system for {@code inspect condition}.
     * Built after this context in the composition root, so attached once rather than passed in.
     *
     * @param conditions the ship condition every surface reads
     * @param repairs the repair system Damage Control's task list comes from
     */
    public void attachCondition(dev.voidcraft.domain.condition.ShipConditionSystem conditions,
            dev.voidcraft.domain.repair.RepairSystem repairs) {
        this.conditions = Objects.requireNonNull(conditions, "conditions");
        this.repairs = Objects.requireNonNull(repairs, "repairs");
    }

    /**
     * Attaches ADR-0072's tractor system and its permissioned inspector for {@code inspect tractor}
     * and the {@code inspect flight} 4b line. Built after this context, so attached once.
     *
     * @param tractors the authoritative tractor system
     * @param inspector the permissioned, rate-limited, audited reader of it
     */
    public void attachTractors(dev.voidcraft.domain.tractor.TractorSystem tractors,
            dev.voidcraft.diagnostics.tractor.PermissionedTractorInspector inspector) {
        this.tractors = Objects.requireNonNull(tractors, "tractors");
        this.tractorInspector = Objects.requireNonNull(inspector, "inspector");
    }

    /** @return the attached tractor system, if the composition root attached one */
    public java.util.Optional<dev.voidcraft.domain.tractor.TractorSystem> tractors() {
        return java.util.Optional.ofNullable(tractors);
    }

    /** @return the attached tractor inspector, if the composition root attached one */
    public java.util.Optional<dev.voidcraft.diagnostics.tractor.PermissionedTractorInspector> tractorInspector() {
        return java.util.Optional.ofNullable(tractorInspector);
    }

    /**
     * Attaches ADR-0121's authoritative combat status for {@code inspect status} and {@code status reset}.
     * Built after this context in the composition root, so attached once rather than passed in.
     *
     * @param combatStatus the combat status system
     */
    public void attachCombatStatus(dev.voidcraft.domain.combat.ShipCombatStatusSystem combatStatus) {
        this.combatStatus = Objects.requireNonNull(combatStatus, "combatStatus");
    }

    /** @return the attached combat status, if the composition root attached one */
    public java.util.Optional<dev.voidcraft.domain.combat.ShipCombatStatusSystem> combatStatus() {
        return java.util.Optional.ofNullable(combatStatus);
    }

    /** @return the attached ship condition, if the composition root attached one */
    public java.util.Optional<dev.voidcraft.domain.condition.ShipConditionSystem> conditions() {
        return java.util.Optional.ofNullable(conditions);
    }

    /** @return the attached repair system, if the composition root attached one */
    public java.util.Optional<dev.voidcraft.domain.repair.RepairSystem> repairs() {
        return java.util.Optional.ofNullable(repairs);
    }

    /**
     * Attaches Issue #283's navigation targets, which the developer autopilot's approach and follow
     * read from the ship's own Helm seat.
     *
     * @param navigation the seats' navigation targets
     */
    public void attachNavigation(dev.voidcraft.domain.navigation.NavigableContacts navigation) {
        this.navigation = Objects.requireNonNull(navigation, "navigation");
    }

    /**
     * Attaches ADR-0087's ENGAGE ALL automation, which {@code engage} orders and {@code inspect combat}
     * reads.
     *
     * @param engagements the automation
     */
    public void attachEngagements(dev.voidcraft.application.automation.EngageAllAutomation engagements) {
        this.engagements = Objects.requireNonNull(engagements, "engagements");
    }

    /**
     * Attaches the course keeper, for {@code inspect helm} (ADR-0091).
     *
     * @param keeper the keeper
     */
    public void attachCourseKeeper(dev.voidcraft.application.automation.CourseKeeper keeper) {
        this.courseKeeper = Objects.requireNonNull(keeper, "keeper");
    }

    /**
     * Attaches ADR-0112's crew framework, which {@code crew} drives and {@code inspect crew} reads.
     *
     * @param crew the crew framework
     */
    public void attachCrew(dev.voidcraft.domain.crew.CrewSystem crew) {
        this.crew = Objects.requireNonNull(crew, "crew");
    }

    /**
     * Attaches the sensor sweep's live array state and the allocation that serves the arrays, for
     * {@code inspect sensors} (ADR-0192). Built after this context, so attached once.
     *
     * @param runtime the sweep's runtime
     * @param allocation the power allocation system
     */
    public void attachSensors(dev.voidcraft.domain.sensor.SensorArrayRuntime runtime,
            dev.voidcraft.domain.power.PowerAllocationSystem allocation) {
        this.sensorRuntime = Objects.requireNonNull(runtime, "runtime");
        this.sensorAllocation = Objects.requireNonNull(allocation, "allocation");
    }

    /** Attaches the read-only seat reports to the operator's inspection commands. */
    public void attachTargeting(DevTargeting value) {
        targeting = Objects.requireNonNull(value, "targeting");
    }

    DevTargeting targeting() {
        if (targeting == null) {
            throw new DevCommandException("targeting is not composed on this server");
        }
        return targeting;
    }

    /**
     * {@code inspect sensors}: every array the ship carries (ADR-0192).
     *
     * @param ship the ship
     * @return the inspection's lines
     */
    public java.util.List<String> inspectSensors(dev.voidcraft.model.ship.ShipKey ship) {
        if (sensorRuntime == null) {
            throw new DevCommandException("the sensor sweep is not composed on this server");
        }
        java.util.Map<dev.voidcraft.model.component.ComponentKey, dev.voidcraft.model.power.PowerConsumerShare> served =
                sensorAllocation.last(ship).map(view -> view.attached()).orElse(java.util.Map.of());
        return DevSensors.inspect(registry(), sensorRuntime, served, ship);
    }

    /**
     * Attaches ADR-0147's ship automation for {@code automation} and {@code inspect automation}. Built after this
     * context, so attached once.
     *
     * @param book every ship's rules and switches
     * @param rules the rule engine
     * @param views what an Automation Console shows
     */
    public void attachAutomation(dev.voidcraft.domain.automation.ShipAutomationBook book,
            dev.voidcraft.application.automation.ShipAutomationRules rules,
            java.util.function.Function<dev.voidcraft.model.ship.ShipKey,
                    dev.voidcraft.contract.automation.AutomationConsoleView> views) {
        this.automationBook = Objects.requireNonNull(book, "book");
        this.automationRules = Objects.requireNonNull(rules, "rules");
        this.automationViews = Objects.requireNonNull(views, "views");
    }

    /**
     * Attaches Issue #661's hull surface index for {@code surface} and {@code inspect surface}.
     *
     * @param index the index
     */
    public void attachSurfaceIndex(dev.voidcraft.domain.surface.HullSurfaceIndex index) {
        this.surfaceIndex = Objects.requireNonNull(index, "index");
    }

    /** @return Issue #661's hull surface index, when composed */
    public java.util.Optional<dev.voidcraft.domain.surface.HullSurfaceIndex> surfaceIndex() {
        return java.util.Optional.ofNullable(surfaceIndex);
    }

    /**
     * Attaches ADR-0148's hull fields for {@code defense} and {@code inspect defense}.
     *
     * @param fields the hull field system
     * @param replication who is told what, and who the server counts aboard
     */
    public void attachDefense(dev.voidcraft.domain.hullfield.HullFieldSystem fields,
            dev.voidcraft.bootstrap.defense.HullFieldReplicationHook replication) {
        this.hullFields = Objects.requireNonNull(fields, "fields");
        this.hullFieldReplication = Objects.requireNonNull(replication, "replication");
    }

    /**
     * Attaches ADR-0152's transporter installations and operations for {@code inspect transporter}.
     *
     * @param operations the transport operations, which hold the installations
     */
    public void attachTransporters(dev.voidcraft.domain.transporter.TransportOperations operations) {
        this.transporters = Objects.requireNonNull(operations, "operations");
    }

    /**
     * Attaches the live measure of the transporter's own tick cost (plan section 20.1) for {@code transporter stats}.
     *
     * @param timer the timer the composition root adds each transporter phase to
     */
    public void attachTransporterTickTimer(dev.voidcraft.bootstrap.transporter.TransporterTickTimer timer) {
        this.transporterTickTimer = Objects.requireNonNull(timer, "timer");
    }

    /**
     * Attaches the permissioned transporter inspector (plan section 13.5) for {@code inspect transporter}'s
     * operation rows, which name their targets.
     *
     * @param inspector the inspector
     */
    public void attachTransporterInspector(
            dev.voidcraft.diagnostics.transporter.PermissionedTransporterInspector inspector) {
        this.transporterInspector = Objects.requireNonNull(inspector, "inspector");
    }

    /** @return the permissioned transporter inspector, when transporters are composed */
    public java.util.Optional<dev.voidcraft.diagnostics.transporter.PermissionedTransporterInspector>
            transporterInspector() {
        return java.util.Optional.ofNullable(transporterInspector);
    }

    /**
     * Attaches ADR-0156's transport windows for {@code transporter <ship> window}.
     *
     * @param windows the transport windows
     */
    public void attachTransportWindows(dev.voidcraft.domain.transporter.TransportWindows windows) {
        this.transportWindows = Objects.requireNonNull(windows, "windows");
    }

    /**
     * Attaches ADR-0155's personnel sensing for {@code transporter <ship> scan|pattern} and {@code inspect
     * transporter}.
     *
     * @param sensing the scans, tracks and pattern locks
     */
    public void attachPersonnelSensing(dev.voidcraft.domain.transporter.PersonnelSensing sensing) {
        this.personnelSensing = Objects.requireNonNull(sensing, "sensing");
    }

    /**
     * Attaches ADR-0156 D5's involuntary transport for {@code transporter <ship> authorize|involuntary|release}.
     *
     * @param authorizations the Captain's authorizations
     * @param brigs the brig receivers' cages
     */
    public void attachInvoluntary(dev.voidcraft.domain.transporter.CaptainAuthorizations authorizations,
            dev.voidcraft.domain.transporter.BrigFields brigs) {
        this.captainAuthorizations = Objects.requireNonNull(authorizations, "authorizations");
        this.brigFields = Objects.requireNonNull(brigs, "brigs");
    }

    /** @return the attached Captain's authorizations, if attached */
    public java.util.Optional<dev.voidcraft.domain.transporter.CaptainAuthorizations> captainAuthorizations() {
        return java.util.Optional.ofNullable(captainAuthorizations);
    }

    /** @return the attached brig cages, if attached */
    public java.util.Optional<dev.voidcraft.domain.transporter.BrigFields> brigFields() {
        return java.util.Optional.ofNullable(brigFields);
    }

    /** @return the attached personnel sensing, if the composition root attached it */
    public java.util.Optional<dev.voidcraft.domain.transporter.PersonnelSensing> personnelSensing() {
        return java.util.Optional.ofNullable(personnelSensing);
    }

    /** @return the attached transport windows, if the composition root attached them */
    public java.util.Optional<dev.voidcraft.domain.transporter.TransportWindows> transportWindows() {
        return java.util.Optional.ofNullable(transportWindows);
    }

    /** @return the transporter's live tick-cost measure, if the composition root attached it */
    public java.util.Optional<dev.voidcraft.bootstrap.transporter.TransporterTickTimer> transporterTickTimer() {
        return java.util.Optional.ofNullable(transporterTickTimer);
    }

    /** @return the attached transport operations, if the composition root attached them */
    public java.util.Optional<dev.voidcraft.domain.transporter.TransportOperations> transporters() {
        return java.util.Optional.ofNullable(transporters);
    }

    /** @return the attached hull field system, if the composition root attached it */
    public java.util.Optional<dev.voidcraft.domain.hullfield.HullFieldSystem> hullFields() {
        return java.util.Optional.ofNullable(hullFields);
    }

    /** @return the attached hull field replication, if the composition root attached it */
    public java.util.Optional<dev.voidcraft.bootstrap.defense.HullFieldReplicationHook> hullFieldReplication() {
        return java.util.Optional.ofNullable(hullFieldReplication);
    }

    /** @return the attached automation book, if the composition root attached it */
    public java.util.Optional<dev.voidcraft.domain.automation.ShipAutomationBook> automationBook() {
        return java.util.Optional.ofNullable(automationBook);
    }

    /** @return the attached rule engine, if the composition root attached it */
    public java.util.Optional<dev.voidcraft.application.automation.ShipAutomationRules> automationRules() {
        return java.util.Optional.ofNullable(automationRules);
    }

    /** @return the attached console projector, if the composition root attached it */
    public java.util.Optional<java.util.function.Function<dev.voidcraft.model.ship.ShipKey,
            dev.voidcraft.contract.automation.AutomationConsoleView>> automationViews() {
        return java.util.Optional.ofNullable(automationViews);
    }

    /** @return the attached crew framework, if the composition root attached it */
    public java.util.Optional<dev.voidcraft.domain.crew.CrewSystem> crew() {
        return java.util.Optional.ofNullable(crew);
    }

    /** @return the attached course keeper, if the composition root attached it */
    public java.util.Optional<dev.voidcraft.application.automation.CourseKeeper> courseKeeper() {
        return java.util.Optional.ofNullable(courseKeeper);
    }

    /** @return the attached ENGAGE ALL automation, if the composition root attached it */
    public java.util.Optional<dev.voidcraft.application.automation.EngageAllAutomation> engagements() {
        return java.util.Optional.ofNullable(engagements);
    }

    /** @return the attached navigation targets, if the composition root attached them */
    public java.util.Optional<dev.voidcraft.domain.navigation.NavigableContacts> navigation() {
        return java.util.Optional.ofNullable(navigation);
    }

    /**
     * The same session, lease, and command-submission boundary a physical console uses.
     *
     * <p>Issue #107's {@code fire} verb goes through this and nothing narrower, so a round it fires
     * is admitted by the production {@code StationCommandBus} and applied by the production handler.
     */
    public StationGateway stationGateway() {
        return stationGateway;
    }

    /** The developer fire-control seats this suite holds, and what their commands came to. */
    public DevStationCommands stationCommands() {
        return stationCommands;
    }

    public ComponentRegistry registry() {
        return registry;
    }

    /** The ship-local block extent port, used to fit a dev fixture's shield field to a real hull. */
    public ShipBlockPort shipBlocks() {
        return shipBlocks;
    }

    /** The authoritative Issue #21/#22 shield power system, for the privileged impact stimulus. */
    public ShieldPowerSystem shieldPower() {
        return shieldPower;
    }

    /**
     * The ADR-0017 balance constants the live {@code ReactorThermalSystem} is running.
     *
     * <p>The fixture rig sizes its reactor and its trunk from these rather than from copies, so a
     * rebalanced server gets a rig that still fits inside its own protective rules instead of one
     * that trips its breaker on the first solve.
     *
     * @return the tuning
     */
    public ReactorTuning reactorTuning() {
        return reactorTuning;
    }

    public ComponentCommands componentCommands() {
        return componentCommands;
    }

    public ComponentInspector componentInspector() {
        return componentInspector;
    }

    /** The Issue #129 airlock inspector, for {@code inspect airlock}. */
    public AirlockInspector airlockInspector() {
        return airlockInspector;
    }

    /** The Issue #129 cycle, for {@code airlock cycle}. */
    public AirlockSystem airlocks() {
        return airlocks;
    }

    /** The Issue #129 hand crank, for {@code airlock override}. */
    public DoorOverridePort doorOverride() {
        return doorOverride;
    }

    /** The Issue #28 compartment-topology inspector, for {@code inspect atmosphere}. */
    public CompartmentInspector compartmentInspector() {
        return compartmentInspector;
    }

    /** The Issue #32 fire and damage-control inspector, for {@code inspect hazard}. */
    public HazardInspector hazardInspector() {
        return hazardInspector;
    }

    /**
     * The production P7/P8 damage entry point, retained for server-only developer stimuli.
     *
     * <p>Callers can enqueue a request but cannot resolve or commit it out of phase, so a test
     * command follows the same authoritative damage pipeline as a weapon or hazard.
     *
     * @return the live damage driver
     */
    public DamageTickDriver damageDriver() {
        return damageDriver;
    }

    public ShipDirectory shipDirectory() {
        return shipDirectory;
    }

    public ShipLocatorPort shipLocator() {
        return shipLocator;
    }

    public ShipStatePort shipState() {
        return shipState;
    }

    public PowerCommands powerCommands() {
        return powerCommands;
    }

    public PowerInspector powerInspector() {
        return powerInspector;
    }

    public PowerAllocationCommands allocationCommands() {
        return allocationCommands;
    }

    public ReactorCommands reactorCommands() {
        return reactorCommands;
    }

    public ReactorInspector reactorInspector() {
        return reactorInspector;
    }

    public ShieldSystem shields() {
        return shields;
    }

    public ShieldCommands shieldCommands() {
        return shieldCommands;
    }

    public ShieldInspector shieldInspector() {
        return shieldInspector;
    }

    public PropulsionCommands propulsionCommands() {
        return propulsionCommands;
    }

    public PropulsionInspector propulsionInspector() {
        return propulsionInspector;
    }

    /**
     * The Helm origin gate, for the developer maneuver command.
     *
     * @return the gate
     */
    public HelmCommands helmCommands() {
        return helmCommands;
    }

    public HelmInspector helmInspector() {
        return helmInspector;
    }

    public StationRegistry stations() {
        return stations;
    }

    public StationProtocol stationProtocol() {
        return stationProtocol;
    }

    public StationInspector stationInspector() {
        return stationInspector;
    }

    /**
     * The gated reader for target locks.
     *
     * <p>Permissioned rather than plain, unlike most inspectors in this bundle, because a lock row
     * names the ship a lock is on. The developer suite supplies a fixed principal; see
     * {@code DevInspections#lock}.
     *
     * @return the lock inspector
     */
    public PermissionedLockInspector lockInspector() {
        return lockInspector;
    }

    public DevFixtureRegistry fixtures() {
        return fixtures;
    }

    /**
     * How this suite creates a real Valkyrien Skies test ship.
     *
     * <p>The only collaborator here that is not a Voidcraft system: it reaches the engine, through
     * the supported assembler-item workflow, so a fresh world has a hull for every other command to
     * operate on.
     *
     * @return the spawner
     */
    public DevShipSpawner shipSpawner() {
        return shipSpawner;
    }

    /**
     * The physics thread's own account of what it did with each ship's actuator frame.
     *
     * @return the probe source; {@link DevFlightProbeSource#NONE} on a runtime with no physics
     */
    public DevFlightProbeSource flightProbes() {
        return flightProbes;
    }

    public PowerNetworkSystem powerTopology() {
        return powerTopology;
    }

    public CompartmentTopologySystem compartmentTopology() {
        return compartmentTopology;
    }

    public CompartmentAtmosphereSystem compartmentGas() {
        return compartmentGas;
    }

    public PropulsionSystem propulsion() {
        return propulsion;
    }

    /**
     * The current server tick, read fresh on every call.
     *
     * @return the tick the caller should stamp its command with
     */
    public TickStamp tick() {
        return tickSupplier.get();
    }

    /**
     * Where {@code /voidcraftdev inspect environment} reads the book's last sample.
     *
     * @param report one line for a ship key
     */
    public void useEnvironment(java.util.function.Function<dev.voidcraft.model.ship.ShipKey, String> report) {
        this.environmentReport = java.util.Objects.requireNonNull(report, "report");
    }

    /**
     * The environmental report for one ship.
     *
     * @param ship the ship
     * @return the line the inspect command prints
     */
    public String environmentReport(dev.voidcraft.model.ship.ShipKey ship) {
        return environmentReport.apply(ship);
    }
}
