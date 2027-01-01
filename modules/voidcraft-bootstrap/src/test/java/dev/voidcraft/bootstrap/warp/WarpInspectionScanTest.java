package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.warp.WarpScanProjection;
import dev.voidcraft.domain.sensor.WarpScannerTypes.Blindness;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.WarpFieldReading;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** ADR-0186 B7: what {@code /voidcraftdev warp <ship> scan} and {@code inspect} say about her warp scanners. */
class WarpInspectionScanTest {

    @Test
    void aShipWithNoScannerSaysSo() {
        assertEquals(List.of("scanner: not read (no warp scanner, or not in space)"),
                WarpInspection.scanLines(Optional.empty(), 0, List.of()));
    }

    @Test
    void eachFittedScannerIsNamedByCellClassAndWhatItShows() {
        var reads = new WarpInspection.Fitted(new BlockCell(0, 9, 24), ComponentGrade.CAPITAL, Blindness.NONE, true);
        var spare = new WarpInspection.Fitted(new BlockCell(0, 4, 23), ComponentGrade.STANDARD, Blindness.NONE,
                false);
        var dark = new WarpInspection.Fitted(new BlockCell(2, 4, 23), ComponentGrade.LIGHT, Blindness.UNPOWERED,
                false);
        var picture = new WarpScanProjection(WarpScanProjection.Status.READING, Optional.of(ComponentGrade.CAPITAL),
                List.of(WarpScanProjection.Row.of(1, 271, -4, 12_500, WarpFieldReading.charging())));
        List<String> lines = WarpInspection.scanLines(Optional.of(picture), 3, List.of(reads, spare, dark));
        assertEquals("scanner: capital reading, 1 fields, 0 wakes (server keeps 3)", lines.get(0));
        assertTrue(lines.contains("  fitted (0, 9, 24) capital: reading, she reads by it"), lines.toString());
        assertTrue(lines.contains("  fitted (0, 4, 23) standard: idle"), lines.toString());
        assertTrue(lines.contains("  fitted (2, 4, 23) light: blind (unpowered)"), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.startsWith(
                "  field 1: bearing 271 elevation -4 range 12500 m")), lines.toString());
    }

    @Test
    void aBlindShipNamesWhyEveryScannerIsBlind() {
        var hit = new WarpInspection.Fitted(new BlockCell(0, 4, 23), ComponentGrade.STANDARD, Blindness.DAMAGED,
                false);
        var picture = new WarpScanProjection(WarpScanProjection.Status.DAMAGED, Optional.of(ComponentGrade.STANDARD),
                List.of());
        List<String> lines = WarpInspection.scanLines(Optional.of(picture), 0, List.of(hit));
        assertEquals(List.of("scanner: standard damaged, 0 fields, 0 wakes (server keeps 0)",
                "  fitted (0, 4, 23) standard: blind (damaged)"), lines);
    }

    @Test
    void anInterceptAnswerCarriesItsRefusalWordsAndFix() {
        var answer = new WarpScanProjection.Intercept(2, Warp.Refusal.LANE_NOT_READ, "", 0, 0, 0, false);
        var picture = new WarpScanProjection(WarpScanProjection.Status.READING, Optional.of(ComponentGrade.STANDARD),
                List.of(), List.of(), Optional.of(answer));
        List<String> lines = WarpInspection.scanLines(Optional.of(picture), 0, List.of());
        assertTrue(lines.contains("  intercept 2: LANE_NOT_READ (" + Warp.Refusal.LANE_NOT_READ.text() + "; "
                + Warp.Refusal.LANE_NOT_READ.fix() + "); to ?, you 0 ticks, her 0 ticks (earliest), margin 0 s"),
                lines.toString());
    }

    /** A course with stops on the way says its time is only the soonest. */
    @Test
    void anInterceptWithStopsSaysItsTimeIsTheSoonest() {
        var answer = new WarpScanProjection.Intercept(3, Warp.Refusal.NONE, "Vael", 5_000, 9_000, 4_000, false, 2);
        var picture = new WarpScanProjection(WarpScanProjection.Status.READING, Optional.of(ComponentGrade.CAPITAL),
                List.of(), List.of(), Optional.of(answer));
        List<String> lines = WarpInspection.scanLines(Optional.of(picture), 0, List.of());
        assertTrue(lines.contains("  intercept 3: NONE; to Vael, you 5000 ticks at the soonest, 2 stops, her 9000 ticks"
                + " (earliest), margin 200 s"), lines.toString());
    }

    /** A ship too fast for a bubble must be slowed first, which nothing times: her time is only the soonest. */
    @Test
    void anInterceptForAShipTooFastSaysSheMustSlowFirst() {
        var answer = new WarpScanProjection.Intercept(4, Warp.Refusal.NONE, "Vael", 5_000, 9_000, 4_000, true, 0,
                true);
        var picture = new WarpScanProjection(WarpScanProjection.Status.READING, Optional.of(ComponentGrade.CAPITAL),
                List.of(), List.of(), Optional.of(answer));
        List<String> lines = WarpInspection.scanLines(Optional.of(picture), 0, List.of());
        assertTrue(lines.contains("  intercept 4: NONE; to Vael, you 5000 ticks at the soonest, slowed first, her 9000"
                + " ticks (exact), margin 200 s"), lines.toString());
    }
}
