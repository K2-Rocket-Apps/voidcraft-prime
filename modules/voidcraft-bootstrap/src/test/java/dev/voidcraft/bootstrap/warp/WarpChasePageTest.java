package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.warp.WarpChaseProjection;
import dev.voidcraft.contract.warp.WarpScanProjection;
import dev.voidcraft.domain.warp.SlipstreamSolve;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** ADR-0187 C9: the Helm chase page, built from a crew's own scanner picture and their pursuit. */
class WarpChasePageTest {

    private static final int YOURS = 4;

    private static WarpScanProjection.Row laneRead(int handle, int range) {
        return new WarpScanProjection.Row(handle, 90, 0, range, Optional.of(Warp.State.CHARGING), 400, false,
                Optional.of(ComponentGrade.CAPITAL), 2, "Sol", "Alpha Centauri", 6_000,
                Optional.of(Warp.Kind.TRANSWARP));
    }

    private static WarpScanProjection.Row laneUnread(int handle) {
        return new WarpScanProjection.Row(handle, 0, 0, 800, Optional.of(Warp.State.CHARGING), 300, false,
                Optional.empty(), 0, "", "", -1, Optional.empty());
    }

    private static WarpScanProjection.WakeRow wake(int handle, WarpScanProjection.WakeEnd end) {
        return new WarpScanProjection.WakeRow(handle, 180, 0, 2_000, end, "Sirius", 1_200, Warp.Kind.NORMAL);
    }

    @Test
    void theYoungestWakesAreListedFirstSoAFreshOneIsNeverCutOffThePage() {
        // The live run of chase-fly (2026-12-29): fifteen old wakes from the chases before lay nearer than the
        // Kestrel's, which was tenth of sixteen and so not on a page of eight rows. A young wake is one he can catch.
        List<WarpScanProjection.WakeRow> wakes = new ArrayList<>();
        for (int i = 1; i <= 15; i++) {
            wakes.add(new WarpScanProjection.WakeRow(i, 0, 0, i < 10 ? 100 : 200, WarpScanProjection.WakeEnd.DEPARTED,
                    "Alpha Centauri", 2_000 + 600 * i, Warp.Kind.NORMAL));
        }
        wakes.add(9, new WarpScanProjection.WakeRow(17, 45, 0, 100, WarpScanProjection.WakeEnd.DEPARTED,
                "Alpha Centauri", 156, Warp.Kind.NORMAL));
        WarpScanProjection picture = new WarpScanProjection(WarpScanProjection.Status.READING,
                Optional.of(ComponentGrade.SUPERCAPITAL), List.of(), wakes, Optional.empty());
        WarpChaseProjection page = WarpChasePage.build(Optional.of(picture), Optional.empty(), h -> 0, YOURS, 0, 6);
        assertEquals(WarpChaseProjection.MAX_ROWS, page.rows().size());
        assertEquals(17, page.rows().get(0).handle());
        for (int i = 1; i < page.rows().size(); i++) {
            assertTrue(page.rows().get(i - 1).wakeAgeTicks() <= page.rows().get(i).wakeAgeTicks());
        }
    }

    /**
     * The master plan's section 7 item 1 and B10's solve: a capital scanner reads how fast her warp can go, so a
     * forming field's row carries her set and top factor, and the page puts SLIPSTREAM's sum on it (her chase factor
     * against yours) before she has gone. The catch itself is reckoned when she is in her lane.
     */
    @Test
    void aFieldWhoseFactorIsReadShowsTheSumBeforeSheGoes() {
        WarpScanProjection.Row slow = new WarpScanProjection.Row(3, 90, 0, 500, Optional.of(Warp.State.READY), 1000,
                false, Optional.of(ComponentGrade.CAPITAL), 2, "Sol", "Alpha Centauri", -1,
                Optional.of(Warp.Kind.NORMAL), 2, 3);
        WarpScanProjection.Row fast = new WarpScanProjection.Row(4, 90, 0, 700, Optional.of(Warp.State.READY), 1000,
                false, Optional.of(ComponentGrade.CAPITAL), 2, "Sol", "Sirius", -1, Optional.of(Warp.Kind.NORMAL), 6,
                7);
        WarpScanProjection picture = new WarpScanProjection(WarpScanProjection.Status.READING,
                Optional.of(ComponentGrade.CAPITAL), List.of(slow, fast));
        WarpChaseProjection page = WarpChasePage.build(Optional.of(picture), Optional.empty(), h -> 0, YOURS, 0, 6);

        WarpChaseProjection.Row first = page.rows().get(0);
        assertEquals(2, first.factor(), "her set factor");
        assertEquals(3, first.topFactor(), "her top factor");
        WarpChaseProjection.Catch sum = first.chance().orElseThrow();
        assertEquals(YOURS, sum.yours());
        assertEquals(SlipstreamSolve.chaseFactor(2, Warp.Kind.NORMAL), sum.hers());
        assertEquals(Warp.Refusal.NOT_GONE_YET, sum.why(), "slower than you: the catch waits for her to go");
        WarpChaseProjection.Catch second = page.rows().get(1).chance().orElseThrow();
        assertEquals(Warp.Refusal.NOT_FASTER, second.why(), "as fast as you or faster: SLIPSTREAM cannot catch her");
        assertEquals(SlipstreamSolve.chaseFactor(6, Warp.Kind.NORMAL), second.hers());
    }

    @Test
    void nothingReadAndNoChaseIsTheEmptyPage() {
        assertEquals(WarpChaseProjection.NONE, WarpChasePage.build(Optional.empty(), Optional.empty(), h -> 0,
                YOURS, 0, 6));
    }

    @Test
    void aFieldWhoseLaneIsReadMayBeChasedAndOneWhoseLaneIsNotSaysWhy() {
        WarpScanProjection picture = new WarpScanProjection(WarpScanProjection.Status.READING,
                Optional.of(ComponentGrade.CAPITAL), List.of(laneRead(3, 500), laneUnread(7)));
        WarpChaseProjection page = WarpChasePage.build(Optional.of(picture), Optional.empty(), h -> 0, YOURS, 0, 6);

        assertEquals(-1, page.chased());
        assertEquals(Warp.ChaseJoin.NONE, page.join());
        assertEquals(6, page.cap());
        assertEquals(2, page.rows().size());
        WarpChaseProjection.Row read = page.rows().get(0);
        assertEquals(3, read.handle());
        assertEquals("Warp field", read.label());
        assertEquals(Optional.of(Warp.Kind.TRANSWARP), read.kind());
        assertEquals("Sol", read.fromName());
        assertEquals("Alpha Centauri", read.toName());
        assertEquals(6_000, read.etaTicks());
        assertEquals(0, read.factor(), "a field's factor is not read until she is in her lane");
        assertEquals(Optional.empty(), read.chance(), "nothing to reckon while she forms her field");
        WarpChaseProjection.Row unread = page.rows().get(1);
        assertEquals(-1, unread.etaTicks());
        assertEquals(Warp.Refusal.LANE_NOT_READ, unread.chance().orElseThrow().why());
        assertEquals(YOURS, unread.chance().orElseThrow().yours());
    }

    @Test
    void theOneChasedComesFirstAndIsNotListedTwice() {
        WarpScanProjection picture = new WarpScanProjection(WarpScanProjection.Status.READING,
                Optional.of(ComponentGrade.CAPITAL), List.of(laneRead(5, 300), laneRead(3, 500)));
        WarpChaseProjection.Row hers = WarpChasePage.pursuedRow(3, Warp.Kind.TRANSWARP, 1, "Sol", "Alpha Centauri",
                250, 4_000, Optional.of(new SlipstreamSolve.Catch(true, 1_340, 410, Warp.Refusal.NONE)),
                Warp.ChaseJoin.PURSUING, Warp.Refusal.NONE, YOURS, 2, 1_000);
        WarpChaseProjection page = WarpChasePage.build(Optional.of(picture), Optional.of(new WarpChasePage.Pursued(
                3, WarpChaseProjection.Side.ABOVE, Warp.ChaseJoin.PURSUING, hers)), h -> 0, YOURS, 1, 6);

        assertEquals(3, page.chased());
        assertEquals(WarpChaseProjection.Side.ABOVE, page.side());
        assertEquals(Warp.ChaseJoin.PURSUING, page.join());
        assertEquals(1, page.mates());
        assertEquals(List.of(3, 5), page.rows().stream().map(WarpChaseProjection.Row::handle).toList());
        WarpChaseProjection.Row first = page.rows().get(0);
        assertEquals("In pursuit", first.label());
        assertEquals(1, first.factor());
        assertEquals(250, first.progressPermille());
        WarpChaseProjection.Catch chance = first.chance().orElseThrow();
        assertTrue(chance.possible());
        assertEquals(340, chance.ticks(), "how long from now, not the tick");
        assertEquals(410, chance.permille());
        assertEquals(YOURS, chance.yours());
        assertEquals(2, chance.hers());
    }

    @Test
    void aPursuitThatCannotCatchHerSaysWhyAndOneThatFailedSaysWhatEndedIt() {
        WarpChaseProjection.Row faster = WarpChasePage.pursuedRow(3, Warp.Kind.NORMAL, 5, "Sol", "Sirius", 100,
                -1, Optional.of(new SlipstreamSolve.Catch(false, 0, 0,
                Warp.Refusal.SHE_IS_FASTER)), Warp.ChaseJoin.PURSUING,
                Warp.Refusal.NONE, YOURS, 6, 1_000);
        assertEquals(Warp.Refusal.SHE_IS_FASTER, faster.chance().orElseThrow().why());
        assertEquals(0, faster.chance().orElseThrow().ticks());
        assertEquals(-1, faster.etaTicks());

        WarpChaseProjection.Row ended = WarpChasePage.pursuedRow(3, Warp.Kind.NORMAL, 5, "Sol", "Sirius", 100, -1,
                Optional.of(new SlipstreamSolve.Catch(true, 1_340, 410, Warp.Refusal.NONE)), Warp.ChaseJoin.FAILED,
                Warp.Refusal.BUBBLE_FULL, YOURS, 2, 1_000);
        assertEquals(Warp.Refusal.BUBBLE_FULL, ended.chance().orElseThrow().why());

        WarpChaseProjection.Row unsolved = WarpChasePage.pursuedRow(3, Warp.Kind.NORMAL, 5, "Sol", "Sirius", 0, -1,
                Optional.empty(), Warp.ChaseJoin.PURSUING, Warp.Refusal.NONE, YOURS, 2, 1_000);
        assertEquals(Optional.empty(), unsolved.chance(), "not reckoned until both are in her lane");

        WarpChaseProjection.Row in = WarpChasePage.pursuedRow(3, Warp.Kind.NORMAL, 5, "Sol", "Sirius", 600, -1,
                Optional.of(new SlipstreamSolve.Catch(true, 900, 410, Warp.Refusal.NONE)), Warp.ChaseJoin.IN_BUBBLE,
                Warp.Refusal.NONE, YOURS, 2, 1_000);
        assertEquals(0, in.chance().orElseThrow().ticks(), "a catch already made is not in the future");
    }

    @Test
    void departedWakesAreListedWithTheirFactorAndArrivalsAreNot() {
        WarpScanProjection picture = new WarpScanProjection(WarpScanProjection.Status.READING,
                Optional.of(ComponentGrade.SUPERCAPITAL), List.of(laneRead(3, 500)),
                List.of(wake(3, WarpScanProjection.WakeEnd.DEPARTED), wake(8, WarpScanProjection.WakeEnd.DEPARTED),
                        wake(9, WarpScanProjection.WakeEnd.ARRIVED)));
        WarpChaseProjection page = WarpChasePage.build(Optional.of(picture), Optional.empty(), h -> h == 8 ? 5 : 0,
                YOURS, 0, 6);

        // Wake 3 shares its number with field 3, which SLIPSTREAM 3 would name, so only the field is listed.
        assertEquals(List.of(3, 8), page.rows().stream().map(WarpChaseProjection.Row::handle).toList());
        WarpChaseProjection.Row departed = page.rows().get(1);
        assertEquals("Departed wake", departed.label());
        assertEquals(5, departed.factor());
        assertEquals("Sirius", departed.toName());
        assertEquals(1_200, departed.wakeAgeTicks());
        assertEquals(Optional.of(Warp.Kind.NORMAL), departed.kind());
    }

    @Test
    void aPageHoldsAtMostEightRows() {
        List<WarpScanProjection.Row> rows = new ArrayList<>();
        for (int i = 1; i <= WarpScanProjection.MAX_ROWS; i++) {
            rows.add(laneRead(i, 100 * i));
        }
        WarpScanProjection picture = new WarpScanProjection(WarpScanProjection.Status.READING,
                Optional.of(ComponentGrade.CAPITAL), rows);
        WarpChaseProjection page = WarpChasePage.build(Optional.of(picture), Optional.empty(), h -> 0, YOURS, 0, 6);
        assertEquals(WarpChaseProjection.MAX_ROWS, page.rows().size());
        assertEquals(1, page.rows().get(0).handle(), "the nearest first, as the picture has them");
    }
}
