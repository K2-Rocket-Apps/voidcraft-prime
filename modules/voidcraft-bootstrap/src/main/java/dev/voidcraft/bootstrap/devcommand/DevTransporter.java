package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.domain.transporter.TransporterInstallations;
import dev.voidcraft.domain.transporter.TransporterSystem;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code /voidcraftdev inspect transporter} (ADR-0152): one ship's transporter installations as the server holds them:
 * each core's class, state, demand against what the last solve served, heat and its alarm, and every pad, emitter and
 * buffer it binds, with each part's operating state and the emitter over each pad.
 */
final class DevTransporter {

    private DevTransporter() {
    }

    static List<String> inspect(DevCommandContext ctx, ShipKey ship) {
        dev.voidcraft.domain.transporter.TransportOperations operations = ctx.transporters()
                .orElseThrow(() -> new DevCommandException("transporters are not composed on this server"));
        List<String> lines = lines(ship, operations.installations().installationsOf(ship));
        for (dev.voidcraft.domain.transporter.TransportOperations.OperationView view
                : operations.viewsOf(ship)) {
            lines.add(operationLine(view));
        }
        return lines;
    }

    /**
     * @param view one installation's operation
     * @return its line: stage, pads, lock, capacitor, passengers, cooldown and last fault
     */
    static String operationLine(dev.voidcraft.domain.transporter.TransportOperations.OperationView view) {
        return String.format(Locale.ROOT,
                "  operation core %s: %s%s from=%s to=%s lock=%.2f %s capacitor=%d/%d passengers=%d cooldown=%dt"
                        + " fault=%s transports=%d%s",
                view.core().value(), view.stage().map(Enum::name).orElse("NONE"), view.standby() ? " STANDBY" : "",
                view.sourcePad().map(key -> String.valueOf(key.value())).orElse("-"),
                view.destinationPad().map(key -> String.valueOf(key.value())).orElse("-"), view.lockQuality(),
                view.band(), view.capacitor(), view.requiredEnergy(), view.passengers().size(), view.cooldownTicks(),
                view.lastFault().map(Enum::name).orElse("none"), view.transports(),
                view.operation().map(id -> " op=" + id.id()).orElse(""));
    }

    /**
     * @param ship the ship
     * @param views her installations
     * @return the inspection's lines, one header and then each installation and its parts
     */
    static List<String> lines(ShipKey ship, List<TransporterSystem.InstallationView> views) {
        List<String> lines = new ArrayList<>();
        lines.add(String.format(Locale.ROOT, "transporter %s: %d installation%s", ship, views.size(),
                views.size() == 1 ? "" : "s"));
        for (TransporterSystem.InstallationView view : views) {
            TransporterInstallations.Installation installation = view.installation();
            ComponentRecord core = installation.core();
            lines.add(String.format(Locale.ROOT,
                    "  core %s %s at %s %s %s demand=%dW served=%.1fW heat=%d/%d %s%s pads=%d/%d range=%.0fm",
                    core.key().value(), core.grade(), core.placement().cell(), core.operatingState(), view.state(),
                    view.coreDemand(), view.coreServed(), view.heat(), installation.tuning().heatCapacity(),
                    view.alarm(), view.tripped() ? " TRIPPED" : "", installation.padsInService().size(),
                    installation.tuning().pads(), installation.tuning().rangeMetres()));
            Map<ComponentKey, ComponentKey> over = installation.emitterOver();
            for (ComponentRecord pad : installation.pads()) {
                ComponentKey emitter = over.get(pad.key());
                lines.add(String.format(Locale.ROOT, "    pad %s at %s %s emitter=%s", pad.key().value(),
                        pad.placement().cell(), pad.operatingState(),
                        emitter == null ? "none" : String.valueOf(emitter.value())));
            }
            for (ComponentRecord emitter : installation.emitters()) {
                lines.add(String.format(Locale.ROOT, "    emitter %s at %s %s", emitter.key().value(),
                        emitter.placement().cell(), emitter.operatingState()));
            }
            for (ComponentRecord buffer : installation.buffers()) {
                lines.add(String.format(Locale.ROOT, "    buffer %s %s at %s %s %s", buffer.key().value(),
                        buffer.grade(), buffer.placement().cell(), buffer.operatingState(),
                        view.servedBuffers().contains(buffer.key()) ? "served" : "unserved"));
            }
        }
        return lines;
    }
}
