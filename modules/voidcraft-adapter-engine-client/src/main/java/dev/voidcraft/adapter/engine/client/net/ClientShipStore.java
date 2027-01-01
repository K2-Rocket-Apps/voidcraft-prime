package dev.voidcraft.adapter.engine.client.net;

import dev.voidcraft.model.hull.HullView;
import dev.voidcraft.model.hull.ShipId;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The client thread owns one store per connection. Wire numbers end here. Identical coordinates, section
 * numbers and even permanent numbers equal to another ship's wire number are all normal.
 */
public final class ClientShipStore {
    private final ShipPlaybackClock clock = new ShipPlaybackClock();
    private final Map<Integer, ShipId> links = new HashMap<>();
    private final Map<Long, ShipId> permanent = new HashMap<>();
    private final Map<ShipId, HullView> hulls = new HashMap<>();
    private final Set<ShipId> requests = new LinkedHashSet<>();
    private final Map<ShipId, Needed> missing = new HashMap<>();
    private long visit;
    private int lastNumber;
    private long dropped;

    private record Needed(int incarnation, int version) {
        boolean reachedBy(HullView view) {
            return view.incarnation() > incarnation
                    || view.incarnation() == incarnation && view.hullVersion() >= version;
        }
    }

    public ClientShipStore(long visit) {
        if (visit < 0) {
            throw new IllegalArgumentException("invalid initial visit");
        }
        this.visit = visit;
    }

    /** A continuous move keeps the connection, the hulls and the playback clock. */
    public void moveTo(long next) {
        if (next <= visit) {
            throw new IllegalArgumentException("world visits must increase");
        }
        visit = next;
        requests.addAll(missing.keySet());
    }

    private boolean current(long packetVisit) {
        if (packetVisit != visit) {
            dropped++;
            return false;
        }
        return true;
    }

    public long dropped() {
        return dropped;
    }

    public boolean bundle(long packetVisit, long tick, long now) {
        return current(packetVisit) && clock.accept(tick, now);
    }

    public double time(long now) {
        return clock.time(now);
    }

    public Optional<ShipId> resolve(long packetVisit, int connection) {
        return current(packetVisit) ? Optional.ofNullable(links.get(connection)) : Optional.empty();
    }

    public Optional<ShipId> permanent(long number) {
        return Optional.ofNullable(permanent.get(number));
    }

    public Optional<HullView> view(ShipId id) {
        return Optional.ofNullable(hulls.get(id));
    }

    /** Publish a complete first view only after checking all three keys. Never recycle a wire number. */
    public boolean appear(long packetVisit, int connection, HullView view) {
        if (!current(packetVisit)) {
            return false;
        }
        if (connection <= lastNumber || hulls.containsKey(view.ship()) || permanent.containsKey(view.number())) {
            throw new IllegalArgumentException("duplicate or retired ship identity");
        }
        links.put(connection, view.ship());
        permanent.put(view.number(), view.ship());
        hulls.put(view.ship(), view);
        lastNumber = connection;
        return true;
    }

    public boolean leave(long packetVisit, int connection) {
        ShipId id = resolve(packetVisit, connection).orElse(null);
        if (id == null) {
            return false;
        }
        links.remove(connection);
        permanent.remove(hulls.remove(id).number());
        missing.remove(id);
        requests.remove(id);
        return true;
    }

    private HullView previous(long packetVisit, int connection, HullView next) {
        ShipId id = resolve(packetVisit, connection).orElse(null);
        if (id == null) {
            return null;
        }
        HullView before = hulls.get(id);
        if (!id.equals(next.ship()) || before.number() != next.number()) {
            throw new IllegalArgumentException("ship identity changed on an existing link");
        }
        if (next.incarnation() < before.incarnation() || next.incarnation() == before.incarnation()
                && next.hullVersion() < before.hullVersion()) {
            return null;
        }
        return before;
    }

    /** A cell update may span several versions but must start at the published one. */
    public boolean update(long packetVisit, int connection, int from, HullView next) {
        HullView before = previous(packetVisit, connection, next);
        if (before == null) {
            return false;
        }
        if (from < 0 || next.hullVersion() <= from) {
            throw new IllegalArgumentException("invalid hull version interval");
        }
        ShipId id = next.ship();
        if (next.incarnation() == before.incarnation() && next.hullVersion() == before.hullVersion()) {
            return false;
        }
        if (before.incarnation() != next.incarnation() || from != before.hullVersion() || missing.containsKey(id)) {
            Needed gap = missing.get(id);
            if (gap == null) {
                requests.add(id);
            }
            if (gap == null || gap.reachedBy(next)) {
                missing.put(id, new Needed(next.incarnation(), next.hullVersion()));
            }
            return false;
        }
        hulls.put(id, next);
        return true;
    }

    /** Keep the old view visible until the replacement and edits since its capture have caught up. */
    public boolean snapshot(long packetVisit, int connection, HullView next) {
        if (previous(packetVisit, connection, next) == null) {
            return false;
        }
        ShipId id = next.ship();
        Needed gap = missing.get(id);
        if (gap != null && !gap.reachedBy(next)) {
            return false;
        }
        missing.remove(id);
        requests.remove(id);
        hulls.put(id, next);
        return true;
    }

    /** At most one request is sent per outstanding gap on this visit. */
    public Optional<ShipId> request() {
        var iterator = requests.iterator();
        if (!iterator.hasNext()) {
            return Optional.empty();
        }
        ShipId id = iterator.next();
        iterator.remove();
        return Optional.of(id);
    }
}
