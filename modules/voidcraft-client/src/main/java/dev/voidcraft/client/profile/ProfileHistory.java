package dev.voidcraft.client.profile;

import dev.voidcraft.contract.profile.ProfileFrame;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.List;

/** One frame per reporting interval. Unavailable intervals are never extrapolated. */
public final class ProfileHistory {
    public enum State { WARMING, LIVE, STALE, FROZEN, DENIED }

    private final ArrayDeque<ProfileFrame> live = new ArrayDeque<>(300);
    private List<ProfileFrame> frozen;
    private long last, freezeTime;
    private int request;

    public void expect(int requestId) {
        clear();
        request = requestId;
    }
    private boolean denied, expired;

    public void accept(ProfileFrame frame, long now) {
        if (frame.requestId() != request) {
            return;
        }
        if (frame.denied()) {
            clear();
            denied = true;
            return;
        }
        if (!live.isEmpty() && frame.generation() > live.getLast().generation()) {
            clear();
        }
        if (denied || !live.isEmpty() && frame.generation() < live.getLast().generation()) {
            return;
        }
        if (!live.isEmpty() && (frame.sequence() <= live.getLast().sequence()
                || frame.millis() <= live.getLast().millis())) {
            return;
        }
        expired = false;
        last = now;
        if (live.size() >= 300) {
            live.removeFirst();
        }
        live.addLast(frame);
    }

    public void freeze() {
        freezeTime = last;
        frozen = frozen == null && !live.isEmpty() ? List.copyOf(live) : null;
    }

    public void clear() {
        frozen = null;
        live.clear();
        denied = expired = false;
    }

    public Collection<ProfileFrame> samples() {
        return frozen == null ? java.util.Collections.unmodifiableCollection(live) : frozen;
    }

    public ProfileFrame latest() {
        return frozen == null ? live.peekLast() : frozen.get(frozen.size() - 1);
    }

    public long age(long now) {
        return Math.max(0, now - (frozen == null ? last : freezeTime));
    }

    public State state(long now) {
        if (denied) {
            return State.DENIED;
        }
        if (expired || !live.isEmpty() && now - last >= 12_000) {
            clear();
            expired = true;
            return State.STALE;
        }
        if (live.isEmpty() || latest().summary().one() == 0) {
            return State.WARMING;
        }
        if (now - last > 3_000) {
            return State.STALE;
        }
        return frozen != null ? State.FROZEN : State.LIVE;
    }
}
