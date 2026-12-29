package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.adapter.vs.client.defense.VsShipHide;
import dev.voidcraft.client.warp.BreachFilm;
import dev.voidcraft.client.warp.BreachPlace;
import dev.voidcraft.client.warp.BreachShots;
import dev.voidcraft.client.warp.WarpMotion;
import dev.voidcraft.client.warp.WarpShots;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.Level;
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
    /** How long a break-in that came to nothing takes to fade, seconds. */
    private static final double FADE = 0.6;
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

    /** One break-in. */
    static final class Film {
        final long host;
        final long guest;
        /** Whether the viewer is aboard her who breaks in. */
        final boolean chaser;
        final int side;
        private Warp.BreachStage stage;
        private long tearAt;
        private double felt;
        private long lostAt;
        private double[] hostSize = UNKNOWN;
        private double[] guestSize = UNKNOWN;
        private double[] rest;
        private long placedAt;
        private BreachPlace.Scene scene;
        /** Where each is drawn, and where she comes through, world. */
        private double[] hostAt;
        private double[] guestAt;
        private double[] holeAt;
        /** How far the other is drawn from where she is, world; null while this client has not got her. */
        private double[] aside;

        private Film(WarpBreachCues.View v) {
            host = v.host();
            guest = v.guest();
            chaser = v.role() == Warp.BreachRole.CHASER;
            side = v.side();
        }

        /** @return seconds from the tear */
        double q(long now) {
            return (now - tearAt) / 1e9;
        }

        /** @return how much of it is there: 1, falling to nothing when it came to nothing */
        double much(long now) {
            return lostAt == 0 ? 1 : Math.max(0, 1 - (now - lostAt) / 1e9 / FADE);
        }

        BreachPlace.Scene scene() {
            return scene;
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

        /** @return the ship the viewer is not aboard */
        long other() {
            return chaser ? host : guest;
        }
    }

    private static final Map<Long, Film> FILMS = new LinkedHashMap<>();
    /** Those who broke in, by ship, and when each was first in the group here. */
    private static final Map<Long, Long> SEEN = new HashMap<>();
    private static long looked;
    private static WarpHull own;
    private static long mine = -1;
    private static StandIn standIn;

    private WarpBreach() {
    }

    /** @param other what draws a ship that has not come yet; null for nothing */
    static void standIn(StandIn other) {
        standIn = other;
    }

    static StandIn standIn() {
        return standIn;
    }

    static void clear() {
        FILMS.clear();
        SEEN.clear();
        own = null;
        mine = -1;
        looked = 0;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Which there are

    /** @return the break-ins in hand now, each with its places worked out */
    static Collection<Film> films(long now) {
        if (now - looked > 1_000_000L || now < looked) {
            looked = now;
            look(now);
        }
        return FILMS.values();
    }

    private static void look(long now) {
        List<WarpBreachCues.View> views = WarpChaseClient.cues().views(now);
        if (views.isEmpty() && FILMS.isEmpty() && !WarpMates.guests()) {
            // As in nearly every frame of every warp: nobody breaks in, and nobody has.
            SEEN.clear();
            own = null;
            return;
        }
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.level == null || client.player == null
                || WarpClient.visuals().current().state() != Warp.State.TRANSIT) {
            FILMS.clear();
            SEEN.clear();
            own = null;
            return;
        }
        List<Long> broke = WarpMates.broken();
        SEEN.keySet().retainAll(broke);
        broke.forEach(id -> SEEN.putIfAbsent(id, now));
        for (WarpBreachCues.View v : views) {
            if (v.stage() == Warp.BreachStage.CLOSING || v.stage() == Warp.BreachStage.FAILED) {
                continue;
            }
            Film f = FILMS.get(v.guest());
            if (f == null || f.host != v.host()) {
                f = new Film(v);
                FILMS.put(v.guest(), f);
            }
            f.stage = v.stage();
            f.lostAt = 0;
            f.felt = v.shake();
            double q = v.stage() == Warp.BreachStage.BREAKING_IN ? Math.min(v.q(), HOLD) : v.q();
            f.tearAt = now - (long) (q * 1e9);
        }
        for (Iterator<Film> it = FILMS.values().iterator(); it.hasNext(); ) {
            Film f = it.next();
            boolean told = views.stream().anyMatch(v -> v.guest() == f.guest && v.host() == f.host);
            if (!told && f.stage == Warp.BreachStage.BREAKING_IN) {
                // It came to nothing: what is seen of it stands still and fades.
                f.lostAt = f.lostAt == 0 ? now : f.lostAt;
                f.tearAt = now - (long) (Math.min(f.q(now), HOLD) * 1e9);
            }
            f.felt = told ? f.felt : 0;
            if (f.much(now) <= 0 || f.q(now) > BreachFilm.LAST) {
                it.remove();
            }
        }
        if (FILMS.isEmpty() && !WarpMates.guests()) {
            own = null;
            return;
        }
        mine = WarpHold.aboard(client.player).orElse(-1L);
        own = mine < 0 ? null : WarpHull.of(client.level, mine, true).orElse(own);
        for (Iterator<Film> it = FILMS.values().iterator(); it.hasNext(); ) {
            Film f = it.next();
            if (own == null || !place(f, client.level, now)) {
                it.remove();
            }
        }
    }

    /** @return whether everything of it could be placed */
    private static boolean place(Film f, Level level, long now) {
        boolean torn = f.stage != Warp.BreachStage.BREAKING_IN;
        Optional<WarpHull> host = f.host == mine ? Optional.of(own) : there(level, f.host);
        Optional<WarpHull> guest = f.guest == mine ? Optional.of(own) : there(level, f.guest);
        if (f.chaser ? guest.isEmpty() : host.isEmpty()) {
            return false;
        }
        double k = f.placedAt == 0 ? 1 : 1 - Math.exp(-(now - f.placedAt) / 1e9 / SETTLE);
        f.placedAt = now;
        f.hostSize = toward(f.hostSize, host.map(WarpHull::size).or(() -> held(f.host)).orElse(f.hostSize), k);
        f.guestSize = toward(f.guestSize, guest.map(WarpHull::size).or(() -> held(f.guest)).orElse(f.guestSize), k);
        double[] rest = torn && host.isPresent() && guest.isPresent()
                ? on(less(guest.get().centre(), host.get().centre()))
                : BreachPlace.rest(f.side, f.hostSize, f.guestSize);
        f.rest = f.rest == null ? rest : toward(f.rest, rest, k);
        Warp.Kind way = WarpClient.visuals().way();
        double round = BreachPlace.round(way, f.side, f.hostSize, f.guestSize);
        if (way == Warp.Kind.TRANSWARP && f.host == mine) {
            // The tunnel that holds a formation is wide enough for all of it, and hers is in the middle meanwhile.
            WarpShots.Flock flock = WarpMates.flock(own, now);
            round = Math.max(round, flock.tunnel() + Math.hypot(flock.centre()[0], flock.centre()[1]));
        }
        f.scene = new BreachPlace.Scene(way, f.side, f.hostSize, f.guestSize, round, f.rest);
        double q = f.q(now);
        double[] at = off(BreachPlace.at(f.scene, q));
        double[] jolt = off(jolt(f, now));
        if (f.chaser) {
            f.guestAt = guest.get().centre();
            f.hostAt = plus(less(f.guestAt, at), jolt);
        } else {
            f.hostAt = host.get().centre();
            f.guestAt = plus(plus(f.hostAt, at), jolt);
        }
        f.holeAt = plus(plus(f.hostAt, off(BreachPlace.hole(f.scene))), f.chaser ? new double[3] : jolt);
        Optional<WarpHull> other = f.chaser ? host : guest;
        f.aside = torn ? other.map(h -> less(f.chaser ? f.hostAt : f.guestAt, h.centre())).orElse(null) : null;
        return true;
    }

    private static double[] toward(double[] from, double[] to, double k) {
        double[] out = new double[3];
        for (int a = 0; a < 3; a++) {
            out[a] = from[a] + (to[a] - from[a]) * k;
        }
        return out;
    }

    private static Optional<WarpHull> there(Level level, long id) {
        return WarpHull.of(level, id, true).filter(h -> {
            double[] d = less(h.centre(), own.centre());
            return d[0] * d[0] + d[1] * d[1] + d[2] * d[2] < REACH * REACH;
        });
    }

    private static Optional<double[]> held(long id) {
        return standIn == null ? Optional.empty() : standIn.size(id);
    }

    /** What the strain and the tear do to one ship as the other sees her, metres on her axes. */
    private static double[] jolt(Film f, long now) {
        double t = now / 1e9;
        double k = shake(f, now) * WarpMotion.shipLength(f.guestSize[0], f.guestSize[1], f.guestSize[2]) * 0.012;
        return new double[] {WarpMotion.jolt(t, 1) * k, WarpMotion.jolt(t, 4) * k, WarpMotion.jolt(t, 7) * k};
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

    /**
     * How far from where she is one of those in the bubble is drawn.
     *
     * @param id one of them, not the viewer's own ship
     * @return metres to the right, up and ahead; null when she is drawn where she is
     */
    static double[] aside(long id, long now) {
        double[] sum = null;
        for (Film f : films(now)) {
            if (f.aside != null && (f.chaser || id == f.guest)) {
                double[] d = on(f.aside);
                sum = sum == null ? d : new double[] {sum[0] + d[0], sum[1] + d[1], sum[2] + d[2]};
            }
        }
        return sum;
    }

    /** @return how far one of them is rolled as she comes in, radians */
    static double roll(long id, long now) {
        boolean calm = AccessibilityHolder.get().motionReduced();
        for (Film f : films(now)) {
            if (id == f.guest) {
                return roll(f, now, calm);
            }
        }
        return 0;
    }

    static double roll(Film f, long now, boolean calm) {
        return switch (f.scene.way()) {
            case NORMAL -> 0;
            case TRANSWARP -> BreachFilm.Bore.roll(f.q(now), calm);
            case RIPTIDE -> BreachFilm.Soak.roll(f.q(now), calm);
        };
    }

    /** @return the roll of the viewer's own ship, as the Warp camera sees it */
    static double ownRoll(long now) {
        return FILMS.isEmpty() ? 0 : roll(mine, now);
    }

    /** The ship in whose bubble they all are, and those who broke into it, as they are drawn. */
    record Together(long host, double[] at, double[] size, List<BreachPlace.Held> guests, List<Long> ids) {
    }

    /** @return the bubble this ship is in with any that broke in; null when there is none */
    static Together together(long now) {
        Collection<Film> films = films(now);
        if (own == null) {
            return null;
        }
        Level level = Minecraft.getInstance().level;
        Film any = films.stream().findFirst().orElse(null);
        long host = any != null ? any.host : WarpMates.host();
        double[] at = null;
        double[] size = null;
        if (any != null) {
            at = any.hostAt;
            size = any.hostSize;
        } else {
            WarpHull h = host == mine ? own : there(level, host).orElse(null);
            if (h == null) {
                return null;
            }
            at = h.centre();
            size = h.size();
        }
        List<BreachPlace.Held> guests = new ArrayList<>();
        List<Long> ids = new ArrayList<>();
        for (Film f : films) {
            if (f.host == host) {
                double q = f.q(now);
                double much = f.scene.way() == Warp.Kind.NORMAL ? BreachFilm.shared(q)
                        : WarpMotion.ease(0.6, 3.6, q);
                guests.add(new BreachPlace.Held(on(less(f.guestAt, f.hostAt)), f.guestSize, much));
                ids.add(f.guest);
            }
        }
        double[] whole = any != null && any.chaser && any.aside != null ? any.aside : new double[3];
        for (long id : WarpMates.broken()) {
            // One who has cloaked is not to be told by the room made for her (ADR-0148).
            if (ids.contains(id) || id != mine && VsShipHide.hides(id)) {
                continue;
            }
            WarpHull h = id == mine ? own : there(level, id).orElse(null);
            if (h != null) {
                guests.add(new BreachPlace.Held(on(less(plus(h.centre(), id == mine ? new double[3] : whole), at)),
                        h.size(), WarpMotion.ease(0, CLOSE, (now - SEEN.getOrDefault(id, now)) / 1e9)));
                ids.add(id);
            }
        }
        return guests.isEmpty() ? null : new Together(host, at, size, guests, ids);
    }

    /** @return whether a ship's own bubble is not to be drawn: she is in one that holds others, or her own bursts */
    static boolean bubbled(long id, long now) {
        if (WarpClient.visuals().way() != Warp.Kind.NORMAL) {
            return false;
        }
        for (Film f : films(now)) {
            if (id == f.host || id == f.guest) {
                return true;
            }
        }
        return own != null && WarpMates.guests() && (id == WarpMates.host() || WarpMates.broken().contains(id));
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
        return BreachFilm.shake(f.q(now), AccessibilityHolder.get().motionReduced()) * f.much(now)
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
            most = Math.max(most, f.scene.way() == Warp.Kind.RIPTIDE ? 0 : light(f, now) * f.much(now));
        }
        return dim ? 0 : most * 0.55;
    }

    /** @return the light of the tear itself */
    static double light(Film f, long now) {
        double q = f.q(now);
        return f.scene.way() == Warp.Kind.TRANSWARP ? BreachFilm.Bore.flash(q) : BreachFilm.flash(q);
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

    /** @return the shot the break-in is watched by, or null when the camera does as it does in any warp */
    static WarpShots.Shot shot(WarpShots.Angle angle, long now) {
        Film near = nearest(now);
        if (near == null || near.lostAt != 0) {
            return null;
        }
        double[] middle = near.hostAt;
        return BreachShots.shot(angle, new BreachShots.Stage(near.scene, near.chaser, on(less(near.hostAt,
                own.centre())), on(less(near.guestAt, own.centre())), on(less(near.holeAt, own.centre())),
                on(less(middle, own.centre()))), near.q(now));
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
        double[] hers = h.centre();
        if (f.aside != null && (f.chaser ? !same(h, own) : same(h, f.guestAt, f.aside))) {
            hers = plus(hers, f.aside);
        }
        double[] d = less(f.holeAt, hers);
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
        double dim = (AccessibilityHolder.get().flashReduced() ? 0.3 : 1) * f.much(now);
        return switch (f.scene.way()) {
            case NORMAL -> scaled(new float[] {1f, 0.62f, 0.3f}, BreachFilm.flash(q) * 4 * dim
                    + BreachFilm.open(q) * 1.1 + BreachFilm.strain(q) * 0.4);
            case TRANSWARP -> scaled(new float[] {1f, 0.5f, 0.92f}, BreachFilm.Bore.flash(q) * 4 * dim
                    + BreachFilm.Bore.open(q) * 0.9 + (f.chaser && q < 0 ? 0 : BreachFilm.Bore.seams(q) * 0.5));
            case RIPTIDE -> scaled(new float[] {1f, 0.7f, 0.42f}, BreachFilm.Soak.reach(q) * 1.1);
        };
    }

    private static float[] scaled(float[] c, double k) {
        return new float[] {(float) (c[0] * k), (float) (c[1] * k), (float) (c[2] * k)};
    }

    private static boolean same(WarpHull a, WarpHull b) {
        double[] d = less(a.centre(), b.centre());
        return dot(d, d) < 4;
    }

    private static boolean same(WarpHull a, double[] drawn, double[] aside) {
        double[] d = less(plus(a.centre(), aside), drawn);
        return dot(d, d) < 4;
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
