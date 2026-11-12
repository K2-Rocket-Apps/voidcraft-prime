package dev.voidcraft.domain.transporter;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;

/**
 * The transporter's request limits (plan section 4.5, PROPOSED): at most {@value #REQUESTS_PER_WINDOW} transporter
 * requests in {@value #REQUEST_WINDOW_TICKS} ticks a player, one new operation an installation every
 * {@value #OPERATION_TICKS} ticks, and {@value #COMMUNICATOR_REQUESTS} communicator requests in
 * {@value #COMMUNICATOR_WINDOW_TICKS} ticks a player. Over a limit the request is {@code RATE_LIMITED}. Memory is
 * bounded: windows older than their length are dropped as they are passed, and at most {@value #MAX_KEYS} keys are
 * kept of each kind.
 */
@CalledOn(ThreadRole.GAME)
public final class TransportRequestLimits {

    /** Transporter requests a player may make in a window. */
    public static final int REQUESTS_PER_WINDOW = 10;
    /** That window: one second. */
    public static final int REQUEST_WINDOW_TICKS = 20;
    /** The fewest ticks between two operations an installation starts. */
    public static final int OPERATION_TICKS = 10;
    /** Communicator requests a player may make in a window. */
    public static final int COMMUNICATOR_REQUESTS = 4;
    /** That window: five seconds. */
    public static final int COMMUNICATOR_WINDOW_TICKS = 100;
    /** The most players or installations each limit remembers. */
    public static final int MAX_KEYS = 4_096;

    private final Map<Object, Deque<Long>> requests = new HashMap<>();
    private final Map<Object, Deque<Long>> communicator = new HashMap<>();
    private final Map<Installation, Long> operations = new HashMap<>();

    private record Installation(ShipKey ship, ComponentKey core) {
    }

    /**
     * @param player who asks: a player's or crew actor's identity
     * @param tick the tick now
     * @return whether the request is admitted, counting it if so
     */
    public boolean admitRequest(Object player, long tick) {
        return admit(requests, Objects.requireNonNull(player, "player"), tick, REQUESTS_PER_WINDOW,
                REQUEST_WINDOW_TICKS);
    }

    /**
     * @param player the communicator's holder
     * @param tick the tick now
     * @return whether the communicator request is admitted, counting it if so
     */
    public boolean admitCommunicator(Object player, long tick) {
        return admit(communicator, Objects.requireNonNull(player, "player"), tick, COMMUNICATOR_REQUESTS,
                COMMUNICATOR_WINDOW_TICKS);
    }

    /**
     * @param ship the installation's ship
     * @param core its core
     * @param tick the tick now
     * @return whether the installation may start an operation now, marking it if so
     */
    public boolean admitOperation(ShipKey ship, ComponentKey core, long tick) {
        Installation key = new Installation(ship, core);
        Long last = operations.get(key);
        if (last != null && tick - last < OPERATION_TICKS && tick >= last) {
            return false;
        }
        if (operations.size() >= MAX_KEYS && last == null) {
            operations.values().removeIf(at -> tick - at >= OPERATION_TICKS);
            if (operations.size() >= MAX_KEYS) {
                return false;
            }
        }
        operations.put(key, tick);
        return true;
    }

    private static boolean admit(Map<Object, Deque<Long>> windows, Object key, long tick, int limit, int length) {
        Deque<Long> window = windows.get(key);
        if (window == null) {
            if (windows.size() >= MAX_KEYS) {
                prune(windows, tick, length);
                if (windows.size() >= MAX_KEYS) {
                    return false;
                }
            }
            window = new ArrayDeque<>();
            windows.put(key, window);
        }
        while (!window.isEmpty() && (tick - window.peekFirst() >= length || window.peekFirst() > tick)) {
            window.pollFirst();
        }
        if (window.size() >= limit) {
            return false;
        }
        window.addLast(tick);
        return true;
    }

    private static void prune(Map<Object, Deque<Long>> windows, long tick, int length) {
        for (Iterator<Deque<Long>> each = windows.values().iterator(); each.hasNext();) {
            Deque<Long> window = each.next();
            if (window.isEmpty() || tick - window.peekLast() >= length) {
                each.remove();
            }
        }
    }
}
