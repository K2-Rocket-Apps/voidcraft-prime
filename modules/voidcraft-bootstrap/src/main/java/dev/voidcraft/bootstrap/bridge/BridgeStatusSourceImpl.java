package dev.voidcraft.bootstrap.bridge;

import dev.voidcraft.domain.firecontrol.ArmamentSlots;
import dev.voidcraft.model.firecontrol.FireMount;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.ConsoleSelection;
import dev.voidcraft.adapter.fabric.bridge.BridgeStatusSource;
import dev.voidcraft.adapter.fabric.bridge.HelmStatusWords;
import dev.voidcraft.domain.navigation.NavigableContacts;
import dev.voidcraft.model.helm.AutopilotView;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.adapter.fabric.bridge.BridgeViewportBlockEntity;
import dev.voidcraft.domain.bridge.BridgeAlertSystem;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.viewscreen.HullCameraPowerPort;
import dev.voidcraft.domain.viewscreen.ViewscreenCameraResolver;
import dev.voidcraft.domain.viewscreen.ViewscreenDisplayIndex;
import dev.voidcraft.domain.viewscreen.ViewscreenFeedMemo;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.ControlAuthoritySnapshot;
import dev.voidcraft.model.helm.KinematicsSample;
import dev.voidcraft.model.power.NetworkLoadStatus;
import dev.voidcraft.model.power.ReactorStatus;
import dev.voidcraft.model.power.ReactorThermalView;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.domain.viewscreen.ViewerOrigin;
import dev.voidcraft.domain.viewscreen.ViewerSelectionBook;
import dev.voidcraft.model.viewscreen.ViewerSelection;
import dev.voidcraft.model.viewscreen.ViewerStatus;
import dev.voidcraft.model.viewscreen.ViewscreenFeed;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationRole;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The composition root's {@link BridgeStatusSource}: encodes already-committed domain state into
 * the bounded int arrays {@code voidcraft-adapter-fabric}'s consoles sync through vanilla
 * {@link net.minecraft.world.inventory.ContainerData}.
 *
 * <p>This class exists only here because only {@code voidcraft-bootstrap} is allowed to see both
 * the domain systems that hold the state and the transport module that needs it encoded (ADR-0002
 * Decision D1). It reads committed views exactly like
 * {@link dev.voidcraft.replication.power.ReactorProjector} and
 * {@link dev.voidcraft.replication.bridge.HelmStationProjector} do; it does not step a system.
 *
 * <p><b>Honest simplification:</b> Engineering shows and controls the ship's first reactor rather
 * than offering a multi-reactor selection UI. See the Issue #19 verification README.
 */
public final class BridgeStatusSourceImpl implements BridgeStatusSource {

    /** The most stored heat a console reports, as a fraction of the damage threshold, in thousandths. */
    private static final int ENGINEERING_HEAT_PERMILLE_CAP = 2_000;

    private final ReactorThermalSystem reactors;
    private final KnowledgeLedger knowledge;
    private final TargetDesignationRegistry designations;
    private final HelmSystem helm;
    private final ComponentRegistry components;
    private final BridgeAlertSystem alerts;
    private final ViewscreenCameraResolver viewscreens;
    private final ViewscreenDisplayIndex displays = new ViewscreenDisplayIndex();
    private final ViewscreenFeedMemo feedMemo = new ViewscreenFeedMemo();
    private final ViewerSelectionBook viewerSelections;
    private final Optional<NavigableContacts> navigable;
    private dev.voidcraft.application.automation.EngageAllAutomation engagements;
    private dev.voidcraft.domain.targeting.TargetSolutionService targeting;

    /**
     * @param reactors the authoritative reactor/thermal system
     * @param helm the authoritative Helm session
     * @param components the component registry
     * @param alerts the alert derivation system
     */
    /**
     * Creates a status source that treats exterior cameras as powered when no live allocator is
     * supplied. This keeps non-runtime callers deterministic while the server composition root
     * uses the overload with an authoritative allocation reader.
     *
     * @param reactors the authoritative reactor/thermal system
     * @param helm the authoritative Helm session
     * @param components the component registry
     * @param alerts the alert derivation system
     * @param knowledge per-observer sensor knowledge
     * @param designations per-observer target designations
     */
    public BridgeStatusSourceImpl(
            ReactorThermalSystem reactors,
            HelmSystem helm,
            ComponentRegistry components,
            BridgeAlertSystem alerts,
            KnowledgeLedger knowledge,
            TargetDesignationRegistry designations) {
        this(
                reactors,
                helm,
                components,
                alerts,
                HullCameraPowerPort.ALWAYS_POWERED,
                knowledge,
                designations);
    }

    /**
     * @param reactors the authoritative reactor/thermal system
     * @param helm the authoritative Helm session
     * @param components the component registry
     * @param alerts the alert derivation system
     * @param cameraPower authoritative camera allocation reader
     * @param knowledge per-observer sensor knowledge
     * @param designations per-observer target designations
     */
    public BridgeStatusSourceImpl(
            ReactorThermalSystem reactors,
            HelmSystem helm,
            ComponentRegistry components,
            BridgeAlertSystem alerts,
            HullCameraPowerPort cameraPower,
            KnowledgeLedger knowledge,
            TargetDesignationRegistry designations) {
        this(reactors, helm, components, alerts, cameraPower, knowledge, designations, new ViewerSelectionBook(),
                Optional.empty());
    }

    /**
     * @param reactors the authoritative reactor/thermal system
     * @param helm the authoritative Helm session
     * @param components the component registry
     * @param alerts the alert derivation system
     * @param cameraPower authoritative camera allocation reader
     * @param knowledge per-observer sensor knowledge
     * @param designations per-observer target designations
     * @param viewerSelections the per-ship main-viewer selections the station pipeline writes
     * @param navigable each Helm seat's navigable contacts and navigation target (Issue #283); empty
     *     where no Helm target is wired, which leaves "Next contact" with nothing to select
     */
    public BridgeStatusSourceImpl(
            ReactorThermalSystem reactors,
            HelmSystem helm,
            ComponentRegistry components,
            BridgeAlertSystem alerts,
            HullCameraPowerPort cameraPower,
            KnowledgeLedger knowledge,
            TargetDesignationRegistry designations,
            ViewerSelectionBook viewerSelections,
            Optional<NavigableContacts> navigable) {
        this.viewerSelections = Objects.requireNonNull(viewerSelections, "viewerSelections");
        this.navigable = Objects.requireNonNull(navigable, "navigable");
        this.knowledge = Objects.requireNonNull(knowledge, "knowledge");
        this.designations = Objects.requireNonNull(designations, "designations");
        this.reactors = Objects.requireNonNull(reactors, "reactors");
        this.helm = Objects.requireNonNull(helm, "helm");
        this.components = Objects.requireNonNull(components, "components");
        this.alerts = Objects.requireNonNull(alerts, "alerts");
        this.viewscreens = new ViewscreenCameraResolver(
                components, Objects.requireNonNull(cameraPower, "cameraPower"));
    }

    @Override
    public Optional<int[]> engineeringStatus(ShipKey ship) {
        Optional<ReactorThermalView> last = reactors.last(ship);
        if (last.isEmpty() || last.get().reactors().isEmpty()) {
            return emergencyOnly(ship);
        }
        ReactorThermalView view = last.get();
        return Optional.of(engineeringStatusOf(ship, view, view.reactors().values().iterator().next()));
    }

    @Override
    public Optional<int[]> engineeringStatus(ShipKey ship, long reactor) {
        Optional<ReactorThermalView> last = reactors.last(ship);
        if (last.isEmpty()) {
            return emergencyOnly(ship);
        }
        ReactorThermalView view = last.get();
        return view.reactors().entrySet().stream()
                .filter(entry -> entry.getKey().value() == reactor)
                .findFirst()
                .map(entry -> engineeringStatusOf(ship, view, entry.getValue()))
                .or(() -> emergencyOnly(ship));
    }

    /**
     * Every reactor on the ship, the primary one first and the rest in key order, so a console's
     * default selection is the reactor it commanded before a ship could have two (ADR-0071).
     */
    @Override
    public List<Long> reactorComponentKeys(ShipKey ship) {
        Optional<Long> primary = primaryReactorComponentKey(ship);
        List<Long> keys = new ArrayList<>();
        primary.ifPresent(keys::add);
        reactors.last(ship).ifPresent(view -> view.reactors().keySet().stream()
                .map(node -> node.value())
                .filter(key -> primary.map(first -> !first.equals(key)).orElse(true))
                .sorted()
                .limit(ConsoleSelection.MAXIMUM_QUEUED - keys.size())
                .forEach(keys::add));
        return List.copyOf(keys);
    }

    @Override
    public List<Long> sensorArrayComponentKeys(ShipKey ship) {
        // ADR-0192: a fire-control array's mode is Tactical's, so Science's keys never select one.
        return components.byCapability(ship, SensorTypes.SENSOR_ARRAY).stream()
                .filter(record -> !SensorTypes.firesControl(record.typeId()))
                .limit(ConsoleSelection.MAXIMUM_QUEUED)
                .map(record -> record.key().value())
                .toList();
    }

    @Override
    public int fireControlStatusWord(ShipKey ship) {
        List<dev.voidcraft.model.sensor.SensorMode> modes = components.byCapability(ship, SensorTypes.SENSOR_ARRAY)
                .stream()
                .filter(record -> SensorTypes.firesControl(record.typeId()))
                .flatMap(record -> record.extension().stream())
                .filter(dev.voidcraft.model.sensor.SensorExtension.class::isInstance)
                .map(extension -> ((dev.voidcraft.model.sensor.SensorExtension) extension).mode())
                .toList();
        return dev.voidcraft.adapter.fabric.bridge.FireControlStatusWord.encode(modes);
    }

    @Override
    public List<Long> fireControlArrayComponentKeys(ShipKey ship) {
        return components.byCapability(ship, SensorTypes.SENSOR_ARRAY).stream()
                .filter(record -> SensorTypes.firesControl(record.typeId()))
                .limit(ConsoleSelection.MAXIMUM_QUEUED)
                .map(record -> record.key().value())
                .toList();
    }

    /**
     * One reactor's console words. Heat and coolant are read against the profile the thermal step
     * ran — chosen by declared capacity <em>and</em> component class, and carried on the status — so
     * a light or capital core is not measured against the standard profile's thresholds.
     */
    private int[] engineeringStatusOf(ShipKey ship, ReactorThermalView view, ReactorStatus status) {
        int heatPermille = status.heatPermille(ENGINEERING_HEAT_PERMILLE_CAP);
        int coolantPermille = status.coolantPermille();
        boolean anyOverloaded = view.networks().values().stream().anyMatch(NetworkLoadStatus::overloaded);
        int[] out = new int[BridgeStationBlockEntity.ENGINEERING_STATUS_SIZE];
        out[BridgeStationBlockEntity.IDX_PRESENT] = 1;
        out[BridgeStationBlockEntity.ENG_IDX_MODE] = status.state().mode().ordinal();
        out[BridgeStationBlockEntity.ENG_IDX_CEILING] = status.state().ceilingWatts();
        out[BridgeStationBlockEntity.ENG_IDX_TARGET] = status.state().targetWatts();
        out[BridgeStationBlockEntity.ENG_IDX_HEAT_PERMILLE] = heatPermille;
        out[BridgeStationBlockEntity.ENG_IDX_COOLANT_PERMILLE] = coolantPermille;
        out[BridgeStationBlockEntity.ENG_IDX_ALARM] = status.alarmLevel().ordinal();
        out[BridgeStationBlockEntity.ENG_IDX_SHIP_ALERT] = alerts.view(ship).shipLevel().ordinal();
        out[BridgeStationBlockEntity.ENG_IDX_NETWORK_OVERLOADED] = anyOverloaded ? 1 : 0;
        out[BridgeStationBlockEntity.ENG_IDX_QUEUED_TRIPS] = view.queuedTripCount();
        out[BridgeStationBlockEntity.ENG_IDX_UTILIZED] = word(status.utilizedWatts());
        out[BridgeStationBlockEntity.ENG_IDX_DECLARED] = word(status.declaredCapacityWatts());
        out[BridgeStationBlockEntity.ENG_IDX_HEAT_IN] = word(status.heatIn());
        out[BridgeStationBlockEntity.ENG_IDX_HEAT_REMOVED] = word(status.heatRemoved());
        out[BridgeStationBlockEntity.ENG_IDX_COOLING_CAPACITY] = word(status.coolingCapacity());
        out[BridgeStationBlockEntity.ENG_IDX_COOLING_DAMAGE_PERMILLE] =
                word(status.state().coolingDamagePermille());
        out[BridgeStationBlockEntity.ENG_IDX_HEAT_WARNING_PERMILLE] = word(status.warningHeatPermille());
        out[BridgeStationBlockEntity.ENG_IDX_HEAT_CRITICAL_PERMILLE] = word(status.criticalHeatPermille());
        out[BridgeStationBlockEntity.ENG_IDX_ALARM_CAUSE] = status.alarmCause().ordinal();
        putEmergency(ship, out);
        putEnvironment(ship, out);
        return out;
    }

    @Override
    public int[] scienceEnvironment(ShipKey ship) {
        boolean sensing = sensorArrayComponentKeys(ship).stream()
                .anyMatch(key -> components.get(new ComponentKey(key), ship).value()
                        .map(record -> record.operatingState() != ComponentOperatingState.DESTROYED
                                && record.operatingState() != ComponentOperatingState.INOPERATIVE)
                        .orElse(false));
        if (!sensing) {
            return dev.voidcraft.model.environment.EnvironmentReadout.absentWords();
        }
        return dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge.environmentViews()
                .flatMap(views -> views.apply(ship))
                .map(dev.voidcraft.model.environment.EnvironmentReadout::words)
                .orElseGet(dev.voidcraft.model.environment.EnvironmentReadout::absentWords);
    }

    /** ADR-0180: the environment words, the same numbers the Captain and Lumen read. */
    private void putEnvironment(ShipKey ship, int[] out) {
        dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge.environmentViews()
                .flatMap(views -> views.apply(ship))
                .ifPresent(readout -> {
                    int[] words = readout.words();
                    System.arraycopy(words, 0, out, BridgeStationBlockEntity.ENG_IDX_ENVIRONMENT, words.length);
                });
    }

    private Optional<int[]> emergencyOnly(ShipKey ship) {
        boolean emergencyOff = emergencyPower == null || emergencyPower.status(ship).equals(
                dev.voidcraft.model.power.EmergencyPowerStatus.OFF);
        int[] out = new int[BridgeStationBlockEntity.ENGINEERING_STATUS_SIZE];
        putEmergency(ship, out);
        putEnvironment(ship, out);
        out[BridgeStationBlockEntity.ENG_IDX_SHIP_ALERT] = alerts.view(ship).shipLevel().ordinal();
        // A hull with no reactor still sits in the sun: her environment words travel alone.
        if (emergencyOff && out[BridgeStationBlockEntity.ENG_IDX_ENVIRONMENT] == 0) {
            return Optional.empty();
        }
        return Optional.of(out);
    }

    private void putEmergency(ShipKey ship, int[] out) {
        if (emergencyPower != null) {
            var emergency = emergencyPower.status(ship);
            out[BridgeStationBlockEntity.ENG_IDX_EMERGENCY_MODE] = emergency.mode().ordinal();
            out[BridgeStationBlockEntity.ENG_IDX_EMERGENCY_PHASE] = emergency.phase().ordinal();
            out[BridgeStationBlockEntity.ENG_IDX_EMERGENCY_OPERATIONS] = word(emergency.operations());
            out[BridgeStationBlockEntity.ENG_IDX_EMERGENCY_STARVED] = word(emergency.starved());
            out[BridgeStationBlockEntity.ENG_IDX_EMERGENCY_CLOSED] = word(emergency.autoClosed());
            out[BridgeStationBlockEntity.ENG_IDX_EMERGENCY_OVERRIDES] = word(emergency.manualOverrides());
            out[BridgeStationBlockEntity.ENG_IDX_EMERGENCY_NETWORKS] = word(emergency.networks());
            out[BridgeStationBlockEntity.ENG_IDX_EMERGENCY_CANDIDATES] = word(emergency.candidates());
        }
    }

    private dev.voidcraft.domain.power.EmergencyPowerController emergencyPower;

    public void attachEmergencyPower(dev.voidcraft.domain.power.EmergencyPowerController controller) {
        emergencyPower = java.util.Objects.requireNonNull(controller, "controller");
    }

    /** A status word is one menu slot, which vanilla carries as a signed short on a dedicated server. */
    private static int word(int value) {
        return Math.max(0, Math.min(Short.MAX_VALUE, value));
    }

    @Override
    public Optional<Long> primaryReactorComponentKey(ShipKey ship) {
        return reactors.last(ship)
                .flatMap(view -> view.reactors().keySet().stream().findFirst())
                .map(node -> node.value());
    }

    /**
     * Tactical's status: that there is a ship to read, and how bad its condition is.
     *
     * <p>Unlike Helm and Engineering this is never empty for a bound console. Those two report
     * the state of a system that may genuinely not exist yet on a given hull — a ship with no
     * reactor has no Engineering reading to show — while a ship's alert level is derived for
     * every hull, and a Tactical console's own content (this seat's locks) does not travel this
     * way at all. A console with no ship still reads "no signal": that comes from the block
     * entity clearing the array when it is bound to nothing, not from here.
     *
     * @param ship the ship
     * @return the encoded status
     */
    /**
     * Attaches ADR-0087's ENGAGE ALL automation, whose state the Tactical console shows.
     *
     * @param engagements the automation
     */
    public void attachEngagements(dev.voidcraft.application.automation.EngageAllAutomation engagements) {
        this.engagements = java.util.Objects.requireNonNull(engagements, "engagements");
    }

    @Override
    public boolean engageNullstarEnabled(ShipKey ship) {
        return engagements != null && engagements.nullstarEnabled(ship);
    }

    @Override
    public dev.voidcraft.model.automation.WarpFollowReport warpFollow(ShipKey ship) {
        return engagements == null ? dev.voidcraft.model.automation.WarpFollowReport.NONE
                : engagements.followReport(ship);
    }

    @Override
    public dev.voidcraft.adapter.fabric.bridge.EngageAllWords.Status engageStatus(ShipKey ship) {
        if (engagements == null) {
            return dev.voidcraft.adapter.fabric.bridge.EngageAllWords.Status.NEVER;
        }
        dev.voidcraft.application.automation.EngageAllAutomation.View view = engagements.view(ship);
        return new dev.voidcraft.adapter.fabric.bridge.EngageAllWords.Status(view.phase(), view.lastEnd(),
                view.targetsEngaged(), view.hostilesHeld(),
                view.targetRangeMetres().isPresent()
                        ? java.util.OptionalInt.of((int) Math.round(view.targetRangeMetres().getAsDouble()))
                        : java.util.OptionalInt.empty(),
                view.rules());
    }

    @Override
    public Optional<int[]> tacticalStatus(ShipKey ship) {
        int[] out = new int[BridgeStationBlockEntity.TACTICAL_STATUS_SIZE];
        out[BridgeStationBlockEntity.IDX_PRESENT] = 1;
        out[BridgeStationBlockEntity.TAC_IDX_SHIP_ALERT] = alerts.view(ship).shipLevel().ordinal();
        return Optional.of(out);
    }

    @Override
    public Optional<int[]> helmStatus(ShipKey ship) {
        Optional<KinematicsSample> kinematics = helm.lastSample(ship);
        Optional<ControlAuthoritySnapshot> authority = helm.authorityOf(ship);
        if (kinematics.isEmpty() && authority.isEmpty()) {
            return Optional.empty();
        }
        int[] out = new int[BridgeStationBlockEntity.HELM_STATUS_SIZE];
        out[BridgeStationBlockEntity.IDX_PRESENT] = 1;
        // Matches achievedPermille()'s own "nothing requested" default: with no authority snapshot
        // yet (kinematics arrived before this ship's first commitAuthority), a bare `0` here would
        // misread as a fully starved allocator rather than as nothing having been asked yet.
        out[BridgeStationBlockEntity.HELM_IDX_THRUST_ACHIEVED_PERMILLE] = 1000;
        authority.ifPresent(snapshot -> {
            out[BridgeStationBlockEntity.HELM_IDX_TOKEN_HELD] = snapshot.tokenId().isPresent() ? 1 : 0;
            out[BridgeStationBlockEntity.HELM_IDX_STATUS] = snapshot.status().ordinal();
            out[BridgeStationBlockEntity.HELM_IDX_SATURATED] = snapshot.saturated() ? 1 : 0;
            out[BridgeStationBlockEntity.HELM_IDX_FEASIBLE] = snapshot.feasibleCount();
            out[BridgeStationBlockEntity.HELM_IDX_EXCLUDED] = snapshot.excludedCount();
            // Newtons in two slots each: a single slot is a short on a dedicated server (Issue #283).
            HelmStatusWords.writeRounded(out, BridgeStationBlockEntity.HELM_IDX_THRUST_REQUESTED_X,
                    snapshot.requested().forceNewtons().x());
            HelmStatusWords.writeRounded(out, BridgeStationBlockEntity.HELM_IDX_THRUST_REQUESTED_Y,
                    snapshot.requested().forceNewtons().y());
            HelmStatusWords.writeRounded(out, BridgeStationBlockEntity.HELM_IDX_THRUST_REQUESTED_Z,
                    snapshot.requested().forceNewtons().z());
            out[BridgeStationBlockEntity.HELM_IDX_THRUST_ACHIEVED_PERMILLE] = achievedPermille(snapshot);
            out[BridgeStationBlockEntity.HELM_IDX_ASSISTS] = assistsBitmask(snapshot.assists());
            var exclusions = snapshot.exclusions();
            out[BridgeStationBlockEntity.HELM_IDX_EXCL_DESTROYED] = exclusions.destroyed();
            out[BridgeStationBlockEntity.HELM_IDX_EXCL_INOPERATIVE] = exclusions.inoperative();
            out[BridgeStationBlockEntity.HELM_IDX_EXCL_DISABLED] = exclusions.disabled();
            out[BridgeStationBlockEntity.HELM_IDX_EXCL_HEAT_LOCKED] = exclusions.heatLocked();
            out[BridgeStationBlockEntity.HELM_IDX_EXCL_POWER_STARVED] = exclusions.powerStarved();
            out[BridgeStationBlockEntity.HELM_IDX_EXCL_ALIGNMENT_EXCLUDED] = exclusions.alignmentExcluded();
            out[BridgeStationBlockEntity.HELM_IDX_ALLOCATOR_FAULT] =
                    snapshot.allocatorFault().map(fault -> fault.ordinal() + 1).orElse(0);
        });
        kinematics.ifPresent(sample -> {
            ModelVector velocity = shipLocalVelocity(sample);
            HelmStatusWords.writeRounded(out, BridgeStationBlockEntity.HELM_IDX_VEL_X, velocity.x() * 100.0);
            HelmStatusWords.writeRounded(out, BridgeStationBlockEntity.HELM_IDX_VEL_Y, velocity.y() * 100.0);
            HelmStatusWords.writeRounded(out, BridgeStationBlockEntity.HELM_IDX_VEL_Z, velocity.z() * 100.0);
            // Altitude and vertical speed are world readings: her position's world y, and how fast it
            // is changing, whichever way she is pitched.
            HelmStatusWords.writeRounded(out, BridgeStationBlockEntity.HELM_IDX_ALTITUDE_CM,
                    sample.position().y() * 100.0);
            HelmStatusWords.writeRounded(out, BridgeStationBlockEntity.HELM_IDX_VERTICAL_SPEED_CM,
                    sample.linearVelocityMetresPerSecond().y() * 100.0);
        });
        out[BridgeStationBlockEntity.HELM_IDX_DEGRADED_COUNT] = degradedActuatorCount(ship);
        out[BridgeStationBlockEntity.HELM_IDX_SHIP_ALERT] = alerts.view(ship).shipLevel().ordinal();
        out[BridgeStationBlockEntity.HELM_IDX_THROTTLE_PERMILLE] = helm.throttleOf(ship).permille();
        if (helm.verticalOf(ship) == dev.voidcraft.model.helm.HoverVertical.FINE) {
            out[BridgeStationBlockEntity.HELM_IDX_ASSISTS] |= BridgeStationBlockEntity.HELM_ASSIST_FINE_HOVER;
        }
        out[BridgeStationBlockEntity.HELM_IDX_POWER] = BridgeStationBlockEntity.packPower(helm.distributionOf(ship));
        writeAutopilot(out, helm.autopilotOf(ship));
        return Optional.of(out);
    }

    /**
     * The autopilot's readout: mode, status, why it last let go, and — while it is flying — where
     * to, how far, on what bearing and how soon (Issue #283).
     *
     * @param out the Helm status array
     * @param autopilot the ship's autopilot as of its last step
     */
    static void writeAutopilot(int[] out, AutopilotView autopilot) {
        out[BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_MODE] = autopilot.mode().ordinal();
        out[BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_STATUS] = autopilot.status().ordinal();
        out[BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_RELEASE] =
                autopilot.lastRelease().map(release -> release.ordinal() + 1).orElse(0);
        out[BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_HAS_DESTINATION] = autopilot.destination().isPresent() ? 1 : 0;
        autopilot.destination().ifPresent(point -> {
            HelmStatusWords.writeRounded(out, BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_DEST_X, point.x());
            HelmStatusWords.writeRounded(out, BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_DEST_Y, point.y());
            HelmStatusWords.writeRounded(out, BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_DEST_Z, point.z());
        });
        HelmStatusWords.writeRounded(out, BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_DISTANCE_DM,
                autopilot.distanceMetres().isPresent() ? autopilot.distanceMetres().getAsDouble() * 10.0 : -1.0);
        out[BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_BEARING] = autopilot.bearingDegrees().isPresent()
                ? (int) (Math.round(autopilot.bearingDegrees().getAsDouble()) % 360)
                : -1;
        out[BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_ETA_S] = autopilot.etaSeconds().isPresent()
                ? (int) Math.min(Short.MAX_VALUE, Math.round(autopilot.etaSeconds().getAsDouble()))
                : -1;
    }

    @Override
    public Optional<Long> nextNavTargetToken(SessionKey session, ShipKey ship, StationRole role) {
        return navigable.flatMap(contacts -> contacts.next(
                Objects.requireNonNull(session, "session"), Objects.requireNonNull(ship, "ship"),
                Objects.requireNonNull(role, "role")));
    }

    @Override
    public Optional<WorldPoint> shipPosition(ShipKey ship) {
        return helm.lastSample(Objects.requireNonNull(ship, "ship")).map(KinematicsSample::position);
    }

    /**
     * The ship's velocity on her own axes, which is what the Helm names as Forward, Port and the rest.
     * {@link KinematicsSample} carries it in world axes; a hull not facing world {@code +Z} would
     * otherwise read "Port" while she moves straight ahead.
     *
     * @param sample the last accepted kinematics
     * @return the same velocity in ship-local axes
     */
    static ModelVector shipLocalVelocity(KinematicsSample sample) {
        return sample.orientation().unrotate(sample.linearVelocityMetresPerSecond());
    }

    /**
     * How much of the requested force's magnitude the allocator delivered, in thousandths.
     *
     * <p>{@code 1000} (fully achieved) when nothing meaningful was requested, so a console never
     * reads an idle stick as a starved one.
     */
    private static int achievedPermille(ControlAuthoritySnapshot snapshot) {
        double requested = snapshot.requested().forceNewtons().length();
        if (requested < 1e-6) {
            return 1000;
        }
        double achieved = snapshot.achieved().forceNewtons().length();
        long permille = Math.round(achieved / requested * 1000.0);
        return (int) Math.max(0L, Math.min(1000L, permille));
    }

    private static int assistsBitmask(AssistFlags assists) {
        int mask = 0;
        if (assists.damping()) {
            mask |= 0x1;
        }
        if (assists.headingHold()) {
            mask |= 0x2;
        }
        if (assists.velocityMatch()) {
            mask |= 0x4;
        }
        if (assists.hover()) {
            mask |= 0x8;
        }
        if (assists.angularDamping()) {
            mask |= 0x10;
        }
        if (assists.linearDamping()) {
            mask |= 0x20;
        }
        if (assists.weightSupport()) {
            mask |= 0x40;
        }
        return mask;
    }

    @Override
    public Optional<int[]> viewportStatus(ShipKey ship) {
        Optional<KinematicsSample> kinematics = helm.lastSample(ship);
        if (kinematics.isEmpty()) {
            return Optional.empty();
        }
        KinematicsSample sample = kinematics.get();
        int[] out = new int[BridgeViewportBlockEntity.STATUS_SIZE];
        out[BridgeViewportBlockEntity.IDX_PRESENT] = 1;
        out[BridgeViewportBlockEntity.IDX_VEL_X] =
                (int) Math.round(sample.linearVelocityMetresPerSecond().x() * 100.0);
        out[BridgeViewportBlockEntity.IDX_VEL_Y] =
                (int) Math.round(sample.linearVelocityMetresPerSecond().y() * 100.0);
        out[BridgeViewportBlockEntity.IDX_VEL_Z] =
                (int) Math.round(sample.linearVelocityMetresPerSecond().z() * 100.0);
        out[BridgeViewportBlockEntity.IDX_ANGULAR_SPEED] =
                (int) Math.round(sample.angularVelocityRadiansPerSecond().length() * 100.0);
        out[BridgeViewportBlockEntity.IDX_SHIP_ALERT] = alerts.view(ship).shipLevel().ordinal();
        return Optional.of(out);
    }

    @Override
    public ViewscreenFeed viewscreenFeed(
            ShipKey ship, BlockCell viewscreenCell, Optional<ViewerSelection> saved) {
        // A restart empties the book; the first tile to tick puts back what the screens were showing.
        saved.ifPresent(selection -> viewerSelections.restore(ViewerOrigin.SERVER, ship, selection));
        ViewscreenFeed feed = viewscreens.feed(ship, viewerSelections.selection(ship));
        // ADR-0066: a screen showing a picture is a display the bridge tactical picture can be read
        // from; the tile's own tick is the one place that knows it exists.
        displays.observe(ship, viewscreenCell, feed.signal());
        return feed;
    }

    @Override
    public ViewscreenFeed viewscreenFeed(
            ShipKey ship, BlockCell viewscreenCell, Optional<ViewerSelection> saved, long tick) {
        saved.ifPresent(selection -> viewerSelections.restore(ViewerOrigin.SERVER, ship, selection));
        ViewerSelection selection = viewerSelections.selection(ship);
        // ADR-0083: one resolution per ship per tick, however many tiles its walls of screens hold.
        ViewscreenFeed feed = feedMemo.feed(ship, selection, tick, () -> viewscreens.feed(ship, selection));
        displays.observe(ship, viewscreenCell, feed.signal());
        return feed;
    }

    @Override
    public ViewerStatus viewerStatus(ShipKey ship) {
        return viewscreens.feed(ship, viewerSelections.selection(ship)).viewer();
    }

    /**
     * The per-ship main-viewer selections this source reads, which the station pipeline's
     * {@code ViewerRequestHandler} writes (ADR-0078 D3).
     *
     * @return the live book
     */
    public ViewerSelectionBook viewerSelections() {
        return viewerSelections;
    }

    /**
     * Which screens on each ship last resolved to a picture: the displays ADR-0066's bridge tactical
     * picture is disclosed through.
     *
     * @return the live index this source records into
     */
    public ViewscreenDisplayIndex displays() {
        return displays;
    }

    @Override
    public int shipAlertLevel(ShipKey ship) {
        return alerts.view(ship).shipLevel().ordinal();
    }

    @Override
    public Optional<Long> primaryWeaponMountComponentKey(ShipKey ship) {
        // W1 as the console labels it: the readiness report's slot 1, by the one shared numbering.
        return ArmamentSlots.keyOf(components, Objects.requireNonNull(ship, "ship"), FireMount.WEAPON, 1)
                .map(ComponentKey::value);
    }

    @Override
    public Optional<Long> weaponMountComponentKey(ShipKey ship, int slot) {
        return ArmamentSlots.keyOf(components, Objects.requireNonNull(ship, "ship"), FireMount.WEAPON, slot)
                .map(ComponentKey::value);
    }

    @Override
    public List<Long> nullstarMountComponentKeys(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        List<Long> keys = new ArrayList<>();
        for (var record : ArmamentSlots.weapons(components, ship)) {
            if (record.typeId().equals(dev.voidcraft.domain.weapon.WeaponTypes.NULLSTAR_MOUNT)) {
                keys.add(record.key().value());
            }
        }
        return List.copyOf(keys);
    }

    @Override
    public List<Long> capitalFlakMountComponentKeys(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        List<Long> keys = new ArrayList<>();
        for (var record : ArmamentSlots.weapons(components, ship)) {
            if (record.typeId().equals(dev.voidcraft.domain.weapon.WeaponTypes.FLAK_MOUNT)
                    && dev.voidcraft.model.weapon.FlakTuning.barrageAllowed(record.grade())) {
                keys.add(record.key().value());
            }
        }
        return List.copyOf(keys);
    }

    @Override
    public Optional<Long> launcherMountComponentKey(ShipKey ship, int slot) {
        return ArmamentSlots.keyOf(components, Objects.requireNonNull(ship, "ship"), FireMount.LAUNCHER, slot)
                .map(ComponentKey::value);
    }

    @Override
    public Optional<Long> tractorEmitterComponentKey(ShipKey ship, int slot) {
        Objects.requireNonNull(ship, "ship");
        if (slot < 1) {
            return Optional.empty();
        }
        // T<slot> as the tractor view (T4) and inspect tractor number them: component-key order, read
        // through the capability index, which is bounded by the emitters the ship carries.
        List<Long> keys = new ArrayList<>();
        for (var record : components.byCapability(ship, dev.voidcraft.domain.tractor.TractorTypes.TRACTOR_EMITTER)) {
            keys.add(record.key().value());
        }
        keys.sort(Long::compare);
        return slot <= keys.size() ? Optional.of(keys.get(slot - 1)) : Optional.empty();
    }

    @Override
    public List<Integer> readyWeaponSlots(ShipKey ship) {
        List<Integer> ready = new ArrayList<>();
        List<dev.voidcraft.model.component.ComponentRecord> mounts =
                ArmamentSlots.weapons(components, Objects.requireNonNull(ship, "ship"));
        for (int index = 0; index < mounts.size(); index++) {
            var record = mounts.get(index);
            boolean operational = record.operatingState() == ComponentOperatingState.OPERATIONAL
                    || record.operatingState() == ComponentOperatingState.DEGRADED;
            var extension = (dev.voidcraft.model.weapon.WeaponExtension) record.extension().orElseThrow();
            // The fire path's own check against the same committed state: what would fire now.
            if (operational && dev.voidcraft.model.weapon.WeaponPowerHeatMath.fire(
                    extension.state(),
                    dev.voidcraft.model.weapon.WeaponTuning.forKind(extension.kind(), record.grade()))
                    .isAvailable()) {
                ready.add(index + 1);
            }
        }
        return List.copyOf(ready);
    }

    @Override
    public Optional<Long> primaryLauncherMountComponentKey(ShipKey ship) {
        return ArmamentSlots.keyOf(components, Objects.requireNonNull(ship, "ship"), FireMount.LAUNCHER, 1)
                .map(ComponentKey::value);
    }

    @Override
    public Optional<ModelVector> mountForward(ShipKey ship, long component) {
        Objects.requireNonNull(ship, "ship");
        var record = components.get(new ComponentKey(component), ship);
        return record.isAvailable()
                ? Optional.of(record.orElseThrow().placement().forward())
                : Optional.empty();
    }

    @Override
    public Optional<ShipKey> designatedTarget(SessionKey session, ShipKey ship, StationRole role) {
        return designatedShip(knowledge, designations, Objects.requireNonNull(session, "session"),
                Objects.requireNonNull(ship, "ship"), Objects.requireNonNull(role, "role"));
    }

    @Override
    public Optional<Long> sameContact(SessionKey from, long token, SessionKey to) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (token <= 0) {
            return Optional.empty();
        }
        return knowledge.knowledgeOf(new ObserverId(from.session()))
                .flatMap(seat -> seat.byToken(new dev.voidcraft.model.sensor.ContactToken(token)))
                .map(ContactRecord::target)
                .flatMap(target -> knowledge.knowledgeOf(new ObserverId(to.session()))
                        .flatMap(seat -> seat.of(target)))
                .map(record -> record.token().value());
    }

    /**
     * The ship behind the seat's designation, while the seat still has its contact plotted.
     *
     * <p>Keyed and filtered exactly as {@link #nextDesignation} keys and filters it — plotted, and
     * not decayed to {@link ScanTier#NONE} — and to the seat's own ship and role, so one player's
     * two seats never launch at each other's designations. Package-visible so the rule is tested
     * without a server.
     */
    static Optional<ShipKey> designatedShip(
            KnowledgeLedger knowledge,
            TargetDesignationRegistry designations,
            SessionKey session,
            ShipKey ship,
            StationRole role) {
        ObserverId observer = new ObserverId(session.session());
        Optional<ObserverKnowledge> held = knowledge.knowledgeOf(observer)
                .filter(seat -> seat.context().ship().equals(ship) && seat.context().role().equals(role));
        if (held.isEmpty()) {
            return Optional.empty();
        }
        return designations.of(observer)
                .flatMap(designation -> held.get().byToken(designation.contact()))
                // The same filter nextDesignation steps through, so Launch never names a contact
                // the seat could no longer cycle to.
                .filter(contact -> contact.state().plotted() && contact.tier() != ScanTier.NONE)
                .map(ContactRecord::target);
    }

    @Override
    public Optional<Long> primaryPointDefenseMountComponentKey(ShipKey ship) {
        return firstComponentKey(ship, PointDefenseTypes.CAPABILITY);
    }

    @Override
    public Optional<Long> primarySensorArrayComponentKey(ShipKey ship) {
        return sensorArrayComponentKeys(ship).stream().findFirst();
    }

    private Optional<Long> firstComponentKey(
            ShipKey ship, dev.voidcraft.model.component.CapabilityId capability) {
        return components.byCapability(ship, capability).stream()
                .findFirst()
                .map(record -> record.key().value());
    }

    private int degradedActuatorCount(ShipKey ship) {
        return (int) components.byCapability(ship, ThrusterTypes.PROPULSION_ACTUATOR).stream()
                .filter(record -> record.operatingState() != ComponentOperatingState.OPERATIONAL
                        || !record.health().isIntact())
                .count();
    }

    /**
     * Gives the Target page's aim keys and Science's MARK keys the seat's told parts and its ship's marks (plan 3.1).
     *
     * @param solutions the server's one target-solution service
     */
    public void attachTargeting(dev.voidcraft.domain.targeting.TargetSolutionService solutions) {
        this.targeting = Objects.requireNonNull(solutions, "solutions");
    }

    @Override
    public Optional<AimState> aimState(SessionKey session, ShipKey ship, StationRole role) {
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(role, "role");
        if (targeting == null) {
            return Optional.empty();
        }
        ObserverId observer = new ObserverId(session.session());
        Optional<ObserverKnowledge> held = knowledge.knowledgeOf(observer)
                .filter(seat -> seat.context().ship().equals(ship) && seat.context().role().equals(role));
        Optional<TargetDesignation> designation = designations.of(observer);
        if (held.isEmpty() || designation.isEmpty()
                || held.get().byToken(designation.get().contact()).isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new AimState(designation.get().contact().value(), designation.get().aim(),
                targeting.toldParts(held.get().context(), designation.get().contact())));
    }

    private dev.voidcraft.domain.sensor.SensorSweep sensorSweep;

    /** Read regional scan feedback straight from the live sweep. */
    public void attachSensorSweep(dev.voidcraft.domain.sensor.SensorSweep sweep) {
        sensorSweep = Objects.requireNonNull(sweep, "sweep");
    }

    @Override
    public Optional<dev.voidcraft.model.sensor.ScanFocusReadout> scanFocus(SessionKey session, ShipKey ship) {
        return sensorSweep == null ? Optional.empty() : sensorSweep.scanFocus(new ObserverId(session.session()), ship);
    }

    @Override
    public Optional<MarkState> markState(SessionKey session, ShipKey ship) {
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(ship, "ship");
        if (targeting == null) {
            return Optional.empty();
        }
        Optional<ObserverKnowledge> science = knowledge.knowledgeOf(new ObserverId(session.session()))
                .filter(seat -> seat.context().ship().equals(ship));
        if (science.isEmpty()) {
            return Optional.empty();
        }
        // The ship's target: the contact a seat aboard that holds WEAPONS designates, lowest observer first so two
        // Tactical seats give one answer.
        Optional<ShipKey> target = knowledge.all().stream()
                .filter(seat -> seat.context().ship().equals(ship)
                        && seat.context().grants().contains(dev.voidcraft.model.station.CommandDomain.WEAPONS))
                .sorted(java.util.Comparator.comparingLong(seat -> seat.context().id().value()))
                .flatMap(seat -> designations.of(seat.context().id())
                        .flatMap(designation -> seat.byToken(designation.contact()))
                        .stream())
                .map(ContactRecord::target)
                .findFirst();
        Optional<ContactRecord> record = target.flatMap(science.get()::of);
        if (record.isEmpty()) {
            return Optional.empty();
        }
        ObserverContext context = science.get().context();
        return Optional.of(new MarkState(record.get().token().value(), targeting.markedIndex(context, record.get()),
                targeting.toldParts(context, record.get().token())));
    }

    @Override
    public Optional<Long> nextDesignationToken(SessionKey session, ShipKey ship, StationRole role) {
        return nextDesignation(knowledge, designations, Objects.requireNonNull(session, "session"),
                Objects.requireNonNull(ship, "ship"), Objects.requireNonNull(role, "role"));
    }

    /**
     * The seat's next designatable contact after its current designation, wrapping, by token value.
     *
     * <p>Keyed by the session exactly as {@code ObserverDirectory.ofLedger} keys an observer, so a
     * player holding two seats steps through the contacts of the seat they pressed the key at.
     * Package-visible so the ordering rule is tested without a server.
     */
    static Optional<Long> nextDesignation(
            KnowledgeLedger knowledge,
            TargetDesignationRegistry designations,
            SessionKey session,
            ShipKey ship,
            StationRole role) {
        ObserverId observer = new ObserverId(session.session());
        Optional<ObserverKnowledge> held = knowledge.knowledgeOf(observer)
                .filter(seat -> seat.context().ship().equals(ship) && seat.context().role().equals(role));
        if (held.isEmpty()) {
            return Optional.empty();
        }
        List<Long> tokens = new ArrayList<>();
        for (ContactRecord contact : held.get().contacts()) {
            if (contact.state().plotted() && contact.tier() != ScanTier.NONE) {
                tokens.add(contact.token().value());
            }
        }
        if (tokens.isEmpty()) {
            return Optional.empty();
        }
        Collections.sort(tokens);
        long current = designations.of(observer).map(designation -> designation.contact().value()).orElse(0L);
        for (long token : tokens) {
            if (token > current) {
                return Optional.of(token);
            }
        }
        return Optional.of(tokens.get(0));
    }
}
