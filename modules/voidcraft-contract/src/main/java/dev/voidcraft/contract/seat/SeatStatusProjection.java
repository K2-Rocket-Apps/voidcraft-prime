package dev.voidcraft.contract.seat;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The console status words a chair's occupant would see at each console whose page they work (ADR-0125 D5).
 *
 * <p>A console sends its operator these words through its menu. A chair has no menu, because its occupant keeps
 * the world in view, so the same words travel on {@code voidcraft:seat_status} instead, to that occupant alone. A
 * page is present only when the seat's role holds that console's domain: a Conn receives every page, a Captain's
 * chair none of the operating pages. Nothing here is new knowledge: every word is one a console operator of that
 * domain is already sent.
 *
 * @param pages each page's words
 * @param seated whether the occupant holds the seat's control lease; false after a release or a lost lease
 */
public record SeatStatusProjection(Map<SeatPage, int[]> pages, boolean seated) {

    /** The most words one page carries: a console menu's whole status array. */
    public static final int MAX_WORDS = 96;

    public SeatStatusProjection {
        Objects.requireNonNull(pages, "pages");
        EnumMap<SeatPage, int[]> copy = new EnumMap<>(SeatPage.class);
        pages.forEach((page, words) -> {
            Objects.requireNonNull(page, "page");
            Objects.requireNonNull(words, "words");
            if (words.length > MAX_WORDS) {
                throw new IllegalArgumentException("a page carries at most " + MAX_WORDS + " words");
            }
            copy.put(page, words.clone());
        });
        pages = java.util.Collections.unmodifiableMap(copy);
    }

    /**
     * @param page a page
     * @return a copy of its words, empty when the seat is not sent that page
     */
    public Optional<int[]> words(SeatPage page) {
        return Optional.ofNullable(pages.get(page)).map(int[]::clone);
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof SeatStatusProjection that) || seated != that.seated
                || !pages.keySet().equals(that.pages.keySet())) {
            return false;
        }
        for (Map.Entry<SeatPage, int[]> entry : pages.entrySet()) {
            if (!Arrays.equals(entry.getValue(), that.pages.get(entry.getKey()))) {
                return false;
            }
        }
        return true;
    }

    @Override
    public int hashCode() {
        int hash = Boolean.hashCode(seated);
        for (Map.Entry<SeatPage, int[]> entry : pages.entrySet()) {
            hash = 31 * hash + entry.getKey().hashCode() ^ Arrays.hashCode(entry.getValue());
        }
        return hash;
    }

    @Override
    public String toString() {
        return "SeatStatusProjection[pages=" + pages.keySet() + ", seated=" + seated + "]";
    }
}
