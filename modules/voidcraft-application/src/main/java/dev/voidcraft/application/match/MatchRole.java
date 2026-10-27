package dev.voidcraft.application.match;

import java.util.Locale;
import java.util.Optional;

/**
 * A crew seat of a match ship (Issue #316, ADR-0120 D2): one crew console the hull carries. Both alpha hulls carry all
 * eight; the viewscreen console and the Computer Station are not seats.
 *
 * <p>The declaration order is the fair default (ADR-0143 D2): a participant with no preference, or whose preference is
 * taken, is given the first seat in this order nobody on their ship holds, so the seats that fly and fight a ship are
 * crewed first.
 */
public enum MatchRole {
    HELM("Helm"),
    TACTICAL("Tactical"),
    ENGINEERING("Engineering"),
    CAPTAIN("Captain"),
    SCIENCE("Science"),
    DAMAGE_CONTROL("Damage Control"),
    OPERATIONS("Operations"),
    ENGINEERING_AFT("Aft Engineering");

    private final String title;

    MatchRole(String title) {
        this.title = title;
    }

    /** @return the seat's name as a player reads it */
    public String title() {
        return title;
    }

    /** @return the seat's name as a player types it, such as {@code damage_control} */
    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * A seat by the name a player typed, in any case, with {@code -} or {@code _} between its words.
     *
     * @param typed what was typed; anything longer than a seat's name is refused unread
     * @return the seat, or empty when no seat has that name
     */
    public static Optional<MatchRole> parse(String typed) {
        if (typed == null || typed.isEmpty() || typed.length() > 32) {
            return Optional.empty();
        }
        String name = typed.trim().replace('-', '_').replace(' ', '_').toUpperCase(Locale.ROOT);
        for (MatchRole role : values()) {
            if (role.name().equals(name)) {
                return Optional.of(role);
            }
        }
        return Optional.empty();
    }
}
