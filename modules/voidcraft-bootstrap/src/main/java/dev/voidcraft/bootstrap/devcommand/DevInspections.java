package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.diagnostics.atmosphere.CompartmentInspector;
import dev.voidcraft.diagnostics.component.ComponentInspector;
import dev.voidcraft.diagnostics.helm.HelmInspector;
import dev.voidcraft.diagnostics.hazard.HazardInspector;
import dev.voidcraft.diagnostics.power.PowerInspector;
import dev.voidcraft.diagnostics.power.ReactorInspector;
import dev.voidcraft.diagnostics.propulsion.PropulsionInspector;
import dev.voidcraft.diagnostics.shield.ShieldInspector;
import dev.voidcraft.diagnostics.station.StationInspector;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.ShipFrame;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Formats every read-only diagnostics inspector already built in {@code voidcraft-diagnostics}
 * into chat-sized lines.
 *
 * <p>This class computes nothing: every line either comes from an inspector's own bounded,
 * server-side developer surface, or names a fault code an authoritative port itself returned.
 * There is no separate "dev view" of ship state that could disagree with what the inspectors and
 * ports report — that would be worse than no view at all.
 */
final class DevInspections {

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
        ShipKey ship = handle.ship();
        List<String> lines = new ArrayList<>();
        HelmInspector.ShipInspection helm = ctx.helmInspector().inspect(ship);
        lines.add("1 helm: status=" + helm.status() + " token=" + helm.tokenId()
                + " holder=" + helm.holderId() + " " + helm.stick()
                + " eStop=" + helm.emergencyStop());
        ctx.propulsionInspector().inspect(ship).ifPresentOrElse(propulsion -> {
            lines.add("2 demand: " + propulsion.requested() + " (tick " + propulsion.tick() + ")");
            lines.add("3 allocation: outcome=" + propulsion.outcome()
                    + " feasible=" + propulsion.feasibleCount()
                    + " excluded=" + propulsion.excludedCount()
                    + " saturated=" + propulsion.saturatedCount());
            lines.add("4 " + propulsion.achieved());
            lines.add("5 " + propulsion.published());
        }, () -> lines.add("2-5 propulsion: no solve has committed for this ship"));
        ctx.flightProbes().lastFlightProbe(handle).ifPresentOrElse(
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
        ShipResult<ShipKinematics> kinematics = ctx.shipState().kinematicsOf(handle);
        lines.add("8 kinematicsOf: " + (kinematics.isAvailable()
                ? String.format(Locale.ROOT, "%.4f m/s", kinematics.orElseThrow()
                        .linearVelocityMetresPerSecond().length())
                : kinematics.fault().orElseThrow().code()));
        return lines;
    }

    private static String vector(double x, double y, double z) {
        return String.format(Locale.ROOT, "(%.1f,%.1f,%.1f)", x, y, z);
    }

    static List<String> component(DevCommandContext ctx, ShipKey ship) {
        ComponentInspector.ShipInspection inspection = ctx.componentInspector().inspectShip(ship);
        List<String> lines = new ArrayList<>();
        lines.add("components: live=" + inspection.liveCount() + " shown=" + inspection.inspections().size()
                + " truncated=" + inspection.truncated());
        for (ComponentInspector.ComponentInspection component : inspection.inspections()) {
            lines.add(component.key() + " " + component.typeId() + " health=" + component.health()
                    + " state=" + component.operatingState() + " rev=" + component.revision()
                    + " " + component.extensionSummary());
        }
        return lines;
    }

    static List<String> power(DevCommandContext ctx, ShipKey ship) {
        List<String> lines = new ArrayList<>();
        ctx.powerInspector().inspect(ship).ifPresentOrElse(inspection -> {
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
            lines.addAll(inspection.regionSummaries());
        }, () -> lines.add("shield: no bank installed for " + ship));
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
        return List.of("helm: status=" + inspection.status() + " token=" + inspection.tokenId()
                + " holder=" + inspection.holderId() + " eStop=" + inspection.emergencyStop()
                + " outcome=" + inspection.outcome() + " residual=" + inspection.residual()
                + " saturated=" + inspection.saturated());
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
