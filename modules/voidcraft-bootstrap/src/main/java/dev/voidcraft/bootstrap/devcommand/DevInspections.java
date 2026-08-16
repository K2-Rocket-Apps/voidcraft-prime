package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.diagnostics.component.ComponentInspector;
import dev.voidcraft.diagnostics.helm.HelmInspector;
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
                    + " saturated=" + inspection.saturatedCount());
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
