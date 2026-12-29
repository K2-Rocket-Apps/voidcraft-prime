package dev.voidcraft.application.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The owner, 2026-12-29: {@code /voidcraftdev warp 7} answered "expected: warp status | <ship> inspect|arm|...". A
 * number alone, or with {@code watch} on either side, is how many ships go; a number followed by an order is still a
 * ship; nothing that worked before changes meaning.
 */
class WarpShortFormTest {

    private static final List<String> VERBS = List.of("warp", "transwarp", "riptide");

    @Test
    void aNumberAloneOrWithWatchIsHowManyShipsGo() {
        for (String verb : VERBS) {
            assertEquals(new WarpShortForm.Start(verb, OptionalInt.of(7), false), WarpShortForm.read(verb, "7"));
            assertEquals(new WarpShortForm.Start(verb, OptionalInt.of(5), true), WarpShortForm.read(verb, "5 watch"));
            assertEquals(new WarpShortForm.Start(verb, OptionalInt.of(3), true), WarpShortForm.read(verb, "watch 3"));
            assertEquals(new WarpShortForm.Start(verb, OptionalInt.empty(), true), WarpShortForm.read(verb, "watch"));
            assertEquals(new WarpShortForm.Start(verb, OptionalInt.of(1), false), WarpShortForm.read(verb, " 1 "));
            assertEquals(new WarpShortForm.Start(verb, OptionalInt.of(2), true), WarpShortForm.read(verb, "2 WATCH"));
            assertEquals(new WarpShortForm.Stop(), WarpShortForm.read(verb, "stop"));
        }
    }

    @Test
    void bareTranswarpAndRiptideSendOneShipButBareWarpIsStillTheStatus() {
        assertEquals(new WarpShortForm.Start("transwarp", OptionalInt.empty(), false),
                WarpShortForm.read("transwarp", ""));
        assertEquals(new WarpShortForm.Start("riptide", OptionalInt.empty(), false), WarpShortForm.read("riptide", ""));
        assertEquals(new WarpShortForm.Orders("status"), WarpShortForm.read("warp", ""));
    }

    @Test
    void turbulenceAloneIsTurbulenceAheadOfTheShipAboard() {
        for (String verb : VERBS) {
            assertEquals(new WarpShortForm.Turbulence(), WarpShortForm.read(verb, "turbulence"));
            assertEquals(new WarpShortForm.Turbulence(), WarpShortForm.read(verb, " Turbulence "));
        }
        assertEquals(new WarpShortForm.Orders("12 turbulence"), WarpShortForm.read("warp", "12 turbulence"));
        assertTrue(WarpShortForm.suggestions("warp", "tu").contains("turbulence"));
        assertTrue(WarpShortForm.usage("warp").contains("/voidcraftdev warp turbulence"));
    }

    @Test
    void factorWithItsWordIsTheFactorOfTheShipAboard() {
        assertEquals(new WarpShortForm.Factor("5"), WarpShortForm.read("warp", "factor 5"));
        assertEquals(new WarpShortForm.Factor("9"), WarpShortForm.read("warp", " Factor 9 "));
        // The word is the gateway's to judge, so a missing or wrong one is refused there with its own sentence.
        assertEquals(new WarpShortForm.Factor(""), WarpShortForm.read("warp", "factor"));
        assertEquals(new WarpShortForm.Factor("ten"), WarpShortForm.read("warp", "factor ten"));
        assertEquals(new WarpShortForm.Orders("12 factor 5"), WarpShortForm.read("warp", "12 factor 5"));
        assertEquals(new WarpShortForm.Orders("factor 5 now"), WarpShortForm.read("warp", "factor 5 now"));
        for (String verb : List.of("transwarp", "riptide")) {
            assertInstanceOf(WarpShortForm.Wrong.class, WarpShortForm.read(verb, "factor 5"), verb);
        }
        assertTrue(WarpShortForm.usage("warp").contains("/voidcraftdev warp factor <1-9>"));
        assertTrue(WarpShortForm.usage("warp").contains("<ship> factor <1-9>"));
        assertTrue(WarpShortForm.suggestions("warp", "fa").contains("factor"));
        assertTrue(WarpShortForm.suggestions("warp", "factor ").containsAll(List.of("factor 1", "factor 9")));
    }

    @Test
    void everyOrderThatWorkedBeforeIsPassedOnUnchanged() {
        for (String request : List.of("status", "status all", "12 inspect", "12 arm", "12 confirm", "12 engage",
                "12 abort", "12 resume", "12 return", "12 emergency", "12 normal", "12 transwarp", "12 riptide",
                "12 hazard drag 40", "here engage", "7 engage", "7 arm", "1 inspect")) {
            assertEquals(new WarpShortForm.Orders(request), WarpShortForm.read("warp", request), request);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "8", "12", "-1", "99999999999", "0 watch", "watch 8"})
    void aCountOutOfRangeIsOneSentenceSayingOneToSeven(String request) {
        for (String verb : VERBS) {
            WarpShortForm.Wrong wrong = assertInstanceOf(WarpShortForm.Wrong.class, WarpShortForm.read(verb, request));
            assertTrue(wrong.message().startsWith("/voidcraftdev " + verb + " takes 1 to 7 ships, not "),
                    wrong::message);
            assertFalse(wrong.message().contains("\u2014"), wrong::message);
        }
    }

    @Test
    void anythingElseOnTheShortVerbsNamesTheEasyFormFirst() {
        for (String verb : List.of("transwarp", "riptide")) {
            for (String request : List.of("now", "7 engage", "watch watch", "5 watch 2", "stop now", "here")) {
                WarpShortForm.Wrong wrong = assertInstanceOf(WarpShortForm.Wrong.class,
                        WarpShortForm.read(verb, request), request);
                assertEquals(WarpShortForm.usage(verb), wrong.message(), request);
            }
        }
        assertTrue(WarpShortForm.usage("warp").startsWith("/voidcraftdev warp 7 sends seven ships to warp"),
                WarpShortForm.usage("warp"));
        for (String verb : VERBS) {
            String usage = WarpShortForm.usage(verb);
            assertTrue(usage.startsWith("/voidcraftdev " + verb + " 7 sends seven ships"), usage);
            int ships = usage.indexOf("Ship orders: /voidcraftdev warp status | <ship> ");
            assertTrue(ships > 0, usage);
            assertTrue(usage.contains(verb + " stop"), usage);
            assertFalse(usage.contains("\u2014"), usage);
        }
    }

    @Test
    void warpLeavesEverythingElseToTheShipOrdersWhoseRefusalNamesTheEasyFormFirst() {
        // "warp foo", "warp 7 foo" and "warp stop now" never worked and still go to the ship orders, which refuse them
        // with the same usage: a word that is not a number is not a ship, and a ship with no order is no order.
        for (String request : List.of("foo", "foo engage", "7 foo", "stop now", "watch 7 extra", "here")) {
            assertEquals(new WarpShortForm.Orders(request), WarpShortForm.read("warp", request), request);
        }
    }

    @Test
    void completionOffersTheNumbersWatchAndStop() {
        List<String> warp = WarpShortForm.suggestions("warp", "");
        for (String each : List.of("1", "2", "3", "4", "5", "6", "7", "watch", "stop", "status")) {
            assertTrue(warp.contains(each), warp::toString);
        }
        List<String> transwarp = WarpShortForm.suggestions("transwarp", "");
        assertTrue(transwarp.containsAll(List.of("1", "7", "watch", "stop")), transwarp::toString);
        assertFalse(transwarp.contains("status"), transwarp::toString);
        assertEquals(List.of("7 watch"), WarpShortForm.suggestions("warp", "7"));
        assertEquals(List.of("7 watch"), WarpShortForm.suggestions("riptide", "7 "));
        assertTrue(WarpShortForm.suggestions("warp", "watch ").containsAll(List.of("watch 1", "watch 7")));
        assertEquals(List.of("stop", "status"), WarpShortForm.suggestions("warp", "st"));
        assertEquals(List.of(), WarpShortForm.suggestions("warp", "7 watch"));
    }

    @Test
    void theLimitIsTheFormationsOwn() {
        assertEquals(1, WarpShortForm.MIN_SHIPS);
        assertEquals(7, WarpShortForm.MAX_SHIPS);
    }
}
