package dev.voidcraft.application.station;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * The seats a physical console leaves because their screens closed, and when.
 *
 * <p><b>Why a closed screen's seat is left a tick late.</b> A press and the close that follows it can arrive between
 * the same two ticks, and the station pipeline decides the press at the next tick's start: leaving at once would close
 * the session first and drop the press as {@code LIFECYCLE_INVALIDATED} (a lone operator's ENERGIZE SELF, then Esc).
 * So a closed screen's seat is left on the console's next tick, after that drain; using the console again before then
 * keeps the seat.
 *
 * <p><b>Why a screen that closes while the same console opens again is no leave.</b> Opening a menu closes the one the
 * player has open first (vanilla's {@code ServerPlayer.openMenu}), and that old menu's close is reported exactly as a
 * player's own. When the old menu is this console's own (a client that hid its screen without closing it, and the
 * player used the console again), that report came after the new seat was taken, so the next tick left the seat just
 * given: the screen stayed open over no session and every press was refused (the owner's chase of 2027-01-01, ten
 * ENGAGE presses). A close reported between {@link #reopening} and {@link #reopened} is therefore the screen being
 * replaced, and is not a leave; a reopen whose new screen did not open is one.
 *
 * <p>Opening <i>another</i> console still gives this one's seat up: the other console's reopen is not this one's, so
 * this console's old menu's close is a leave here as always. Not thread-safe: one console's, on the server thread.
 */
@CalledOn(ThreadRole.GAME)
public final class ConsoleSeatLeaves {

    /** The seats whose screens closed, by the level time they closed at. */
    private final Map<ActorKey, Long> pending = new HashMap<>();
    /** The operators this console is opening again right now. */
    private final Set<ActorKey> reopening = new HashSet<>();

    /**
     * A use of this console, in the order a physical console takes it: the reopen is marked, the operator is seated,
     * and only then is the screen opened, which first closes the screen they have open ({@link #closed} of the
     * console whose screen that was); then the reopen is over, and a seat held with no screen of this console open
     * over it is left as a closed screen's is.
     *
     * @param actor the operator
     * @param seat seats them; whether they are seated
     * @param open opens this console's screen for them; whether it opened
     * @param holdsSeat whether they hold a seat here now
     * @param now the level time
     * @return whether they were seated
     */
    public boolean use(ActorKey actor, BooleanSupplier seat, BooleanSupplier open, BooleanSupplier holdsSeat,
            long now) {
        reopening(actor);
        boolean opened = false;
        try {
            if (!seat.getAsBoolean()) {
                return false;
            }
            // Opened again before the closed screen's seat was left: keep that seat.
            seated(actor);
            opened = open.getAsBoolean();
            return true;
        } finally {
            reopened(actor, opened || !holdsSeat.getAsBoolean(), now);
        }
    }

    /**
     * The operator uses this console again: until {@link #reopened}, a screen of theirs that closes is the one the new
     * screen replaces.
     *
     * @param actor the operator
     */
    public void reopening(ActorKey actor) {
        reopening.add(Objects.requireNonNull(actor, "actor"));
    }

    /**
     * The operator holds a seat here again: a leave still pending from a screen closed before is taken back.
     *
     * @param actor the operator
     */
    public void seated(ActorKey actor) {
        pending.remove(Objects.requireNonNull(actor, "actor"));
    }

    /**
     * The reopen is over.
     *
     * @param actor the operator
     * @param screenOpen whether this console's new screen is open for them now
     * @param now the level time
     * @return whether the seat is now to be left, because no screen of this console is open over it
     */
    public boolean reopened(ActorKey actor, boolean screenOpen, long now) {
        Objects.requireNonNull(actor, "actor");
        reopening.remove(actor);
        if (!screenOpen) {
            pending.put(actor, now);
            return true;
        }
        return false;
    }

    /**
     * A screen of this console closed.
     *
     * @param actor the operator whose screen it was
     * @param now the level time
     * @return whether their seat is now to be left on the console's next tick: false when the close is the screen this
     *     console's own reopen replaces
     */
    public boolean closed(ActorKey actor, long now) {
        Objects.requireNonNull(actor, "actor");
        if (reopening.contains(actor)) {
            return false;
        }
        pending.put(actor, now);
        return true;
    }

    /**
     * The seats to leave now, forgotten here as they are returned.
     *
     * @param now the level time
     * @param all every pending seat (the console is unloading or broken), not only those closed before {@code now}
     * @return the operators, in no particular order
     */
    public List<ActorKey> due(long now, boolean all) {
        if (pending.isEmpty()) {
            return List.of();
        }
        List<ActorKey> due = new ArrayList<>();
        for (Map.Entry<ActorKey, Long> seat : List.copyOf(pending.entrySet())) {
            if (all || now > seat.getValue()) {
                pending.remove(seat.getKey());
                due.add(seat.getKey());
            }
        }
        return due;
    }

    /** @return whether no seat is waiting to be left */
    public boolean isEmpty() {
        return pending.isEmpty();
    }
}
