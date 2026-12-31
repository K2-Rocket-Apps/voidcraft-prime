package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.client.warp.BreachFilm;
import dev.voidcraft.client.warp.ChaseAway;
import dev.voidcraft.client.warp.ChaseCarry;
import dev.voidcraft.client.warp.ChaseRoad;
import dev.voidcraft.client.warp.ChaseShots;
import dev.voidcraft.client.warp.ChaseWall;
import dev.voidcraft.client.warp.FrameClock;
import dev.voidcraft.client.warp.ShotCarry;
import dev.voidcraft.client.warp.TranswarpMotion;
import dev.voidcraft.client.warp.WarpMotion;
import dev.voidcraft.client.warp.WarpShots;
import dev.voidcraft.model.warp.ChaseBerths;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * A ship breaking into another's warp (ADR-0187), as this client sees it: which break-ins there are, how far each has
 * got, and where the two ships and what gives way between them are drawn. The server tells the tear ahead and then as
 * it is made ({@link WarpBreachCues}); all else here is only the picture. {@link WarpBreachLook} draws it.
 *
 * <p>The viewer's own ship is never moved: aboard her who breaks in it is the other, with everybody in her bubble, that
 * is drawn nearer than she is. Render thread only.
 */
final class WarpBreach {

    /** How far off a ship may be and still be the one in the same bubble, metres; the slots are twenty times as far. */
    private static final double REACH = 6_000;
    /** How fast a ship's size and place, once this client has her, take over from what was taken for them, seconds. */
    private static final double SETTLE = 0.3;
    /** How long the shared bubble takes to close round one whose break-in was not told here, seconds. */
    private static final double CLOSE = 2.5;
    /** How long whoever gave up takes to drop back out of sight, seconds. */
    private static final double FADE = 0.9;
    /** Where a break-in stands until the tear is told, however late that is: on the last frame before it. */
    private static final double HOLD = -0.13;
    private static final double[] UNKNOWN = {26, 14, 64};

    /** Draws a ship this client has not been sent yet, from the hull it holds of her. */
    interface StandIn {
        /** @return her breadth, height and length, metres; empty while nothing of her has come */
        Optional<double[]> size(long id);

        /** @return whether the engine has enough of her to draw her itself */
        boolean engineHas(long id);

        /**
         * @param centre her middle, world
         * @param axes her right, up and bow, unit
         * @param roll her roll, radians
         * @param lamp where the light on her is, camera-relative
         * @param light that light
         * @return whether she was drawn
         */
        boolean draw(net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext context, long id, double[] centre,
                double[][] axes, double roll, double[] lamp, float[] light);
    }

    /** What of the game it goes by. */
    interface Sight {
        /** @return the break-ins as they were last told */
        List<WarpBreachCues.View> views(long now);

        /** @return whether the viewer is in the lane, in a world */
        boolean transit();

        /** @return what the camera outside shows of her in the lane; under way while it is off */
        WarpCamera.Act act(long now);

        Warp.Kind way();

        /** @return the ship the viewer is aboard, by her engine id; -1 for none */
        long aboard();

        /** @return a ship as the engine has her; empty when this client has not been sent her */
        Optional<WarpHull> hull(long id);

        /** @return those who broke in and are in the bubble */
        List<Long> broken();

        /** @return those who set out together, the ship whose warp it is among them */
        List<Long> formation();

        /** @return the ship whose warp it is, -1 when she goes alone */
        long host();

        /** @return whether a ship is hidden from the viewer */
        boolean hides(long id);

        /** @return whether the viewer asked for less motion */
        boolean calm();

        /** @return those she set out with, as they fly round her */
        WarpShots.Flock flock(WarpHull own, long now);

        /** @return the angle the Warp camera has on the lane; null while it is off */
        WarpShots.Angle watched(long now);

        /** @return how much wider the picture is than high */
        double aspect();
    }

    /** One break-in. */
    static final class Film {
        final long host;
        final long guest;
        private Warp.BreachStage stage;
        private int berth;
        private int order;
        private int together;
        private double longest;
        private long tearAt;
        private long toldAt;
        private double felt;
        private long lostAt;
        /** Whether she got away, rather than that it came to nothing some other way, and where its clock stood then. */
        private boolean away;
        private double held;
        private double[] hostSize = UNKNOWN;
        private double[] guestSize = UNKNOWN;
        private double[] rest;
        private long placedAt;
        private ChaseRoad.Stage stageOf;
        private ChaseRoad.Ship ship;
        private ChaseRoad road;
        private ChaseRoad.Pose pose;
        private final ChaseCarry carry = new ChaseCarry();
        private final ChaseCarry holeCarry = new ChaseCarry();
        private double[] hole;
        /** What it was staged for before, and when that changed. */
        private ChaseRoad.Stage stageWas;
        private ChaseRoad roadWas;
        private ChaseRoad.Ship shipWas;
        private long laidAt;
        /** Since when it is seen here. */
        private final long born;
        /** Whether her road was laid for the ships as they are, not as they were taken to be. */
        private boolean sized;
        /** Where the chased ship is, or was before she got away; where each is drawn; where she comes in; world. */
        private double[] base;
        private double[] hostAt;
        private double[] guestAt;
        private double[] holeAt;

        private Film(WarpBreachCues.View v, long now) {
            born = now;
            host = v.host();
            guest = v.guest();
        }

        /** @return whether the viewer is aboard her who breaks in */
        boolean chaser() {
            return guest == mine;
        }

        /** @return who the viewer is in it, and for how long they have seen it */
        ChaseShots.Viewer viewer(long now) {
            return chaser() ? ChaseShots.Viewer.coming((now - born) / 1e9) : ChaseShots.Viewer.CHASED;
        }

        /** @return seconds from her own tear */
        double q(long now) {
            return (now - tearAt) / 1e9;
        }

        /** @return the Movie's clock: the first of those who come together tears in at 17 s */
        double clock(long now) {
            return road.clock(q(now));
        }

        /** @return seconds from the tear of the first who comes with her */
        double first(long now) {
            return q(now) + road.delay();
        }

        /** @return how much of it is there: 1, falling to nothing when it came to nothing */
        double much(long now) {
            return lostAt == 0 ? 1 : away ? ChaseAway.left(fled(now)) : Math.max(0, 1 - (now - lostAt) / 1e9 / FADE);
        }

        /** @return how much of what they do to each other is there: her lean on the wall, the pull of the stream */
        double grip(long now) {
            return away ? ChaseAway.hold(fled(now)) : much(now);
        }

        /** @return whether it came to nothing: whoever tried drops back */
        boolean dropped() {
            return lostAt != 0 && !away;
        }

        /** @return how much of it has come into sight since it was first told, 0 to 1 */
        double shown(long now) {
            return WarpMotion.ease(0, 0.5, (now - born) / 1e9);
        }

        /** @return whether the chased ship is getting away */
        boolean away() {
            return away;
        }

        /** @return seconds since she began to, 0 when she does not */
        double fled(long now) {
            return away ? (now - lostAt) / 1e9 : 0;
        }

        /** @return whether she is out of sight of those she got away from */
        boolean gone(long now) {
            return away && chaser() && ChaseAway.gone(fled(now));
        }

        /** @return where she was when she began to get away, and where she is while she does not, world */
        double[] base() {
            return base;
        }

        Warp.Kind way() {
            return stageOf.way();
        }

        ChaseRoad.Stage stage() {
            return stageOf;
        }

        ChaseRoad road() {
            return road;
        }

        ChaseRoad.Pose pose() {
            return pose;
        }

        double[] guestSize() {
            return guestSize;
        }

        /** @return the longest of those who come: what the Movie measures all of it in */
        double la() {
            return stageOf.longest();
        }

        double[] hostAt() {
            return hostAt;
        }

        double[] guestAt() {
            return guestAt;
        }

        double[] holeAt() {
            return holeAt;
        }

        /** @return where she comes in, from the chased ship: led over when her road is laid anew */
        double[] hole() {
            return hole;
        }

        int order() {
            return order;
        }

        int berth() {
            return berth;
        }

        boolean torn() {
            return stage != Warp.BreachStage.BREAKING_IN && stage != Warp.BreachStage.CLOSING;
        }
    }

    private static final Map<Long, Film> FILMS = new LinkedHashMap<>();
    /** Those who broke in, by ship, and when each was first in the group here. */
    private static final Map<Long, Long> SEEN = new HashMap<>();
    private static long looked;
    private static WarpHull own;
    private static long mine = -1;
    private static StandIn standIn;
    /** How big what holds them is drawn now, so that it never jumps; null while there is nothing of it. */
    private static double[] wall;
    private static long walledAt;
    private static Together drawn;
    private static ShotCarry camera = new ShotCarry();
    /** Those the camera had in the last picture, by ship. */
    private static Map<Long, ChaseShots.Seen> shown = Map.of();
    private static Sight sight = new WarpBreachSight();

    private WarpBreach() {
    }

    /** @param other what draws a ship that has not come yet; null for nothing */
    static void standIn(StandIn other) {
        standIn = other;
    }

    static StandIn standIn() {
        return standIn;
    }

    /** @param other what to go by instead of the game */
    static void sight(Sight other) {
        sight = other;
        clear();
    }

    static void clear() {
        camera = new ShotCarry();
        shown = Map.of();
        FILMS.clear();
        SEEN.clear();
        own = null;
        mine = -1;
        looked = 0;
        wall = null;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Which there are

    /** @return the break-ins in hand now, each with its places worked out */
    static Collection<Film> films(long now) {
        // Whatever has an older reading of the clock is shown what was worked out for the newer.
        if (looked == 0 || now - looked > 1_000_000L) {
            looked = now;
            look(now);
        }
        return FILMS.values();
    }

    private static void look(long now) {
        List<WarpBreachCues.View> views = sight.views(now);
        if (views.isEmpty() && FILMS.isEmpty() && sight.broken().isEmpty()) {
            // As in nearly every frame of every warp: nobody breaks in, and nobody has.
            SEEN.clear();
            own = null;
            wall = null;
            return;
        }
        if (!sight.transit() || sight.act(now) == WarpCamera.Act.GOING) {
            // In the picture of her own jump she is alone: whoever she is after comes when it is over.
            FILMS.clear();
            SEEN.clear();
            own = null;
            wall = null;
            return;
        }
        boolean coming = sight.act(now) == WarpCamera.Act.COMING;
        List<Long> broke = sight.broken();
        SEEN.keySet().retainAll(broke);
        broke.forEach(id -> SEEN.putIfAbsent(id, now));
        views.forEach(v -> told(v, now));
        for (Iterator<Film> it = FILMS.values().iterator(); it.hasNext(); ) {
            Film f = it.next();
            boolean told = views.stream().anyMatch(v -> v.guest() == f.guest && v.host() == f.host);
            if (f.away) {
                // She draws off from where all of it stood; the Movie's clock hardly runs meanwhile.
                f.tearAt = now - (long) (Math.min(f.held + 0.1 * f.fled(now), HOLD) * 1e9);
            } else if (!told && !f.torn()) {
                // It came to nothing: what is seen of it stands still and fades.
                f.lostAt = f.lostAt == 0 ? now : f.lostAt;
                f.tearAt = now - (long) (Math.min(f.q(now), HOLD) * 1e9);
            }
            f.felt = told ? f.felt : 0;
            // Nor is one she did not reach, or who got away, in the picture of her own arrival.
            if (coming && (f.away || !f.torn()) || f.much(now) <= 0 || f.q(now) > BreachFilm.last(sight.way())) {
                it.remove();
            }
        }
        if (FILMS.isEmpty() && sight.broken().isEmpty()) {
            own = null;
            wall = null;
            return;
        }
        mine = sight.aboard();
        own = mine < 0 ? null : sight.hull(mine).orElse(own);
        if (own == null) {
            FILMS.clear();
            return;
        }
        // Aboard one who comes all of it hangs on her, so hers is placed first.
        Film hers = FILMS.get(mine);
        double[] from = hers == null || !place(hers, null, now) ? null : hers.hostAt;
        FILMS.values().removeIf(f -> f != hers && !place(f, hers != null && hers.host == f.host ? from : null, now));
        if (hers != null && from == null) {
            FILMS.remove(mine);
        }
    }

    private static void told(WarpBreachCues.View v, long now) {
        if (v.stage() == Warp.BreachStage.FAILED) {
            return;
        }
        Film f = FILMS.get(v.guest());
        boolean fresh = f == null || f.host != v.host();
        if (v.away()) {
            // With reduced motion it only fades, as it does when it comes to nothing any other way.
            if (!fresh && !f.away && !f.torn() && !sight.calm()) {
                f.held = f.q(now);
                f.away = true;
                f.lostAt = now;
            } else if (!fresh && !f.away && f.lostAt == 0) {
                f.lostAt = now;
            }
            return;
        }
        if (fresh) {
            f = new Film(v, now);
            FILMS.put(v.guest(), f);
        }
        f.stage = v.stage();
        f.berth = v.berth();
        f.order = v.order();
        f.together = v.together();
        f.longest = v.longest();
        f.lostAt = 0;
        f.away = false;
        f.felt = v.shake();
        double q = f.torn() ? v.q() : Math.min(v.q(), HOLD);
        long at = now - (long) (q * 1e9);
        if (fresh || Math.abs(at - f.tearAt) > 3_000_000_000L) {
            f.tearAt = at;
        } else {
            // The reckoning shifts a little as they close: her clock is led to it, never set.
            double k = FrameClock.led(f.toldAt, now, f.torn() ? 0.12 : 0.6);
            f.tearAt += (long) ((at - f.tearAt) * k);
        }
        f.toldAt = now;
    }

    /**
     * @param from where the chased ship is drawn, world; null when that is worked out from the viewer's own ship
     * @return whether everything of it could be placed
     */
    private static boolean place(Film f, double[] from, long now) {
        Optional<WarpHull> host = f.host == mine ? Optional.of(own) : there(f.host);
        Optional<WarpHull> guest = f.guest == mine ? Optional.of(own) : there(f.guest);
        if (!f.chaser() && from == null && host.isEmpty()) {
            return false;
        }
        double k = f.placedAt == 0 ? 1 : FrameClock.led(f.placedAt, now, SETTLE);
        f.placedAt = now;
        f.hostSize = toward(f.hostSize, host.map(WarpHull::size).or(() -> held(f.host)).orElse(f.hostSize), k);
        f.guestSize = toward(f.guestSize, guest.map(WarpHull::size).or(() -> held(f.guest)).orElse(f.guestSize), k);
        boolean sized = f.hostSize != UNKNOWN && f.guestSize != UNKNOWN;
        // Once she is at the wall it stands as it is, and so does her way through it, whatever is told of the others.
        boolean stands = f.road != null && f.sized && f.stageOf.way() == sight.way() && f.clock(now) > ChaseRoad.TOUCH;
        ChaseRoad.Stage stage = stands ? f.stageOf : stage(f, host.orElse(null), now);
        ChaseRoad.Ship as = stands ? f.ship : new ChaseRoad.Ship(f.berth, f.order, f.guestSize, UNKNOWN);
        f.sized = sized;
        double la = stage.longest();
        double[] rest = f.torn() && host.isPresent() && guest.isPresent()
                ? on(less(guest.get().centre(), host.get().centre()))
                : f.rest != null && f.torn() ? f.rest
                        : ChaseBerths.rest(stage.way(), as.berth(), stage.host(), la, stage.together());
        f.rest = f.rest == null ? rest : toward(f.rest, rest, k);
        boolean calm = sight.calm();
        boolean other = f.road == null || moved(f.stageOf.host(), stage.host()) || Math.abs(f.la() - la) > 0.02
                || f.stageOf.together() != stage.together() || f.stageOf.way() != stage.way()
                || f.stageOf.room() != stage.room() || f.ship.berth() != as.berth() || f.ship.order() != as.order()
                || moved(f.ship.size(), as.size());
        if (other || moved(f.ship.rest(), f.rest)) {
            double[] was = f.road == null ? null : f.road.pose(f.clock(now), calm).at();
            if (other && was != null) {
                f.stageWas = f.stageOf;
                f.roadWas = f.road;
                f.shipWas = f.ship;
                f.laidAt = now;
            }
            f.stageOf = stage;
            f.ship = new ChaseRoad.Ship(as.berth(), as.order(), as.size(), f.rest);
            f.road = new ChaseRoad(stage, f.ship);
            if (other && was != null) {
                f.carry.changed(was, f.road.pose(f.clock(now), calm).at(), now);
                f.holeCarry.changed(f.roadWas.hole(), f.road.hole(), now);
            }
        }
        ChaseRoad.Pose p = f.road.pose(f.clock(now), calm);
        f.pose = new ChaseRoad.Pose(f.carry.led(p.at(), now), p.tan(), p.axes(), p.strain(), p.stretch(), p.glow());
        // Getting away, she draws ahead of where all of it stood, and whoever was after her falls back a little.
        double l = stage.length();
        // Whoever gives up drops back out of it; aboard her it is the other who draws off.
        double lost = f.dropped() ? BreachFilm.dropped(f.much(now)) * l : 0;
        double[] ahead = off(new double[] {0, 0, ChaseAway.ahead(f.fled(now)) * l + (f.chaser() ? lost : 0)});
        double[] at = plus(off(f.pose.at()), off(new double[] {0, 0, -ChaseAway.back(f.fled(now)) * l
                - (f.chaser() ? 0 : lost)}));
        f.base = f.chaser() ? less(own.centre(), at) : less(from != null ? from : host.get().centre(), ahead);
        f.hostAt = plus(f.base, ahead);
        f.guestAt = f.chaser() ? own.centre() : plus(f.base, at);
        f.hole = f.holeCarry.led(f.road.hole(), now);
        f.holeAt = plus(f.base, off(f.hole));
        return true;
    }

    /**
     * What it is staged for until she is at the wall, whoever else comes or goes. After that it is laid only once more,
     * if this client has the ships' real sizes no sooner: a big ship drawn in a small one's wall would be the worse.
     */
    private static ChaseRoad.Stage stage(Film f, WarpHull host, long now) {
        Warp.Kind way = sight.way();
        double la = Math.max(f.longest, ChaseBerths.length(f.guestSize));
        List<ChaseWall.Held> in = new ArrayList<>();
        int there = 0;
        for (long id : sight.broken()) {
            if (FILMS.containsKey(id)) {
                continue;
            }
            there++;
            WarpHull h = host == null ? null : id == mine ? own : there(id).orElse(null);
            if (h != null && !(id != mine && sight.hides(id))) {
                in.add(new ChaseWall.Held(on(less(h.centre(), host.centre())), h.size(), 1));
            }
        }
        ChaseRoad.Stage alone = new ChaseRoad.Stage(way, f.hostSize, la, Math.min(ChaseBerths.MOST, Math.max(1,
                f.together + there)));
        double room = switch (way) {
            case NORMAL -> ChaseWall.room(alone.radii(), in);
            case TRANSWARP -> {
                // Those she set out with fly in her tunnel too, and it is not drawn in past them.
                in.addAll(formation(f.host, host));
                WarpShots.Flock flock = f.host == mine ? sight.flock(own, now) : null;
                yield Math.max(ChaseWall.room(alone.round(), f.hostSize, in), flock == null || flock.many() < 0.5 ? 1
                        : flock.tunnel() / alone.round());
            }
            case RIPTIDE -> ChaseWall.room(alone.round() * 0.9, f.hostSize, in);
        };
        return new ChaseRoad.Stage(way, f.hostSize, la, alone.together(), ChaseWall.steady(
                f.stageOf == null ? 1 : f.stageOf.room(), room));
    }

    /** Those who set out with the chased ship, about her; none while this client has not been sent them. */
    private static List<ChaseWall.Held> formation(long host, WarpHull at) {
        List<ChaseWall.Held> out = new ArrayList<>();
        for (long id : at == null ? List.<Long>of() : sight.formation()) {
            if (id != host && id != mine && !FILMS.containsKey(id) && !sight.hides(id)) {
                there(id).ifPresent(h -> out.add(new ChaseWall.Held(on(less(h.centre(), at.centre())), h.size(), 1)));
            }
        }
        return out;
    }

    private static boolean moved(double[] a, double[] b) {
        double[] d = less(a, b);
        return dot(d, d) > 4e-4;
    }

    private static double[] toward(double[] from, double[] to, double k) {
        if (from == UNKNOWN) {
            return to;
        }
        double[] out = new double[3];
        for (int a = 0; a < 3; a++) {
            out[a] = from[a] + (to[a] - from[a]) * k;
        }
        return out;
    }

    private static Optional<WarpHull> there(long id) {
        return sight.hull(id).filter(h -> {
            double[] d = less(h.centre(), own.centre());
            return d[0] * d[0] + d[1] * d[1] + d[2] * d[2] < REACH * REACH;
        });
    }

    private static Optional<double[]> held(long id) {
        return standIn == null ? Optional.empty() : standIn.size(id);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Where they are

    /** @return her own ship at rest, whose axes all of it lies on; null when there is nothing of it */
    static WarpHull own() {
        return own;
    }

    /** @return whether the viewer's ship is the one whose engine id this is */
    static boolean mine(long id) {
        return id == mine;
    }

    /** @return the film of the viewer's own ship breaking in, or null */
    static Film hers(long now) {
        films(now);
        return FILMS.get(mine);
    }

    /**
     * How far from where she is one of those in the bubble is drawn.
     *
     * @param id one of them, not the viewer's own ship
     * @return metres to her own right, up and ahead; null when she is drawn where she is
     */
    static double[] aside(long id, long now) {
        if (films(now).isEmpty() || own == null || id == mine) {
            return null;
        }
        Film hers = FILMS.get(mine);
        Film f = FILMS.get(id);
        if (f == null && hers == null || !lined(hers, now)) {
            return null;
        }
        WarpHull at = there(id).orElse(null);
        if (at == null) {
            return null;
        }
        if (f != null) {
            return let(f, along(at, less(f.guestAt, at.centre())), now);
        }
        // With the chased ship go all who were with her before.
        WarpHull host = there(hers.host).orElse(null);
        return host == null ? null : let(hers, along(at, less(hers.hostAt, host.centre())), now);
    }

    /** When it comes to nothing, each is let go to where she really is, whoever it was that gave up. */
    private static double[] let(Film f, double[] by, long now) {
        double k = f.dropped() ? f.much(now) : 1;
        return new double[] {by[0] * k, by[1] * k, by[2] * k};
    }

    /** @return a way in the world on a ship's own axes */
    private static double[] along(WarpHull h, double[] world) {
        return new double[] {dot(world, h.right()), dot(world, h.up()), dot(world, h.bow())};
    }

    /** @return where a ship is drawn who is {@code by} from where she is, on her own axes */
    private static double[] moved(WarpHull h, double... by) {
        return h.at(net.minecraft.world.phys.Vec3.ZERO, by[0], by[1], by[2]);
    }

    /** By Transwarp those who come together ride one tunnel as they are, until it is through or seen from outside. */
    private static boolean lined(Film hers, long now) {
        return hers == null || hers.way() != Warp.Kind.TRANSWARP || hers.clock(now) > ChaseRoad.RIP || outside(now);
    }

    /** The film she comes in by, or null while she is drawn as in any warp: alone in the tunnel she comes by. */
    private static Film coming(long id, long now) {
        films(now);
        Film f = FILMS.get(id);
        return f == null || f.chaser() && f.way() == Warp.Kind.TRANSWARP && f.clock(now) < ChaseRoad.RIP
                && !outside(now) ? null : f;
    }

    /** @return how much longer than she is she is drawn as she comes through a tunnel's wall, 1 when she is not */
    static double stretch(long id, long now) {
        Film f = coming(id, now);
        return f == null ? 1 : 1 + (f.pose.stretch() - 1) * f.much(now);
    }

    /** @return {her roll, how far her bow is swung to her right, how far up}, radians, as she comes in */
    static double[] turn(long id, long now) {
        Film f = coming(id, now);
        if (f == null) {
            return new double[3];
        }
        // As she lies in the film, seen from how she really lies.
        WarpHull h = id == mine ? own : there(id).orElse(own);
        double[][] a = new double[3][];
        for (int i = 0; i < 3; i++) {
            a[i] = along(h, off(f.pose.axes()[i]));
        }
        double k = f.much(now);
        double level = Math.max(1e-6, Math.hypot(a[2][0], a[2][2]));
        // Right and up as they are with no roll, and how far she is rolled from them.
        double[] flat = {a[2][2] / level, 0, -a[2][0] / level};
        double cos = dot(a[0], flat);
        double sin = -dot(a[1], flat);
        return new double[] {Math.atan2(sin, cos) * k, Math.atan2(a[2][0], a[2][2]) * k,
            Math.atan2(a[2][1], level) * k};
    }

    /** @return the turn of the viewer's own ship, as the Warp camera sees it */
    static double[] ownTurn(long now) {
        return FILMS.isEmpty() || own == null ? new double[3] : turn(mine, now);
    }

    /** @return the stretch of the viewer's own ship, as the Warp camera sees it */
    static double ownStretch(long now) {
        return FILMS.isEmpty() || own == null ? 1 : stretch(mine, now);
    }

    /**
     * The ship in whose bubble they all are, and those who broke into it, as they are drawn.
     *
     * @param radii the bubble's radii round her middle
     * @param round the tunnel's or the stream's
     */
    record Together(long host, double[] at, double[] size, List<ChaseWall.Held> guests, List<Long> ids, double[] radii,
            double round) {
    }

    /** @return the bubble this ship is in with any that broke in; null when there is none */
    static Together together(long now) {
        Collection<Film> films = films(now);
        if (own == null) {
            return null;
        }
        if (wall != null && now == walledAt) {
            return drawn;
        }
        Film any = films.stream().findFirst().orElse(null);
        long host = any != null ? any.host : sight.host();
        double[] at;
        double[] size;
        if (any != null) {
            at = any.hostAt;
            size = any.hostSize;
        } else {
            WarpHull h = host == mine ? own : there(host).orElse(null);
            if (h == null) {
                return null;
            }
            at = h.centre();
            size = h.size();
        }
        List<ChaseWall.Held> guests = new ArrayList<>();
        List<Long> ids = new ArrayList<>();
        double come = 0;
        double grow = 0;
        double[] shared = null;
        double round = 0;
        for (Film f : films) {
            if (f.host == host) {
                double much = f.way() == Warp.Kind.NORMAL ? BreachFilm.shared(f.q(now)) : WarpMotion.ease(0.6, 3.6,
                        f.q(now));
                guests.add(new ChaseWall.Held(on(less(f.guestAt, f.hostAt)), f.guestSize, much));
                ids.add(f.guest);
                // Aboard her who comes it is seen as it will be when she gets there.
                come = Math.max(come, FILMS.containsKey(mine) ? 1 : WarpMotion.ease(0, 9, f.clock(now)) * f.much(now));
                grow = Math.max(grow, WarpMotion.ease(0, ChaseRoad.IN - ChaseRoad.RIP, f.first(now)));
                double[] r = f.stageOf.radii();
                shared = shared == null ? r : new double[] {Math.max(r[0], shared[0]), Math.max(r[1], shared[1]),
                    Math.max(r[2], shared[2])};
                round = Math.max(round, f.stageOf.round());
            }
        }
        double longest = 0;
        int in = 0;
        for (long id : sight.broken()) {
            // One who has cloaked is not to be told by the room made for her (ADR-0148).
            if (ids.contains(id) || id != mine && sight.hides(id)) {
                continue;
            }
            WarpHull h = id == mine ? own : there(id).orElse(null);
            if (h != null) {
                double[] by = aside(id, now);
                double[] here = by == null ? h.centre() : moved(h, by);
                double much = WarpMotion.ease(0, CLOSE, (now - SEEN.getOrDefault(id, now)) / 1e9);
                guests.add(new ChaseWall.Held(on(less(here, at)), h.size(), much));
                ids.add(id);
                longest = Math.max(longest, ChaseBerths.length(h.size()));
                in++;
                come = Math.max(come, much);
                grow = Math.max(grow, much);
            }
        }
        if (guests.isEmpty()) {
            return null;
        }
        if (shared == null) {
            // Nobody comes now. While somebody does it is as her film is staged, which has their room in it.
            int many = Math.min(ChaseBerths.MOST, in);
            shared = ChaseBerths.bubble(size, longest, many);
            round = ChaseBerths.round(size, longest, many);
            WarpShots.Flock flock = host == mine ? sight.flock(own, now) : null;
            round = flock == null || flock.many() < 0.5 ? round : Math.max(round, flock.tunnel());
        }
        double swell = 1 + 0.1 * grow;
        double lh = WarpMotion.shipLength(size[0], size[1], size[2]);
        boolean tunnel = sight.way() == Warp.Kind.TRANSWARP;
        double alone = tunnel ? Math.max(lh * TranswarpMotion.TUNNEL_RADIUS, host == mine
                ? sight.flock(own, now).tunnel() : 0) : lh * 0.8;
        List<ChaseWall.Held> all = new ArrayList<>(guests);
        if (tunnel) {
            // As far as they are off her, wherever she and they are drawn.
            all.addAll(formation(host, host == mine ? own : there(host).orElse(null)));
        }
        double[] r = ChaseWall.bubble(WarpMotion.bubbleRadii(size[0], size[1], size[2]), new double[] {
            shared[0] * swell, shared[1] * swell, shared[2] * swell}, come, size, guests);
        double[] to = {r[0], r[1], r[2], ChaseWall.round(alone, tunnel ? round : round * 0.9, come,
                size, all)};
        double k = wall == null ? 1 : FrameClock.led(walledAt, now, 0.7);
        for (int a = 0; a < 4; a++) {
            to[a] = wall == null ? to[a] : wall[a] + (to[a] - wall[a]) * k;
        }
        wall = to;
        walledAt = now;
        drawn = new Together(host, at, size, guests, ids, new double[] {to[0], to[1], to[2]}, to[3]);
        return drawn;
    }

    /** @return whether a ship's own bubble is not to be drawn: she is in one that holds others, or her own bursts */
    static boolean bubbled(long id, long now) {
        if (sight.way() != Warp.Kind.NORMAL) {
            return false;
        }
        for (Film f : films(now)) {
            if (id == f.host || id == f.guest) {
                return true;
            }
        }
        return own != null && !sight.broken().isEmpty() && (id == sight.host() || sight.broken().contains(id));
    }

    /** @return whether the viewer's own bubble is drawn here */
    static boolean ours(long now) {
        // A viewscreen keeps its own picture: none of this is drawn in it.
        if (RenderPass.secondary()) {
            return false;
        }
        films(now);
        return own != null && bubbled(mine, now);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // What is felt

    /** @return how hard it shakes, 0 to 1, as the server told it and the film shapes it */
    private static double shake(Film f, long now) {
        // Once she gets away the Movie is still at once.
        return f.away ? 0 : BreachFilm.shake(f.q(now), sight.calm()) * f.much(now)
                * (f.felt > 0 ? Math.max(f.felt, 0.6) : 0);
    }

    static double shake(long now) {
        double most = 0;
        for (Film f : films(now)) {
            most = Math.max(most, shake(f, now));
        }
        return most;
    }

    /** @return the light of the break over the whole picture, 0 to 1; none with reduced flash */
    static double flash(long now, boolean dim) {
        double most = 0;
        for (Film f : films(now)) {
            most = Math.max(most, f.way() == Warp.Kind.RIPTIDE || f.away ? 0 : light(f, now) * f.much(now));
        }
        return dim ? 0 : most * 0.55;
    }

    /** @return the light of the tear itself */
    static double light(Film f, long now) {
        return f.way() == Warp.Kind.TRANSWARP ? BreachFilm.Bore.flash(f.first(now)) : BreachFilm.flash(f.q(now));
    }

    /** Shakes the Warp camera, as turbulence does. */
    static void shake(WarpShots.Shot shot, double la, long now) {
        double k = shake(now) * la * 0.02;
        if (k <= 0) {
            return;
        }
        double t = now / 1e9;
        shot.eye()[0] += WarpMotion.jolt(t, 2) * k;
        shot.eye()[1] += WarpMotion.jolt(t, 5) * k;
        shot.at()[0] += WarpMotion.jolt(t, 8) * k * 1.6;
        shot.at()[1] += WarpMotion.jolt(t, 9) * k * 1.6;
    }

    /** Shakes warp space round her crew, whose room stays still about them. */
    static double[][] lean(double[][] axes, long now) {
        double k = WarpCamera.on() && !RenderPass.secondary() ? 0 : shake(now) * 0.022;
        if (k <= 0) {
            return axes;
        }
        double t = now / 1e9;
        Quaterniond q = new Quaterniond().rotateAxis(WarpMotion.jolt(t, 2) * k, axes[1][0], axes[1][1], axes[1][2])
                .rotateAxis(WarpMotion.jolt(t, 5) * k, axes[0][0], axes[0][1], axes[0][2])
                .rotateAxis(WarpMotion.jolt(t, 3) * k * 0.8, axes[2][0], axes[2][1], axes[2][2]);
        double[][] out = new double[3][];
        for (int a = 0; a < 3; a++) {
            Vector3d v = q.transform(new Vector3d(axes[a][0], axes[a][1], axes[a][2]));
            out[a] = new double[] {v.x, v.y, v.z};
        }
        return out;
    }

    /** @return the shot the chase is watched by, or null when the camera does as it does in any warp */
    static WarpShots.Shot shot(WarpShots.Angle angle, long now) {
        Film lead = lead(now);
        if (lead != null && lead.away && lead.chaser() && lead.much(now) > 0) {
            WarpShots.Shot after = ChaseAway.shot(angle, on(less(lead.guestAt, lead.base)), on(less(lead.hostAt,
                    lead.base)), lead.stageOf.length(), lead.la(), lead.fled(now));
            return after.moved(on(less(lead.base, own.centre())));
        }
        if (lead == null || lead.lostAt != 0) {
            return null;
        }
        Map<Long, ChaseShots.Seen> ships = new LinkedHashMap<>();
        Map<Long, ChaseShots.Seen> before = new LinkedHashMap<>();
        boolean anew = false;
        ships.put(lead.guest, seen(lead));
        for (Film f : FILMS.values()) {
            if (f != lead && f.host == lead.host) {
                ships.put(f.guest, seen(f));
            }
        }
        for (Film f : FILMS.values()) {
            boolean laid = f.stageWas != null && f.laidAt == looked;
            anew |= laid;
            if (ships.containsKey(f.guest) && shown.containsKey(f.guest)) {
                before.put(f.guest, laid ? seenBefore(f, now) : seen(f));
            }
        }
        for (Map.Entry<Long, ChaseShots.Seen> gone : shown.entrySet()) {
            before.putIfAbsent(gone.getKey(), gone.getValue());
        }
        anew |= !shown.keySet().equals(ships.keySet());
        double t = lead.clock(now);
        WarpShots.Shot shot = ChaseShots.shot(angle, new ChaseShots.Scene(lead.stageOf, List.copyOf(ships.values()),
                lead.road.hole(), lead.rest, sight.aspect()), lead.viewer(now), t);
        int cut = ChaseShots.cut(angle, lead.way(), lead.viewer(now), t);
        if (anew && before.containsKey(lead.guest)) {
            // What it would have been now had nobody's place or size changed: the lead's is the first there too.
            List<ChaseShots.Seen> were = new ArrayList<>();
            were.add(before.remove(lead.guest));
            were.addAll(before.values());
            boolean laid = lead.stageWas != null && lead.laidAt == looked;
            camera.changed(ChaseShots.shot(angle, laid ? new ChaseShots.Scene(lead.stageWas, were, lead.roadWas.hole(),
                    lead.shipWas.rest(), sight.aspect()) : new ChaseShots.Scene(lead.stageOf, were, lead.road.hole(),
                    lead.rest, sight.aspect()), lead.viewer(now), t), shot, cut, now);
        }
        FILMS.values().forEach(f -> f.stageWas = null);
        shown = ships;
        shot = camera.led(shot, cut, now);
        if (shot == null) {
            return null;
        }
        if (!sight.calm() && ChaseShots.aboardHer(angle, lead.way(), lead.viewer(now), t)) {
            // Aboard the chased ship the whole picture is thrown over as her wall gives way.
            shot = new WarpShots.Shot(shot.eye(), shot.at(), shot.roll() + BreachFilm.lurch(lead.way(),
                    lead.first(now), now / 1e9 % 1000), shot.zoom());
        }
        return shot.moved(on(less(lead.hostAt, own.centre())));
    }

    private static ChaseShots.Seen seen(Film f) {
        return new ChaseShots.Seen(f.berth, f.pose.at(), f.pose.tan(), f.guestSize, f.pose.axes()[0][1]);
    }

    /** As she would be seen now, had her road not been laid anew this frame; where she is has been led over already. */
    private static ChaseShots.Seen seenBefore(Film f, long now) {
        ChaseRoad.Pose was = f.roadWas.pose(f.clock(now), sight.calm());
        return new ChaseShots.Seen(f.shipWas.berth(), f.pose.at(), was.tan(), f.shipWas.size(), was.axes()[0][1]);
    }

    /** @return whether a tunnel is watched from outside it now, where hers and the other's are both seen */
    static boolean outside(long now) {
        WarpShots.Angle angle = sight.watched(now);
        if (angle == null) {
            return false;
        }
        Film lead = lead(now);
        if (lead != null && lead.away && lead.chaser()) {
            return lead.way() == Warp.Kind.TRANSWARP;
        }
        return lead != null && lead.lostAt == 0 && ChaseShots.outside(angle, lead.way(), lead.viewer(now),
                lead.clock(now));
    }

    /** @return the break-in the picture is about: the viewer's own ship's, else the first of those who come; or null */
    static Film lead(long now) {
        Film best = null;
        for (Film f : films(now)) {
            if (f.chaser()) {
                return f;
            }
            best = best == null || f.order < best.order ? f : best;
        }
        return best;
    }

    /** @return the break-in nearest its tear, or null */
    static Film nearest(long now) {
        Film best = null;
        for (Film f : films(now)) {
            best = best == null || Math.abs(f.q(now)) < Math.abs(best.q(now)) ? f : best;
        }
        return best;
    }

    /**
     * The light the break throws on a hull.
     *
     * @param before the light on her as it is
     * @param h her hull, where she is
     * @return the light with the break's in it
     */
    static WarpLight.HullLight lit(WarpLight.HullLight before, WarpHull h, long now) {
        Film f = nearest(now);
        if (f == null) {
            return before;
        }
        float[] c = glow(f, now);
        if (c[0] + c[1] + c[2] < 0.01f) {
            return before;
        }
        double[] d = less(f.holeAt, h.centre());
        double[] at = {dot(d, h.right()), dot(d, h.up()), dot(d, h.bow())};
        return new WarpLight.HullLight(before.amount(), before.key(), before.side(), before.rim(), at, c);
    }

    /** Adds the light of the break to what falls into the room its crew stand in. */
    static void room(float[] colour, long now) {
        Film f = nearest(now);
        if (f != null) {
            float[] c = glow(f, now);
            for (int a = 0; a < 3; a++) {
                colour[a] += 0.32f * c[a];
            }
        }
    }

    /** @return the colour and strength of the light at the place she comes through */
    static float[] glow(Film f, long now) {
        double q = f.q(now);
        double q1 = f.first(now);
        double shut = BreachFilm.Bore.shut(f.stageOf.together());
        double dim = AccessibilityHolder.get().flashReduced() ? 0.3 : 1;
        return scaled(switch (f.way()) {
            case NORMAL -> scaled(new float[] {1f, 0.62f, 0.3f}, BreachFilm.flash(q) * 4 * dim
                    + BreachFilm.open(q) * 1.1 + BreachFilm.strain(q) * 0.4);
            case TRANSWARP -> scaled(new float[] {1f, 0.5f, 0.92f}, BreachFilm.Bore.flash(q1) * 4 * dim
                    + BreachFilm.Bore.open(q1, shut) * 0.9
                    + (f.chaser() && q < 0 ? 0 : BreachFilm.Bore.seams(q1, shut) * 0.5));
            case RIPTIDE -> scaled(new float[] {1f, 0.7f, 0.42f}, BreachFilm.Soak.reach(q) * 1.1);
        }, f.grip(now));
    }

    private static float[] scaled(float[] c, double k) {
        return new float[] {(float) (c[0] * k), (float) (c[1] * k), (float) (c[2] * k)};
    }

    // ---------------------------------------------------------------------------------------------------------------
    // On her axes and off them

    /** @return a way in the world on the viewer's own axes */
    static double[] on(double[] world) {
        return new double[] {dot(world, own.right()), dot(world, own.up()), dot(world, own.bow())};
    }

    /** @return a way on the viewer's own axes in the world */
    static double[] off(double[] v) {
        double[] out = new double[3];
        for (int a = 0; a < 3; a++) {
            out[a] = own.right()[a] * v[0] + own.up()[a] * v[1] + own.bow()[a] * v[2];
        }
        return out;
    }

    static double dot(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    static double[] less(double[] a, double[] b) {
        return new double[] {a[0] - b[0], a[1] - b[1], a[2] - b[2]};
    }

    static double[] plus(double[] a, double[] b) {
        return new double[] {a[0] + b[0], a[1] + b[1], a[2] + b[2]};
    }
}
