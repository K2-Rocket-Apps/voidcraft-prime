package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.contract.warp.WarpScanProjection.Intercept;
import dev.voidcraft.model.warp.Warp;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** What the scanner's screen says came of an INTERCEPT: a lead only when it is sure. */
class WarpScannerAnswerTest {
    private static final String SAYS = "voidcraft.warp.scan.answer.";

    private static Intercept set(long yours, long hers, boolean exact, int stops) {
        return new Intercept(3, Warp.Refusal.NONE, "Sirius", yours, hers, hers - yours, exact, stops);
    }

    private static List<String> keys(Intercept told) {
        return WarpScannerScreen.said(told).stream().map(line -> contents(line).getKey()).toList();
    }

    private static TranslatableContents contents(Component line) {
        return (TranslatableContents) line.getContents();
    }

    @Test
    @DisplayName("straight there, it says the lead, at least so long unless her time was read exactly")
    void aStraightCourseHasALead() {
        assertEquals(List.of(SAYS + "before", SAYS + "next"), keys(set(400, 900, true, 0)));
        assertEquals(List.of(SAYS + "before.bound", SAYS + "next"), keys(set(400, 900, false, 0)));
        assertEquals(List.of(SAYS + "after", SAYS + "next"), keys(set(900, 400, true, 0)));
        assertEquals(List.of(SAYS + "after.bound", SAYS + "next"), keys(set(900, 400, false, 0)));
    }

    @Test
    @DisplayName("with a stop on the way it claims no lead, only the soonest, and her time beside it")
    void aStopLeavesNoSureLead() {
        assertEquals(List.of(SAYS + "stops.one", SAYS + "her", SAYS + "next.short"), keys(set(400, 900, true, 1)));
        assertEquals(List.of(SAYS + "stops", SAYS + "her.bound", SAYS + "next.short"),
                keys(set(400, 900, false, 2)));
        assertEquals(List.of(SAYS + "stops", SAYS + "her.bound", SAYS + "next.short"),
                keys(set(900, 400, false, 2)), "her soonest is not when she comes, so not even that she is first");
        Object[] with = contents(WarpScannerScreen.said(set(400, 900, true, 2)).get(0)).getArgs();
        assertEquals(List.of("Sirius", "0:20", 2), List.of(with));
    }

    @Test
    @DisplayName("that she is there first is sure when her time is, however long the stops take")
    void sheIsSurelyFirst() {
        List<Component> said = WarpScannerScreen.said(set(900, 400, true, 1));
        assertEquals(SAYS + "her.first", contents(said.get(1)).getKey());
        assertEquals("0:25", contents(said.get(1)).getArgs()[0]);
    }

    @Test
    @DisplayName("too fast for a bubble to form, it claims no lead either, and says to slow her first")
    void tooFastSheSlowsFirst() {
        List<Component> said = WarpScannerScreen.said(new Intercept(3, Warp.Refusal.NONE, "Sirius", 400, 900, 500,
                true, 0, true));
        assertEquals(List.of(SAYS + "soonest", SAYS + "her", SAYS + "next.slow"),
                said.stream().map(line -> contents(line).getKey()).toList());
        assertEquals(List.of(SAYS + "stops.one", SAYS + "her.first", SAYS + "next.slow"),
                WarpScannerScreen.said(new Intercept(3, Warp.Refusal.NONE, "Sirius", 900, 400, -500, true, 1, true))
                        .stream().map(line -> contents(line).getKey()).toList());
    }

    @Test
    @DisplayName("refused, it says why and what to do")
    void aRefusalSaysWhatToDo() {
        List<Component> said = WarpScannerScreen.said(new Intercept(3, Warp.Refusal.BUSY, "", 0, 0, 0, false));
        assertEquals(2, said.size());
        assertEquals(Warp.Refusal.BUSY.text().toLowerCase(java.util.Locale.ROOT),
                said.get(0).getString().toLowerCase(java.util.Locale.ROOT));
    }
}
