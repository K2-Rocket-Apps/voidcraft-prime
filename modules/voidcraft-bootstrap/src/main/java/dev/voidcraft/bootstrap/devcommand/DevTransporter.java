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

    /** The plan id a refit commits under: one fixed id, far from any build's. */
    private static final long REFIT_PLAN_ID = Long.MAX_VALUE - 152L;

    /**
     * {@code transporter <ship> refit <endeavour|strake|bastion> <ox> <oy> <oz>} (ADR-0157, plan section 18.5).
     *
     * @param ctx the suite's systems
     * @param ship the ship
     * @param verb {@code refit}
     * @param arguments the class and the blueprint origin's ship-local cell
     * @return what was placed
     */
    static String run(DevCommandContext ctx, dev.voidcraft.model.ship.ShipHandle ship, String verb, String arguments) {
        if ("window".equalsIgnoreCase(verb)) {
            return window(ctx, ship, arguments);
        }
        if (!"refit".equalsIgnoreCase(verb)) {
            throw new DevCommandException("expected 'refit' or 'window', got '" + verb + "'");
        }
        String[] words = arguments.isBlank() ? new String[0] : arguments.trim().split("\\s+");
        if (words.length != 4) {
            throw new DevCommandException("expected 'refit <endeavour|strake|bastion> <ox> <oy> <oz>'");
        }
        dev.voidcraft.bootstrap.scenario.Blueprint blueprint;
        dev.voidcraft.model.space.BlockCell origin;
        try {
            blueprint = dev.voidcraft.bootstrap.scenario.TransporterRefit.blueprintOf(words[0]);
            origin = new dev.voidcraft.model.space.BlockCell(Integer.parseInt(words[1]), Integer.parseInt(words[2]),
                    Integer.parseInt(words[3]));
        } catch (IllegalArgumentException malformed) {
            throw new DevCommandException(malformed.getMessage());
        }
        dev.voidcraft.domain.ship.ShipBlockPort blocks = ctx.shipBlocks();
        dev.voidcraft.bootstrap.scenario.TransporterRefit.Plan plan = dev.voidcraft.bootstrap.scenario.TransporterRefit
                .plan(blueprint, origin, cell -> {
                    var sample = blocks.sample(ship, cell);
                    if (!sample.isAvailable()) {
                        throw new DevCommandException("her cell " + cell + " cannot be read; is she loaded?");
                    }
                    var type = sample.orElseThrow().type();
                    return type.equals(dev.voidcraft.model.block.BlockTypeId.AIR) ? java.util.Optional.empty()
                            : java.util.Optional.of(type);
                });
        if (!plan.allowed()) {
            throw new DevCommandException("refit refused, " + plan.conflicts().size() + " cell(s) hold something else: "
                    + String.join("; ", plan.conflicts().subList(0, Math.min(8, plan.conflicts().size()))));
        }
        if (plan.mutations().isEmpty()) {
            return "refit: " + ship.ship() + " already carries the " + words[0] + " transporter (" + plan.unchanged()
                    + " cells as the blueprint names them)";
        }
        var committed = blocks.commit(new dev.voidcraft.model.block.BlockMutationPlan(ship,
                new dev.voidcraft.model.block.PlanId(REFIT_PLAN_ID), plan.mutations()));
        if (!committed.isAvailable()) {
            throw new DevCommandException("refit refused, " + committed.fault().orElseThrow().code());
        }
        return "refit: placed " + plan.mutations().size() + " blocks of the " + words[0] + " transporter on "
                + ship.ship() + " (" + plan.unchanged() + " already in place)";
    }

    /**
     * {@code transporter <ship> window <region> <ticks>} (ADR-0156): stands one shield region down for a transport, as
     * Tactical's {@code shield.open_transport_window} does, with the suite's server grant in place of a seat.
     */
    private static String window(DevCommandContext ctx, dev.voidcraft.model.ship.ShipHandle ship, String arguments) {
        dev.voidcraft.domain.transporter.TransportWindows windows = ctx.transportWindows()
                .orElseThrow(() -> new DevCommandException("transport windows are not composed on this server"));
        String[] words = arguments.isBlank() ? new String[0] : arguments.trim().split("\\s+");
        if (words.length != 2) {
            throw new DevCommandException("expected 'window <forward|aft|port|starboard|dorsal|ventral> <1-200>'");
        }
        dev.voidcraft.model.shield.ShieldRegion region;
        int ticks;
        try {
            region = dev.voidcraft.model.shield.ShieldRegion.valueOf(words[0].toUpperCase(Locale.ROOT));
            ticks = Integer.parseInt(words[1]);
        } catch (IllegalArgumentException malformed) {
            throw new DevCommandException("expected 'window <region> <1-200>', got '" + arguments + "'");
        }
        if (ticks < 1 || ticks > 200) {
            throw new DevCommandException("a window lasts 1 to 200 ticks, got " + ticks);
        }
        var result = windows.open(ship, region, ticks, ctx.tick().tick());
        if (!result.isAvailable()) {
            throw new DevCommandException("window refused: " + result.fault().orElseThrow());
        }
        return "transport window: " + ship.ship() + " " + region + " down for " + ticks + " ticks";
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
                "  operation core %s: %s%s from=%s to=%s%s distance=%.0fm lock=%.2f %s capacitor=%d/%d passengers=%d"
                        + " cooldown=%dt fault=%s transports=%d%s",
                view.core().value(), view.stage().map(Enum::name).orElse("NONE"), view.standby() ? " STANDBY" : "",
                view.sourcePad().map(key -> String.valueOf(key.value())).orElse("-"),
                view.destinationPad().map(key -> String.valueOf(key.value())).orElse("-"),
                view.destinationShip().map(other -> " on " + other).orElse(""), view.distance(), view.lockQuality(),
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
