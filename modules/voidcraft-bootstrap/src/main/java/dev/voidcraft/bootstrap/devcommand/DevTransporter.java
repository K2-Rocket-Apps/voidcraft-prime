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
        if ("involuntary".equalsIgnoreCase(verb) || "release".equalsIgnoreCase(verb)
                || "authorize".equalsIgnoreCase(verb)) {
            return involuntary(ctx, ship, verb.toLowerCase(Locale.ROOT), arguments);
        }
        if ("scan".equalsIgnoreCase(verb) || "pattern".equalsIgnoreCase(verb)) {
            return sensing(ctx, ship, verb.toLowerCase(Locale.ROOT), arguments);
        }
        if ("window".equalsIgnoreCase(verb)) {
            return window(ctx, ship, arguments);
        }
        if ("stats".equalsIgnoreCase(verb)) {
            // Plan section 20.1: the transporter's own share of every server tick, all ships together, over the last
            // minute; 'stats reset' starts a measurement window clean. The ship argument names none in particular.
            dev.voidcraft.bootstrap.transporter.TransporterTickTimer timer = ctx.transporterTickTimer()
                    .orElseThrow(() -> new DevCommandException("the transporter tick timer is not composed"));
            if ("reset".equalsIgnoreCase(arguments.trim())) {
                timer.reset();
                return "transporter tick: measurement reset";
            }
            return timer.line();
        }
        if ("inhibitor".equalsIgnoreCase(verb)) {
            return inhibitor(ctx, ship, arguments);
        }
        if ("lock".equalsIgnoreCase(verb) || "energize".equalsIgnoreCase(verb) || "abort".equalsIgnoreCase(verb)) {
            return sequence(ctx, ship, verb.toLowerCase(Locale.ROOT));
        }
        if (!"refit".equalsIgnoreCase(verb)) {
            throw new DevCommandException("expected 'refit', 'lock', 'energize', 'abort', 'window', 'scan', 'pattern',"
                    + " 'authorize', 'involuntary', 'release', 'inhibitor' or 'stats', got '" + verb + "'");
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

    /**
     * {@code transporter <ship> scan <ship|none>} and {@code transporter <ship> pattern <label|none>} (ADR-0155): the
     * first installation's scan and pattern lock, as the console's SCAN and PATTERN keys set them, with the suite's
     * server grant in place of a seat. What a scan sees is decided exactly as live: a ship the sensors do not hold deep
     * is refused.
     */
    private static String sensing(DevCommandContext ctx, dev.voidcraft.model.ship.ShipHandle ship, String verb,
            String arguments) {
        dev.voidcraft.domain.transporter.PersonnelSensing sensing = ctx.personnelSensing()
                .orElseThrow(() -> new DevCommandException("personnel sensing is not composed on this server"));
        dev.voidcraft.domain.transporter.TransportOperations operations = ctx.transporters()
                .orElseThrow(() -> new DevCommandException("transporters are not composed on this server"));
        List<TransporterSystem.InstallationView> views = new java.util.ArrayList<>(operations.installations()
                .installationsOf(ship.ship()));
        if (views.isEmpty()) {
            throw new DevCommandException(ship.ship() + " has no transporter installation");
        }
        views.sort(java.util.Comparator.comparingLong(view -> view.installation().core().key().value()));
        dev.voidcraft.model.component.ComponentKey core = views.get(0).installation().core().key();
        String word = arguments.trim();
        boolean none = word.isEmpty() || "none".equalsIgnoreCase(word);
        long value;
        try {
            value = none ? 0L : Long.parseLong(word);
        } catch (NumberFormatException malformed) {
            throw new DevCommandException("expected '" + verb + " <number|none>', got '" + arguments + "'");
        }
        java.util.Optional<dev.voidcraft.model.transporter.TransportFaultCode> refused = "scan".equals(verb)
                ? sensing.scan(ship, core, none ? java.util.Optional.empty()
                        : java.util.Optional.of(new ShipKey(value)), ctx.tick().tick())
                : sensing.patternLock(ship, core, (int) Math.min(Integer.MAX_VALUE, value), ctx.tick().tick());
        if (refused.isPresent()) {
            throw new DevCommandException(verb + " refused: " + refused.orElseThrow());
        }
        return verb + ": core " + core.value() + (none ? " released" : " set to " + value);
    }

    /**
     * {@code transporter <ship> authorize [off]}, {@code involuntary <brig|space>} and {@code release} (ADR-0156 D5):
     * the Captain's authorization, an involuntary transport from her first installation and the brig's release, as
     * the Captain's and the Transporter console's keys send them, with the suite's server grant in place of a seat.
     * The server's rules still decide: with {@code involuntary} off the transport is refused as it is live.
     */
    private static String involuntary(DevCommandContext ctx, dev.voidcraft.model.ship.ShipHandle ship, String verb,
            String arguments) {
        dev.voidcraft.domain.transporter.TransportOperations operations = ctx.transporters()
                .orElseThrow(() -> new DevCommandException("transporters are not composed on this server"));
        if ("authorize".equals(verb)) {
            dev.voidcraft.domain.transporter.CaptainAuthorizations grants = ctx.captainAuthorizations()
                    .orElseThrow(() -> new DevCommandException("involuntary transport is not composed"));
            boolean grant = !"off".equalsIgnoreCase(arguments.trim());
            grants.authorize(ship.ship(), grant, ctx.tick().tick());
            return grant ? "authorize: " + ship.ship() + " may make involuntary transports for 60 s"
                    : "authorize: withdrawn on " + ship.ship();
        }
        List<TransporterSystem.InstallationView> views = new java.util.ArrayList<>(operations.installations()
                .installationsOf(ship.ship()));
        if (views.isEmpty()) {
            throw new DevCommandException(ship.ship() + " has no transporter installation");
        }
        views.sort(java.util.Comparator.comparingLong(view -> view.installation().core().key().value()));
        TransporterSystem.InstallationView first = views.get(0);
        if ("release".equals(verb)) {
            int released = ctx.brigFields().orElseThrow(() -> new DevCommandException(
                    "involuntary transport is not composed")).release(ship, first.installation());
            return "release: " + released + " prisoner(s) let go on " + ship.ship();
        }
        String where = arguments.trim().toLowerCase(Locale.ROOT);
        if (!where.equals("brig") && !where.equals("space")) {
            throw new DevCommandException("expected 'involuntary <brig|space>', got '" + arguments + "'");
        }
        java.util.Optional<dev.voidcraft.model.transporter.TransportFaultCode> refused = operations.involuntary(ship,
                first.installation().core().key(), where.equals("brig"), ctx.tick().tick());
        if (refused.isPresent()) {
            throw new DevCommandException("involuntary refused: " + refused.orElseThrow());
        }
        return "involuntary: core " + first.installation().core().key().value() + " charging to beam its pattern lock"
                + " to the " + where;
    }

    /**
     * {@code transporter <ship> lock|energize|abort} (plan section 13.5): her first installation's LOCK, ENERGIZE and
     * ABORT, as the Transporter console's keys send them, with the suite's server grant in place of a seat. Its source,
     * destination ship and pad are whatever the console last chose; the transport is decided exactly as it is live.
     */
    private static String sequence(DevCommandContext ctx, dev.voidcraft.model.ship.ShipHandle ship, String verb) {
        dev.voidcraft.domain.transporter.TransportOperations operations = ctx.transporters()
                .orElseThrow(() -> new DevCommandException("transporters are not composed on this server"));
        List<TransporterSystem.InstallationView> views = new java.util.ArrayList<>(operations.installations()
                .installationsOf(ship.ship()));
        if (views.isEmpty()) {
            throw new DevCommandException(ship.ship() + " has no transporter installation");
        }
        views.sort(java.util.Comparator.comparingLong(view -> view.installation().core().key().value()));
        dev.voidcraft.model.component.ComponentKey core = views.get(0).installation().core().key();
        long tick = ctx.tick().tick();
        java.util.Optional<dev.voidcraft.model.transporter.TransportFaultCode> refused = switch (verb) {
            case "lock" -> operations.lock(ship, core);
            case "energize" -> operations.energize(ship, core, 0, java.util.Optional.empty(), tick);
            default -> operations.abort(ship, core, tick);
        };
        if (refused.isPresent()) {
            throw new DevCommandException(verb + " refused: " + refused.orElseThrow());
        }
        return verb + ": core " + core.value() + " on " + ship.ship();
    }

    /**
     * {@code transporter <ship> inhibitor <n> <off|hostile_only|lockdown>} (plan section 5.8): sets the ship's n-th
     * inhibitor (1-based, key order) as the Transporter, Defense and Damage Control consoles' keys do; written at this
     * tick's P8 commit.
     */
    private static String inhibitor(DevCommandContext ctx, dev.voidcraft.model.ship.ShipHandle ship, String arguments) {
        dev.voidcraft.domain.transporter.TransportOperations operations = ctx.transporters()
                .orElseThrow(() -> new DevCommandException("transporters are not composed on this server"));
        String[] words = arguments.isBlank() ? new String[0] : arguments.trim().split("\\s+");
        if (words.length != 2) {
            throw new DevCommandException("expected 'inhibitor <n> <off|hostile_only|lockdown>'");
        }
        List<dev.voidcraft.model.component.ComponentRecord> inhibitors =
                operations.installations().inhibitorsOf(ship.ship());
        int row;
        dev.voidcraft.model.transporter.InhibitorMode mode;
        try {
            row = Integer.parseInt(words[0]) - 1;
            mode = dev.voidcraft.model.transporter.InhibitorMode.valueOf(words[1].toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException malformed) {
            throw new DevCommandException("expected 'inhibitor <n> <off|hostile_only|lockdown>'");
        }
        if (row < 0 || row >= inhibitors.size()) {
            throw new DevCommandException(ship.ship() + " has " + inhibitors.size() + " inhibitor(s)");
        }
        dev.voidcraft.model.component.ComponentKey key = inhibitors.get(row).key();
        java.util.Optional<dev.voidcraft.model.transporter.TransportFaultCode> refused =
                operations.installations().inhibitors().request(ship.ship(), key, mode);
        if (refused.isPresent()) {
            throw new DevCommandException("inhibitor refused: " + refused.orElseThrow());
        }
        return "inhibitor: " + key + " set to " + mode + " at this tick's commit";
    }

    static List<String> inspect(DevCommandContext ctx, ShipKey ship) {
        dev.voidcraft.domain.transporter.TransportOperations operations = ctx.transporters()
                .orElseThrow(() -> new DevCommandException("transporters are not composed on this server"));
        List<String> lines = lines(ship, operations.installations().installationsOf(ship));
        dev.voidcraft.domain.transporter.InhibitorFields fields = operations.installations().inhibitors();
        int index = 1;
        for (dev.voidcraft.model.component.ComponentRecord inhibitor : operations.installations().inhibitorsOf(ship)) {
            // Plan section 5.8: each inhibitor's class, mode, whether it works and the rooms it protects.
            lines.add("inhibitor " + index++ + " " + inhibitor.key() + " " + inhibitor.grade() + " at "
                    + inhibitor.placement().cell() + " mode=" + dev.voidcraft.domain.transporter.InhibitorFields
                    .modeOf(inhibitor) + " working=" + fields.working(ship, inhibitor) + " rooms="
                    + fields.roomsOf(ship, inhibitor.key()));
        }
        for (dev.voidcraft.model.component.ComponentRecord table : operations.installations().projectorsOf(ship)) {
            // Plan section 5.7: each projector table, its class, state and whether it draws (served while bound).
            lines.add("projector " + table.key() + " " + table.grade() + " at " + table.placement().cell() + " "
                    + table.operatingState() + " drawing=" + operations.installations().projectorServed(ship,
                            table.key()));
        }
        // Plan section 13.5: an operation names its target, so it is read through the permissioned, rate-limited and
        // audited inspector, under the suite's fixed principal (DevInspections#lock has the same note).
        dev.voidcraft.diagnostics.transporter.PermissionedTransporterInspector inspector = ctx.transporterInspector()
                .orElseThrow(() -> new DevCommandException("the transporter inspector is not composed on this server"));
        var response = inspector.inspect("server-console", ship, ctx.tick());
        if (response.refusal().isPresent()) {
            lines.add("operations: refused=" + response.refusal().orElseThrow());
            return lines;
        }
        var inspection = response.value().orElseThrow();
        lines.add("operations: " + inspection.count() + " shown=" + inspection.operations().size() + " cap="
                + inspection.cap() + " truncated=" + inspection.truncated());
        for (dev.voidcraft.domain.transporter.TransportOperations.OperationView view : inspection.operations()) {
            lines.add(operationLine(view) + " destinationHeld=" + operations.destinationHeld(ship, view.core()));
            ctx.personnelSensing().ifPresent(sensing -> lines.addAll(sensingLines(sensing, ship, view.core(),
                    ctx.tick().tick())));
        }
        return lines;
    }

    /**
     * @param sensing the personnel sensing
     * @param ship the installation's ship
     * @param core its core
     * @param tick the server tick
     * @return its scan, each track and its pattern lock, for a developer at level 4: names and cells included
     */
    static List<String> sensingLines(dev.voidcraft.domain.transporter.PersonnelSensing sensing, ShipKey ship,
            dev.voidcraft.model.component.ComponentKey core, long tick) {
        List<String> lines = new java.util.ArrayList<>();
        sensing.scanOf(ship, core).ifPresent(scan -> {
            lines.add(String.format(Locale.ROOT, "    scan %s held=%dt tracking=%s jammed=%s shielded=%s",
                    scan.target(), tick - scan.since(), scan.tracking(), scan.jammed(), scan.shielded()));
            for (dev.voidcraft.domain.transporter.PersonnelSensing.Track track : sensing.tracksOf(ship, core)) {
                lines.add(String.format(Locale.ROOT, "      life sign %d %s at %s age=%dt%s%s", track.label(),
                        track.name().orElse("(unnamed)"), track.cell(), tick - track.measuredTick(),
                        track.lost() ? " LOST" : "", track.scrambler() ? " SCRAMBLER" : ""));
            }
            sensing.patternOf(ship, core).ifPresent(person -> lines.add(String.format(Locale.ROOT,
                    "      pattern lock held=%dt quality=%.2f fault=%s", sensing.patternHeldTicks(ship, core, tick),
                    sensing.patternQuality(ship, core, tick),
                    sensing.patternFault(ship, core, tick).map(Enum::name).orElse("none"))));
        });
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
