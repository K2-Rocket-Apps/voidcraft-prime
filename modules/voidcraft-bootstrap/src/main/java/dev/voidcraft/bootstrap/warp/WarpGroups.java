package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.domain.warp.BubbleSlots;
import dev.voidcraft.domain.warp.WarpRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

/**
 * Ships that go to warp together go as one, like the Movie (the owner's order of 2026-12-29): one corridor place for
 * the group, each ship in her place in it, leaving and dropping out each on her beat after the leader.
 *
 * <p>Ships go together when they engage on the same lane in the same kind of warp within {@link #JOIN_TICKS} of the
 * group's first and within {@link #JOIN_METRES} of one of its ships, while the first has not yet gone: the ships of
 * one scenario order, engaged on one tick, and players' ships engaged a moment apart side by side. The first to engage
 * leads, place 0; at most {@link #MAX_SHIPS}.
 *
 * <p>Places are the Movie's ({@code movie.js}'s {@code SL}): to her right, up and back, in lengths of the group's
 * longest ship, widened all together when two hulls would come nearer than their sizes and {@link #GAP_METRES}. At the
 * far end they come out in the same shape, {@link #ARRIVAL_SPREAD} wider. One that leaves the group leaves the others
 * in their places.
 *
 * <p>Beats count from the leader's real snap, the tick she has gone, not the tick her move was asked for: a leader
 * held for her corridor's chunks holds them all, and none goes before her (seen live, 2026-12-29: one counted gone
 * when only queued, 51 ticks before she went, let all seven go within a few ticks of her). Each goes on her own beat
 * from that snap, so one held in the middle holds nobody behind her. A leader held past the runtime's limit, or one who
 * has left the group before she went, is not waited for: the first of the rest to go sets the beat the others keep.
 *
 * <p>A group goes at one speed: its slowest ship's warp factor (ADR-0185), so that none of them is flown past what her
 * own coils or core reach, and every one drops out on her beat after the leader as she would at her own.
 *
 * <p>ADR-0187: a chaser who catches a ship in transit comes into that ship's group by a second door,
 * {@link #boarded}, as a guest: after the snap, at a fixed place off the bubble ({@link BubbleSlots}), never one of the
 * Movie's places, and without widening anyone already in it. A host with no group of her own leads one made for her.
 * Guests take the lowest free place from 1, so a group stays within {@link #MAX_SHIPS} places for the crews' wire.
 *
 * <p>Pure; the server thread's; held in memory. Bounded by the ships in warp.
 */
final class WarpGroups {

    /** The most ships one group holds. */
    static final int MAX_SHIPS = 7;
    /** How soon after the group's first a ship must engage to go with it: 3 s. */
    static final long JOIN_TICKS = 60;
    /** How near one of the group's ships she must be when she engages, metres. */
    static final double JOIN_METRES = 600;
    /** The least room between two hulls of a group, beyond their sizes, metres. */
    static final double GAP_METRES = 12;
    /** How much wider they come out than they went: the Movie's {@code spread()}. */
    static final double ARRIVAL_SPREAD = 1.7;
    /** The shortest length the places are measured in: the Movie's {@code La}'s floor. */
    static final double LEAST_UNIT = 20;
    /** Each place: to her right, up and back, in lengths. */
    private static final double[][] PLACES = {{0, 0, 0}, {1.25, .16, .5}, {-1.25, -.12, .6}, {.66, .86, 1.35},
        {-.66, -.82, 1.45}, {1.9, -.5, 2.1}, {-1.9, .55, 2.2}};

    /**
     * @param way the kind of warp
     * @param place her place
     * @return how long after the leader she snaps into the lane, ticks: 0.34 s a place, Riptide's 0.2 s
     */
    static long leaveBeatTicks(Warp.Kind way, int place) {
        return (long) place * (way == Warp.Kind.RIPTIDE ? 4 : 7);
    }

    /**
     * @param way the kind of warp
     * @param place her place
     * @return how long after the leader she drops out, ticks: 0.6 s a place, transwarp's 0.14 s, Riptide's 0.42 s
     */
    static long dropBeatTicks(Warp.Kind way, int place) {
        return (long) place * switch (way) {
            case TRANSWARP -> 3;
            case RIPTIDE -> 8;
            default -> 12;
        };
    }

    /**
     * @param centre the group's place
     * @param forward the lane's direction, a horizontal unit vector
     * @param offset to her right, up and back, metres
     * @return where that is
     */
    static WorldPoint at(WorldPoint centre, WorldVector forward, double[] offset) {
        // Her right is forward across up: going south (+z), west (-x).
        double rightX = -forward.z();
        double rightZ = forward.x();
        return new WorldPoint(centre.x() + rightX * offset[0] - forward.x() * offset[2], centre.y() + offset[1],
                centre.z() + rightZ * offset[0] - forward.z() * offset[2]);
    }

    /** What a ship of a group, her spin-up done, is to do now. */
    enum Go {
        /** Go now: the leader, one on her beat, or one whose leader has left the group. */
        NOW,
        /** Hold: the leader has not gone, or her beat after the leader's snap has not come. */
        WAIT,
        /** Go without the leader, held past the limit: she sets the beat for the rest. */
        WITHOUT_LEADER
    }

    /**
     * One ship of a group.
     *
     * @param side the side she came in on, for a guest; empty for a ship that went with the group
     * @param fixed a guest's place off the bubble, to the leader's right, up and back, metres; empty otherwise
     */
    private record Member(ShipKey ship, int place, double length, double radius, WorldPoint from,
            Optional<BubbleSlots.Side> side, Optional<double[]> fixed) {
        Member(ShipKey ship, int place, double length, double radius, WorldPoint from) {
            this(ship, place, length, radius, from, Optional.empty(), Optional.empty());
        }
    }

    /** One group: its lane, its kind of warp, its ships in their places. */
    static final class Group {
        private final String lane;
        private final Warp.Kind way;
        private final long formed;
        private final Map<ShipKey, Member> members = new LinkedHashMap<>();
        private int nextPlace;
        private double unit = LEAST_UNIT;
        private double widen = 1;
        private OptionalLong snapped = OptionalLong.empty();
        private OptionalLong end = OptionalLong.empty();
        private Optional<WarpRecord> timing = Optional.empty();
        private final Map<ShipKey, Integer> factors = new HashMap<>();
        private final Map<ShipKey, Long> went = new HashMap<>();
        private boolean changed = true;

        private Group(String lane, Warp.Kind way, long formed) {
            this.lane = lane;
            this.way = way;
            this.formed = formed;
        }

        /** @return its kind of warp */
        Warp.Kind way() {
            return way;
        }

        /** @return the ship in place 0, while she is in it; otherwise the lowest place left */
        ShipKey leader() {
            return members.values().iterator().next().ship();
        }

        /** @return whether its first ship is still in it */
        boolean led() {
            return members.values().stream().anyMatch(m -> m.place() == 0);
        }

        /**
         * @param ship a ship of it
         * @return her place, or -1 when she is not in it
         */
        int place(ShipKey ship) {
            Member m = members.get(ship);
            return m == null ? -1 : m.place();
        }

        /** @return its ships, in their places */
        List<ShipKey> members() {
            return List.copyOf(members.keySet());
        }

        /** @return the length its places are measured in, metres: its longest ship's */
        double unit() {
            return unit;
        }

        /**
         * @param place a place
         * @param spread 1 in the lane, {@link #ARRIVAL_SPREAD} coming out
         * @return the place to the leader's right, up and back, metres
         */
        double[] offset(int place, double spread) {
            double[] p = PLACES[place];
            return new double[] {p[0] * unit * spread * widen, p[1] * unit * spread * widen,
                p[2] * unit * (0.6 + 0.4 * spread) * widen};
        }

        /**
         * @param ship a ship of it
         * @param spread 1 in the lane, {@link #ARRIVAL_SPREAD} coming out
         * @return her place to the leader's right, up and back, metres: a guest's fixed one, spread as the others' are
         *     coming out; every other ship's by her place
         */
        double[] offsetOf(ShipKey ship, double spread) {
            Member m = members.get(ship);
            if (m == null) {
                return new double[] {0, 0, 0};
            }
            if (m.fixed().isPresent()) {
                return guestOffset(m.fixed().get(), spread);
            }
            return offset(m.place(), spread);
        }

        /**
         * @param ship a ship of it
         * @return the side she came in on, when she is a guest
         */
        Optional<BubbleSlots.Side> side(ShipKey ship) {
            Member m = members.get(ship);
            return m == null ? Optional.empty() : m.side();
        }

        /**
         * @param ship a ship
         * @return whether she is in it as a guest
         */
        boolean isGuest(ShipKey ship) {
            return side(ship).isPresent();
        }

        /**
         * @param side a side
         * @return the guests on it, as its row sees them
         */
        List<BubbleSlots.Placed> placed(BubbleSlots.Side side) {
            return members.values().stream().filter(m -> m.side().filter(side::equals).isPresent())
                    .map(m -> new BubbleSlots.Placed(side, m.fixed().orElseThrow()[0], m.radius())).toList();
        }

        /**
         * @param side a side
         * @return how many guests are on it
         */
        int guestsOn(BubbleSlots.Side side) {
            return placed(side).size();
        }

        /** @return every guest in it, on every side, as the rows see them */
        List<BubbleSlots.Placed> guests() {
            List<BubbleSlots.Placed> all = new ArrayList<>();
            for (BubbleSlots.Side side : BubbleSlots.Side.values()) {
                all.addAll(placed(side));
            }
            return all;
        }

        /**
         * @return the space the hulls that formed it take, about its slot's centre in the leader's frame: its guests
         *     are placed off this, so a guest is never placed off another guest
         */
        BubbleSlots.Box box() {
            BubbleSlots.Box box = null;
            for (Member m : members.values()) {
                if (m.side().isPresent()) {
                    continue;
                }
                double[] o = offset(m.place(), 1);
                box = box == null ? BubbleSlots.Box.of(m.radius()).with(o[0], o[1], o[2], m.radius())
                        : box.with(o[0], o[1], o[2], m.radius());
            }
            return box == null ? BubbleSlots.Box.of(LEAST_UNIT) : box;
        }

        private void board(ShipKey ship, BubbleSlots.Side side, double[] fixed, double length, double radius) {
            int place = 1;
            while (taken(place)) {
                place++;
            }
            if (place >= MAX_SHIPS) {
                throw new IllegalStateException("a bubble holds at most " + MAX_SHIPS + " ships");
            }
            // Nobody is widened for her, and the unit the others' places are measured in is kept.
            members.put(ship, new Member(ship, place, length, radius, new WorldPoint(0, 0, 0),
                    Optional.of(side), Optional.of(fixed.clone())));
            changed = true;
        }

        private boolean taken(int place) {
            return members.values().stream().anyMatch(m -> m.place() == place);
        }

        /**
         * The leader snapped into the lane.
         *
         * @param tick when
         */
        void snapped(long tick) {
            if (snapped.isEmpty()) {
                snapped = OptionalLong.of(tick);
                changed = true;
            }
        }

        /** @return the tick the group's beats count from: the leader's real snap, or the one who went without her */
        OptionalLong snap() {
            return snapped;
        }

        /**
         * One of it has really gone into the lane, her move made: the leader's is the group's snap.
         *
         * @param ship a ship of it; one that is not is ignored
         * @param tick when
         */
        void went(ShipKey ship, long tick) {
            if (!members.containsKey(ship)) {
                return;
            }
            went.putIfAbsent(ship, tick);
            changed = true;
            if (place(ship) == 0) {
                snapped(tick);
            }
        }

        /**
         * One of it, not the leader, is let go before the leader has gone (held past the limit, or the leader has
         * left): her going sets the beat the others keep, as if the leader had gone her beat before.
         *
         * @param ship a ship of it
         * @param tick when her move is asked for
         */
        void goes(ShipKey ship, long tick) {
            int place = place(ship);
            if (place > 0 && snapped.isEmpty()) {
                snapped(tick - leaveBeatTicks(way, place));
            }
        }

        /**
         * @param ship a ship of it, her spin-up done
         * @param clock the tick
         * @param waited ticks since her spin-up was done
         * @param limit how long she may wait for a leader who has not gone
         * @return what she is to do
         */
        Go go(ShipKey ship, long clock, long waited, long limit) {
            int place = place(ship);
            if (place <= 0) {
                return Go.NOW;
            }
            if (snapped.isPresent()) {
                return clock >= snapped.getAsLong() + leaveBeatTicks(way, place) ? Go.NOW : Go.WAIT;
            }
            if (!led()) {
                return Go.NOW;
            }
            return waited > limit ? Go.WITHOUT_LEADER : Go.WAIT;
        }

        /**
         * @param ship a ship of it
         * @return how long after the group's snap she goes, ticks: when she went, once she has; her beat before
         */
        long beatTicks(ShipKey ship) {
            Long gone = went.get(ship);
            if (gone != null && snapped.isPresent()) {
                return Math.max(0, gone - snapped.getAsLong());
            }
            return leaveBeatTicks(way, Math.max(0, place(ship)));
        }

        /** @return whether what its crews are told has changed since this was last asked; asking clears it */
        boolean takeChanged() {
            boolean was = changed;
            changed = false;
            return was;
        }

        /**
         * @param ship a ship of it, her spin-up done
         * @param clock the tick
         * @return ticks she must still wait to snap on her beat: none for the leader, none with the leader gone, and
         *     {@link Long#MAX_VALUE} while the leader is still to snap
         */
        long leaveDelay(ShipKey ship, long clock) {
            int place = place(ship);
            if (place <= 0) {
                return 0;
            }
            if (snapped.isEmpty()) {
                return led() ? Long.MAX_VALUE : 0;
            }
            return Math.max(0, snapped.getAsLong() + leaveBeatTicks(way, place) - clock);
        }

        /**
         * @return the tick its last ship snaps into the lane, on her beat or later when she went later; empty before
         *     the leader has
         */
        OptionalLong lastSnap() {
            if (snapped.isEmpty()) {
                return OptionalLong.empty();
            }
            long last = snapped.getAsLong() + leaveBeatTicks(way, Math.max(0, nextPlace - 1));
            for (long tick : went.values()) {
                last = Math.max(last, tick);
            }
            return OptionalLong.of(last);
        }

        /**
         * The leader's drive in the lane, which the group's turbulence is timed by, so all of it meets the same.
         *
         * @param record her record in transit
         */
        void timing(WarpRecord record) {
            timing = Optional.of(record);
        }

        /** @return the leader's drive as last seen in the lane, kept after she is out */
        Optional<WarpRecord> timing() {
            return timing;
        }

        /**
         * The leader's transit ends on this tick, or was moved to: the group's end.
         *
         * @param tick when
         */
        void ends(long tick) {
            end = OptionalLong.of(tick);
        }

        /**
         * @param ship a ship of it
         * @return the tick her transit is to end on, her beat after the group's; empty before the leader is in the lane
         */
        OptionalLong endFor(ShipKey ship) {
            int place = place(ship);
            return end.isEmpty() || place < 0 ? OptionalLong.empty()
                    : OptionalLong.of(end.getAsLong() + dropBeatTicks(way, place));
        }

        /**
         * What one of its ships would fly at alone (ADR-0185): her crew's factor, held to her own top.
         *
         * @param ship a ship of it; one that is not is ignored
         * @param factor her factor, 1 to 9
         */
        void flies(ShipKey ship, int factor) {
            if (members.containsKey(ship)) {
                factors.put(ship, factor);
            }
        }

        /** @return the factor it goes at, its slowest ship's; empty until one of them has said hers */
        OptionalInt factor() {
            return factors.values().stream().mapToInt(Integer::intValue).min();
        }

        /**
         * @param ship a ship of it
         * @return the slowest factor the others of it have said, the most she may fly at with them; empty when none
         *     has
         */
        OptionalInt besides(ShipKey ship) {
            return factors.entrySet().stream().filter(e -> !e.getKey().equals(ship)).mapToInt(Map.Entry::getValue)
                    .min();
        }

        /**
         * @param ship a ship of it
         * @param own what she would fly at alone
         * @return what she flies at: her own, or the others' when that is slower
         */
        int flownAt(ShipKey ship, int own) {
            return members.containsKey(ship) ? Math.min(own, besides(ship).orElse(own)) : own;
        }

        private boolean takes(String lane, Warp.Kind way, WorldPoint at, long tick) {
            return this.lane.equals(lane) && this.way == way && snapped.isEmpty() && led()
                    && nextPlace < MAX_SHIPS && tick - formed <= JOIN_TICKS && tick >= formed
                    && members.values().stream().anyMatch(m -> distance(m.from(), at) <= JOIN_METRES);
        }

        private void add(ShipKey ship, double length, double radius, WorldPoint from) {
            members.put(ship, new Member(ship, nextPlace++, length, radius, from));
            changed = true;
            unit = Math.max(LEAST_UNIT, members.values().stream().mapToDouble(Member::length).max().orElse(0));
            // Widened all together until no two hulls come nearer than their sizes and the gap. In the lane, the
            // closer spread: coming out, every distance across is wider still.
            // Measured unwidened: every pair's need over its distance in the plain places.
            widen = 1;
            double wider = 1;
            List<Member> all = new ArrayList<>(members.values());
            for (int i = 0; i < all.size(); i++) {
                for (int j = i + 1; j < all.size(); j++) {
                    double[] a = offset(all.get(i).place(), 1);
                    double[] b = offset(all.get(j).place(), 1);
                    double d = Math.sqrt(Math.pow(a[0] - b[0], 2) + Math.pow(a[1] - b[1], 2)
                            + Math.pow(a[2] - b[2], 2));
                    double need = all.get(i).radius() + all.get(j).radius() + GAP_METRES;
                    if (d > 0) {
                        wider = Math.max(wider, need / d);
                    }
                }
            }
            widen = wider;
        }
    }

    private final List<Group> groups = new ArrayList<>();
    private final Map<ShipKey, Group> of = new HashMap<>();

    /**
     * A ship engaged: she joins the group she goes with, or leads a group of her own.
     *
     * @param ship the ship
     * @param lane her lane's key
     * @param way her kind of warp
     * @param at where she is
     * @param length her length as the Movie measures it, metres
     * @param radius half her bounding box's diagonal, metres
     * @param tick when
     * @return her group
     */
    Group engaged(ShipKey ship, String lane, Warp.Kind way, WorldPoint at, double length, double radius, long tick) {
        return engaged(ship, lane, way, at, length, radius, tick, other -> false);
    }

    /**
     * A ship engaged, kept out of every group holding a ship she may not go with: ADR-0187's chaser and the ship she
     * chases each fly a warp of their own, or there is nothing to chase.
     *
     * @param ship the ship
     * @param lane her lane's key
     * @param way her kind of warp
     * @param at where she is
     * @param length her length as the Movie measures it, metres
     * @param radius half her bounding box's diagonal, metres
     * @param tick when
     * @param apart whether she may not go in a group with that ship
     * @return her group
     */
    Group engaged(ShipKey ship, String lane, Warp.Kind way, WorldPoint at, double length, double radius, long tick,
            java.util.function.Predicate<ShipKey> apart) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(apart, "apart");
        left(ship);
        Group group = groups.stream().filter(g -> g.takes(lane, way, at, tick)
                && g.members().stream().noneMatch(apart)).findFirst().orElse(null);
        if (group == null) {
            group = new Group(lane, way, tick);
            groups.add(group);
        }
        group.add(ship, length, radius, at);
        of.put(ship, group);
        return group;
    }

    /**
     * ADR-0187: a guest comes into her host's group after the snap, at her fixed place off the bubble. A host who is
     * in no group leads one made now, snapped when she went; one who is in a group must be its leader. The guest
     * leaves the group she was in first, whose others keep their places.
     *
     * @param host the bubble's owner
     * @param lane his lane's key
     * @param way his kind of warp
     * @param hostLength his length as the Movie measures it, metres
     * @param hostRadius half his bounding box's diagonal, metres
     * @param hostSnap the tick he went into the lane
     * @param guest the ship coming in
     * @param side the side she comes in on
     * @param fixed her place, to his right, up and back, metres
     * @param length her length as the Movie measures it, metres
     * @param radius half her bounding box's diagonal, metres
     * @param tick when
     * @return the group she is in
     */
    Group boarded(ShipKey host, String lane, Warp.Kind way, double hostLength, double hostRadius, long hostSnap,
            ShipKey guest, BubbleSlots.Side side, double[] fixed, double length, double radius, long tick) {
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(guest, "guest");
        if (host.equals(guest)) {
            throw new IllegalArgumentException("a ship is not a guest in her own bubble");
        }
        left(guest);
        Group group = of.get(host);
        if (group == null) {
            group = new Group(lane, way, Math.min(hostSnap, tick));
            groups.add(group);
            group.add(host, hostLength, hostRadius, new WorldPoint(0, 0, 0));
            of.put(host, group);
            group.went(host, hostSnap);
        }
        group.board(guest, side, fixed, length, radius);
        of.put(guest, group);
        return group;
    }

    /** @return every group, in the order they formed */
    List<Group> all() {
        return List.copyOf(groups);
    }

    /**
     * @param ship a ship
     * @return her group, while she is in one
     */
    Optional<Group> of(ShipKey ship) {
        return Optional.ofNullable(of.get(ship));
    }

    /**
     * Her warp ended, or she was left behind: she leaves her group, and the others keep their places.
     *
     * @param ship the ship
     */
    void left(ShipKey ship) {
        Group group = of.remove(ship);
        if (group != null) {
            group.members.remove(ship);
            group.factors.remove(ship);
            group.went.remove(ship);
            group.changed = true;
            if (group.members.isEmpty()) {
                groups.remove(group);
            }
        }
    }

    private static double distance(WorldPoint a, WorldPoint b) {
        double dx = a.x() - b.x();
        double dy = a.y() - b.y();
        double dz = a.z() - b.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /**
     * ADR-0187: a guest's offset from her host at a spread, from the place she was given at the join: across and up
     * scaled by the spread, and back never closer than six tenths of it, as a formation place is.
     *
     * @param fixed her place at the join: right, up and back, metres
     * @param spread the spread, 1 in the corridor
     * @return right, up and back, metres
     */
    static double[] guestOffset(double[] fixed, double spread) {
        return new double[] {fixed[0] * spread, fixed[1] * spread, fixed[2] * (0.6 + 0.4 * spread)};
    }
}
