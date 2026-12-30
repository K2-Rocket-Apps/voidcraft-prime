package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.adapter.vs.client.defense.VsShipHide;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.adapter.vs.client.warp.VsWarpRenderMotion;
import dev.voidcraft.client.warp.RiptideMotion;
import dev.voidcraft.client.warp.TranswarpMotion;
import dev.voidcraft.client.warp.WarpMotion;
import dev.voidcraft.client.warp.WarpShots;
import dev.voidcraft.client.warp.WarpSightings;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.joml.Matrix4d;
import org.joml.Vector3d;

/**
 * The other ships of her group in the same lane, as the Movie flies several: each comes up from behind into her place,
 * in her own bubble (or the tunnel's light, or Riptide's), and sways on her own; and where the whole group is, so that
 * the Warp camera frames all of it. Seen from the Warp camera and through her windows alike. Render thread only.
 */
final class WarpMates {

    /** Seconds between two ships' sways: far enough apart that no two of them move alike. */
    private static final double PHASE = 17.3;
    /** How far off one of the group may be and still be in the lane with her: metres, or the longer one's lengths. */
    private static final double REACH = 600;
    private static final double REACH_LENGTHS = 12;
    /** Seconds between two of them coming up into the lane once it is in the picture. */
    private static final double ENTRY_BEAT = 0.18;
    /** How quickly the camera takes in a group that has formed or closed up, a second. */
    private static final double EASE = 1.6;

    /** One of them as she is drawn now. */
    private record Mate(int place, long since) {
    }

    /** Those in the lane with her, by ship, and when each was first seen in it. */
    private static final Map<Long, Mate> IN_LANE = new HashMap<>();
    private static Mate drawing;
    /** How far from where she is the one drawn now is drawn, her lengths right, up and ahead, and how far rolled. */
    private static double[] aside;

    /** One of them as she was beside her before the snap: her transform and her hull, at rest. */
    private record Beside(Matrix4d toWorld, WarpHull hull, double beat) {
    }

    /** Those beside her before the snap, to be seen going on their own beats after she has gone, and she herself. */
    private static final Map<Long, Beside> BESIDE = new HashMap<>();
    private static Matrix4d herPlace;
    /** What brings the place she left to the place she is in now, while those behind her are still going; or null. */
    private static Matrix4d carried;
    /** Her middle at {@link #herPlace}, and her own beat, as they were before the snap. */
    private static double[] herMiddle;
    private static double herBeat;
    /** Set once a trip, when they are carried along with her, so that nothing told later moves the picture's clocks. */
    private static double behind;
    /** Those already moved by {@link Along}. */
    private static final Set<Long> ALONG = new HashSet<>();

    private static WarpShots.Flock flock;
    private static WarpShots.Flock wanted;
    private static long flockAt;
    private static long flockOf = -1;

    private WarpMates() {
    }

    static void clear() {
        IN_LANE.clear();
        BESIDE.clear();
        herPlace = null;
        carried = null;
        behind = 0;
        ALONG.clear();
        flock = null;
        wanted = null;
        flockOf = -1;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Who is with her

    private static Optional<Long> own(Minecraft client) {
        return client.player == null || client.level == null ? Optional.empty() : WarpHold.aboard(client.player);
    }

    /** Whether the lane is in the picture: from her own drawing in to her drawing out. */
    private static boolean lane(long now) {
        var v = WarpClient.visuals();
        return v.current().state() == Warp.State.TRANSIT
                && (WarpCamera.on() ? WarpCamera.transit(now) : v.warpSpace(now) > 0);
    }

    private static Optional<Warp.Mate> self() {
        long mine = own(Minecraft.getInstance()).orElse(-1L);
        return WarpClient.visuals().group().stream().filter(m -> m.ship() == mine).findFirst();
    }

    /** @return how long her own going is still watched for those of her group who go after her, seconds */
    static double behind() {
        return behind;
    }

    /**
     * @param group the group
     * @param hers when she goes, on the group's beats, seconds
     * @return how long after her the last of them goes; 0 when nobody does
     */
    static double after(List<Warp.Mate> group, double hers) {
        return Math.max(0, group.stream().mapToDouble(Warp.Mate::beatSeconds).max().orElse(hers) - hers);
    }

    /** @return whether any ship broke into the warp her own ship is in, her own among them (ADR-0187) */
    static boolean guests() {
        return !broken().isEmpty();
    }

    /** @return those who broke in, by ship */
    static List<Long> broken() {
        return WarpClient.visuals().group().stream().filter(Warp.Mate::guest).map(Warp.Mate::ship).toList();
    }

    /** @return those who set out together, by ship: the group without any who broke in */
    static List<Long> formation() {
        return WarpClient.visuals().group().stream().filter(mate -> !mate.guest()).map(Warp.Mate::ship).toList();
    }

    /** @return the ship whose warp it is, -1 when she goes alone */
    static long host() {
        return WarpClient.visuals().group().stream().filter(mate -> mate.place() == 0).findFirst()
                .map(Warp.Mate::ship).orElse(-1L);
    }

    /** Once a frame, before anything of the warp is drawn: takes in those that have come into the lane. */
    static void look(long now) {
        if (RenderPass.secondary()) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        List<Warp.Mate> group = WarpClient.visuals().group();
        Optional<Long> mine = own(client);
        carried = null;
        if (WarpClient.visuals().current().state() != Warp.State.TRANSIT) {
            behind = 0;
            ALONG.clear();
        }
        if (group.isEmpty() || mine.isEmpty()) {
            IN_LANE.clear();
            ALONG.clear();
            BESIDE.clear();
            return;
        }
        Optional<WarpHull> her = WarpHull.of(client.level, mine.get(), true);
        if (her.isEmpty()) {
            return;
        }
        going(client.level, group, mine.get(), now);
        if (WarpClient.visuals().current().state() != Warp.State.TRANSIT) {
            IN_LANE.clear();
            return;
        }
        boolean lane = lane(now);
        Set<Long> there = new HashSet<>();
        for (Warp.Mate mate : group) {
            long id = mate.ship();
            if (id == mine.get() || WarpHull.of(client.level, id, true)
                    .filter(h -> near(h, her.get())).isEmpty()) {
                continue;
            }
            there.add(id);
            IN_LANE.putIfAbsent(id, new Mate(mate.place(), 0));
            // Until the lane is in the picture her going, seen from where she left, is hers.
            if ((lane || carried != null) && (!ALONG.contains(id) || !VsWarpRenderMotion.moving(id))
                    && VsWarpRenderMotion.start(client.level, id, new Along(id))) {
                ALONG.add(id);
            }
        }
        IN_LANE.keySet().retainAll(there);
        ALONG.retainAll(there);
        if (lane) {
            // Those who broke in, and all the others to her who did, are there already: nobody comes up from behind.
            boolean broke = self().map(Warp.Mate::guest).orElse(false);
            List<Long> guests = broken();
            IN_LANE.replaceAll((id, mate) -> mate.since() != 0 ? mate : new Mate(mate.place(),
                    broke || guests.contains(id) ? now - 60_000_000_000L
                            : now + (long) (mate.place() * ENTRY_BEAT * 1e9)));
        }
    }

    /**
     * She jumps into the lane at her own snap and the Warp camera with her, while those behind her in the group have
     * yet to go. Their places beside her are kept from before the snap, so that they are seen going one after another
     * as the Movie shows it, whatever this client still has of them.
     */
    private static void going(Level level, List<Warp.Mate> group, long mine, long now) {
        double k = WarpCamera.on() ? WarpCamera.going(now) : Double.NaN;
        Optional<Matrix4d> here = VsClientShipTransforms.tickShipToWorld(level, mine).map(Matrix4d::new);
        if (Double.isNaN(k) || here.isEmpty()) {
            BESIDE.clear();
            herPlace = null;
            return;
        }
        if (WarpClient.visuals().current().state() != Warp.State.TRANSIT) {
            if (herPlace != null && jumped(here.get())) {
                // Her jump has been told of before her transit: where they all were is kept.
                return;
            }
            WarpHull her = WarpHull.of(level, mine, true).orElse(null);
            if (her == null) {
                return;
            }
            herPlace = here.get();
            herMiddle = her.centre();
            herBeat = self().map(Warp.Mate::beatSeconds).orElse(0.0);
            // One who went before her is kept where she last was, and seen on her way; one who has left them is not.
            Set<Long> ids = new HashSet<>();
            group.forEach(mate -> ids.add(mate.ship()));
            BESIDE.keySet().retainAll(ids);
            for (Warp.Mate mate : group) {
                Optional<WarpHull> hull = mate.ship() == mine ? Optional.empty()
                        : WarpHull.of(level, mate.ship(), true).filter(h -> near(h, her));
                hull.ifPresent(h -> VsClientShipTransforms.tickShipToWorld(level, mate.ship()).ifPresent(m ->
                        BESIDE.put(mate.ship(), new Beside(new Matrix4d(m), h, mate.beatSeconds()))));
            }
            return;
        }
        // Until her jump has reached this client, she and they are still where they were, and drawn there.
        if (herPlace == null || BESIDE.isEmpty() || !jumped(here.get())) {
            return;
        }
        carried = since(here.get());
        if (behind == 0) {
            // The beat she really went on is told with her going.
            herBeat = self().map(Warp.Mate::beatSeconds).orElse(herBeat);
            behind = after(group.stream().filter(mate -> BESIDE.containsKey(mate.ship())).toList(), herBeat);
        }
    }

    /** What brings {@link #herPlace} to where she is now. */
    private static Matrix4d since(Matrix4d here) {
        return new Matrix4d(here).mul(new Matrix4d(herPlace).invert());
    }

    /** Told by her middle: a turn alone moves the origin of her blocks by millions of metres. */
    private static boolean jumped(Matrix4d here) {
        Vector3d c = new Vector3d(herMiddle);
        return since(here).transformPosition(new Vector3d(c)).distance(c) > VsWarpRenderMotion.JUMP_METRES;
    }

    /** Draws each of those going, beside the place she went from, as it is carried along with her. */
    static void each(long now, Leaving draw) {
        double k = WarpCamera.going(now);
        if (carried == null || Double.isNaN(k) || RenderPass.secondary()) {
            return;
        }
        boolean calm = AccessibilityHolder.get().motionReduced();
        for (Map.Entry<Long, Beside> e : BESIDE.entrySet()) {
            Beside b = e.getValue();
            WarpPainter painter = WarpPainter.own(now);
            double clock = k + herBeat - b.beat();
            if (clock > leaves() || VsShipHide.hides(e.getKey())) {
                continue;
            }
            WarpHull h = carry(b.hull());
            double[] o = painter == null ? MovieOutside.going(h, clock, now, calm)
                    : painter.drawn(h, clock, true, now, calm);
            Matrix4d at = moved(h, o).mul(carried).mul(b.toWorld());
            WarpHullModel.at(at, () -> draw.draw(e.getKey(), h, clock));
        }
    }

    /** What is drawn of one of them going: her id, her hull at rest, and seconds from her own snap. */
    interface Leaving {
        void draw(Long ship, WarpHull hull, double clock);
    }

    /** @return how long after her snap a ship's going is drawn */
    private static double leaves() {
        return switch (WarpClient.visuals().way()) {
            case NORMAL -> WarpSightings.DEPARTURE_AFTER;
            case TRANSWARP -> TranswarpMotion.DEPARTURE_SECONDS;
            case RIPTIDE -> RiptideMotion.DEPARTURE_SECONDS;
        };
    }

    /** @return whether one of those going now may be part way through what she goes through */
    static boolean cuts(WarpPainter painter, long now) {
        boolean[] any = new boolean[1];
        each(now, (ship, hull, clock) -> any[0] |= painter.cuts(clock, true));
        return any[0];
    }

    private static WarpHull carry(WarpHull h) {
        Vector3d c = carried.transformPosition(new Vector3d(h.centre()));
        double[][] axes = new double[3][];
        double[][] was = {h.right(), h.up(), h.bow()};
        for (int a = 0; a < 3; a++) {
            Vector3d d = carried.transformDirection(new Vector3d(was[a])).normalize();
            axes[a] = new double[] {d.x, d.y, d.z};
        }
        return new WarpHull(new double[] {c.x, c.y, c.z}, axes[0], axes[1], axes[2], h.size());
    }

    /**
     * A hull's move, stretch and roll about its middle, in the world, as {@link VsWarpRenderMotion} gives a ship.
     *
     * @param h the hull at rest
     * @param o {right, up, along, stretch, shown, roll}
     * @return what takes a point of it at rest to where it is drawn
     */
    static Matrix4d moved(WarpHull h, double[] o) {
        double[] r = h.right();
        double[] u = h.up();
        double[] b = h.bow();
        Matrix4d axes = new Matrix4d(r[0], r[1], r[2], 0, u[0], u[1], u[2], 0, b[0], b[1], b[2], 0, 0, 0, 0, 1);
        double[] c = h.centre();
        return new Matrix4d().translate(c[0], c[1], c[2]).mul(axes).translate(o[0], o[1], o[2]).rotateZ(o[5])
                .scale(1, 1, Math.max(0.05, o[3])).mul(new Matrix4d(axes).transpose()).translate(-c[0], -c[1], -c[2]);
    }

    /** @return whether she is one of the group whose going is not to be drawn where she left from any more */
    static boolean has(Long ship) {
        if (ship == null) {
            return false;
        }
        Mate mate = IN_LANE.get(ship);
        return mate != null && mate.since() != 0 || carried != null && BESIDE.containsKey(ship);
    }

    /** Her crew stand where she really is while she is drawn coming up, thrown and swaying: they are left out. */
    static boolean hides(Entity entity) {
        if (IN_LANE.isEmpty() || !lane(WarpFrame.now())) {
            return false;
        }
        for (Long id : IN_LANE.keySet()) {
            Optional<WarpHull> hull = WarpHull.of(Minecraft.getInstance().level, id, true);
            if (hull.isEmpty()) {
                continue;
            }
            double[] d = hull.get().at(entity.position(), 0, 0, 0);
            double reach = hull.get().length() * 0.75;
            if (d[0] * d[0] + d[1] * d[1] + d[2] * d[2] < reach * reach) {
                return true;
            }
        }
        return false;
    }

    private static boolean near(WarpHull a, WarpHull b) {
        return apart(a, b) < Math.max(REACH, REACH_LENGTHS * Math.max(a.length(), b.length()));
    }

    private static double apart(WarpHull a, WarpHull b) {
        double x = a.centre()[0] - b.centre()[0];
        double y = a.centre()[1] - b.centre()[1];
        double z = a.centre()[2] - b.centre()[2];
        return Math.sqrt(x * x + y * y + z * z);
    }

    /** Draws each of them: what is given is called with her id and her hull at rest. */
    static void each(long now, BiConsumer<Long, WarpHull> draw) {
        if (IN_LANE.isEmpty() || RenderPass.secondary() || !lane(now)) {
            return;
        }
        Level level = Minecraft.getInstance().level;
        for (Map.Entry<Long, Mate> e : IN_LANE.entrySet()) {
            // One who has cloaked keeps her place and her clocks, and is only not drawn (ADR-0148).
            if (VsShipHide.hides(e.getKey()) || as(e.getValue(), null, () -> out(now))[2] < 0.5) {
                continue;
            }
            WarpHull.of(level, e.getKey(), true).ifPresent(h -> as(e.getValue(), beside(e.getKey(), h, now), () -> {
                draw.accept(e.getKey(), h);
                return null;
            }));
        }
    }

    private static <T> T as(Mate mate, double[] by, Supplier<T> what) {
        Mate before = drawing;
        double[] was = aside;
        drawing = mate;
        aside = by;
        try {
            return what.get();
        } finally {
            drawing = before;
            aside = was;
        }
    }

    /** Where a break-in has one of them drawn, for {@link #aside}; null when she is drawn where she is. */
    private static double[] beside(long id, WarpHull h, long now) {
        double[] by = WarpBreach.aside(id, now);
        double[] turn = WarpBreach.turn(id, now);
        double longer = WarpBreach.stretch(id, now);
        if (by == null) {
            return turn[0] == 0 && turn[1] == 0 && turn[2] == 0 && longer == 1 ? null
                    : new double[] {0, 0, 0, turn[0], turn[1], turn[2], longer};
        }
        double la = h.length();
        return new double[] {by[0] / la, by[1] / la, by[2] / la, turn[0], turn[1], turn[2], longer};
    }

    /** {@link #aside} of the ship drawn now, and how she is turned; her own ship is only ever turned. */
    private static double[] aside(long now) {
        if (drawing != null) {
            return aside == null ? new double[] {0, 0, 0, 0, 0, 0, 1} : aside;
        }
        double[] turn = WarpBreach.ownTurn(now);
        return new double[] {0, 0, 0, turn[0], turn[1], turn[2], WarpBreach.ownStretch(now)};
    }

    /**
     * How the hull drawn now is moved, with how far a break-in has her bow swung.
     *
     * @param id the ship
     * @param o {right, up, along, stretch, shown, roll}
     * @return the same, or with {swung, raised} and her middle after them ({@code VsWarpRenderMotion.Motion})
     */
    static double[] turning(long id, double[] o, long now) {
        double[] by = aside(now);
        double[] m = rolled(o, by, plain());
        if (by[4] == 0 && by[5] == 0) {
            return m;
        }
        return VsClientShipTransforms.blockExtent(Minecraft.getInstance().level, id)
                .map(b -> new double[] {m[0], m[1], m[2], m[3], m[4], m[5], by[4], by[5],
                    (b.min().x() + b.max().x() + 1) / 2.0, (b.min().y() + b.max().y() + 1) / 2.0,
                    (b.min().z() + b.max().z() + 1) / 2.0})
                // Her blocks not told yet: turned all the same, as her light is, only about her pivot.
                .orElseGet(() -> new double[] {m[0], m[1], m[2], m[3], m[4], m[5], by[4], by[5]});
    }

    private static boolean plain() {
        return WarpClient.visuals().way() == Warp.Kind.NORMAL;
    }

    /**
     * By Transwarp and Riptide a ship's pose has her roll in it, and a break-in's with it; the ordinary warp's has
     * none.
     *
     * @param plain whether it is the ordinary warp
     * @return how the hull is moved, banked as a break-in has her
     */
    static double[] rolled(double[] o, double[] by, boolean plain) {
        if (!plain || by[3] == 0) {
            return o;
        }
        double[] out = o.clone();
        out[5] += by[3];
        return out;
    }

    /** A hull where she is drawn, and what is left of her motion to do from there. */
    record Placed(WarpHull hull, double[] o) {
    }

    /** @return her hull moved by {@code o} and with her bow swung as a break-in has it; as it was when none does */
    static Placed placed(WarpHull h, double[] o, long now) {
        double[] by = aside(now);
        if (drawing == null && by[4] == 0 && by[5] == 0 || drawing != null && aside == null) {
            return new Placed(h, rolled(o, by, plain()));
        }
        return swung(h, rolled(o, by, plain()), by);
    }

    /**
     * @param by {.., .., .., .., how far her bow is swung to her right, how far up}, radians
     * @return her hull as {@code WarpRenderMatrix} draws her blocks: turned about her middle
     */
    static Placed swung(WarpHull h, double[] o, double[] by) {
        double[][] a = {h.right(), h.up(), h.bow()};
        double[] f = {Math.sin(by[4]) * Math.cos(by[5]), Math.sin(by[5]), Math.cos(by[4]) * Math.cos(by[5])};
        double[] r = {Math.cos(by[4]), 0, -Math.sin(by[4])};
        double[] u = {f[1] * r[2] - f[2] * r[1], f[2] * r[0] - f[0] * r[2], f[0] * r[1] - f[1] * r[0]};
        double[][] out = new double[3][3];
        double[][] in = {r, u, f};
        for (int i = 0; i < 3; i++) {
            for (int k = 0; k < 3; k++) {
                out[i][k] = a[0][k] * in[i][0] + a[1][k] * in[i][1] + a[2][k] * in[i][2];
            }
        }
        return new Placed(new WarpHull(h.at(net.minecraft.world.phys.Vec3.ZERO, o[0], o[1], o[2]), out[0], out[1],
                out[2], h.size()), new double[] {0, 0, 0, o[3], o[4], o[5]});
    }

    // ---------------------------------------------------------------------------------------------------------------
    // How each is drawn

    /** @return whether what is drawn now is one of the others, not her own ship */
    static boolean drawing() {
        return drawing != null;
    }

    /** @return the clock the ship drawn now sways by, seconds */
    static double clock(long now) {
        return now / 1e9 + (drawing == null ? 0 : drawing.place() * PHASE);
    }

    /** @return how long the ship drawn now has been in the lane, seconds; {@code own} for the player's own */
    static double since(long now, double own) {
        return drawing == null ? own : drawing.since() == 0 ? 0 : (now - drawing.since()) / 1e9;
    }

    /** How the ship drawn now goes on ahead as she drops out before the player's own ({@link WarpMotion#outOfLane}). */
    private static double[] out(long now) {
        double left = Double.NaN;
        if (drawing != null) {
            // The beats they drop out on: 0.6 s a place, transwarp's 0.15 s, Riptide's 0.4 s (docs/warp.md).
            double beat = switch (WarpClient.visuals().way()) {
                case NORMAL -> 0.6;
                case TRANSWARP -> 3 / 20.0;
                case RIPTIDE -> 8 / 20.0;
            };
            int ahead = self().map(Warp.Mate::place).orElse(0) - drawing.place();
            left = ahead > 0 ? WarpClient.visuals().secondsToDropOut(now) - ahead * beat : Double.NaN;
        }
        return WarpMotion.outOfLane(left, AccessibilityHolder.get().motionReduced());
    }

    /** @return how the ship drawn now rides in the ordinary warp */
    static WarpMotion.Pose pose(long now) {
        if (drawing == null) {
            return WarpCamera.pose(now);
        }
        WarpMotion.Pose p = WarpStorm.thrown(WarpMotion.underWay(since(now, 0),
                AccessibilityHolder.get().motionReduced()), now);
        double[] o = out(now);
        double[] by = aside(now);
        return new WarpMotion.Pose(p.along() + o[0] + by[2], p.right() + by[0], p.up() + by[1],
                p.stretch() * o[1], p.visible() && o[2] > 0,
                p.bubble(), p.reveal(), p.swell(), p.engines());
    }

    /** In the tunnel, too, each of the others comes up from behind, and goes on ahead. */
    static TranswarpMotion.Pose entered(TranswarpMotion.Pose p, long now) {
        double[] by = aside(now);
        if (drawing == null) {
            return by[3] == 0 && by[6] == 1 ? p : new TranswarpMotion.Pose(p.along(), p.right(), p.up(),
                    p.stretch() * by[6], p.visible(),
                    p.roll() + by[3], p.pull(), p.engines());
        }
        WarpMotion.Pose in = WarpMotion.underWay(since(now, 0), AccessibilityHolder.get().motionReduced());
        double[] o = out(now);
        return new TranswarpMotion.Pose(p.along() + in.along() + o[0] + by[2], p.right() + by[0], p.up() + by[1],
                p.stretch() * in.stretch() * o[1] * by[6], p.visible() && o[2] > 0, p.roll() + by[3], p.pull(),
                p.engines());
    }

    /** By Riptide each of the others goes on ahead as she leaves it. */
    static RiptideMotion.Pose leaving(RiptideMotion.Pose p, long now) {
        double[] by = aside(now);
        if (drawing == null) {
            return by[3] == 0 ? p : new RiptideMotion.Pose(p.along(), p.right(), p.up(), p.stretch(), p.visible(),
                    p.roll() + by[3], p.light(), p.reveal(), p.engines());
        }
        double[] o = out(now);
        return new RiptideMotion.Pose(p.along() + o[0] + by[2], p.right() + by[0], p.up() + by[1],
                p.stretch() * o[1], p.visible() && o[2] > 0, p.roll() + by[3], p.light(), p.reveal(), p.engines());
    }

    /** One of the others' hull while she is in the lane. */
    private record Along(long id) implements VsWarpRenderMotion.Motion {
        @Override
        public double[] at(long nanos) {
            Mate mate = IN_LANE.get(id);
            if (mate == null || WarpClient.visuals().current().state() != Warp.State.TRANSIT) {
                return null;
            }
            if (!lane(nanos) || mate.since() == 0) {
                // While her own ship is still drawn going, or already coming out, the lane is not there to see.
                return new double[] {0, 0, 0, 1, WarpCamera.on() ? 0 : 1, 0};
            }
            boolean calm = AccessibilityHolder.get().motionReduced();
            return WarpHull.of(Minecraft.getInstance().level, id, true).map(h -> as(mate, beside(id, h, nanos), () -> {
                WarpPainter painter = WarpPainter.own(nanos);
                return turning(id, painter == null ? MovieOutside.drawn(h, pose(nanos), clock(nanos), 1, true, calm)
                        : WarpClient.visuals().way() == Warp.Kind.TRANSWARP
                                ? TranswarpOutside.drawn(h, TranswarpOutside.underWay(nanos, calm))
                                : RiptideOutside.drawn(h, RiptideOutside.underWay(nanos, calm)), nanos);
            })).orElse(null);
        }

        @Override
        public boolean holdsThroughJump() {
            return false;
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Where the group is

    /**
     * @param h her own hull at rest
     * @param now the clock
     * @return the group on her axes from her middle, as it is framed now; herself alone when she goes alone
     */
    static WarpShots.Flock flock(WarpHull h, long now) {
        long mine = own(Minecraft.getInstance()).orElse(-1L);
        WarpShots.Flock alone = WarpShots.Flock.alone(h.length());
        if (flock == null || flockOf != mine || now - flockAt > 1_000_000_000L) {
            flock = null;
            wanted = null;
            flockOf = mine;
        }
        WarpShots.Flock measured = measure(h, mine);
        // One of them on her way between two places is far from the rest for a moment: the frame waits for her. And
        // those who drop out after her come out into the same picture, though she is told that her group is over.
        boolean over = WarpClient.visuals().group().isEmpty() && Double.isNaN(WarpCamera.coming(now));
        wanted = measured != null ? measured : wanted == null || over ? alone : wanted;
        double k = 1 - Math.exp(-Math.max(0, now - flockAt) / 1e9 * EASE);
        flock = flock == null ? wanted : WarpShots.Flock.mix(flock, wanted, k);
        flockAt = now;
        return flock;
    }

    /** @return the group as it is now, null when some of it is not here */
    private static WarpShots.Flock measure(WarpHull h, long mine) {
        List<Warp.Mate> group = WarpClient.visuals().group();
        if (group.size() < 2 || mine < 0) {
            return null;
        }
        // Those who broke in keep four hundred metres off: framed with them she would be a speck.
        boolean broke = group.stream().anyMatch(mate -> mate.ship() == mine && mate.guest());
        group = group.stream().filter(mate -> !broke && !mate.guest()).toList();
        if (group.size() < 2) {
            return WarpShots.Flock.alone(h.length());
        }
        Level level = Minecraft.getInstance().level;
        List<double[]> places = new ArrayList<>();
        double longest = h.length();
        for (Warp.Mate mate : group) {
            if (mate.ship() == mine) {
                places.add(new double[3]);
                continue;
            }
            Optional<WarpHull> other = WarpHull.of(level, mate.ship(), true).filter(o -> near(o, h));
            if (other.isEmpty()) {
                return null;
            }
            longest = Math.max(longest, other.get().length());
            double[] d = new double[3];
            for (int a = 0; a < 3; a++) {
                double by = other.get().centre()[a] - h.centre()[a];
                d[0] += by * h.right()[a];
                d[1] += by * h.up()[a];
                d[2] += by * h.bow()[a];
            }
            places.add(d);
        }
        return WarpShots.Flock.of(longest, places).with(h.length());
    }
}
