package dev.voidcraft.contract.profile;

import dev.voidcraft.model.profile.TickWork;

/**
 * One subscription. A focus names a profiler ship alias or a {@link TickWork} ordinal, never a world or station
 * identity, and is allowed only with {@link ProfileView#OVERVIEW}.
 */
public record ProfileRequest(ProfileView view, FocusKind focus, int focusId, int requestId) {
    public ProfileRequest {
        if (view == null || focus == null || focusId < 0
                || focus != FocusKind.NONE && view != ProfileView.OVERVIEW
                || focus == FocusKind.NONE && focusId != 0
                || focus == FocusKind.SHIP && focusId == 0
                || focus == FocusKind.SYSTEM && focusId >= TickWork.values().length) {
            throw new IllegalArgumentException("invalid timing request");
        }
    }

    public static ProfileRequest of(ProfileView view) {
        return new ProfileRequest(view, FocusKind.NONE, 0, 0);
    }

    public static ProfileRequest focus(FocusKind focus, int id) {
        return new ProfileRequest(ProfileView.OVERVIEW, focus, id, 0);
    }

    public ProfileRequest forRequest(int id) {
        return new ProfileRequest(view, focus, focusId, id);
    }

    /** @return true when the request needs the profiler grant */
    public boolean detailed() {
        return view == ProfileView.OVERVIEW;
    }
}
