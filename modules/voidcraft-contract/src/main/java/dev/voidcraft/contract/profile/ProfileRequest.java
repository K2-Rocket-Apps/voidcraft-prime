package dev.voidcraft.contract.profile;

import dev.voidcraft.model.profile.TickWork;

/** Select a timed row by profiler alias, never a world or station identity. */
public record ProfileRequest(ProfilePage view, int selector, int page, int requestId) {
    public ProfileRequest(ProfilePage view, int selector, int page) {
        this(view, selector, page, 0);
    }

    public ProfileRequest forRequest(int id) {
        return new ProfileRequest(view, selector, page, id);
    }

    public ProfileRequest {
        if (view == null || page < 0 || page >= 22 || selector < 0
                || view == ProfilePage.SYSTEM && selector >= TickWork.values().length
                || view == ProfilePage.SHIP && selector == 0
                || view != ProfilePage.SHIP && view != ProfilePage.SYSTEM && selector != 0
                || (view == ProfilePage.OFF || view == ProfilePage.SUMMARY) && page != 0) {
            throw new IllegalArgumentException("invalid timing request");
        }
    }

    public static ProfileRequest of(ProfilePage view) {
        return new ProfileRequest(view, 0, 0);
    }

    public boolean detailed() {
        return view != ProfilePage.SUMMARY && view != ProfilePage.OFF;
    }
}
