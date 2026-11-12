package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.domain.hullfield.HullFieldSystem;
import dev.voidcraft.model.hullfield.HullFieldReport;
import dev.voidcraft.model.hullfield.StealthMode;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@code /voidcraftdev defense} and {@code inspect defense} (ADR-0148): one ship's hull polarization and stealth
 * field, set as her Defense Console sets them, with the developer suite's server-origin grant in place of a seat at the
 * console, and everything the hull field system knows about her on one screen.
 */
final class DevDefense {

    private DevDefense() {
    }

    static String run(DevCommandContext ctx, ShipHandle ship, String verb, String arguments) {
        HullFieldSystem fields = ctx.hullFields()
                .orElseThrow(() -> new DevCommandException("hull fields are not composed on this server"));
        String[] words = arguments.isBlank() ? new String[0] : arguments.trim().split("\\s+");
        if ("strike".equalsIgnoreCase(verb)) {
            return strike(ctx, fields, ship, words);
        }
        HullFieldSystem.Result<?> result = switch (verb.toLowerCase(Locale.ROOT)) {
            case "polarize" -> fields.setPolarization(ship, onOff(word(words, 0, verb)), ctx.tick());
            case "power" -> fields.setPowerLevel(ship, level(word(words, 0, verb)), ctx.tick());
            case "stealth" -> fields.setStealth(ship, mode(word(words, 0, verb)), ctx.tick());
            case "fields" -> {
                if (!"clear".equalsIgnoreCase(word(words, 0, verb))) {
                    throw new DevCommandException("expected 'fields clear'");
                }
                int cleared = fields.clearFields(ship.ship(), ctx.tick());
                yield new HullFieldSystem.Result<>(java.util.Optional.of(cleared), java.util.Optional.empty());
            }
            default -> throw new DevCommandException(
                    "expected polarize, power, stealth, fields or strike, got '" + verb + "'");
        };
        if (!result.applied()) {
            throw new DevCommandException("defense " + verb + " refused: " + result.fault().orElseThrow());
        }
        return String.format(Locale.ROOT, "defense %s %s applied to %s: %s", verb, arguments, ship.ship(),
                result.value().map(Object::toString).orElse(""));
    }

    /**
     * {@code strike <section> <energy> [n]}: one blast just outside the n-th of a section's outermost exterior cells,
     * through the damage engine as {@code damage inject} submits one, so a script can hit her plating without knowing
     * where her blocks are.
     */
    private static String strike(DevCommandContext ctx, HullFieldSystem fields, ShipHandle ship, String[] words) {
        ShieldRegion region;
        try {
            region = ShieldRegion.valueOf(word(words, 0, "strike").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            throw new DevCommandException("expected a section (forward, aft, port, starboard, dorsal, ventral), got '"
                    + words[0] + "'");
        }
        int energy = level(word(words, 1, "strike"));
        int pick = words.length > 2 ? level(words[2]) : 0;
        dev.voidcraft.domain.hullfield.ExteriorShell shell = fields.exteriorShell(ship.ship())
                .orElseThrow(() -> new DevCommandException("her hull has not been scanned yet; wait and retry"));
        dev.voidcraft.model.space.ModelVector out = region.outwardAxis();
        List<dev.voidcraft.model.space.BlockCell> cells = shell.cells().stream()
                .filter(cell -> shell.sectionOf(cell) == region).toList();
        if (cells.isEmpty()) {
            throw new DevCommandException("her " + region + " section has no exterior cells");
        }
        double outermost = cells.stream().mapToDouble(c -> c.x() * out.x() + c.y() * out.y() + c.z() * out.z())
                .max().orElseThrow();
        List<dev.voidcraft.model.space.BlockCell> face = new ArrayList<>(cells.stream()
                .filter(c -> c.x() * out.x() + c.y() * out.y() + c.z() * out.z() >= outermost - 1.0).toList());
        double cx = face.stream().mapToDouble(dev.voidcraft.model.space.BlockCell::x).average().orElse(0);
        double cy = face.stream().mapToDouble(dev.voidcraft.model.space.BlockCell::y).average().orElse(0);
        double cz = face.stream().mapToDouble(dev.voidcraft.model.space.BlockCell::z).average().orElse(0);
        face.sort(java.util.Comparator.comparingDouble((dev.voidcraft.model.space.BlockCell c) ->
                (c.x() - cx) * (c.x() - cx) + (c.y() - cy) * (c.y() - cy) + (c.z() - cz) * (c.z() - cz))
                .thenComparingInt(dev.voidcraft.model.space.BlockCell::x)
                .thenComparingInt(dev.voidcraft.model.space.BlockCell::y)
                .thenComparingInt(dev.voidcraft.model.space.BlockCell::z));
        dev.voidcraft.model.space.BlockCell cell = face.get(Math.floorMod(pick, face.size()));
        dev.voidcraft.model.space.ModelPoint local = new dev.voidcraft.model.space.ModelPoint(
                cell.x() + 0.5 + out.x() * 0.6, cell.y() + 0.5 + out.y() * 0.6, cell.z() + 0.5 + out.z() * 0.6);
        dev.voidcraft.model.fault.ShipResult<dev.voidcraft.model.space.ShipFrame> frame =
                ctx.shipState().frameOf(ship);
        if (!frame.isAvailable()) {
            throw new DevCommandException("no frame for " + ship.ship());
        }
        return "strike " + region + " cell " + cell + ": "
                + DevMutations.damageHit(ctx, ship, frame.orElseThrow().toWorld(local), energy);
    }

    static List<String> inspect(DevCommandContext ctx, ShipKey ship) {
        HullFieldSystem fields = ctx.hullFields()
                .orElseThrow(() -> new DevCommandException("hull fields are not composed on this server"));
        HullFieldReport report = fields.report(ship)
                .orElseThrow(() -> new DevCommandException(ship + " has no hull field state"));
        List<String> lines = new ArrayList<>();
        lines.add(String.format(Locale.ROOT, "defense %s: polarize=%s power=%d containment=always demand=%dW served=%dW"
                        + " shell=%d cells%s", ship, report.polarized() ? "on" : "off", report.powerLevel(),
                report.demandWatts(), report.servedWatts(), report.shellCells(),
                report.shellScanning() ? " (scanning)" : ""));
        for (ShieldRegion region : ShieldRegion.values()) {
            HullFieldReport.Section section = report.sections().get(region);
            if (section == null) {
                continue;
            }
            lines.add(String.format(Locale.ROOT, "  section %-9s %-9s charge=%d/%d regen=%.2f/t%s covered=%d/%d",
                    region, section.state(), section.charge(), section.capacity(), section.regenPerTick(),
                    section.paused() ? " PAUSED" : "", section.coveredCells(), section.exteriorCells()));
        }
        for (HullFieldReport.Emitter emitter : report.emitters()) {
            lines.add(String.format(Locale.ROOT, "  emitter %s %s %s heat=%d%s served=%d/%dW covers=%d fields=%d",
                    emitter.cell(), emitter.grade(), emitter.online() ? "ONLINE" : "OFFLINE", emitter.heat(),
                    emitter.tripped() ? " TRIPPED" : "", emitter.servedWatts(), emitter.demandWatts(),
                    emitter.coveredCells(), emitter.fields()));
        }
        for (HullFieldReport.Device device : report.devices()) {
            lines.add(String.format(Locale.ROOT, "  device %s %s %s heat=%d%s served=%d/%dW", device.cell(),
                    device.grade(), device.online() ? "ONLINE" : "OFFLINE", device.heat(),
                    device.tripped() ? " TRIPPED" : "", device.servedWatts(), device.demandWatts()));
        }
        for (HullFieldReport.Field field : report.fields()) {
            lines.add(String.format(Locale.ROOT, "  field %d %s cells=%d integrity=%d/%d emitter=%s%s%s", field.id(),
                    field.phase(), field.cells(), field.integrity(), field.maxIntegrity(), field.emitter(),
                    field.recoverInTicks() > 0 ? " recover-in=" + field.recoverInTicks() : "",
                    field.lastFault().isEmpty() ? "" : " last=" + field.lastFault()));
        }
        HullFieldReport.Stealth stealth = report.stealth();
        lines.add(String.format(Locale.ROOT, "  stealth mode=%s phase=%s progress=%d/1000 load=%d/1000"
                        + " stability=%d/1000 concealment=%d/1000 rating=%.0fN weapons=%s%s", stealth.mode(),
                stealth.phase(), stealth.progressPermille(), stealth.loadPermille(), stealth.stabilityPermille(),
                stealth.concealmentPermille(), stealth.ratingNewtons(), stealth.weaponsLocked() ? "LOCKED" : "free",
                stealth.lastFault().isEmpty() ? "" : " last=" + stealth.lastFault()));
        lines.add(String.format(Locale.ROOT, "  field blocks written=%d orphans removed=%d", fields.opsWritten(),
                fields.orphansRemoved()));
        ctx.hullFieldReplication().ifPresent(replication -> lines.addAll(replication.describe(ship)));
        for (String warning : report.warnings()) {
            lines.add("  warning: " + warning);
        }
        return lines;
    }

    private static String word(String[] words, int index, String verb) {
        if (index >= words.length) {
            throw new DevCommandException("defense " + verb + " needs more arguments");
        }
        return words[index];
    }

    private static boolean onOff(String word) {
        return switch (word.toLowerCase(Locale.ROOT)) {
            case "on" -> true;
            case "off" -> false;
            default -> throw new DevCommandException("expected on or off, got '" + word + "'");
        };
    }

    private static int level(String word) {
        try {
            return Integer.parseInt(word);
        } catch (NumberFormatException malformed) {
            throw new DevCommandException("expected a whole number, got '" + word + "'");
        }
    }

    private static StealthMode mode(String word) {
        try {
            return StealthMode.valueOf(word.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            throw new DevCommandException("expected off, camouflage or cloak, got '" + word + "'");
        }
    }
}
