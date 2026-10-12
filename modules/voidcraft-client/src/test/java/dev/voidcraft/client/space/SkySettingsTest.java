package dev.voidcraft.client.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.OptionalDouble;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Reading a field of view off a projection, including the one the first frame after a login does not have. */
class SkySettingsTest {

    @Test
    @DisplayName("a usable projection gives its vertical field of view, 2 * atan(1 / m11)")
    void aUsableProjection() {
        // m11 = 1 / tan(fov / 2): a 70 degree field of view.
        double m11 = 1.0 / Math.tan(Math.toRadians(70.0) / 2.0);
        OptionalDouble fov = SkySettings.verticalFovOf(m11);
        assertTrue(fov.isPresent());
        assertEquals(Math.toRadians(70.0), fov.getAsDouble(), 1e-12);
        assertEquals(Math.PI / 2.0, SkySettings.verticalFovOf(1.0).orElseThrow(), 1e-12, "m11 = 1 is a right angle");
    }

    @Test
    @DisplayName("a projection that is not finite or not positive has no field of view, and is not an error")
    void anUnusableProjection() {
        for (double m11 : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 0.0, -0.0,
                -1.0}) {
            assertTrue(SkySettings.verticalFovOf(m11).isEmpty(), "m11 = " + m11);
        }
    }
}
