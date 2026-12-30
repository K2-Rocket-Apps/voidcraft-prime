package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.contract.warp.WarpScanProjection;
import dev.voidcraft.domain.sensor.WarpScannerTypes;
import dev.voidcraft.domain.warp.WarpFacts;
import dev.voidcraft.domain.warp.WarpJournal;
import dev.voidcraft.domain.warp.WarpRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * {@code /voidcraftdev warp <ship> inspect} (Issue #43, ADR-0171 D9): one ship's drive on one screen, in the order a
 * warp travels it: the record, the drive's numbers, the journal, the crew's progress line and every guard. Read only.
 */
public final class WarpInspection {

    private WarpInspection() {
    }

    /**
     * @param runtime the warp runtime
     * @param ship a ship
     * @return the lines
     */
    public static List<String> lines(WarpRuntime runtime, ShipKey ship) {
        List<String> lines = new ArrayList<>();
        WarpRecord r = runtime.recordOf(ship);
        WarpJournal j = runtime.journalOf(ship);
        lines.add(String.format(Locale.ROOT, "warp %s: %s since clock %d (now %d), request %d, refusal %s, drop %s",
                ship, r.state(), r.sinceTick(), runtime.clock(), r.request(), r.refusal(), r.dropCause()));
        lines.add("leg: " + r.leg().map(l -> String.format(Locale.ROOT, "%s -> %s on %s, %.3f ly from %d permille,"
                + " route digest %d", l.fromName(), l.toName(), l.lane(), l.distanceMetres() / 9.4607304725808e15,
                l.startPermille(), l.routeDigest())).orElse("none"));
        lines.add(String.format(Locale.ROOT, "field: charge %d, served %d, spent %d watt-ticks; coil heat %.1f%%;"
                        + " confirmed %s; low-power ticks %d", r.chargeWattTicks(), r.servedWattTicks(),
                r.spentWattTicks(), r.heatMicro() / 10_000.0, r.confirmed(), r.lowPowerTicks()));
        lines.add(String.format(Locale.ROOT, "transit: from clock %d for %d ticks, reached %d permille",
                r.transitStartTick(), r.transitTicks(), r.reachedPermille()));
        lines.add("interrupted: " + r.interrupted().map(l -> l.fromName() + " -> " + l.toName() + " at "
                + l.startPermille() + " permille").orElse("none"));
        lines.add(String.format(Locale.ROOT, "journal: %s, slot %d, target %s, move generation %d", j.stage(),
                j.slot(), j.target().map(Object::toString).orElse("none"), j.moveGeneration()));
        Optional<WarpFacts> facts = runtime.lastFacts(ship);
        facts.ifPresent(f -> lines.add(String.format(Locale.ROOT, "drive: %d coils (%d damaged), charge %d W,"
                        + " sustain %d W, served %d W, field %d watt-ticks, transit %d ticks; core producing=%s"
                        + " overheated=%s coolingFailed=%s; speed %.1f m/s; space=%s well=%s; route %s",
                f.drive().coils(), f.drive().damaged(), f.drive().chargeWatts(), f.drive().sustainWatts(),
                f.drive().servedWatts(), f.drive().requiredWattTicks(), f.drive().transitTicks(),
                f.core().producing(), f.core().overheated(), f.core().coolingFailed(), f.speedMetresPerSecond(),
                f.inSpace(), f.inGravityWell(), f.route().status())));
        Warp.Progress p = runtime.assess(ship);
        lines.add(String.format(Locale.ROOT, "crew sees: %s %s -> %s, charge %d%%, heat %d%%, progress %d%%, eta %d"
                        + " ticks, confirmed %s", p.state(), p.fromName(), p.toName(), p.chargePermille() / 10,
                p.coilHeatPermille() / 10, p.progressPermille() / 10, p.etaTicks(), p.confirmed()));
        // ADR-0185: the drive she goes by, her factor against her top, and both cores.
        lines.add(String.format(Locale.ROOT, "factor: %d of top %d (set %s); drive %s, going by %s, core at arm %s;"
                        + " cores: transwarp %s, riptide %s, core served %s",
                p.factor(), p.topFactor(), r.factor() == 0 ? "no, her top" : String.valueOf(r.factor()),
                r.kind().word(), r.way().word(), r.coreAtArm().map(Object::toString).orElse("none"),
                facts.map(f -> f.driveCores().transwarp().map(Object::toString).orElse("none")).orElse("?"),
                facts.map(f -> f.driveCores().riptide().map(Object::toString).orElse("none")).orElse("?"),
                facts.map(f -> f.driveCores().servedWatts() + " of " + f.driveCores().demandWatts() + " W")
                        .orElse("?")));
        // ADR-0171 Amendment 5: the emergency override, as the crew's panel and Lumen read it.
        lines.add(String.format(Locale.ROOT, "emergency: authorised=%s, coils %d working of %d, blocked by %s,"
                        + " overriding %s", p.emergency(), p.functionalCoils(), p.coils(),
                p.emergencyBlock().name().toLowerCase(Locale.ROOT),
                p.overridden().isEmpty() ? "nothing" : p.overridden().stream()
                        .map(o -> o.name().toLowerCase(Locale.ROOT)).toList()));
        for (Warp.Check check : p.checks()) {
            lines.add("  [" + (check.passes() ? "PASS" : "FAIL") + "] " + check.check().name().toLowerCase(
                    Locale.ROOT) + (check.passes() ? "" : ": " + check.check().text()
                    + (check.check().fix().isEmpty() ? "" : " (" + check.check().fix() + ")")));
        }
        lines.add(runtime.chaseLine(ship));
        lines.addAll(scanLines(runtime, ship));
        return lines;
    }

    /**
     * ADR-0187: one line of what a chase holds of her: her pursuit as it stands and what her crew's target was told,
     * the break-in kept for the far hulls, the bubble she rides, a move into one journalled or under way, and who
     * pursues her. Read only.
     *
     * @param pursuit her pursuit, while she has one
     * @param closingTold whether the crew she chases were told CLOSING in it
     * @param breakIn the stage last told of her break-in while it is kept
     * @param bubble the bubble she rides, if she is a guest
     * @param joining whether a move into a bubble is journalled or under way for her
     * @param chasedBy every ship whose pursuit names her
     * @return the line
     */
    static String chaseLine(Optional<WarpChases.Pursuit> pursuit, boolean closingTold,
            Optional<Warp.BreachStage> breakIn, Optional<dev.voidcraft.domain.warp.WarpRecord.Bubble> bubble,
            boolean joining, List<ShipKey> chasedBy) {
        String chase = pursuit.map(p -> String.format(Locale.ROOT, "%s on %s (handle %d, %s), closing %s, tear at"
                        + " %d, why %s", p.join(), p.chased(), p.handle(), p.side().name().toLowerCase(Locale.ROOT),
                closingTold ? "told" : "not told", p.tearTick(), p.why()) + (p.why() == Warp.Refusal.NONE ? ""
                        : " (" + p.why().text() + ")")).orElse("none");
        return "chase: " + chase + "; break-in " + breakIn.map(Enum::name).orElse("none") + " kept; bubble "
                + bubble.map(b -> b.host() + " " + b.side().name().toLowerCase(Locale.ROOT) + " rank " + b.rank())
                        .orElse("none")
                + "; join move " + (joining ? "held" : "none") + "; chased by " + (chasedBy.isEmpty() ? "nobody"
                        : String.join(", ", chasedBy.stream().map(String::valueOf).toList()));
    }

    /**
     * ADR-0186: what her warp scanner read in its latest pass, as nobody aboard would be shown it: a stealth-hidden
     * ship is left out, as it is from a crew she is hidden from.
     *
     * @param runtime the warp runtime
     * @param ship the reading ship
     * @return the lines
     */
    public static List<String> scanLines(WarpRuntime runtime, ShipKey ship) {
        return scanLines(runtime.scanOf(ship), runtime.wakeCount(), runtime.scannersOf(ship));
    }

    /**
     * One warp scanner she carries, as {@code inspect} names it.
     *
     * @param cell its ship-local cell
     * @param grade its class
     * @param blindness why it reads nothing, or {@link WarpScannerTypes.Blindness#NONE}
     * @param readsBy whether it is the one she reads by
     */
    public record Fitted(dev.voidcraft.model.space.BlockCell cell, dev.voidcraft.model.component.ComponentGrade grade,
            WarpScannerTypes.Blindness blindness, boolean readsBy) {
    }

    /**
     * @param scan her latest picture, or empty when she was not read
     * @param wakeCount how many wakes the server keeps
     * @param fitted each warp scanner she carries that is not destroyed
     * @return the lines
     */
    static List<String> scanLines(Optional<WarpScanProjection> scan, int wakeCount, List<Fitted> fitted) {
        List<String> lines = new ArrayList<>();
        if (scan.isEmpty()) {
            lines.add("scanner: not read (no warp scanner, or not in space)");
            fittedLines(lines, fitted, false);
            return lines;
        }
        WarpScanProjection picture = scan.get();
        lines.add(String.format(Locale.ROOT, "scanner: %s %s, %d fields, %d wakes (server keeps %d)",
                picture.grade().map(g -> g.name().toLowerCase(Locale.ROOT)).orElse("none"),
                picture.status().name().toLowerCase(Locale.ROOT), picture.rows().size(), picture.wakes().size(),
                wakeCount));
        fittedLines(lines, fitted, !picture.rows().isEmpty());
        for (WarpScanProjection.Row row : picture.rows()) {
            lines.add(String.format(Locale.ROOT, "  field %d: bearing %d elevation %d range %d m; band %s charge %s"
                            + " spinning %s; coils %s x%d factor %s; lane %s -> %s; drive %s; eta %s",
                    row.handle(), row.bearingDegrees(), row.elevationDegrees(), row.rangeMetres(),
                    row.band().map(Enum::name).orElse("-"), known(row.chargePermille()), row.spinningUp(),
                    row.coilClass().map(Enum::name).orElse("-"), row.coils(),
                    row.setFactor() == 0 ? "-" : row.setFactor() + "/" + row.topFactor(), blank(row.fromName()),
                    blank(row.toName()), row.kind().map(Enum::name).orElse("-"), known(row.etaTicks())));
        }
        for (WarpScanProjection.WakeRow wake : picture.wakes()) {
            lines.add(String.format(Locale.ROOT, "  wake %d: %s %s, bearing %d range %d m, %d ticks old, drive %s",
                    wake.handle(), wake.end(), wake.otherName(), wake.bearingDegrees(), wake.rangeMetres(),
                    wake.ageTicks(), wake.kind()));
        }
        picture.intercept().ifPresent(answer -> lines.add(String.format(Locale.ROOT,
                "  intercept %d: %s%s; to %s, you %d ticks%s, her %d ticks (%s), margin %d s", answer.handle(),
                answer.refusal().name(), answer.refusal() == Warp.Refusal.NONE ? ""
                        : " (" + answer.refusal().text() + "; " + answer.refusal().fix() + ")",
                blank(answer.toName()), answer.yourArrivalTicks(),
                soonest(answer), answer.herArrivalTicks(),
                answer.exact() ? "exact" : "earliest", Math.floorDiv(answer.marginTicks(), 20))));
        return lines;
    }

    /** Each scanner block: its cell, class, and the phase it shows, and why when it is blind. */
    private static void fittedLines(List<String> lines, List<Fitted> fitted, boolean holdsField) {
        for (Fitted scanner : fitted) {
            var phase = dev.voidcraft.bootstrap.presentation.WarpScannerProjection.phaseOf(scanner.blindness(),
                    scanner.readsBy(), holdsField);
            String shows = phase.getSerializedName();
            if (scanner.blindness() != WarpScannerTypes.Blindness.NONE) {
                shows += " (" + scanner.blindness().name().toLowerCase(Locale.ROOT) + ")";
            } else if (scanner.readsBy()) {
                shows += ", she reads by it";
            }
            lines.add(String.format(Locale.ROOT, "  fitted (%d, %d, %d) %s: %s", scanner.cell().x(),
                    scanner.cell().y(), scanner.cell().z(), scanner.grade().name().toLowerCase(Locale.ROOT), shows));
        }
    }

    private static String known(long value) {
        return value == dev.voidcraft.model.warp.WarpFieldReading.UNKNOWN ? "?" : String.valueOf(value);
    }

    /** What makes a course's time only the soonest: stops on the way, or a ship to slow before she goes. */
    private static String soonest(dev.voidcraft.contract.warp.WarpScanProjection.Intercept answer) {
        if (answer.stops() == 0 && !answer.slowFirst()) {
            return "";
        }
        return " at the soonest" + (answer.stops() == 0 ? "" : ", " + answer.stops() + " stops")
                + (answer.slowFirst() ? ", slowed first" : "");
    }

    private static String blank(String name) {
        return name.isEmpty() ? "?" : name;
    }
}
