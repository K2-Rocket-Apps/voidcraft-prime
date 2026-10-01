package dev.voidcraft.client.tactical;

/**
 * What the Tactical console shows over its section boxes, in the order its view selector steps through
 * them (Issue #272, ADR-0071): the sections themselves, Issue #164's contact plot, the weapon banks, and
 * the tractor emitters (Issue #276, tractor T4).
 *
 * <p>The selector is one key, and a press moves to {@link #next()}. A new page is therefore one constant
 * appended here, its name in the lang file and its drawing. Which page is showing is the screen's own
 * state; choosing one sends nothing to the server. The conformal overlay view is not a page: it replaces
 * the whole panel, not the section boxes, and has its own key.
 */
public enum TacticalPage {

    /** The section boxes: target, lock, weapons, ordnance, point defense, own shields and EWAR. */
    SECTIONS("voidcraft.tactical.page.sections"),

    /** Issue #164's contact plot, over the section boxes. */
    PLOT("voidcraft.tactical.page.plot"),

    /** The weapon banks (Issue #272): a FIRE key per bank, the whole-ship keys and the mount list. */
    BANKS("voidcraft.tactical.page.banks"),

    /** The tractor emitters (Issue #276): each one's state, what it holds, and its six keys. */
    TRACTOR("voidcraft.tactical.page.tractor");

    /** The selector key's tooltip: the page showing ({@code %1$s}) and the one a press shows ({@code %2$s}). */
    public static final String SELECTOR_TOOLTIP_KEY = "voidcraft.tactical.page.tooltip";

    /**
     * The selector key's label while a tractor beam holds a hull ({@code %s} is the next page's name): the
     * text cue an engaged beam puts on the view selector, on every page (ADR-0073).
     */
    public static final String ENGAGED_LABEL_KEY = "voidcraft.tactical.page.engaged";

    /** The line the selector's tooltip gains while a tractor beam holds a hull. */
    public static final String ENGAGED_TOOLTIP_KEY = "voidcraft.tactical.page.engaged.tooltip";

    private final String nameKey;

    TacticalPage(String nameKey) {
        this.nameKey = nameKey;
    }

    /**
     * The page the view selector shows next: the following constant, and the first after the last.
     *
     * @return the next page
     */
    public TacticalPage next() {
        TacticalPage[] pages = values();
        return pages[(ordinal() + 1) % pages.length];
    }

    /**
     * The page's name, which is the selector key's label while the page before it is showing: like the
     * console's other view keys, the key names where a press takes the operator.
     *
     * @return the translation key of the page's name
     */
    public String nameKey() {
        return nameKey;
    }

    /**
     * Whether the page is drawn over the section boxes, so the keys that belong to a section (the
     * shield overcharge presets) are hidden while it shows.
     *
     * @return true for every page but {@link #SECTIONS}
     */
    public boolean coversSections() {
        return this != SECTIONS;
    }
}
