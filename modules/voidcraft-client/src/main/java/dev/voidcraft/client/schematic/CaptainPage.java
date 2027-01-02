package dev.voidcraft.client.schematic;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * The ten pages of the Captain's console, in the order of their tabs: one for each {@link SystemsDisplayMode}, then
 * the main viewer's controls, then the crew.
 *
 * <p>Both Captain's consoles show the same pages. The first keeps which page is showing as a mode and two flags;
 * this names the same thing once, so the second console's PREVIOUS and NEXT keys can step through every tab.
 */
public enum CaptainPage {

    OVERVIEW(SystemsDisplayMode.OVERVIEW),
    SHIELDS(SystemsDisplayMode.SHIELDS),
    POWER(SystemsDisplayMode.POWER),
    WEAPONS(SystemsDisplayMode.WEAPONS),
    DAMAGE(SystemsDisplayMode.DAMAGE),
    ATMOSPHERE(SystemsDisplayMode.ATMOSPHERE),
    SENSORS(SystemsDisplayMode.SENSORS),
    DEFENSE(SystemsDisplayMode.DEFENSE),
    /** The main viewer's controls (ADR-0078 D8). */
    VIEWER(null),
    /** The ship's crew and invitations. */
    CREW(null);

    private final SystemsDisplayMode mode;

    CaptainPage(SystemsDisplayMode mode) {
        this.mode = mode;
    }

    /** @return the display mode this page shows the ship in; empty for the Viewer and crew pages */
    public Optional<SystemsDisplayMode> mode() {
        return Optional.ofNullable(mode);
    }

    /** @return whether the page shows the ship's hologram */
    public boolean hologram() {
        return mode != null;
    }

    /** @return the translation key of the page's tab on the second console */
    public String tabKey() {
        return "voidcraft.captain.holo.tab." + name().toLowerCase(Locale.ROOT);
    }

    /**
     * @param mode a display mode
     * @return the page that shows it
     */
    public static CaptainPage of(SystemsDisplayMode mode) {
        Objects.requireNonNull(mode, "mode");
        for (CaptainPage page : values()) {
            if (page.mode == mode) {
                return page;
            }
        }
        throw new IllegalArgumentException("no page shows " + mode);
    }

    /**
     * The page showing, from how the first console keeps it: the crew page over the Viewer page over the mode, as it
     * draws them.
     *
     * @param mode the display's mode
     * @param viewer whether the Viewer page is open
     * @param crew whether the crew page is open
     * @return the page
     */
    public static CaptainPage showing(SystemsDisplayMode mode, boolean viewer, boolean crew) {
        return crew ? CREW : viewer ? VIEWER : of(mode);
    }

    /**
     * The page before or after this one along the tabs, wrapping from the crew page to the overview and back.
     *
     * @param step how many tabs to move, negative to go back
     * @return the page there
     */
    public CaptainPage step(int step) {
        CaptainPage[] pages = values();
        return pages[Math.floorMod(ordinal() + step, pages.length)];
    }
}
