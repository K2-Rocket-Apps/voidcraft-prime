package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.diagnostics.atmosphere.CompartmentInspector;
import dev.voidcraft.diagnostics.component.ComponentInspector;
import dev.voidcraft.diagnostics.component.InspectionResponse;
import dev.voidcraft.diagnostics.helm.HelmInspector;
import dev.voidcraft.diagnostics.hazard.HazardInspector;
import dev.voidcraft.diagnostics.lock.LockInspection;
import dev.voidcraft.diagnostics.power.PowerInspector;
import dev.voidcraft.diagnostics.power.ReactorInspector;
import dev.voidcraft.diagnostics.propulsion.PropulsionInspector;
import dev.voidcraft.diagnostics.shield.ShieldInspector;
import dev.voidcraft.diagnostics.shield.ShieldPowerInspector;
import dev.voidcraft.diagnostics.station.StationInspector;
import dev.voidcraft.domain.condition.ShipConditionSystem;
import dev.voidcraft.domain.helm.HelmCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.repair.RepairSystem;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ShipFrame;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Formats every read-only diagnostics inspector already built in {@code voidcraft-diagnostics}
 * into chat-sized lines.
 *
 * <p>This class computes nothing: every line either comes from an inspector's own bounded,
 * server-side developer surface, or names a fault code an authoritative port itself returned.
 * There is no separate "dev view" of ship state that could disagree with what the inspectors and
 * ports report — that would be worse than no view at all.
 */
public final class DevInspections {

    /**
     * The principal every developer-console inspection is recorded under.
     *
     * <p>The suite is already gated by {@code -Dvoidcraft.devCommands=true} and permission level
     * 4, and {@code DevCommandGateway.inspect} carries no per-caller identity, so the audit trail
     * records that the console looked rather than who was sitting at it.
     */
    private static final String DEV_CONSOLE_PRINCIPAL = "server-console";

    private DevInspections() {
    }

    /**
     * One ship's compartment topology: rooms, apertures, how far behind the view is, and why.
     *
     * <p>Every line comes from {@link CompartmentInspector}'s own bounded surface, which reads
     * retained authoritative state and never re-floods the ship.
     *
     * @param ctx the dev context
     * @param ship the ship
     * @return the lines
     */
    static List<String> atmosphere(DevCommandContext ctx, ShipKey ship) {
        return ctx.compartmentInspector().describe(ship);
    }

    /**
     * One ship's airlocks: phase, stall, rooms, doors, pressures, pump, and the last interlock.
     *
     * <p>A focused subcommand rather than more lines on {@code inspect atmosphere}, because the
     * question it answers is a different one: the atmosphere inspector says what the gas is doing,
     * and this says why a lock is not letting anyone through. Both read the same retained
     * authoritative state and neither computes anything of its own.
     *
     * @param ctx the dev context
     * @param ship the ship
     * @return the lines
     */
    static List<String> airlock(DevCommandContext ctx, ShipKey ship) {
        return ctx.airlockInspector().describe(ship);
    }

    /** The most causes and tasks {@link #condition} lists; the rest are counted. */
    static final int CONDITION_LIST_CAP = 24;

    /**
     * ADR-0068's one ship condition, read exactly as every bridge surface reads it (the cached
     * derivation), with the Damage Control task list and the intact equipment left unfed beside it.
     * It is the command that says why a ship is not NOMINAL, and whether a repair brought it back.
     */
    static List<String> condition(DevCommandContext ctx, ShipKey ship) {
        var conditions = ctx.conditions()
                .orElseThrow(() -> new DevCommandException("no ship condition is attached on this server"));
        return withSupport(ctx, ship, condition(conditions, ctx.repairs(), ship));
    }

    static List<String> withSupport(DevCommandContext ctx, ShipKey ship, List<String> report) {
        List<String> lines = new ArrayList<>(report);
        ctx.damageDriver().state().support(ship).ifPresent(cut -> {
            lines.add("structural support " + cut.verdict() + " ce-" + cut.generation() + "-" + cut.ordinal()
                    + " tick " + cut.tick() + " regions " + cut.regions().size()
                    + " visits last tick " + ctx.damageDriver().state().supportVisits(ship));
            cut.regions().stream().limit(CONDITION_LIST_CAP).forEach(region -> lines.add(
                    "  disconnected " + region.count() + " cells " + region.box().min() + " to " + region.box().max()));
        });
        return lines;
    }

    /** Formats the existing read-only condition view for an authorized operator. */
    public static List<String> condition(ShipConditionSystem conditions, Optional<RepairSystem> repairs,
            ShipKey ship) {
        var condition = conditions.current(ship);
        List<String> lines = new ArrayList<>();
        lines.add("condition: " + condition.level() + " at tick " + condition.computedAt() + ", "
                + condition.causes().size() + " cause(s)");
        condition.causes().stream().limit(CONDITION_LIST_CAP).forEach(cause -> lines.add("  " + cause.level()
                + " " + cause.kind() + cause.subject().map(subject -> " " + subject).orElse("")));
        if (condition.causes().size() > CONDITION_LIST_CAP) {
            lines.add("  ... " + (condition.causes().size() - CONDITION_LIST_CAP) + " more");
        }
        lines.add("unpowered (intact, not fed; no repair task): " + condition.unpowered().size()
                + (condition.unpoweredOmitted() > 0 ? " (+" + condition.unpoweredOmitted() + " not listed)" : ""));
        condition.unpowered().forEach(unfed -> lines.add("  " + unfed.type() + " " + unfed.component() + " at "
                + unfed.cell() + ": " + unfed.reason()));
        repairs.ifPresent(system -> {
            var tasks = system.damageControlTasks(ship);
            lines.add("damage control tasks: " + tasks.size());
            tasks.stream().limit(CONDITION_LIST_CAP).forEach(task -> lines.add("  " + task.kind() + " at "
                    + task.cell() + task.component().map(key -> " " + key).orElse("")
                    + String.format(Locale.ROOT, " severity %.2f", task.severity())));
            if (tasks.size() > CONDITION_LIST_CAP) {
                lines.add("  ... " + (tasks.size() - CONDITION_LIST_CAP) + " more");
            }
        });
        return lines;
    }

    /**
     * ADR-0121's authoritative combat status of one ship: the status and since when, what she fielded, the
     * peak and last structural count, a power loss held in its grace, and every lost piece of core
     * equipment with what struck it.
     */
    static List<String> combatStatus(DevCommandContext ctx, ShipKey ship) {
        var combat = ctx.combatStatus()
                .orElseThrow(() -> new DevCommandException("the combat status is not composed on this server"));
        List<String> lines = new ArrayList<>();
        var found = combat.record(ship);
        if (found.isEmpty()) {
            lines.add("combat status: OPERATIONAL (never derived: she has not been active yet)");
            return lines;
        }
        var record = found.orElseThrow();
        var cause = record.cause();
        lines.add("combat status: " + record.status() + " since tick " + record.since() + ": " + cause.describe());
        lines.add("fielded: " + (record.fielded().isEmpty() ? "nothing" : record.fielded()) + ", generators "
                + record.generatorsFielded() + ", peak blocks "
                + (record.peakBlocks() < 0 ? "not counted" : Integer.toString(record.peakBlocks()))
                + ", blocks at derivation " + (cause.blocks() < 0 ? "not counted" : Integer.toString(cause.blocks())));
        combat.pendingSince(ship).ifPresent(since -> lines.add("power loss held in its grace since tick " + since
                + " (" + dev.voidcraft.domain.combat.ShipCombatStatusSystem.POWER_GRACE_TICKS + " ticks)"));
        lines.add("lost equipment: " + (cause.equipment().size() + cause.equipmentOmitted())
                + (cause.equipmentOmitted() > 0 ? " (+" + cause.equipmentOmitted() + " not listed)" : ""));
        cause.equipment().forEach(lost -> lines.add("  " + lost.capability() + " " + lost.type() + " "
                + lost.component() + " at " + lost.cell() + ": " + lost.loss()
                + lost.struck().map(struck -> " struck at tick " + struck.tick()
                        + struck.sourceShip().map(source -> " by " + source).orElse("")
                        + (struck.causeRef().isEmpty() ? "" : " (" + struck.causeRef() + ")")).orElse("")));
        return lines;
    }

    /** Retained authoritative fires, their causal source, and the derived control tasks. */
    static List<String> hazard(DevCommandContext ctx, ShipKey ship) {
        return ctx.hazardInspector().describe(ship);
    }

    static List<String> ship(DevCommandContext ctx, ShipHandle handle) {
        List<String> lines = new ArrayList<>();
        lines.add(handle.toString());
        ShipResult<ShipLifecycleState> state = ctx.shipDirectory().stateOf(handle.ship());
        lines.add("lifecycle: " + (state.isAvailable()
                ? state.orElseThrow()
                : "unknown (" + state.fault().orElseThrow().code() + ")"));
        ShipResult<ShipFrame> frame = ctx.shipState().frameOf(handle);
        lines.add("frame: " + (frame.isAvailable() ? frame.orElseThrow() : frame.fault().orElseThrow().code()));
        ShipResult<ShipKinematics> kinematics = ctx.shipState().kinematicsOf(handle);
        lines.add("kinematics: " + (kinematics.isAvailable()
                ? kinematics.orElseThrow()
                : kinematics.fault().orElseThrow().code()));
        return lines;
    }

    /**
     * The whole live flight chain for one ship, in the order a Forward press travels it.
     *
     * <p>One command, because that is what the failure needed. Every link of this chain already
     * had a diagnostic and none of them shared a screen, so answering "where does the command stop
     * being a command" meant reading four inspectors and correlating ticks by hand. The lines
     * below are ordered so the first one that looks wrong is the one to fix, and the last two —
     * what P10 published and what the physics thread did with it — are the ones that had no
     * observation at all before this existed.
     *
     * <p>Nothing here recomputes anything. Every value is retained authoritative state.
     *
     * @param ctx the dev context
     * @param handle the ship
     * @return the chain, one line per link
     */
    static List<String> flight(DevCommandContext ctx, ShipHandle handle) {
        return flight(handle, ctx.helmInspector(), ctx.shipState(), ctx.helmCommands(), ctx.propulsionInspector(),
                ctx.propulsion(), ctx.flightProbes());
    }

    /** Formats the existing read-only flight diagnostics for an authorized operator. */
    public static List<String> flight(ShipHandle handle, HelmInspector helmInspector, ShipStatePort shipState,
            HelmCommands helmCommands, PropulsionInspector propulsionInspector, PropulsionSystem propulsionSystem,
            DevFlightProbeSource flightProbes) {
        ShipKey ship = handle.ship();
        List<String> lines = new ArrayList<>();
        HelmInspector.ShipInspection helm = helmInspector.inspect(ship);
        lines.add("1 helm: status=" + helm.status() + " token=" + helm.tokenId()
                + " holder=" + helm.holderId() + " " + helm.stick()
                + " eStop=" + helm.emergencyStop()
                + " hover=" + helm.assists().hover()
                + " angularDamping=" + helm.assists().angularDamping()
                + " linearDamping=" + helm.assists().linearDamping()
                + " weightSupport=" + helm.assists().weightSupport());
        // Issue #283: the lever scales line 1's stick before line 2 sees it, and the autopilot is
        // what moves the stick when nobody is pressing a key.
        // The flight environment is never the pilot's to pick: it follows from her dimension.
        ShipResult<ShipFrame> where = shipState.frameOf(handle);
        lines.add("1a nav: lever=" + helm.throttlePermille() / 10.0 + "% " + helm.autopilot()
                + " power=" + helmCommands.distributionOf(ship)
                + " vertical=" + helmCommands.verticalOf(ship)
                + " env=" + (where.isAvailable()
                        ? dev.voidcraft.model.helm.FlightEnvironment.of(where.orElseThrow().dimension()) : "UNKNOWN")
                // ADR-0170 Amendment 1: the vertical rate Up and Down fly here, raised in clear air.
                + " climbLimit=" + helmInspector.verticalLimitOf(ship)
                        .map(limit -> String.format(java.util.Locale.ROOT, "%.1fm/s", limit)).orElse("unknown"));
        propulsionInspector.inspect(ship).ifPresentOrElse(propulsion -> {
            lines.add("2 demand: " + propulsion.requested() + " (tick " + propulsion.tick() + ")");
            lines.add("3 allocation: outcome=" + propulsion.outcome()
                    + " feasible=" + propulsion.feasibleCount()
                    + " excluded=" + propulsion.excludedCount()
                    + " saturated=" + propulsion.saturatedCount());
            lines.add("4 " + propulsion.achieved());
            // ADR-0072: what P10 folded into the frame on top of the actuators' achieved wrench. Line 5
            // is 4 + 4b on a healthy tick; a tow with no 4b is a ledger nobody refreshed this tick.
            lines.add("4b external: " + propulsionSystem.lastPublishedExternal(ship)
                    .map(external -> "tractor F=" + vector(external.forceNewtons().x(),
                                    external.forceNewtons().y(), external.forceNewtons().z())
                            + " T=" + vector(external.torqueNewtonMetres().x(),
                                    external.torqueNewtonMetres().y(), external.torqueNewtonMetres().z()))
                    .orElse("none"));
            lines.add("5 " + propulsion.published());
        }, () -> lines.add("2-5 propulsion: no solve has committed for this ship"));
        flightProbes.lastFlightProbe(handle).ifPresentOrElse(
                probe -> {
                    lines.add("6 physics consumed: engineShip=" + probe.engineId()
                            + " at=" + probe.appliedAtInModel()
                            + " frame=v" + probe.frameVersion()
                            + " applied=" + probe.applied()
                            + " F=" + vector(probe.wrench().forceNewtons().x(),
                                    probe.wrench().forceNewtons().y(),
                                    probe.wrench().forceNewtons().z())
                            + " T=" + vector(probe.wrench().torqueNewtonMetres().x(),
                                    probe.wrench().torqueNewtonMetres().y(),
                                    probe.wrench().torqueNewtonMetres().z())
                            + " physTick=" + probe.physTickIndex()
                            + " delta=" + String.format(Locale.ROOT, "%.5f", probe.physTickDeltaSeconds()) + "s");
                    // The velocity pair brackets the step BEFORE the frame on line 6: a wrench is
                    // handed to the backend and integrated afterwards, so the Δv here belongs to
                    // the wrench named on this line, not to the one above it. Saying so is the
                    // difference between a useful line and a false "the force did nothing".
                    lines.add("7 body: static=" + probe.bodyStatic() + " sleeping=" + probe.bodySleeping()
                            + " speed " + String.format(Locale.ROOT, "%.4f",
                                    probe.velocityAtPreviousCallback().length())
                            + " -> " + String.format(Locale.ROOT, "%.4f",
                                    probe.velocityAtThisCallback().length())
                            + " m/s (" + String.format(Locale.ROOT, "%+.4f",
                                    probe.speedChangeAcrossMeasuredStep())
                            + ") across the step that held F="
                            + vector(probe.wrenchDuringMeasuredStep().forceNewtons().x(),
                                    probe.wrenchDuringMeasuredStep().forceNewtons().y(),
                                    probe.wrenchDuringMeasuredStep().forceNewtons().z()));
                    if (probe.bodyStatic()) {
                        lines.add("   ! the backend has this body pinned static; it discards every"
                                + " applied force silently. Nothing Voidcraft publishes can move it.");
                    }
                },
                () -> lines.add("6-7 physics: this ship has no flight probe — either the physics"
                        + " thread has not served it yet, or this runtime has no probe source"));
        ShipResult<ShipKinematics> kinematics = shipState.kinematicsOf(handle);
        lines.add("8 kinematicsOf: " + (kinematics.isAvailable()
                ? String.format(Locale.ROOT, "%.4f m/s", kinematics.orElseThrow()
                        .linearVelocityMetresPerSecond().length())
                : kinematics.fault().orElseThrow().code()));
        if (kinematics.isAvailable()) {
            lines.add("9 " + pose(kinematics.orElseThrow()));
        }
        return lines;
    }

    /**
     * Where the body is and which way it points, in the world: what line 7's speeds and line 8's
     * kinematics do not say. A ship that "does not climb" and one that climbs while pitching over
     * look the same by speed alone; attitude and angular velocity tell them apart.
     */
    static String pose(ShipKinematics kinematics) {
        dev.voidcraft.model.space.ShipFrame frame = kinematics.frame();
        dev.voidcraft.model.space.WorldPoint at = frame.worldAnchor();
        dev.voidcraft.model.space.WorldVector bow = frame.toWorld(new dev.voidcraft.model.space.ModelVector(0, 0, 1));
        dev.voidcraft.model.space.WorldVector up = frame.toWorld(new dev.voidcraft.model.space.ModelVector(0, 1, 0));
        dev.voidcraft.model.space.WorldVector port =
                frame.toWorld(new dev.voidcraft.model.space.ModelVector(1, 0, 0));
        // Compass heading of the bow (0 = south, the +Z every blueprint's bow is built along; 90 =
        // west), its elevation, and how far her port side has risen: all three in degrees.
        double heading = Math.toDegrees(Math.atan2(-bow.x(), bow.z()));
        double pitch = Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, bow.y()))));
        double roll = Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, port.y()))));
        dev.voidcraft.model.space.WorldVector v = kinematics.linearVelocityMetresPerSecond();
        dev.voidcraft.model.space.WorldVector w = kinematics.angularVelocityRadiansPerSecond();
        dev.voidcraft.model.space.ModelVector wShip = frame.toModel(w);
        return String.format(Locale.ROOT, "pose: at (%.2f, %.2f, %.2f) heading %.1f pitch %+.2f roll %+.2f deg"
                + " (up.y %.4f) | v (%+.3f, %+.3f, %+.3f) m/s | omega ship (pitch %+.4f, yaw %+.4f, roll %+.4f)"
                + " rad/s | mass %.0f kg", at.x(), at.y(), at.z(), heading, pitch, roll, up.y(), v.x(), v.y(), v.z(),
                wShip.x(), wShip.y(), wShip.z(), kinematics.mass().massKg());
    }

    private static String cell(BlockCell at) {
        return "(" + at.x() + "," + at.y() + "," + at.z() + ")";
    }

    private static String vector(double x, double y, double z) {
        return String.format(Locale.ROOT, "(%.1f,%.1f,%.1f)", x, y, z);
    }

    static List<String> component(DevCommandContext ctx, ShipKey ship) {
        ComponentInspector.ShipInspection inspection = ctx.componentInspector().inspectShip(ship);
        List<String> lines = new ArrayList<>();
        lines.add("components: live=" + inspection.liveCount() + " shown=" + inspection.inspections().size()
                + " truncated=" + inspection.truncated()
                // A refused sample authors no component, so it is on no line below. Without this
                // a bank of blocks a rule would not author looks exactly like no blocks at all.
                + " refusedSamples=" + inspection.refusedSamples());
        for (ComponentInspector.ComponentInspection component : inspection.inspections()) {
            lines.add(componentLine(component));
        }
        return lines;
    }

    /** How many lines {@link #componentsOfType} prints before it says it was cut. */
    static final int COMPONENTS_OF_TYPE_LIMIT = 128;

    /**
     * Every live component of one type, uncapped by registration order: {@link #component} shows a
     * ship's first 64, and on Issue #31's rig a weapons pod placed afterwards never appears there.
     */
    static List<String> componentsOfType(DevCommandContext ctx, ShipKey ship, String typeId) {
        List<ComponentRecord> all = ctx.registry().recordsOf(ship);
        List<ComponentRecord> matching = all.stream()
                .filter(record -> record.typeId().toString().equals(typeId))
                .toList();
        List<String> shown = new ArrayList<>();
        for (ComponentRecord record : matching.subList(0, Math.min(matching.size(), COMPONENTS_OF_TYPE_LIMIT))) {
            ctx.componentInspector().inspect(record.key())
                    .ifPresent(inspection -> shown.add(componentLine(inspection)));
        }
        List<String> lines = new ArrayList<>();
        lines.add("components of " + typeId + ": live=" + matching.size() + " shown=" + shown.size()
                + " truncated=" + (matching.size() > COMPONENTS_OF_TYPE_LIMIT));
        lines.addAll(shown);
        if (matching.isEmpty() && !all.isEmpty()) {
            // A mistyped id and a ship with none of a type look the same otherwise.
            lines.add("types on this ship: " + all.stream()
                    .map(record -> record.typeId().toString())
                    .distinct()
                    .sorted()
                    .limit(COMPONENTS_OF_TYPE_LIMIT)
                    .collect(Collectors.joining(", ")));
        }
        return lines;
    }

    private static String componentLine(ComponentInspector.ComponentInspection component) {
        // Placement is on this line because of Issue #130. Until a thruster's ship-local
        // thrust axis came from the way its block was placed, every discovery rule authored
        // the same (0, 1, 0) and there was nothing to look at; now the axis is the first
        // thing to check when a hand-built ship accelerates toward the wrong heading, and
        // `from=` says which cell's block it was read off.
        // ` class=` only for a non-standard component (Issue #271): every line a smoke script
        // matches today is a standard one, and printing `class=STANDARD` on all of them would
        // have been noise that could only break a regex.
        return component.key() + " " + component.typeId()
                + (component.grade() == ComponentGrade.STANDARD ? "" : " class=" + component.grade())
                + " health=" + component.health()
                + " state=" + component.operatingState() + " rev=" + component.revision()
                + " at=" + cell(component.placement().cell())
                + " forward=" + vector(
                        component.placement().forward().x(),
                        component.placement().forward().y(),
                        component.placement().forward().z())
                + component.provenance()
                        .map(from -> " from=" + from.upstreamBlock() + "@" + cell(from.upstreamCell()))
                        .orElse("")
                // Both were already computed for every line and both were thrown away. The
                // topics are what a placed block promised to tell downstream, and the queued
                // count is whether anything downstream has been told yet.
                + " topics=" + component.dependencies()
                + " queued=" + component.queuedInvalidations().size()
                + " " + component.extensionSummary();
    }

    static List<String> power(DevCommandContext ctx, ShipKey ship) {
        return power(ctx.powerInspector(), ship);
    }

    /** Formats the existing read-only power topology view for an authorized operator. */
    public static List<String> power(PowerInspector powerInspector, ShipKey ship) {
        List<String> lines = new ArrayList<>();
        powerInspector.inspect(ship).ifPresentOrElse(inspection -> {
            lines.add("power: networks=" + inspection.networkCount() + " isolated=" + inspection.isolatedCount()
                    + " topologyVersion=" + inspection.topologyVersion()
                    + " ownershipValid=" + inspection.ownershipValid() + " dirty=" + inspection.dirty()
                    + " backlog=" + inspection.backlog());
            lines.addAll(inspection.networkLines());
            lines.addAll(inspection.isolationLines());
        }, () -> lines.add("power: no topology recorded for " + ship));
        return lines;
    }

    static List<String> reactor(DevCommandContext ctx, ShipKey ship) {
        List<String> lines = ctx.reactorInspector().inspect(ship);
        return lines.isEmpty() ? List.of("reactor: " + ship + " has never been stepped") : lines;
    }

    static List<String> shield(DevCommandContext ctx, ShipKey ship) {
        List<String> lines = new ArrayList<>();
        ctx.shieldInspector().inspect(ship).ifPresentOrElse(inspection -> {
            lines.add("shield: revision=" + inspection.revision() + " lastHit="
                    + inspection.lastHit().map(Object::toString).orElse("none"));
            lines.add("field: " + inspection.field());
            lines.addAll(inspection.regionSummaries());
        }, () -> lines.add("shield: no bank installed for " + ship));
        // What the last power step saw for each face: its nominal capacity from its operational emitters' classes,
        // and the watts it asked for and was served. The lines above are the bank; these are why it holds what it
        // holds, so a face that will not fill or will not grow with its emitters can be read off one screen.
        new ShieldPowerInspector(ctx.shieldPower()).inspect(ship).ifPresent(power -> power.regionSummaries()
                .forEach(summary -> lines.add("power " + summary)));
        return lines;
    }

    static List<String> propulsion(DevCommandContext ctx, ShipKey ship) {
        List<String> lines = new ArrayList<>();
        ctx.propulsionInspector().inspect(ship).ifPresentOrElse(inspection -> {
            lines.add("propulsion: outcome=" + inspection.outcome() + " requested=" + inspection.requested()
                    + " achieved=" + inspection.achieved() + " residual=" + inspection.residual()
                    + " feasible=" + inspection.feasibleCount() + " excluded=" + inspection.excludedCount()
                    + " saturated=" + inspection.saturatedCount()
                    + " " + inspection.published());
            lines.addAll(inspection.actuatorLines());
            lines.addAll(inspection.exclusionLines());
        }, () -> lines.add("propulsion: no actuators registered for " + ship));
        return lines;
    }

    static List<String> helm(DevCommandContext ctx, ShipKey ship) {
        HelmInspector.ShipInspection inspection = ctx.helmInspector().inspect(ship);
        List<String> lines = new java.util.ArrayList<>(List.of("helm: status=" + inspection.status() + " token="
                + inspection.tokenId() + " holder=" + inspection.holderId() + " eStop=" + inspection.emergencyStop()
                + " outcome=" + inspection.outcome() + " residual=" + inspection.residual()
                + " saturated=" + inspection.saturated(),
                "helm nav: lever=" + inspection.throttlePermille() / 10.0 + "% " + inspection.autopilot()));
        ctx.courseKeeper().flatMap(keeper -> keeper.describe(ship)).ifPresent(line -> lines.add("helm " + line));
        return lines;
    }

    /**
     * Every lock the crew of one ship are holding, and what each is on.
     *
     * <p>Reached through {@code PermissionedLockInspector} rather than through the registry
     * directly, because a lock row names the target's {@code ShipKey} and that is exactly the
     * disclosure the gate exists for. The developer command suite is already behind
     * {@code -Dvoidcraft.devCommands=true} plus permission level 4, so it supplies a fixed
     * {@code server-console} principal: {@code DevCommandGateway.inspect} carries no per-caller
     * identity to thread through, and inventing one here would be a signature change in a
     * different issue's surface. The consequence is stated rather than hidden — the inspector's
     * audit trail records that the console looked, not which operator was sitting at it.
     *
     * @param ctx the developer command context
     * @param ship the ship whose crew's locks are being inspected
     * @return one line per lock, plus a header
     */
    static List<String> lock(DevCommandContext ctx, ShipKey ship) {
        InspectionResponse<LockInspection> response =
                ctx.lockInspector().inspect(DEV_CONSOLE_PRINCIPAL, ship, ctx.tick());
        if (response.refusal().isPresent()) {
            return List.of("locks: refused=" + response.refusal().orElseThrow());
        }
        LockInspection inspection = response.value().orElseThrow();
        List<String> lines = new ArrayList<>();
        lines.add("locks: held=" + inspection.heldLocks() + " shown=" + inspection.locks().size()
                + " cap=" + inspection.cap() + " truncated=" + inspection.truncated());
        for (LockInspection.LockRow row : inspection.locks()) {
            lines.add("  seat=" + row.observer().value()
                    + " target=" + row.target().value()
                    + " contact=" + row.contact().value()
                    + " state=" + row.state()
                    + " cause=" + row.lastCause()
                    + " guiding=" + row.guiding()
                    + " quality=" + row.deliveredQualityPermille()
                    + " progress=" + row.progressPermille()
                    + " grace=" + row.graceTicksRemaining()
                    + " retain=" + row.retentionTicksRemaining()
                    + " jam=" + row.interferencePermille() + " (" + row.interferenceBand() + ")"
                    + " open=" + row.openTicks());
        }
        return lines;
    }

    /**
     * Every tractor emitter aboard one ship, its link if it holds one, and every beam holding it.
     *
     * <p>Through {@code PermissionedTractorInspector}, because a row names the ship a beam holds; the
     * suite supplies the same fixed {@code server-console} principal {@link #lock} does. Each emitter
     * line carries the reason its last engage was refused or its last link ended, which is the one
     * place a P7 refusal is visible from the console at all.
     *
     * @param ctx the developer command context
     * @param ship the ship
     * @return a header, one line per emitter and per link, and one per beam holding this ship
     */
    static List<String> tractor(DevCommandContext ctx, ShipKey ship) {
        var inspector = ctx.tractorInspector()
                .orElseThrow(() -> new DevCommandException("no tractor system is attached on this server"));
        var response = inspector.inspect(DEV_CONSOLE_PRINCIPAL, ship, ctx.tick());
        if (response.refusal().isPresent()) {
            return List.of("tractor: refused=" + response.refusal().orElseThrow());
        }
        var inspection = response.value().orElseThrow();
        List<String> lines = new ArrayList<>();
        lines.add("tractor: emitters=" + inspection.emitterCount() + " shown=" + inspection.emitters().size()
                + " cap=" + inspection.cap() + " truncated=" + inspection.truncated()
                + " heldBy=" + inspection.heldBy().size());
        for (var emitter : inspection.emitters()) {
            lines.add("  " + emitter.emitter() + " " + emitter.grade() + " at=" + cell(emitter.cell())
                    + " forward=" + vector(emitter.forward().x(), emitter.forward().y(), emitter.forward().z())
                    + " state=" + emitter.state() + " health=" + emitter.healthPermille()
                    + " strength=" + emitter.strengthPermille()
                    + String.format(Locale.ROOT, " heat=%.0f", emitter.heat()) + " alarm=" + emitter.alarm()
                    + " tripped=" + emitter.tripped()
                    + " pending=" + emitter.pendingMode().map(mode -> mode + "/" + emitter.pendingAim().orElseThrow())
                            .orElse("none")
                    + " demand=" + emitter.demandWatts() + "W served=" + emitter.servedWatts() + "W"
                    + (emitter.towLengthSetting() > 0.0
                            ? String.format(Locale.ROOT, " towLength=%.1fm", emitter.towLengthSetting())
                            : " towLength=unset")
                    + " lastFault=" + emitter.lastFault().map(Enum::name).orElse("none")
                    + (emitter.lastFault().isPresent() ? "@" + emitter.lastFaultTick() : ""));
            emitter.link().ifPresent(link -> lines.add("    link#" + link.id() + " target=" + link.target()
                    + " at=" + cell(link.attachmentCell()) + " mode=" + link.mode()
                    + String.format(Locale.ROOT, " hold=%.2fm beam=%.2fm strain=%.2f/%.0f cap=%.0fN",
                            link.holdLength(), link.beamLength(), link.strain(), link.strainLimit(), link.forceCap())
                    + " F=" + vector(link.force().x(), link.force().y(), link.force().z())
                    + " onSource=F" + vector(link.onSource().forceNewtons().x(), link.onSource().forceNewtons().y(),
                            link.onSource().forceNewtons().z())
                    + " onTarget=F" + vector(link.onTarget().forceNewtons().x(), link.onTarget().forceNewtons().y(),
                            link.onTarget().forceNewtons().z())
                    + " ticks=" + link.ticksSolved()
                    + " grace=" + link.grace().map(Enum::name).orElse("none")
                    + link.lengthSetting().map(to -> String.format(Locale.ROOT, " towTo=%.1fm", to)).orElse("")
                    + link.dock().map(DevInspections::dockLine).orElse("")));
        }
        for (var held : inspection.heldBy()) {
            lines.add("  held: mode=" + held.mode()
                    + String.format(Locale.ROOT, " strain=%.2f", held.strainFraction()));
        }
        return lines;
    }

    /** A DOCK link's progress (ADR-0081 D3): where it leads its craft, how far she has come, and whether in. */
    private static String dockLine(dev.voidcraft.domain.tractor.TractorViews.Dock dock) {
        return String.format(Locale.ROOT, " dock=\"%s\" dist=%.2fm attitude=%.1fdeg speed=%.2fm/s restAtDock=%s %s",
                dock.name(), dock.distanceMetres(), dock.attitudeErrorDegrees(), dock.relativeSpeedMetresPerSecond(),
                dock.restAtDock(), dock.docked() ? "DOCKED" : "approaching");
    }

    static List<String> station(DevCommandContext ctx, ShipKey ship) {
        StationInspector.ShipInspection inspection = ctx.stationInspector().inspect(ship, ctx.tick());
        List<String> lines = new ArrayList<>();
        lines.add("stations: bound=" + inspection.stations().size() + " seats=" + inspection.seats().size()
                + " openSeats=" + inspection.openSeats());
        for (StationInspector.StationLine station : inspection.stations()) {
            lines.add(station.toString());
        }
        for (StationInspector.SeatLine seat : inspection.seats()) {
            lines.add(seat.toString());
        }
        return lines;
    }
}
