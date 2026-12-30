package dev.voidcraft.client.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Properties;
import org.junit.jupiter.api.Test;

/**
 * Issue #999's ship visual distance: on by default, and only the offered values.
 *
 * <p>Red without {@link ShipLodSettings}: there is no setting, so the far pass could not be turned off or limited.
 */
class ShipLodSettingsTest {

    @Test
    void onByDefault() {
        assertTrue(ShipLodSettings.defaults().enabled());
        assertEquals(32_000, ShipLodSettings.defaults().metres());
        assertEquals(ShipLodSettings.defaults(), ShipLodSettings.parse(new Properties()));
    }

    @Test
    void anyValueSnapsToAnOfferedOne() {
        assertEquals(16, new ShipLodSettings(17).distanceKm());
        assertEquals(48, new ShipLodSettings(500).distanceKm());
        assertEquals(0, new ShipLodSettings(-3).distanceKm());
        assertFalse(new ShipLodSettings(0).enabled());
    }

    @Test
    void theFileRoundTripsAndForgivesTypos() {
        ShipLodSettings eight = new ShipLodSettings(8);
        assertEquals(eight, ShipLodSettings.parse(eight.toProperties()));
        Properties off = new Properties();
        off.setProperty("distanceKm", "off");
        assertFalse(ShipLodSettings.parse(off).enabled());
        Properties typo = new Properties();
        typo.setProperty("distanceKm", "lots");
        assertEquals(ShipLodSettings.defaults(), ShipLodSettings.parse(typo));
    }

    @Test
    void cyclingVisitsEveryChoiceThenOff() {
        ShipLodSettings setting = new ShipLodSettings(0);
        for (int i = 1; i <= ShipLodSettings.CHOICES.length; i++) {
            setting = setting.next();
            assertEquals(ShipLodSettings.CHOICES[i % ShipLodSettings.CHOICES.length], setting.distanceKm());
        }
    }
}
