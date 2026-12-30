package dev.voidcraft.client.farhull;

import java.util.Locale;
import java.util.Properties;

/**
 * Issue #999's one client setting: how far away this player sees ships drawn by the far-hull pass. On by default at
 * {@link #DEFAULT_KM}; the server caps it further (its own maximum and each hull's size-scaled range).
 *
 * @param distanceKm one of {@link #CHOICES}; 0 is off
 */
public record ShipLodSettings(int distanceKm) {
    /** The distances offered, kilometres; 0 is off. */
    public static final int[] CHOICES = {0, 4, 8, 16, 32, 48};
    /** The default distance. */
    public static final int DEFAULT_KM = 32;
    /** The file it is kept in, in the game's config directory. */
    public static final String FILE = "voidcraft-ship-lod.properties";

    public ShipLodSettings {
        int nearest = CHOICES[0];
        for (int choice : CHOICES) {
            if (Math.abs(choice - distanceKm) < Math.abs(nearest - distanceKm)) {
                nearest = choice;
            }
        }
        distanceKm = nearest;
    }

    /** @return the default */
    public static ShipLodSettings defaults() {
        return new ShipLodSettings(DEFAULT_KM);
    }

    /** @return whether far ships are drawn */
    public boolean enabled() {
        return distanceKm > 0;
    }

    /** @return the distance in metres; 0 when off */
    public int metres() {
        return distanceKm * 1_000;
    }

    /** @return the next choice, wrapping from the largest to off */
    public ShipLodSettings next() {
        for (int i = 0; i < CHOICES.length; i++) {
            if (CHOICES[i] == distanceKm) {
                return new ShipLodSettings(CHOICES[(i + 1) % CHOICES.length]);
            }
        }
        return defaults();
    }

    /** @return the setting as a player reads it */
    public String label() {
        return enabled() ? distanceKm + " km" : "Off";
    }

    /**
     * @param properties the file's contents
     * @return the setting it names; the default when it names none or something unreadable
     */
    public static ShipLodSettings parse(Properties properties) {
        String raw = properties.getProperty("distanceKm");
        if (raw == null) {
            return defaults();
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        if (value.equals("off") || value.equals("false")) {
            return new ShipLodSettings(0);
        }
        try {
            return new ShipLodSettings(Integer.parseInt(value));
        } catch (NumberFormatException unreadable) {
            return defaults();
        }
    }

    /** @return the file's contents */
    public Properties toProperties() {
        Properties properties = new Properties();
        properties.setProperty("distanceKm", Integer.toString(distanceKm));
        return properties;
    }
}
