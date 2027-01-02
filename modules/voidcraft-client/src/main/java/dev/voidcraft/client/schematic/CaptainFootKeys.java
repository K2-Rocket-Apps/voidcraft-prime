package dev.voidcraft.client.schematic;

import dev.voidcraft.client.schematic.CaptainHoloLayout.Key;
import java.util.Locale;
import java.util.Objects;

/**
 * Which of the second Captain's console's foot keys do anything now, and which of them are lit.
 *
 * <p>A key is <em>live</em> when pressing it would change something, and drawn dim otherwise, so the row never offers
 * a press that does nothing. A key is <em>lit</em> when what it switches on is on. PREVIOUS, NEXT, the deck keys and
 * CLASSIC act once and are never lit.
 */
public final class CaptainFootKeys {

    private CaptainFootKeys() {
    }

    /**
     * What the keys are judged against.
     *
     * @param page the page showing
     * @param decks how many decks the ship's hull has, 0 while it has none or is not yet read
     * @param cutDeck the deck the interior cutaway shows, lowest 0, or -1 while it is closed
     * @param full whether the full view is on
     */
    public record State(CaptainPage page, int decks, int cutDeck, boolean full) {

        public State {
            Objects.requireNonNull(page, "page");
            if (decks < 0 || cutDeck < -1 || cutDeck >= decks) {
                throw new IllegalArgumentException("deck " + cutDeck + " of " + decks);
            }
        }

        /** @return whether the interior cutaway is open on a deck */
        public boolean cutaway() {
            return cutDeck >= 0;
        }
    }

    /**
     * @param key a foot key
     * @param state the console's state
     * @return whether pressing it would change anything
     */
    public static boolean live(Key key, State state) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(state, "state");
        boolean ship = state.page().hologram();
        return switch (key) {
            case PREVIOUS, NEXT, CLASSIC -> true;
            case OVERVIEW -> state.page() != CaptainPage.OVERVIEW || state.cutaway();
            case CUTAWAY -> ship && state.decks() > 0;
            case DECK_UP -> ship && state.cutaway() && state.cutDeck() < state.decks() - 1;
            case DECK_DOWN -> ship && state.cutaway() && state.cutDeck() > 0;
            case FULL_VIEW -> ship;
        };
    }

    /**
     * @param key a foot key
     * @param state the console's state
     * @return whether what it switches on is on
     */
    public static boolean lit(Key key, State state) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(state, "state");
        return switch (key) {
            case PREVIOUS, NEXT, DECK_UP, DECK_DOWN, CLASSIC -> false;
            case OVERVIEW -> state.page() == CaptainPage.OVERVIEW && !state.cutaway();
            case CUTAWAY -> state.page().hologram() && state.cutaway();
            case FULL_VIEW -> state.page().hologram() && state.full();
        };
    }

    /**
     * @param key a foot key
     * @return the translation key of its label
     */
    public static String labelKey(Key key) {
        return "voidcraft.captain.holo.key." + Objects.requireNonNull(key, "key").name().toLowerCase(Locale.ROOT);
    }

    /**
     * @param key a foot key
     * @return the translation key of its tooltip, which names its keyboard key
     */
    public static String tooltipKey(Key key) {
        return labelKey(key) + ".tooltip";
    }
}
