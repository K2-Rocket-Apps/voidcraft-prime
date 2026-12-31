package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.warp.WarpChaseProjection;
import dev.voidcraft.model.warp.Warp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** ADR-0187 C9: what the client keeps of the server's chase page, in the look's own terms. */
class WarpChaseViewTest {

    @Test
    void theEmptyPageIsNone() {
        assertEquals(WarpChaseView.NONE, WarpChaseClient.viewOf(WarpChaseProjection.NONE));
    }

    @Test
    void aPageBecomesTheViewWithItsWordsFromTheRefusal() {
        WarpChaseProjection page = new WarpChaseProjection(List.of(
                new WarpChaseProjection.Row(3, "In pursuit", Optional.of(Warp.Kind.TRANSWARP), 1, "Sol",
                        "Alpha Centauri", 250, 4_000, 0, Optional.of(new WarpChaseProjection.Catch(
                                Warp.Refusal.NONE, 340, 410, 4, 2))),
                new WarpChaseProjection.Row(7, "Warp field", Optional.empty(), 0, "", "", 0, -1, 0, Optional.of(
                        new WarpChaseProjection.Catch(Warp.Refusal.LANE_NOT_READ, 0, 0, 4, 0))),
                new WarpChaseProjection.Row(8, "Departed wake", Optional.of(Warp.Kind.RIPTIDE), 5, "", "Sirius", 0,
                        -1, 1_200, Optional.empty())),
                3, WarpChaseProjection.Side.BELOW, Warp.ChaseJoin.BREAKING_IN, 2, 6);

        WarpChaseView view = WarpChaseClient.viewOf(page);

        assertEquals(3, view.chased());
        assertEquals(WarpChaseView.Side.BELOW, view.side());
        assertEquals(WarpChaseView.Join.BREAKING_IN, view.join());
        assertEquals(2, view.mates());
        assertEquals(6, view.cap());
        WarpChaseView.Row hers = view.rows().get(0);
        assertEquals(1, hers.drive(), "Transwarp");
        assertEquals("Sol to Alpha Centauri", hers.lane());
        assertEquals("Alpha Centauri", hers.to());
        assertEquals(250, hers.progressPermille());
        assertEquals(4_000, hers.etaTicks());
        assertTrue(hers.chance().possible());
        assertEquals(340, hers.chance().ticks());
        assertEquals("", hers.chance().why());
        assertEquals("", hers.chance().fix());

        WarpChaseView.Row unread = view.rows().get(1);
        assertEquals(-1, unread.drive());
        assertEquals("", unread.lane());
        assertFalse(unread.chance().possible());
        assertEquals(Warp.Refusal.LANE_NOT_READ.text(), unread.chance().why());
        assertEquals(Warp.Refusal.LANE_NOT_READ.fix(), unread.chance().fix());

        WarpChaseView.Row wake = view.rows().get(2);
        assertEquals(2, wake.drive(), "Riptide");
        assertEquals("", wake.lane(), "a wake's lane is not read, only where she went");
        assertEquals("Sirius", wake.to());
        assertEquals(1_200, wake.wakeAgeTicks());
        assertFalse(wake.chance().possible());
        assertEquals("", wake.chance().why(), "not reckoned yet: no words");
    }

    @Test
    void howFastSheCanGoIsKeptWhenHerScannerReadsIt() {
        WarpChaseView view = WarpChaseClient.viewOf(new WarpChaseProjection(List.of(new WarpChaseProjection.Row(1,
                "Warp field", Optional.of(Warp.Kind.NORMAL), 3, 5, "Sol", "Sirius", 0, -1, 0, Optional.empty())), -1,
                WarpChaseProjection.Side.BEHIND, Warp.ChaseJoin.NONE, 0, 6));
        assertEquals(3, view.rows().get(0).factor());
        assertEquals(5, view.rows().get(0).top());
    }

    @Test
    void theOrderMayBeGivenForOneNothingIsReckonedForYet() {
        // The server reckons only for the ship being chased, so until then every row comes without a catch.
        WarpChaseView view = WarpChaseClient.viewOf(new WarpChaseProjection(List.of(
                new WarpChaseProjection.Row(1, "Warp field", Optional.of(Warp.Kind.NORMAL), 3, "Sol", "Sirius", 100,
                        -1, 0, Optional.empty()),
                new WarpChaseProjection.Row(2, "Warp field", Optional.of(Warp.Kind.NORMAL), 3, "Sol", "Sirius", 100,
                        -1, 0, Optional.of(new WarpChaseProjection.Catch(Warp.Refusal.NONE, 340, 410, 4, 2))),
                new WarpChaseProjection.Row(3, "Warp field", Optional.empty(), 0, "", "", 0, -1, 0, Optional.of(
                        new WarpChaseProjection.Catch(Warp.Refusal.LANE_NOT_READ, 0, 0, 4, 0)))),
                -1, WarpChaseProjection.Side.BEHIND, Warp.ChaseJoin.NONE, 0, 6));

        assertTrue(view.rows().get(0).chance().mayOrder(), "not reckoned yet: the server decides");
        assertTrue(view.rows().get(1).chance().mayOrder(), "she can be caught");
        assertFalse(view.rows().get(2).chance().mayOrder(), "refused, with the reason shown");
    }

    @Test
    void theViewsEnumsFollowTheWireOrder() {
        for (WarpChaseProjection.Side side : WarpChaseProjection.Side.values()) {
            assertEquals(side.name(), WarpChaseView.Side.values()[side.ordinal()].name());
        }
        for (Warp.ChaseJoin join : Warp.ChaseJoin.values()) {
            assertEquals(join.name(), WarpChaseView.Join.values()[join.ordinal()].name());
        }
        assertEquals(WarpChaseProjection.Side.values().length, WarpChaseView.Side.values().length);
        assertEquals(Warp.ChaseJoin.values().length, WarpChaseView.Join.values().length);
    }
}
