package dev.voidcraft.bootstrap.match;

/**
 * One of a match's two sides (ADR-0120 D2). A side belongs to the ships the runtime builds for it (D5); which
 * players and NPC crew stand on it is #314's and #316's.
 */
public enum MatchSide {
    A("Side A"),
    B("Side B");

    private final String title;

    MatchSide(String title) {
        this.title = title;
    }

    /** @return the side's name in an announcement */
    public String title() {
        return title;
    }

    /** @return the other side */
    public MatchSide other() {
        return this == A ? B : A;
    }
}
