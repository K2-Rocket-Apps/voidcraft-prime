package dev.voidcraft.contract.profile;

/**
 * The server asking an authorized player's client to open the dashboard ({@code voidcraft:tps_open_v2}), after the
 * player typed {@code /vcprofile systems}, {@code ships}, {@code phases} or {@code ship <id>}.
 */
public record ProfileOpen(Tab tab, FocusKind focus, int focusId) {
    public enum Tab { SYSTEMS, SHIPS, PHASES }

    public ProfileOpen {
        if (tab == null || focus == null) {
            throw new IllegalArgumentException("invalid dashboard request");
        }
        new ProfileRequest(focus == FocusKind.NONE ? ProfileView.SUMMARY : ProfileView.OVERVIEW, focus, focusId, 0);
    }

    public static ProfileOpen of(Tab tab) {
        return new ProfileOpen(tab, FocusKind.NONE, 0);
    }
}
