package dev.voidcraft.client.tactical;

/**
 * What the Tactical console shows over its section boxes (Issue #272, ADR-0071): the sections themselves,
 * Issue #164's contact plot and the weapon banks. The tractor emitters (Issue #276) moved to the Operations
 * console (ADR-0119).
 *
 * <p>Each page has a tab of its own on the title row, in this order, and the number keys choose them; {@link
 * #next()} is the order a press steps through when there is one key. A new page is one constant appended here,
 * its name in the lang file and its drawing. Which page is showing is the screen's own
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

    /**
     * The designated target as a turning hologram (plan Phase 4b, Tactical v3): its disclosed exterior shell once one
     * was sent (ADR-0134), its class shape until then, beside the target's read-out and lock.
     */
    TARGET("voidcraft.tactical.page.target"),

    /**
     * Transport windows (plan section 12.3, D-07): each shield region's window, a key to open one, the policy that
     * auto-approves a friendly request, and APPROVE and DENY for the oldest request waiting. It has no tab of its own
     * (ADR-0152 Amendment 16): a fifth tab would leave ENGAGE ALL's line no room on the alert band, so it is number
     * key 5 or the WINDOWS key on the Banks page, which it shares the Banks tab with.
     */
    WINDOWS("voidcraft.tactical.page.windows");

    /** The pages with a tab of their own, in order (ADR-0119): every page but {@link #WINDOWS}. */
    public static final java.util.List<TacticalPage> TABBED = java.util.List.of(SECTIONS, PLOT, BANKS, TARGET);

    /**
     * @return the tab that shows as chosen while this page is: its own, or the Banks tab for the Windows page
     */
    public TacticalPage tab() {
        return this == WINDOWS ? BANKS : this;
    }

    /** A page tab's tooltip (ADR-0119): the page's name ({@code %1$s}) and the number key that chooses it. */
    public static final String TAB_TOOLTIP_KEY = "voidcraft.tactical.page.tab.tooltip";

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
