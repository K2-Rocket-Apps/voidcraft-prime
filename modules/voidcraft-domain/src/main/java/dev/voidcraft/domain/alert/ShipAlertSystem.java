package dev.voidcraft.domain.alert;

import dev.voidcraft.model.alert.ShipAlertBook;
import dev.voidcraft.model.alert.ShipAlertCondition;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.alert.ShipAlertSubject;
import dev.voidcraft.model.alert.ShipAlertView;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The authoritative home of Issue #161's ship alerts: one {@link ShipAlertBook} per ship.
 *
 * <p>Every alert here derives from a committed outcome. Events arrive through {@link ShipAlertFeed},
 * which is subscribed to the domain's own commit hooks; conditions arrive as the complete set that
 * {@link ShipAlertConditions} read from already-committed views. Nothing a client sends reaches
 * this class, and nothing here steps a simulation system.
 *
 * <p>A ship's book exists only while the ship has something to say: a book that empties is
 * dropped, and a ship that leaves the active set is forgotten, so the map is bounded by the ships
 * currently in trouble rather than by every ship the server has ever seen.
 */
@CalledOn(ThreadRole.GAME)
public final class ShipAlertSystem {

    private final Map<ShipKey, ShipAlertBook> books = new LinkedHashMap<>();
    private long raised;
    private long heldOverflow;
    private int peakLive;

    /**
     * Records one committed event occurrence on one ship.
     *
     * @param ship the ship the alert is about
     * @param kind a raisable kind
     * @param subject the own-ship subject it names, if any
     * @param level the level its source reports
     * @param tick the committing tick
     */
    public void raise(
            ShipKey ship, ShipAlertKind kind, Optional<ShipAlertSubject> subject, AlertLevel level, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        ShipAlertBook book = books.computeIfAbsent(ship, ignored -> new ShipAlertBook());
        book.raise(kind, subject, level, tick.tick());
        raised++;
        peakLive = Math.max(peakLive, book.peakLive());
    }

    /**
     * Replaces one ship's held conditions with the set true now.
     *
     * @param ship the ship
     * @param current every condition true of it
     * @param tick the tick they were read on
     */
    public void replaceConditions(ShipKey ship, Collection<ShipAlertCondition> current, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(current, "current");
        Objects.requireNonNull(tick, "tick");
        ShipAlertBook book = books.get(ship);
        if (book == null) {
            if (current.isEmpty()) {
                return;
            }
            book = new ShipAlertBook();
            books.put(ship, book);
        }
        long overflowBefore = book.heldOverflow();
        book.replaceConditions(current, tick.tick());
        heldOverflow += book.heldOverflow() - overflowBefore;
        peakLive = Math.max(peakLive, book.peakLive());
    }

    /**
     * One ship's live alerts at a tick.
     *
     * @param ship the ship
     * @param tick the reading tick
     * @return its live alerts, nominal when it has none
     */
    public ShipAlertView view(ShipKey ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        ShipAlertBook book = books.get(ship);
        if (book == null) {
            return ShipAlertView.nominal();
        }
        ShipAlertView view = ShipAlertView.of(book.live(tick.tick()));
        if (book.isEmpty()) {
            books.remove(ship);
        }
        return view;
    }

    /**
     * Forgets every ship not in the active set.
     *
     * @param active the ships simulated this tick
     */
    public void retainOnly(Set<ShipKey> active) {
        Objects.requireNonNull(active, "active");
        books.keySet().removeIf(ship -> !active.contains(ship));
    }

    /** @return ships currently holding a book, for bounded diagnostics */
    public int trackedShips() {
        return books.size();
    }

    /** @return event occurrences recorded since start */
    public long raisedOccurrences() {
        return raised;
    }

    /** @return condition subjects counted over a kind's per-ship subject cap since start */
    public long heldOverflow() {
        return heldOverflow;
    }

    /** @return the most live alerts any one ship has held at once since start */
    public int peakLive() {
        return peakLive;
    }
}
