package dev.voidcraft.client.space;

import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.model.celestial.CelestialKey;

/**
 * ADR-0194: which galaxy the viewer stands in, for the sky and the stars. The server names it in every sky it sends
 * ({@link SkyProjection#galaxy()}): the chart root of the system nearest her, so aboard a ship it is her ship's
 * system's galaxy. This is the one pure call the picture asks; it reads nothing but the sky it is given.
 */
public final class ViewerGalaxy {

    /** The home galaxy's chart key, and the answer when no galaxy is named. */
    public static final CelestialKey MILKY_WAY = new CelestialKey("voidcraft", "milky_way");
    /** The second galaxy's chart key. */
    public static final CelestialKey ANDROMEDA = new CelestialKey("voidcraft", "andromeda");

    private ViewerGalaxy() {
    }

    /**
     * @param sky the last sky the server sent (for instance {@code SkyProjectionClientState.current()}), or null
     *     before the first arrives
     * @return the galaxy she stands in: the one the sky names, the Milky Way when it names none
     */
    public static CelestialKey of(SkyProjection sky) {
        return sky == null ? MILKY_WAY : sky.galaxy().orElse(MILKY_WAY);
    }

    /**
     * @param sky the last sky the server sent, or null
     * @return whether she stands in Andromeda
     */
    public static boolean inAndromeda(SkyProjection sky) {
        return ANDROMEDA.equals(of(sky));
    }
}
