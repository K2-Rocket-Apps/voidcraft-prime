package dev.voidcraft.adapter.engine.client.net;

import dev.voidcraft.model.hull.HullView;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.hull.ShipNumberBlock;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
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
    private final Map<ShipId, Link> active = new HashMap<>();
    private long visit;
    private int lastNumber;
    private long dropped;

    /** Keep at most one unpublished revision per ship. Each update is a full immutable post-edit view. */
    private static final class Link {
        final long number;
        int incarnation;
        int version;
        boolean waiting = true;
        HullView pending;
        long jump;
        long restartTick;

        Link(long number, int incarnation, int version) {
            this.number = number;
            this.incarnation = incarnation;
            this.version = version;
        }

        boolean behind(HullView view) {
            return view.incarnation() < incarnation || view.hullVersion() < version;
        }

        void expect(int nextIncarnation, int nextVersion) {
            incarnation = nextIncarnation;
            version = nextVersion;
            pending = null;
            waiting = true;
        }

        void resume() {
            if (pending != null) {
                expect(pending.incarnation(), pending.hullVersion());
            }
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
        active.forEach((id, link) -> {
            if (link.waiting) {
                link.resume();
                requests.add(id);
            }
        });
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

    /** Clamp only this ship when it jumps. A move between worlds can keep the same incarnation. */
    public double poseTime(ShipId id, int incarnation, long tick, int next, boolean contact, long now) {
        HullView published = hulls.get(id);
        if (published == null || published.incarnation() != incarnation || tick < active.get(id).jump) {
            throw new IllegalArgumentException("pose outside the published ship incarnation");
        }
        return Math.max(active.get(id).jump, clock.poseTime(tick, next, contact, now));
    }

    /** Bind APPEAR immediately. The last section may arrive after another ship is already drawn. */
    public boolean reserve(long packetVisit, int connection, ShipId id, long number, int incarnation, int version) {
        if (!current(packetVisit)) {
            return false;
        }
        Objects.requireNonNull(id);
        if (number <= 0 || number >= ShipNumberBlock.LIMIT || incarnation < 0 || version < 0) {
            throw new IllegalArgumentException("invalid ship identity or version");
        }
        if (connection <= lastNumber || active.containsKey(id) || permanent.containsKey(number)) {
            throw new IllegalArgumentException("duplicate or retired ship identity");
        }
        links.put(connection, id);
        permanent.put(number, id);
        active.put(id, new Link(number, incarnation, version));
        lastNumber = connection;
        return true;
    }

    /** Bind a RESTART at its event tick, even when finishing the new hull takes several more bundles. */
    public boolean restart(long packetVisit, int connection, int incarnation, int version) {
        ShipId id = resolve(packetVisit, connection).orElse(null);
        if (id == null) {
            return false;
        }
        var link = active.get(id);
        int latest = link.pending == null ? link.version : link.pending.hullVersion();
        if (incarnation <= link.incarnation || version < latest) {
            return false;
        }
        link.expect(incarnation, version);
        link.restartTick = clock.newestTick();
        requests.remove(id);
        return true;
    }

    /** A cached hull can finish receiving in the same tick as its APPEAR. */
    public boolean appear(long packetVisit, int connection, HullView view) {
        return reserve(packetVisit, connection, view.ship(), view.number(), view.incarnation(), view.hullVersion())
                && snapshot(packetVisit, connection, view);
    }

    public boolean leave(long packetVisit, int connection) {
        ShipId id = resolve(packetVisit, connection).orElse(null);
        if (id == null) {
            return false;
        }
        links.remove(connection);
        permanent.remove(active.remove(id).number);
        hulls.remove(id);
        requests.remove(id);
        return true;
    }

    private Link link(long packetVisit, int connection, HullView next) {
        ShipId id = resolve(packetVisit, connection).orElse(null);
        if (id == null) {
            return null;
        }
        Link link = active.get(id);
        if (!id.equals(next.ship()) || link.number != next.number()) {
            throw new IllegalArgumentException("ship identity changed on an existing link");
        }
        return link;
    }

    /** Accept only consecutive edits. While streaming, keep the newest view behind the publication barrier. */
    public boolean update(long packetVisit, int connection, int from, HullView next) {
        Link link = link(packetVisit, connection, next);
        if (link == null || link.behind(next)) {
            return false;
        }
        if (from < 0 || next.hullVersion() <= from) {
            throw new IllegalArgumentException("invalid hull version interval");
        }
        ShipId id = next.ship();
        int expected = link.pending == null ? link.version : link.pending.hullVersion();
        if (next.hullVersion() <= expected) {
            return false;
        }
        if (next.incarnation() != link.incarnation || from != expected) {
            if (!link.waiting) {
                requests.add(id);
            }
            if (next.incarnation() > link.incarnation) {
                link.restartTick = clock.newestTick();
            }
            link.expect(next.incarnation(), next.hullVersion());
            return false;
        }
        if (link.waiting) {
            link.pending = next;
            return !hulls.containsKey(id);
        }
        link.version = next.hullVersion();
        hulls.put(id, next);
        return true;
    }

    /** A resend can have been captured before later contiguous edits. Publish them with the last piece. */
    public boolean snapshot(long packetVisit, int connection, HullView next) {
        Link link = link(packetVisit, connection, next);
        if (link == null) {
            return false;
        }
        ShipId id = next.ship();
        if (link.behind(next)) {
            if (link.waiting) {
                requests.add(id);
            }
            return false;
        }
        if (link.pending != null && next.hullVersion() < link.pending.hullVersion()) {
            if (next.incarnation() != link.pending.incarnation()) {
                link.resume();
                requests.add(id);
                return false;
            }
            next = link.pending;
        }
        HullView old = hulls.put(id, next);
        if (old != null && old.incarnation() != next.incarnation()) {
            link.jump = link.incarnation == next.incarnation() ? link.restartTick : clock.newestTick();
        }
        link.incarnation = next.incarnation();
        link.version = next.hullVersion();
        link.waiting = false;
        link.pending = null;
        requests.remove(id);
        return true;
    }

    /** A second hole during a resend can require a new request once the last piece arrives. */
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
