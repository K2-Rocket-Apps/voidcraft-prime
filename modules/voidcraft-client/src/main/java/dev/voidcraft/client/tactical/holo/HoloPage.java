package dev.voidcraft.client.tactical.holo;

/**
 * The Tactical holo console's pages, in tab order (ADR-0135 Amendment 3). Choosing one sends nothing.
 */
public enum HoloPage {

    /** The 3D holotank: own ship, every contact, the lock. */
    BATTLESPACE,
    /** The designated target as a hologram, its track camera and its gauges. */
    TARGET,
    /** The fire control board. */
    WEAPONS,
    /** The ship inside her six shield faces. */
    DEFENSE,
    /** The view out, with the reticle. */
    VIEW;

    /** @return the page's name, as a translation key */
    public String nameKey() {
        return "voidcraft.tactical.holo.page." + name().toLowerCase(java.util.Locale.ROOT);
    }
}
