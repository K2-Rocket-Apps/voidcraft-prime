package dev.voidcraft.domain.transporter;

import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.transporter.TransportFaultCode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * Plan section 12.3 and decision D-07: a Transporter console asks for a transport window on the shield region in its
 * beam's way, and the ship whose region it is opens it. Each ship has a policy: when it auto-approves (by default
 * outside a match, never during one) a request from her own crew or a friendly ship opens the window at once; otherwise
 * the request waits on her Tactical console, which approves or denies it, for {@value #REQUEST_TICKS} ticks. A window
 * opened for a request is bound to the requesting installation and closes early when its transport ends
 * ({@link TransportWindows#closeEnded}). A ship that is not friendly cannot ask.
 */
@CalledOn(ThreadRole.GAME)
public final class TransportWindowRequests {

    /** How long a request waits for Tactical, ticks. */
    public static final long REQUEST_TICKS = 200;
    /** How long a window opened for a request stays open at most, ticks (plan section 12.3: never over 200). */
    public static final int WINDOW_TICKS = 200;
    /** The most requests one ship holds at once. */
    public static final int MAX_PER_SHIP = 8;

    /**
     * One request waiting on a ship's Tactical console.
     *
     * @param id its id
     * @param windowShip the ship whose region is in the way
     * @param region the region
     * @param requester the requesting installation's ship
     * @param core its core
     * @param expires when it lapses
     */
    public record Request(long id, ShipKey windowShip, ShieldRegion region, ShipKey requester, ComponentKey core,
            long expires) {

        public Request {
            Objects.requireNonNull(windowShip, "windowShip");
            Objects.requireNonNull(region, "region");
            Objects.requireNonNull(requester, "requester");
            Objects.requireNonNull(core, "core");
        }
    }

    /** What opens a window for a request: {@link TransportWindows#openFor}, in production. */
    @FunctionalInterface
    public interface WindowOpener {
        /**
         * @param owner the ship whose region it is
         * @param region the region
         * @param ticks how long at most
         * @param tick the tick now
         * @param requester the requesting installation's ship
         * @param core its core
         * @return whether the region stood down
         */
        boolean openFor(ShipHandle owner, ShieldRegion region, int ticks, long tick, ShipKey requester,
                ComponentKey core);

        /**
         * @param windows the windows
         * @return an opener that stands the region down through them
         */
        static WindowOpener of(TransportWindows windows) {
            Objects.requireNonNull(windows, "windows");
            return (owner, region, ticks, tick, requester, core) -> windows.openFor(owner, region, ticks, tick,
                    requester, core).isAvailable();
        }
    }

    private final TransportOperations operations;
    private final WindowOpener windows;
    private final ShipDirectory directory;
    private final TransportAffiliation affiliation;
    private final BooleanSupplier matchLive;
    private final Map<ShipKey, Boolean> policy = new HashMap<>();
    private final Map<Long, Request> pending = new LinkedHashMap<>();
    private long nextId = 1;

    /**
     * @param operations the transport operations, for the region in a beam's way
     * @param windows what opens a window
     * @param directory the live ships
     * @param affiliation who is friendly to whom
     * @param matchLive whether a match is LIVE now, which turns the default policy off
     */
    public TransportWindowRequests(TransportOperations operations, WindowOpener windows, ShipDirectory directory,
            TransportAffiliation affiliation, BooleanSupplier matchLive) {
        this.operations = Objects.requireNonNull(operations, "operations");
        this.windows = Objects.requireNonNull(windows, "windows");
        this.directory = Objects.requireNonNull(directory, "directory");
        this.affiliation = Objects.requireNonNull(affiliation, "affiliation");
        this.matchLive = Objects.requireNonNull(matchLive, "matchLive");
    }

    /**
     * @param ship a ship
     * @return whether she auto-approves a friendly request: her own setting, else on outside a match and off in one
     *     (D-07)
     */
    public boolean autoApproves(ShipKey ship) {
        Boolean set = policy.get(Objects.requireNonNull(ship, "ship"));
        return set != null ? set : !matchLive.getAsBoolean();
    }

    /**
     * Sets a ship's policy (her Tactical console's AUTO key).
     *
     * @param ship the ship
     * @param autoApprove whether a friendly request opens at once
     */
    public void setPolicy(ShipKey ship, boolean autoApprove) {
        policy.put(Objects.requireNonNull(ship, "ship"), autoApprove);
    }

    /**
     * An installation asks for a window on the region its beam would cross.
     *
     * @param ship the installation's ship
     * @param core its core
     * @param tick the tick now
     * @return empty when a window opened or the request waits on Tactical, else why not
     */
    public Optional<TransportFaultCode> request(ShipHandle ship, ComponentKey core, long tick) {
        Optional<ShieldPathEvaluator.Blocking> blocking = operations.windowNeeded(ship, core);
        if (blocking.isEmpty()) {
            return Optional.of(TransportFaultCode.NO_TARGET);
        }
        ShipKey windowShip = blocking.get().ship();
        if (!windowShip.equals(ship.ship())
                && !(affiliation.friendly(windowShip, ship.ship()) && affiliation.friendly(ship.ship(), windowShip))) {
            // A window is never a hole for a ship that is not friendly (plan section 12.3).
            return Optional.of(TransportFaultCode.NOT_AUTHORIZED);
        }
        ShipResult<ShipHandle> owner = directory.resolve(windowShip);
        if (!owner.isAvailable()) {
            return Optional.of(TransportFaultCode.TARGET_NOT_READY);
        }
        if (autoApproves(windowShip)) {
            return open(owner.orElseThrow(), blocking.get().region(), ship.ship(), core, tick);
        }
        for (Request waiting : pending.values()) {
            if (waiting.requester().equals(ship.ship()) && waiting.core().equals(core)) {
                return Optional.empty();
            }
        }
        if (pending.values().stream().filter(waiting -> waiting.windowShip().equals(windowShip)).count()
                >= MAX_PER_SHIP) {
            return Optional.of(TransportFaultCode.RATE_LIMITED);
        }
        Request request = new Request(nextId++, windowShip, blocking.get().region(), ship.ship(), core,
                tick + REQUEST_TICKS);
        pending.put(request.id(), request);
        return Optional.empty();
    }

    /**
     * Her Tactical console answers a request.
     *
     * @param ship the ship whose region it is
     * @param request the request's id
     * @param approve whether to open it
     * @param tick the tick now
     * @return empty when answered, else why not
     */
    public Optional<TransportFaultCode> answer(ShipHandle ship, long request, boolean approve, long tick) {
        Request waiting = pending.get(request);
        if (waiting == null || !waiting.windowShip().equals(ship.ship()) || tick > waiting.expires()) {
            return Optional.of(TransportFaultCode.STALE_OPERATION);
        }
        pending.remove(request);
        return approve ? open(ship, waiting.region(), waiting.requester(), waiting.core(), tick) : Optional.empty();
    }

    /**
     * @param ship a ship
     * @return the requests waiting on her Tactical console, oldest first
     */
    public List<Request> pendingFor(ShipKey ship) {
        List<Request> mine = new ArrayList<>();
        for (Request waiting : pending.values()) {
            if (waiting.windowShip().equals(ship)) {
                mine.add(waiting);
            }
        }
        return mine;
    }

    /**
     * Lets lapsed requests go; once a tick.
     *
     * @param tick the tick now
     */
    public void tick(long tick) {
        pending.values().removeIf(waiting -> tick > waiting.expires());
    }

    /**
     * Forgets a retired ship: her policy, and requests to and from her.
     *
     * @param ship the ship
     */
    public void forget(ShipKey ship) {
        policy.remove(ship);
        pending.values().removeIf(waiting -> waiting.windowShip().equals(ship) || waiting.requester().equals(ship));
    }

    private Optional<TransportFaultCode> open(ShipHandle owner, ShieldRegion region, ShipKey requester,
            ComponentKey core, long tick) {
        return windows.openFor(owner, region, WINDOW_TICKS, tick, requester, core) ? Optional.empty()
                : Optional.of(TransportFaultCode.SHIELD_BLOCKED_PATH);
    }
}
