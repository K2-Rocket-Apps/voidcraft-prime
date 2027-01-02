package dev.voidcraft.client.profile;

import dev.voidcraft.contract.profile.FocusKind;
import dev.voidcraft.contract.profile.ProfileRequest;
import dev.voidcraft.contract.profile.ProfileView;

/**
 * Which view the client asks for. It asks for the operator view; once the server refuses it, it stays on the public
 * view (no flashing between the two) and asks again every {@link #RETRY} ms, and at once when the player turns the
 * overlay on or opens a screen.
 */
public final class SubscriptionPlan {
    public static final long RETRY = 30_000;
    private boolean limited;
    private long retryAt;
    private FocusKind focus = FocusKind.NONE;
    private int focusId;

    /** @throws IllegalArgumentException for an id the kind cannot have */
    public void focus(FocusKind kind, int id) {
        ProfileRequest.focus(kind == null ? FocusKind.NONE : kind, id);
        focus = kind == null ? FocusKind.NONE : kind;
        focusId = id;
    }

    public FocusKind focusKind() {
        return focus;
    }

    public int focusId() {
        return focusId;
    }

    public void refused(long now) {
        limited = true;
        retryAt = now + RETRY;
    }

    public void granted() {
        limited = false;
    }

    public void retryNow() {
        retryAt = 0;
    }

    public boolean limited() {
        return limited;
    }

    public void reset() {
        limited = false;
        retryAt = 0;
        focus = FocusKind.NONE;
        focusId = 0;
    }

    public ProfileRequest next(boolean wanted, long now) {
        if (!wanted) {
            return ProfileRequest.of(ProfileView.OFF);
        }
        if (limited && now < retryAt) {
            return ProfileRequest.of(ProfileView.SUMMARY);
        }
        return ProfileRequest.focus(focus, focusId);
    }
}
