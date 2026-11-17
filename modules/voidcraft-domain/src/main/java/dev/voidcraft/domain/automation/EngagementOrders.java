package dev.voidcraft.domain.automation;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.automation.EngagementRules;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The ENGAGE ALL orders a drain applied, waiting for the automation to act on them (ADR-0087).
 *
 * <p>The station handler that applies {@code weapon.set_engage_all} lives in this module and the
 * automation that seats itself at the Helm and Tactical lives in {@code voidcraft-application}, which
 * this module cannot see: this is the hand-off between them. It holds at most one order per ship — the
 * last one applied, since the kind is desired state — and at most {@value #MAXIMUM_SHIPS} ships, and the
 * automation drains it once a tick, straight after the drain that filled it.
 */
@CalledOn(ThreadRole.GAME)
public final class EngagementOrders implements dev.voidcraft.domain.ship.ShipLifecycleListener {

    /** The most ships with an order waiting at once; a flood beyond it keeps the oldest. */
    public static final int MAXIMUM_SHIPS = 256;

    private final Map<ShipKey, EngagementOrder> waiting = new LinkedHashMap<>();
    private final java.util.Set<ShipKey> nullstarEnabled = new java.util.HashSet<>();
    private final java.util.Set<ShipKey> engaging = new java.util.HashSet<>();

    /** Records whether an engagement currently holds this ship's Tactical role. */
    public void setEngaging(ShipKey ship, boolean active) {
        if (active) {
            engaging.add(Objects.requireNonNull(ship, "ship"));
        } else {
            engaging.remove(Objects.requireNonNull(ship, "ship"));
        }
    }

    /** Whether an active engagement allows a Tactical watcher to change its opt-in. */
    public boolean engaging(ShipKey ship) {
        return engaging.contains(Objects.requireNonNull(ship, "ship"));
    }

    /** Whether this ship has opted into automatic Nullstar fire. */
    public boolean nullstarEnabled(ShipKey ship) {
        return nullstarEnabled.contains(Objects.requireNonNull(ship, "ship"));
    }

    /** Toggle the opt-in, bounded by the same ship limit as engagement orders. */
    public boolean toggleNullstar(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        if (nullstarEnabled.remove(ship)) {
            return true;
        }
        if (nullstarEnabled.size() >= MAXIMUM_SHIPS) {
            return false;
        }
        nullstarEnabled.add(ship);
        return true;
    }

    @Override
    public void onLifecycleTransition(dev.voidcraft.model.ship.ShipLifecycleTransition transition) {
        engaging.remove(transition.before().ship());
        engaging.remove(transition.after().ship());
        nullstarEnabled.remove(transition.before().ship());
        nullstarEnabled.remove(transition.after().ship());
    }

    /**
     * One order: who gave it, from which seat, and what it asked.
     *
     * @param ship the ship's incarnation the order names
     * @param engage true to engage, false to stand down
     * @param rules which contacts it may choose
     * @param actor who ordered it; the automation's seats act in that actor's name
     * @param requester the seat that ordered it, whose lease the automation takes; empty for a
     *     developer order, which comes from no seat
     * @param station the station the order was given at, empty for a developer order
     * @param tick when it was applied
     * @param pursue a pursuit's ship, named by a developer order (ADR-0106); empty for a seat's order, whose
     *     pursuit is the seat's own designation, and for every other rule
     */
    public record EngagementOrder(
            ShipHandle ship,
            boolean engage,
            EngagementRules rules,
            ActorKey actor,
            Optional<SessionKey> requester,
            Optional<StationId> station,
            TickStamp tick,
            Optional<ShipKey> pursue) {

        /**
         * An order naming no pursuit ship.
         *
         * @param ship the ship's incarnation the order names
         * @param engage true to engage, false to stand down
         * @param rules which contacts it may choose
         * @param actor who ordered it
         * @param requester the seat that ordered it
         * @param station the station the order was given at
         * @param tick when it was applied
         */
        public EngagementOrder(ShipHandle ship, boolean engage, EngagementRules rules, ActorKey actor,
                Optional<SessionKey> requester, Optional<StationId> station, TickStamp tick) {
            this(ship, engage, rules, actor, requester, station, tick, Optional.empty());
        }

        public EngagementOrder {
            Objects.requireNonNull(pursue, "pursue");
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(rules, "rules");
            Objects.requireNonNull(actor, "actor");
            Objects.requireNonNull(requester, "requester");
            Objects.requireNonNull(station, "station");
            Objects.requireNonNull(tick, "tick");
            if (requester.isPresent() != station.isPresent()) {
                throw new IllegalArgumentException("a seat's order names its station, and only a seat's");
            }
        }
    }

    /**
     * Records an order, replacing any still waiting for the same ship.
     *
     * @param order the order
     * @return true when it was recorded; false only when {@value #MAXIMUM_SHIPS} other ships are waiting
     */
    public boolean submit(EngagementOrder order) {
        Objects.requireNonNull(order, "order");
        ShipKey ship = order.ship().ship();
        if (!waiting.containsKey(ship) && waiting.size() >= MAXIMUM_SHIPS) {
            return false;
        }
        waiting.put(ship, order);
        return true;
    }

    /**
     * Every waiting order, oldest ship first, and forgets them.
     *
     * @return the orders
     */
    public List<EngagementOrder> drain() {
        if (waiting.isEmpty()) {
            return List.of();
        }
        List<EngagementOrder> orders = new ArrayList<>(waiting.values());
        waiting.clear();
        return orders;
    }

    /** @return how many ships have an order waiting */
    public int size() {
        return waiting.size();
    }
}
