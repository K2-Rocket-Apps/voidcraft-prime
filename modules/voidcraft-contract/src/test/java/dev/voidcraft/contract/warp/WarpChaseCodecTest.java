package dev.voidcraft.contract.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.WarpFieldReading;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** ADR-0187 C9: the Helm chase page's record and its wire form, {@code voidcraft:warp_chase}. */
class WarpChaseCodecTest {

    private final WarpChaseCodec codec = new WarpChaseCodec();

    private static WarpChaseProjection.Row pursued() {
        return new WarpChaseProjection.Row(3, "Warp field", Optional.of(Warp.Kind.TRANSWARP), 4, "Sol",
                "Alpha Centauri", 120, 6_000, 0, Optional.of(new WarpChaseProjection.Catch(Warp.Refusal.NONE, 340,
                        410, 4, 2)));
    }

    private static WarpChaseProjection.Row unread() {
        return new WarpChaseProjection.Row(7, "Warp field", Optional.empty(), 0, "", "", 0, -1, 0,
                Optional.of(new WarpChaseProjection.Catch(Warp.Refusal.LANE_NOT_READ, 0, 0, 4, 0)));
    }

    private static WarpChaseProjection.Row wake() {
        return new WarpChaseProjection.Row(11, "Departed wake", Optional.of(Warp.Kind.NORMAL), 5, "Sol", "Sirius",
                0, -1, 2_400, Optional.empty());
    }

    @Test
    void aPageRoundTripsExactly() {
        WarpChaseProjection page = new WarpChaseProjection(List.of(pursued(), unread(), wake()), 3,
                WarpChaseProjection.Side.ABOVE, Warp.ChaseJoin.BREAKING_IN, 2, 6);
        WarpChaseProjection back = codec.decode(codec.encode(page));
        assertEquals(page, back);
        assertTrue(back.rows().get(0).chance().orElseThrow().possible());
        assertFalse(back.rows().get(1).chance().orElseThrow().possible());
        assertArrayEquals(codec.encode(page), codec.encode(back));
    }

    /** A field's row carries her top factor beside her set one (version 2), so the page can say how fast she can go. */
    @Test
    void herTopFactorRoundTrips() {
        WarpChaseProjection.Row field = new WarpChaseProjection.Row(5, "Warp field", Optional.of(Warp.Kind.NORMAL), 5,
                7, "Sol", "Sirius", 0, -1, 0, Optional.of(new WarpChaseProjection.Catch(Warp.Refusal.NOT_GONE_YET, 0,
                        0, 8, 6)));
        WarpChaseProjection page = new WarpChaseProjection(List.of(field), -1, WarpChaseProjection.Side.BEHIND,
                Warp.ChaseJoin.NONE, 0, 6);
        byte[] bytes = codec.encode(page);
        assertEquals(2, WarpChaseCodec.VERSION);
        assertEquals(2, bytes[0]);
        WarpChaseProjection back = codec.decode(bytes);
        assertEquals(page, back);
        assertEquals(7, back.rows().get(0).topFactor());
        assertThrows(IllegalArgumentException.class, () -> new WarpChaseProjection.Row(5, "Warp field",
                Optional.empty(), 5, 4, "", "", 0, -1, 0, Optional.empty()), "a set factor above her top");
    }

    @Test
    void theEmptyPageIsSmallAndRoundTrips() {
        byte[] bytes = codec.encode(WarpChaseProjection.NONE);
        assertEquals(WarpChaseProjection.NONE, codec.decode(bytes));
        assertTrue(bytes.length < 16, "the empty page is a handful of bytes, not " + bytes.length);
    }

    @Test
    void theFullestPageFitsItsBudget() {
        String longest = "x".repeat(WarpFieldReading.NAME_LIMIT);
        List<WarpChaseProjection.Row> rows = new ArrayList<>();
        for (int i = 0; i < WarpChaseProjection.MAX_ROWS; i++) {
            rows.add(new WarpChaseProjection.Row(i + 1, "\u20ac".repeat(WarpFieldReading.NAME_LIMIT),
                    Optional.of(Warp.Kind.RIPTIDE), 9, longest, "\u20ac".repeat(WarpFieldReading.NAME_LIMIT), 1000,
                    Integer.MAX_VALUE, WarpScanProjection.MAX_WAKE_AGE_TICKS, Optional.of(
                            new WarpChaseProjection.Catch(Warp.Refusal.CATCH_TOO_LATE, 0, 0, 9, 9))));
        }
        WarpChaseProjection page = new WarpChaseProjection(rows, 1, WarpChaseProjection.Side.BELOW,
                Warp.ChaseJoin.PURSUING, 255, 6);
        byte[] bytes = codec.encode(page);
        assertTrue(bytes.length <= WarpChaseCodec.MAX_BYTES);
        assertEquals(page, codec.decode(bytes));
    }

    @Test
    void aPageIsBoundedAndHonest() {
        List<WarpChaseProjection.Row> nine = new ArrayList<>();
        for (int i = 0; i < WarpChaseProjection.MAX_ROWS + 1; i++) {
            nine.add(wake());
        }
        assertThrows(IllegalArgumentException.class, () -> new WarpChaseProjection(nine, -1,
                WarpChaseProjection.Side.BEHIND, Warp.ChaseJoin.NONE, 0, 6));
        // A chase names the one chased, and no chase names none.
        assertThrows(IllegalArgumentException.class, () -> new WarpChaseProjection(List.of(), 3,
                WarpChaseProjection.Side.BEHIND, Warp.ChaseJoin.NONE, 0, 6));
        assertThrows(IllegalArgumentException.class, () -> new WarpChaseProjection(List.of(), -1,
                WarpChaseProjection.Side.BEHIND, Warp.ChaseJoin.PURSUING, 0, 6));
        // Factors are warp factors, a place is a permille, a row's handle is a handle.
        assertThrows(IllegalArgumentException.class, () -> new WarpChaseProjection.Catch(Warp.Refusal.NONE, 0,
                1001, 4, 2));
        assertThrows(IllegalArgumentException.class, () -> new WarpChaseProjection.Catch(Warp.Refusal.NONE, -1,
                0, 4, 2));
        assertThrows(IllegalArgumentException.class, () -> new WarpChaseProjection.Catch(Warp.Refusal.NONE, 0, 0,
                10, 2));
        assertThrows(IllegalArgumentException.class, () -> new WarpChaseProjection.Row(0, "Warp field",
                Optional.empty(), 0, "", "", 0, -1, 0, Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> new WarpChaseProjection.Row(1, "",
                Optional.empty(), 0, "", "", 0, -1, 0, Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> new WarpChaseProjection.Row(1, "Warp field",
                Optional.empty(), 0, "", "", 0, -2, 0, Optional.empty()));
    }

    @Test
    void malformedBytesAreRefused() {
        byte[] good = codec.encode(new WarpChaseProjection(List.of(pursued()), 3, WarpChaseProjection.Side.BEHIND,
                Warp.ChaseJoin.PURSUING, 1, 6));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[0]));
        byte[] version = good.clone();
        version[0] = 99;
        assertThrows(IllegalArgumentException.class, () -> codec.decode(version));
        byte[] trailing = Arrays.copyOf(good, good.length + 1);
        assertThrows(IllegalArgumentException.class, () -> codec.decode(trailing));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(Arrays.copyOf(good, good.length - 1)));
        byte[] side = good.clone();
        side[1] = 3;
        assertThrows(IllegalArgumentException.class, () -> codec.decode(side));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[WarpChaseCodec.MAX_BYTES + 1]));
    }
}
