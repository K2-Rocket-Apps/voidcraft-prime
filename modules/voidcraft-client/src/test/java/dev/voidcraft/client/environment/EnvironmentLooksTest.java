package dev.voidcraft.client.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #1055: the environment's looks are drawn from committed state, and never flash. */
class EnvironmentLooksTest {

    private static int alpha(int argb) {
        return argb >>> 24;
    }

    private static int red(int argb) {
        return argb >> 16 & 0xff;
    }

    private static int green(int argb) {
        return argb >> 8 & 0xff;
    }

    private static int blue(int argb) {
        return argb & 0xff;
    }

    @Test
    @DisplayName("plating glows dull red, then orange, then white, brighter as it heats")
    void heatRamp() {
        assertEquals(0, EnvironmentLooks.heatArgb(300.0), "warm plating does not glow");
        int dull = EnvironmentLooks.heatArgb(500.0);
        int orange = EnvironmentLooks.heatArgb(1_000.0);
        int white = EnvironmentLooks.heatArgb(2_000.0);
        assertTrue(red(dull) > green(dull) * 3, "dull red: " + Integer.toHexString(dull));
        assertTrue(green(orange) > green(dull) && red(orange) == 0xff, "orange: " + Integer.toHexString(orange));
        assertTrue(green(white) > 0xf0 && blue(white) > 0xe0, "white: " + Integer.toHexString(white));
        assertTrue(alpha(dull) < alpha(orange) && alpha(orange) < alpha(white));
        assertEquals(white, EnvironmentLooks.heatArgb(5_000.0), "white is as hot as it looks");
        assertEquals(0, EnvironmentLooks.heatArgb(Double.NaN));
    }

    @Test
    @DisplayName("haze starts where heat warns, and scorch is dark and uneven but never black")
    void hazeAndScorch() {
        assertEquals(0.0, EnvironmentLooks.haze(EnvironmentLooks.HAZE_FROM_CELSIUS));
        assertTrue(EnvironmentLooks.haze(300.0) > 0.0 && EnvironmentLooks.haze(300.0) < 1.0);
        assertEquals(1.0, EnvironmentLooks.haze(1_500.0));
        int a = EnvironmentLooks.scorchArgb(1, 2, 3);
        int b = EnvironmentLooks.scorchArgb(4, 2, 3);
        assertNotEquals(a, b, "uneven");
        assertTrue(red(a) > 0 && red(a) < 0x40 && alpha(a) > 0x80);
    }

    @Test
    @DisplayName("the radiation effect starts where a body stops healing and is full at the acute line")
    void grain() {
        assertEquals(0.0, EnvironmentLooks.grain(99.0));
        assertTrue(EnvironmentLooks.grain(100.0) > 0.0);
        assertTrue(EnvironmentLooks.grain(500.0) < EnvironmentLooks.grain(1_000.0));
        assertEquals(1.0, EnvironmentLooks.grain(2_000.0), 1e-9);
        assertEquals(1.0, EnvironmentLooks.grain(50_000.0), 1e-9);
    }

    @Test
    @DisplayName("a flare glares only while erupting, re-entry glows with its strength, reduced flashing holds both")
    void flareAndPlasma() {
        assertEquals(0.0, EnvironmentLooks.glare(1, 800, 3.0, false), "a warning has no glare");
        double steady = EnvironmentLooks.glare(2, 800, 0.0, true);
        assertEquals(steady, EnvironmentLooks.glare(2, 800, 1.7, true));
        assertTrue(EnvironmentLooks.glare(2, 1_000, 0.0, false) > EnvironmentLooks.glare(2, 100, 0.0, false));
        assertEquals(0, EnvironmentLooks.plasmaArgb(0, 0.0, false));
        assertTrue(alpha(EnvironmentLooks.plasmaArgb(900, 0.0, true))
                > alpha(EnvironmentLooks.plasmaArgb(200, 0.0, true)));
        assertEquals(EnvironmentLooks.plasmaArgb(500, 0.1, true), EnvironmentLooks.plasmaArgb(500, 0.7, true));
        assertTrue(EnvironmentLooks.MAX_PULSE_HERTZ < 3.0);
    }
}
