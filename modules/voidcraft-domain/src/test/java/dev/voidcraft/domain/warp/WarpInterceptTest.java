package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.navigation.NavigationChartsParser;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.WarpFactors;
import dev.voidcraft.model.warp.WarpFieldReading;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * ADR-0186 (the master plan's B5): INTERCEPT, solved from what her crew's scanner disclosed and nothing else. Her
 * arrival is the earliest she could make: she goes now, at her coils' top factor, over her lane; only a strategic
 * scanner's exact time replaces it. "You arrive n s before her" therefore means at least n s.
 */
class WarpInterceptTest {

    private static final CelestialKey LANE = new CelestialKey("voidcraft", "lane/sol-vael");
    private static final CelestialKey SOL = new CelestialKey("voidcraft", "system/sol");
    private static final CelestialKey VAEL = new CelestialKey("voidcraft", "system/vael");
    private static final double FOUR_LIGHT_YEARS = 4.0 * NavigationChartsParser.METRES_PER_LIGHT_YEAR;

    private static WarpFieldReading capital(Warp.Kind kind, boolean spinning) {
        return new WarpFieldReading(Optional.of(spinning ? Warp.State.ENGAGING : Warp.State.CHARGING),
                spinning ? 1000 : 400, spinning, Optional.of(ComponentGrade.CAPITAL), 8, Optional.of(LANE),
                Optional.of(VAEL), "Sol", "Vael", WarpFieldReading.UNKNOWN, Optional.of(kind));
    }

    private static WarpFieldReading strategic(long eta) {
        return new WarpFieldReading(Optional.of(Warp.State.CHARGING), 400, false,
                Optional.of(ComponentGrade.CAPITAL), 8, Optional.of(LANE), Optional.of(VAEL), "Sol", "Vael", eta,
                Optional.of(Warp.Kind.NORMAL));
    }

    /** The plan's example line: from a strategic reading, exactly 35 s. */
    @Test
    void youArriveThirtyFiveSecondsBeforeHer() {
        WarpIntercept.Her her = WarpIntercept.her(strategic(2_000), FOUR_LIGHT_YEARS, 200, 30.0);
        assertTrue(her.exact(), "a strategic scanner reads her time exactly");
        assertEquals(2_000, her.arrivalTicks());
        WarpIntercept.Solve solve = WarpIntercept.solve(her, VAEL, Optional.of(SOL), 300, 200, 800);
        assertTrue(solve.reachable());
        assertEquals(Warp.Refusal.NONE, solve.refusal());
        assertEquals(1_300, solve.yourArrivalTicks());
        assertEquals(700, solve.marginTicks());
        assertEquals(35, solve.marginSeconds(), "YOU ARRIVE 35 S BEFORE HER");
    }

    /** Without her time she is taken to go now, at her coils' top factor: the earliest she could arrive. */
    @Test
    void herEarliestArrivalIsHerTopFactorFromNow() {
        long transit = Math.round(4.0 * 30.0 / WarpFactors.speed(WarpFactors.top(ComponentGrade.CAPITAL)) * 20);
        WarpIntercept.Her charging = WarpIntercept.her(capital(Warp.Kind.NORMAL, false), FOUR_LIGHT_YEARS, 200,
                30.0);
        assertFalse(charging.exact());
        assertEquals(200 + transit, charging.arrivalTicks(), "a spin-up, then her lane at factor 7");
        WarpIntercept.Her spinning = WarpIntercept.her(capital(Warp.Kind.NORMAL, true), FOUR_LIGHT_YEARS, 200,
                30.0);
        assertEquals(transit, spinning.arrivalTicks(), "already spinning up, she may go this tick");
        WarpIntercept.Her transwarp = WarpIntercept.her(capital(Warp.Kind.TRANSWARP, false), FOUR_LIGHT_YEARS, 200,
                30.0);
        assertEquals(200 + Math.round(transit / 1.5), transwarp.arrivalTicks(), "Transwarp is half again as fast");
        WarpIntercept.Solve late = WarpIntercept.solve(charging, VAEL, Optional.of(SOL), 2_000, 200, 10_000);
        assertTrue(late.reachable(), "arriving after her is still a course; the crew are told how late");
        assertTrue(late.marginTicks() < 0);
    }

    @Test
    void noLaneNoIntercept() {
        WarpFieldReading standard = new WarpFieldReading(Optional.of(Warp.State.CHARGING), 400, false,
                Optional.empty(), 0, Optional.empty(), Optional.empty(), "", "", WarpFieldReading.UNKNOWN,
                Optional.empty());
        WarpIntercept.Solve solve = WarpIntercept.refuse(standard, Optional.of(SOL)).orElseThrow();
        assertFalse(solve.reachable());
        assertEquals(Warp.Refusal.LANE_NOT_READ, solve.refusal());
        assertEquals("fit a capital warp scanner or better", solve.refusal().fix());
        assertEquals(Warp.Refusal.ALREADY_THERE, WarpIntercept.refuse(capital(Warp.Kind.NORMAL, false),
                Optional.of(VAEL)).orElseThrow().refusal(), "her lane ends where you are");
        assertTrue(WarpIntercept.refuse(capital(Warp.Kind.NORMAL, false), Optional.of(SOL)).isEmpty());
    }

    @Test
    void theNewRefusalsCannotBeOverridden() {
        for (Warp.Refusal refusal : new Warp.Refusal[] {Warp.Refusal.LANE_NOT_READ, Warp.Refusal.NO_WARP_READING,
                Warp.Refusal.ALREADY_THERE, Warp.Refusal.NO_INTERCEPT_ROUTE}) {
            assertFalse(refusal.overridable(), refusal.name());
            assertFalse(refusal.text().isEmpty());
            assertFalse(refusal.fix().isEmpty());
        }
    }
}
