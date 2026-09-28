package dev.voidcraft.domain.viewscreen;

import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.viewscreen.ViewerRequest;
import dev.voidcraft.model.viewscreen.ViewerSelection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The one main-viewer selection each ship holds, owned by the server (ADR-0078 D3).
 *
 * <p>The main viewer is shared: everyone on a bridge sees the same screen, so what it shows is a fact
 * about the ship, not about a player. Officers change it through a console's seat — the command
 * pipeline admits the press against that seat's own lease, and {@code ViewerRequestHandler} applies it
 * here with a {@link ViewerOrigin#SERVER} origin. A {@link ViewerOrigin#CLIENT} origin is refused.
 *
 * <p>A ship nobody has touched has no entry and shows its default view
 * ({@link ViewerSelection#DEFAULT}). {@link ViewerRequest#RESET} removes the entry again. The book
 * holds at most one small record per ship and forgets a ship when it retires.
 *
 * <p>Persistence: the viewscreen tiles save the selection they last showed, and the first tile to tick
 * after a restart restores it here ({@link #restore}), so a restart does not change what the screen
 * shows. A ship is restored at most once per run, and never after an officer has pressed anything on
 * it in this run — a RESET included, which leaves no entry behind but must not let the tiles' older
 * saves put the view back.
 */
@CalledOn(ThreadRole.GAME)
public final class ViewerSelectionBook implements ShipLifecycleListener {

    private final Map<ShipKey, ViewerSelection> selections = new HashMap<>();
    /** Ships whose selection this run has decided, by a press or by a restore: no later restore. */
    private final Set<ShipKey> settled = new HashSet<>();

    /**
     * What a ship's viewer has been asked to show.
     *
     * @param ship the ship
     * @return its selection, {@link ViewerSelection#DEFAULT} when nobody has changed it
     */
    public ViewerSelection selection(ShipKey ship) {
        return selections.getOrDefault(Objects.requireNonNull(ship, "ship"), ViewerSelection.DEFAULT);
    }

    /**
     * Whether an officer has changed a ship's viewer in this run.
     *
     * @param ship the ship
     * @return the selection when one was made or restored, empty for a ship on its default
     */
    public Optional<ViewerSelection> explicit(ShipKey ship) {
        return Optional.ofNullable(selections.get(Objects.requireNonNull(ship, "ship")));
    }

    /**
     * Applies one press to a ship's viewer.
     *
     * @param origin who is asking; a client is refused
     * @param ship the ship
     * @param request the press
     * @return the selection afterwards, empty when the request was refused
     */
    public Optional<ViewerSelection> request(ViewerOrigin origin, ShipKey ship, ViewerRequest request) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(request, "request");
        if (origin != ViewerOrigin.SERVER) {
            return Optional.empty();
        }
        settled.add(ship);
        ViewerSelection next = selection(ship).apply(request);
        if (next.equals(ViewerSelection.DEFAULT)) {
            selections.remove(ship);
        } else {
            selections.put(ship, next);
        }
        return Optional.of(next);
    }

    /**
     * Restores a selection a viewscreen saved, when this run has none for the ship.
     *
     * @param origin who is restoring; a client is refused
     * @param ship the ship
     * @param saved the selection the tile saved
     * @return true when it was restored
     */
    public boolean restore(ViewerOrigin origin, ShipKey ship, ViewerSelection saved) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(saved, "saved");
        if (origin != ViewerOrigin.SERVER || settled.contains(ship) || saved.equals(ViewerSelection.DEFAULT)) {
            return false;
        }
        settled.add(ship);
        selections.put(ship, saved);
        return true;
    }

    /**
     * Forgets a ship's selection.
     *
     * @param ship the ship
     */
    public void forget(ShipKey ship) {
        selections.remove(Objects.requireNonNull(ship, "ship"));
        settled.remove(ship);
    }

    /**
     * How many ships have a selection of their own.
     *
     * @return the count
     */
    public int size() {
        return selections.size();
    }

    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        if (transition.to() == ShipLifecycleState.RETIRED) {
            forget(transition.after().ship());
        }
    }
}
