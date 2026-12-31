package dev.voidcraft.adapter.fabric.client.farhull;

import dev.voidcraft.adapter.fabric.client.ship.ClientShipEngine;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.client.farhull.FarHullOwnership;
import dev.voidcraft.client.farhull.FarHullPose;
import dev.voidcraft.client.farhull.FarHullStore;
import dev.voidcraft.contract.warp.WarpRenderMotion;
import dev.voidcraft.model.farhull.FarHullLevel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * The far hulls' side of a warp seen from outside (Issue #999 with ADR-0171): what {@link FarHullWarp} does, without
 * the game, so it can be tested. One per client; the client thread and the render thread (the same thread) only.
 *
 * <ul>
 *   <li><b>Found by place.</b> A warp event names a ship by where she is, her anchor, which lies in her own extent: the
 *       far hull whose extent holds the point is hers (the nearest of those whose extent holds it). A point no extent
 *       holds is a ship whose far hull this client does not hold, never the neighbour whose radius it is within.</li>
 *   <li><b>Moved.</b> A far hull given a {@link WarpRenderMotion} is drawn with that motion's offsets by the
 *       transform the engine's own ships are ({@link ClientShipEngine#warpToWorld}), and by the far pass only: her
 *       ordinary far drawing stands aside.</li>
 *   <li><b>Held.</b> While a motion that holds through her jump runs, she is drawn where she was even after the stream
 *       drops her, her pose jumps or the store forgets her: this keeps her pose and the hull object (her shape) itself.
 *       She is held for at most {@link #HOLD_SECONDS} after the store lost her, and no motion runs longer than
 *       {@link #MOTION_SECONDS}.</li>
 *   <li><b>Let go.</b> When her motion ends she is let go at once. One that ended with her hidden (she has gone) is
 *       not drawn at the place she left from the stream's last word of her there, only from a newer one.</li>
 *   <li><b>Awaited.</b> A hull that jumped into view ({@link FarHullStore.Hull#arrivedAt}) or that stands where an
 *       arrival is looked for ({@link #find} with {@code arriving}) is not drawn at rest until her arrival's motion
 *       starts, for at most {@link #ARRIVED_SECONDS}, or {@link #EXPECT_LINGER_SECONDS} after the arrival stopped
 *       being looked for.</li>
 *   <li><b>Handed over.</b> Exactly one draws her: the engine, with the same motion, once it holds
 *       {@link FarHullOwnership#NEAR_COVERAGE} of her and runs her motion; else the far pass, which then keeps the
 *       engine's partial copy away. While the far pass draws nothing (a shader pack, a failure, the warp corridor) the
 *       engine's copy, partial or not, is all there is of her: it is given her motion and never kept away. Decided once
 *       a client tick.</li>
 *   <li><b>Hidden.</b> A ship her stealth field hides from this player is never found, moved or held.</li>
 * </ul>
 * Nothing here runs per hull per frame while no far hull warps: {@link #idle} is then true, and {@link #skips} reads
 * one field of the hull.
 */
final class FarHullWarps {
    /** How long a held hull is held after the store lost her. */
    static final double HOLD_SECONDS = 12;
    /** The longest any motion runs here: a spin-up, its grace, her going (a lost word must not hold her for good). */
    static final double MOTION_SECONDS = 45;
    /** How long a hull that jumped into view waits for her arrival to start. */
    static final double ARRIVED_SECONDS = 1.0;
    /** How long an arrival looked for at a place is still looked for after the last time it was asked about. */
    static final double EXPECT_LINGER_SECONDS = 0.5;
    /** The longest an arrival is looked for at all. */
    static final double EXPECT_SECONDS = 6;
    /** How long a hull seen to leave is not drawn from the stream's last word of her where she was. */
    static final double LEFT_SECONDS = 30;
    /** How far outside her extent a point is still held by it, metres. */
    static final double EXTENT_MARGIN_METRES = 1;
    /** The most arrivals looked for at once. */
    static final int MAX_EXPECTED = 16;

    /** What the far hulls ask of the engine and of the stealth rule. */
    interface Engine {
        /** @return whether the engine holds her */
        boolean loaded(long id);

        /** @return the share of her chunks the engine holds, asked only of one loaded */
        double coverage(long id);

        /** @return whether the engine runs a warp render motion for her ({@link ClientShipEngine#warpMoving}) */
        boolean moving(long id);

        /** @return whether the engine took the motion ({@link ClientShipEngine#startWarp}) */
        boolean start(long id, WarpRenderMotion motion);

        /** @return whether her stealth field keeps her out of this player's frame (ADR-0148) */
        boolean hides(long id);

        /** @return whether the far pass draws at all this frame ({@code FarHullPass.drawing}) */
        boolean farPassDraws();
    }

    /** One far hull's running motion, and where she is drawn from. */
    static final class Moving {
        private final long id;
        private final WarpRenderMotion motion;
        private final boolean holds;
        private final double startedAt;
        /** The hull object she is drawn with: the store's, kept after the store lets her go. */
        private FarHullStore.Hull shape;
        /** Where she is this frame, unmoved: her live pose, or the held one. */
        private FarHullPose pose;
        /** Her last pose before the stream lost her or she jumped. */
        private FarHullPose held;
        private double lostAt = Double.NaN;
        private double[] offsets;
        private long offsetsFrame = Long.MIN_VALUE;
        private boolean lastShown = true;
        private boolean farDraws;

        private Moving(long id, WarpRenderMotion motion, double startedAt) {
            this.id = id;
            this.motion = motion;
            this.holds = motion.holdsThroughJump();
            this.startedAt = startedAt;
        }

        /** @return her engine id */
        long id() {
            return id;
        }

        /** @return her pose this frame before the motion's offsets */
        FarHullPose pose() {
            return pose;
        }

        /** @return the motion's offsets this frame */
        double[] offsets() {
            return offsets;
        }

        /** @return the hull she is drawn with: her levels */
        FarHullStore.Hull shape() {
            return shape;
        }
    }

    private record Expected(double x, double y, double z, double first, double last) { }

    private final FarHullStore store;
    private final Engine engine;
    private final Map<Long, Moving> moving = new LinkedHashMap<>();
    private final Map<Long, Double> startedAt = new HashMap<>();
    private final Map<Long, Double> leftAt = new HashMap<>();
    private final List<Expected> expected = new ArrayList<>();
    private final List<Moving> drawn = new ArrayList<>();
    private long drawnFrame = Long.MIN_VALUE;

    FarHullWarps(FarHullStore store, Engine engine) {
        this.store = store;
        this.engine = engine;
    }

    private static double seconds(long nanos) {
        return nanos / 1e9;
    }

    // --- finding -----------------------------------------------------------------------------------------------------

    /**
     * The far hull where a warp event says a ship is: the one whose extent holds the point.
     *
     * @param x the event's point, world
     * @param y the event's point, world
     * @param z the event's point, world
     * @param arriving whether the event is an arrival: one is then looked for here, and a hull that comes here is not
     *     drawn at rest until her arrival starts
     * @param nanos the clock
     * @return her hull, unmoved; empty when no drawable far hull is there
     */
    Optional<FarHullWarp.Hull> find(double x, double y, double z, boolean arriving, long nanos) {
        double now = seconds(nanos);
        if (arriving) {
            expect(x, y, z, now);
        }
        Best best = new Best(x, y, z);
        for (FarHullStore.Hull hull : store.hulls()) {
            if (!engine.hides(hull.id()) && hull.ready(now)) {
                best.consider(hull.id(), hull, hull.motion().at(now));
            }
        }
        for (Moving m : moving.values()) {
            // Where a departure holds her, which may no longer be where the stream says she is.
            if (!engine.hides(m.id) && resolve(m, now)) {
                best.consider(m.id, m.shape, m.pose);
            }
        }
        return best.shape == null ? Optional.empty() : Optional.of(hullOf(best.id, best.pose, finest(best.shape)));
    }

    /** The best hull for a point so far: of those whose extent holds it, the one whose anchor is nearest. */
    private static final class Best {
        private final double x;
        private final double y;
        private final double z;
        private long id;
        private FarHullStore.Hull shape;
        private FarHullPose pose;
        private double distance = Double.POSITIVE_INFINITY;

        Best(double x, double y, double z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        void consider(long id, FarHullStore.Hull shape, FarHullPose pose) {
            FarHullLevel box = finest(shape);
            if (box == null) {
                return;
            }
            double dx = pose.worldAnchor().x() - x;
            double dy = pose.worldAnchor().y() - y;
            double dz = pose.worldAnchor().z() - z;
            double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (holds(pose, box, x, y, z) && (this.shape == null || d < distance)) {
                this.id = id;
                this.shape = shape;
                this.pose = pose;
                this.distance = d;
            }
        }
    }

    /**
     * @param id her engine id
     * @param nanos the clock
     * @return her hull, unmoved: where she is, or where she is held; empty when no drawable far hull is hers
     */
    Optional<FarHullWarp.Hull> hull(long id, long nanos) {
        double now = seconds(nanos);
        if (engine.hides(id)) {
            return Optional.empty();
        }
        Moving m = moving.get(id);
        if (m != null) {
            return resolve(m, now) && finest(m.shape) != null
                    ? Optional.of(hullOf(id, m.pose, finest(m.shape))) : Optional.empty();
        }
        return store.hull(id).filter(h -> h.ready(now) && finest(h) != null)
                .map(h -> hullOf(id, h.motion().at(now), finest(h)));
    }

    /** Her hull from her pose and her finest level's grid, as {@code WarpHull.of} makes one from her blocks. */
    private static FarHullWarp.Hull hullOf(long id, FarHullPose pose, FarHullLevel box) {
        Matrix4d toWorld = toWorld(pose, REST, new Matrix4d());
        double cell = box.cellSize();
        return FarHullWarp.Hull.of(id, toWorld, box.origin().x(), box.origin().y(), box.origin().z(),
                box.sizeX() * cell, box.sizeY() * cell, box.sizeZ() * cell);
    }

    /** No motion: her own place. */
    private static final double[] REST = {0, 0, 0, 1, 1, 0};

    /** @return her finest drawable level: the grid nearest her block extent */
    private static FarHullLevel finest(FarHullStore.Hull hull) {
        for (int level = 0; level < 3; level++) {
            if (hull.drawable(level) != null) {
                return hull.drawable(level);
            }
        }
        return null;
    }

    /** @return whether a world point lies within her extent, by a margin */
    private static boolean holds(FarHullPose pose, FarHullLevel box, double x, double y, double z) {
        var r = pose.rotation();
        Vector3d p = new Quaterniond(r.x(), r.y(), r.z(), r.w()).transformInverse(new Vector3d(
                x - pose.worldAnchor().x(), y - pose.worldAnchor().y(), z - pose.worldAnchor().z()));
        p.add(pose.modelAnchor().x(), pose.modelAnchor().y(), pose.modelAnchor().z());
        double cell = box.cellSize();
        double m = EXTENT_MARGIN_METRES;
        return p.x >= box.origin().x() - m && p.x <= box.origin().x() + box.sizeX() * cell + m
                && p.y >= box.origin().y() - m && p.y <= box.origin().y() + box.sizeY() * cell + m
                && p.z >= box.origin().z() - m && p.z <= box.origin().z() + box.sizeZ() * cell + m;
    }

    private void expect(double x, double y, double z, double now) {
        for (int i = 0; i < expected.size(); i++) {
            Expected e = expected.get(i);
            if (e.x() == x && e.y() == y && e.z() == z) {
                expected.set(i, new Expected(x, y, z, e.first(), now));
                return;
            }
        }
        if (expected.size() >= MAX_EXPECTED) {
            expected.remove(0);
        }
        expected.add(new Expected(x, y, z, now, now));
    }

    // --- moving ------------------------------------------------------------------------------------------------------

    /**
     * Starts (or replaces) her motion.
     *
     * @param id her engine id
     * @param motion what she does
     * @param engineTook whether the engine took the same motion for its own copy of her
     * @param nanos the clock
     * @return whether either can draw her: the engine took it, or a far hull of hers is held
     */
    boolean start(long id, WarpRenderMotion motion, boolean engineTook, long nanos) {
        if (motion == null || engine.hides(id)) {
            return engineTook;
        }
        double now = seconds(nanos);
        Optional<FarHullStore.Hull> known = store.hull(id);
        Moving before = moving.get(id);
        if (!engineTook && known.isEmpty() && before == null) {
            return false;
        }
        Moving m = new Moving(id, motion, now);
        if (before != null && before.holds && motion.holdsThroughJump()) {
            // A replaced departure goes on holding her where she was.
            m.held = before.held;
            m.shape = before.shape;
            m.lostAt = before.lostAt;
        }
        moving.put(id, m);
        startedAt.put(id, now);
        leftAt.remove(id);
        if (m.holds && known.isPresent()) {
            // Her shape for her return: the stream forgets her at her snap.
            store.keepShape(id, now);
        }
        m.farDraws = engine.farPassDraws() && resolve(m, now) && !(nearReady(id) && engine.moving(id));
        return true;
    }

    /** @return whether a far motion runs for her */
    boolean moving(long id) {
        return moving.containsKey(id);
    }

    /** @return whether nothing of a warp is held here, so the far pass does nothing extra */
    boolean idle() {
        return moving.isEmpty() && expected.isEmpty() && leftAt.isEmpty() && startedAt.isEmpty();
    }

    /** Ends every motion and forgets everything: a reset, a dimension change, far hulls switched off. */
    void clear() {
        moving.clear();
        startedAt.clear();
        leftAt.clear();
        expected.clear();
        drawn.clear();
        drawnFrame = Long.MIN_VALUE;
    }

    /** Ends one, and if she had gone from sight, keeps her from being drawn where she left. */
    private void ended(Iterator<Moving> it, Moving m, boolean left, double now) {
        it.remove();
        drawnFrame = Long.MIN_VALUE;
        if (left) {
            leftAt.put(m.id, now);
        }
    }

    /**
     * Where she is drawn from now, unmoved, into {@code m.pose} and {@code m.shape}.
     *
     * @return whether she can be drawn: a pose and a level
     */
    private boolean resolve(Moving m, double now) {
        FarHullStore.Hull live = store.hull(m.id).orElse(null);
        FarHullPose at = live != null && live.motion().known() && finest(live) != null
                && (live.motion().fresh(now) || m.held == null) ? live.motion().at(now) : null;
        boolean jumped = at != null && m.holds && m.held != null
                && at.worldAnchor().distanceTo(m.held.worldAnchor()) > WarpRenderMotion.JUMP_METRES;
        if (at != null && !jumped) {
            if (m.holds) {
                m.held = at;
            }
            m.shape = live;
            m.pose = at;
            m.lostAt = Double.NaN;
            return true;
        }
        if (m.holds && m.held != null && m.shape != null && finest(m.shape) != null) {
            // Lost to the stream, or jumped: held where she was. A hull still in the store but quiet is held too, and
            // her hold's time runs only once the store has let her go or she has jumped.
            if (Double.isNaN(m.lostAt) && (live == null || jumped)) {
                m.lostAt = now;
            }
            m.pose = m.held;
            return true;
        }
        m.pose = null;
        return false;
    }

    private boolean nearReady(long id) {
        return engine.loaded(id) && engine.coverage(id) >= FarHullOwnership.NEAR_COVERAGE;
    }

    /** @return her offsets now, or null when her motion is over (or failed) */
    private static double[] offsets(Moving m, long nanos) {
        try {
            return m.motion.at(nanos);
        } catch (RuntimeException failure) {
            return null;
        }
    }

    /**
     * Once a client tick: ends what is over, and decides who draws each: the engine, given the same motion once it
     * holds her whole, else the far pass.
     *
     * @param nanos the clock
     * @return whether the engine draws one again that the far pass drew, so it must refresh its lists
     */
    boolean tick(long nanos) {
        double now = seconds(nanos);
        boolean handedBack = false;
        boolean passDraws = engine.farPassDraws();
        for (Iterator<Moving> it = moving.values().iterator(); it.hasNext(); ) {
            Moving m = it.next();
            if (engine.hides(m.id)) {
                store.forgetShape(m.id);
                ended(it, m, true, now);
                continue;
            }
            double[] o = offsets(m, nanos);
            if (o == null) {
                ended(it, m, m.holds && !m.lastShown, now);
                continue;
            }
            m.lastShown = WarpRenderMotion.shown(o);
            boolean drawable = resolve(m, now);
            if (!Double.isNaN(m.lostAt) && now - m.lostAt > HOLD_SECONDS || now - m.startedAt > MOTION_SECONDS) {
                ended(it, m, m.holds, now);
                continue;
            }
            // The engine is given her motion once it holds her whole; with the far pass drawing nothing, as soon as it
            // holds any of her, for its copy is then all there is of her.
            boolean nearReady = passDraws ? nearReady(m.id) : engine.loaded(m.id);
            if (nearReady && !engine.moving(m.id)) {
                engine.start(m.id, m.motion);
            }
            boolean was = m.farDraws;
            m.farDraws = passDraws && drawable && !(nearReady && engine.moving(m.id));
            handedBack |= was && !m.farDraws;
        }
        startedAt.values().removeIf(at -> now - at > LEFT_SECONDS);
        leftAt.values().removeIf(at -> now - at > LEFT_SECONDS);
        expected.removeIf(e -> !alive(e, now));
        return handedBack;
    }

    /**
     * The far hulls the far pass draws moving this frame, each once a frame whatever the number of views.
     *
     * @param nanos the clock
     * @param frame the far pass's frame number
     * @return the hulls, with their pose, shape and offsets; a view, valid until the next call
     */
    List<Moving> frame(long nanos, long frame) {
        if (moving.isEmpty()) {
            return List.of();
        }
        if (frame == drawnFrame) {
            return drawn;
        }
        double now = seconds(nanos);
        drawn.clear();
        for (Iterator<Moving> it = moving.values().iterator(); it.hasNext(); ) {
            Moving m = it.next();
            if (engine.hides(m.id)) {
                store.forgetShape(m.id);
                ended(it, m, true, now);
                continue;
            }
            if (m.offsetsFrame != frame) {
                double[] o = offsets(m, nanos);
                if (o == null) {
                    ended(it, m, m.holds && !m.lastShown, now);
                    continue;
                }
                m.offsets = o;
                m.offsetsFrame = frame;
                m.lastShown = WarpRenderMotion.shown(o);
            }
            // The far pass draws her as decided this tick, and at once when the engine has let her go meanwhile.
            boolean far = m.farDraws || !engine.loaded(m.id);
            if (far && resolve(m, now) && m.lastShown) {
                drawn.add(m);
            }
        }
        drawnFrame = frame;
        return drawn;
    }

    // --- the far pass's ordinary drawing -----------------------------------------------------------------------------

    /**
     * Whether the far pass's ordinary drawing leaves a hull out: her motion draws her, her arrival is awaited, or she
     * was seen to leave from where the stream last put her.
     *
     * @param hull a far hull
     * @param nanos the clock
     * @return whether she is not drawn at rest
     */
    boolean skips(FarHullStore.Hull hull, long nanos) {
        double now = seconds(nanos);
        double arrived = hull.arrivedAt();
        boolean recent = !Double.isNaN(arrived) && now - arrived <= ARRIVED_SECONDS;
        if (idle()) {
            return recent;
        }
        long id = hull.id();
        if (moving.containsKey(id)) {
            return true;
        }
        Double left = leftAt.get(id);
        if (left != null) {
            if (hull.motion().receivedAt() <= left) {
                return true;
            }
            leftAt.remove(id);
        }
        Double started = startedAt.get(id);
        if (recent && (started == null || started < arrived)) {
            return true;
        }
        if (expected.isEmpty() || !hull.motion().known()) {
            return false;
        }
        // Awaited where her extent holds the arrival's point, as she would be found there: a neighbour whose radius
        // only reaches it is not the ship awaited, and must not blink out while it is.
        FarHullLevel box = finest(hull);
        if (box == null) {
            return false;
        }
        FarHullPose pose = hull.motion().at(now);
        for (Expected e : expected) {
            if (alive(e, now) && (started == null || started < e.first()) && holds(pose, box, e.x(), e.y(), e.z())) {
                return true;
            }
        }
        return false;
    }

    private static boolean alive(Expected e, double now) {
        return now - e.last() <= EXPECT_LINGER_SECONDS && now - e.first() <= EXPECT_SECONDS;
    }

    /**
     * Whether ownership must not make her the far pass's ordinary drawing ({@code FarHullClient.decide}): the mirror
     * of the engine's motion keeping the far copy away.
     *
     * @param id her engine id
     * @param nanos the clock
     * @return whether her far copy at rest is kept away
     */
    boolean keepsFarCopyAway(long id, long nanos) {
        if (moving.containsKey(id)) {
            return true;
        }
        return store.hull(id).map(h -> skips(h, nanos)).orElse(false);
    }

    /**
     * @param id her engine id
     * @return whether the far pass draws her moving, so the engine's partial copy of her must not be drawn too
     */
    boolean hidesEngineCopy(long id) {
        Moving m = moving.get(id);
        return m != null && m.farDraws;
    }

    /** @param each given every hull object a motion holds, so their meshes are kept */
    void forEachShape(java.util.function.Consumer<FarHullStore.Hull> each) {
        for (Moving m : moving.values()) {
            if (m.shape != null) {
                each.accept(m.shape);
            }
        }
    }

    /**
     * How near her sphere at rest comes to the eye, for a far hull the far pass draws moving: what the far pass decides
     * her range by ({@link #rest}), so that the warp's light round her is put in the same range as her hull.
     *
     * @param id her engine id
     * @param x the eye, world
     * @param y the eye, world
     * @param z the eye, world
     * @param nanos the clock
     * @return metres; empty when the far pass does not draw her moving (no far motion, the engine draws her, she cannot
     *     be drawn, or her stealth field hides her), and the warp's own event decides
     */
    OptionalDouble nearest(long id, double x, double y, double z, long nanos) {
        Moving m = moving.get(id);
        if (m == null || engine.hides(id) || !engine.farPassDraws() || !m.farDraws && engine.loaded(id)
                || !resolve(m, seconds(nanos))) {
            return OptionalDouble.empty();
        }
        return OptionalDouble.of(rest(m.pose, m.shape, x, y, z));
    }

    /**
     * The nearest her sphere at rest comes to the eye: her range is the one she is in at rest, as her warp's light is,
     * however far her motion carries or stretches her.
     *
     * @param pose her pose, unmoved
     * @param shape her hull
     * @param x the eye, world
     * @param y the eye, world
     * @param z the eye, world
     * @return metres
     */
    static double rest(FarHullPose pose, FarHullStore.Hull shape, double x, double y, double z) {
        double dx = pose.worldAnchor().x() - x;
        double dy = pose.worldAnchor().y() - y;
        double dz = pose.worldAnchor().z() - z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz) - shape.radius();
    }

    // --- geometry ----------------------------------------------------------------------------------------------------

    /**
     * Her matrix this frame: the engine's ({@link ClientShipEngine#warpToWorld}) with her model anchor as pivot and a
     * scale of 1, the far hull's own transform at rest.
     *
     * @param pose her pose, unmoved
     * @param o the offsets
     * @param dest receives the matrix
     * @return {@code dest}
     */
    static Matrix4d toWorld(FarHullPose pose, double[] o, Matrix4d dest) {
        var r = pose.rotation();
        return ClientShips.engine().warpToWorld(
                new Vector3d(pose.worldAnchor().x(), pose.worldAnchor().y(), pose.worldAnchor().z()),
                new Vector3d(pose.modelAnchor().x(), pose.modelAnchor().y(), pose.modelAnchor().z()),
                new Quaterniond(r.x(), r.y(), r.z(), r.w()), ONE, o, dest);
    }

    private static final Vector3d ONE = new Vector3d(1, 1, 1);

    /**
     * The sphere round her moved, stretched hull: every level's grid, each corner carried by her matrix.
     *
     * @param toWorld her matrix this frame
     * @param shape her levels
     * @param dest receives {x, y, z, radius}, world
     * @return {@code dest}
     */
    static double[] bounds(Matrix4dc toWorld, FarHullStore.Hull shape, double[] dest) {
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        for (int level = 0; level < 3; level++) {
            FarHullLevel grid = shape.drawable(level);
            if (grid == null) {
                continue;
            }
            double cell = grid.cellSize();
            minX = Math.min(minX, grid.origin().x());
            minY = Math.min(minY, grid.origin().y());
            minZ = Math.min(minZ, grid.origin().z());
            maxX = Math.max(maxX, grid.origin().x() + grid.sizeX() * cell);
            maxY = Math.max(maxY, grid.origin().y() + grid.sizeY() * cell);
            maxZ = Math.max(maxZ, grid.origin().z() + grid.sizeZ() * cell);
        }
        Vector3d centre = toWorld.transformPosition(new Vector3d((minX + maxX) / 2, (minY + maxY) / 2,
                (minZ + maxZ) / 2));
        double radius = 0;
        Vector3d corner = new Vector3d();
        for (int i = 0; i < 8; i++) {
            toWorld.transformPosition(corner.set((i & 1) == 0 ? minX : maxX, (i & 2) == 0 ? minY : maxY,
                    (i & 4) == 0 ? minZ : maxZ));
            radius = Math.max(radius, corner.distance(centre));
        }
        dest[0] = centre.x;
        dest[1] = centre.y;
        dest[2] = centre.z;
        dest[3] = radius;
        return dest;
    }
}
