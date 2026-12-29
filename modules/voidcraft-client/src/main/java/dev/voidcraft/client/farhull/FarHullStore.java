package dev.voidcraft.client.farhull;

import dev.voidcraft.contract.farhull.FarHullWire;
import dev.voidcraft.model.farhull.FarHullEntry;
import dev.voidcraft.model.farhull.FarHullLevel;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.ToIntFunction;

/**
 * Every far hull this client has been told about: her motion, the levels of her shape it holds, the pieces of levels
 * still arriving, and which levels it has asked for. Bounded: at most {@link #MAX_HULLS} hulls, three levels each, one
 * assembler a level, and a level is asked for again only after {@link #REQUEST_RETRY_SECONDS}.
 *
 * <p>Fenced by incarnation and revision: a piece for any other revision than the hull's current one is dropped, and a
 * new incarnation drops every level of the old. A new revision keeps the old revision's levels drawable until a level
 * of the new one arrives, so an edited hull does not vanish while her new shape is on its way.
 */
public final class FarHullStore {
    /** The most hulls held; the server sends at most 64 to a player. */
    public static final int MAX_HULLS = 128;
    /** How long a level asked for and not received waits before it is asked for again. */
    public static final double REQUEST_RETRY_SECONDS = 5.0;
    /** How long a hull with no update is kept before it is forgotten (a lost Gone). */
    public static final double FORGET_SECONDS = 30.0;

    /** One far hull. */
    public static final class Hull {
        private final long id;
        private int incarnation;
        private int revision;
        private float radius;
        private final FarHullMotion motion = new FarHullMotion();
        private final FarHullLevel[] levels = new FarHullLevel[3];
        private final FarHullLevel[] previous = new FarHullLevel[3];
        private final Map<Integer, FarHullWire.Assembler> assembling = new HashMap<>();
        private final Map<Integer, Double> requested = new HashMap<>();
        private int drawnLevel = -1;
        private double arrivedAt = Double.NaN;

        Hull(long id) {
            this.id = id;
        }

        /** @return her engine id */
        public long id() {
            return id;
        }

        /** @return her incarnation */
        public int incarnation() {
            return incarnation;
        }

        /** @return her shape's revision */
        public int revision() {
            return revision;
        }

        /** @return her radius, metres */
        public float radius() {
            return radius;
        }

        /** @return her motion */
        public FarHullMotion motion() {
            return motion;
        }

        /** @return the level of her current revision, or null */
        public FarHullLevel held(int level) {
            return levels[level];
        }

        /**
         * @param level 0 to 2
         * @return the level to draw for it: this revision's, else the previous revision's, else null
         */
        public FarHullLevel drawable(int level) {
            return levels[level] != null ? levels[level] : previous[level];
        }

        /** @return each level's cell size, {@code NaN} where none is drawable */
        public double[] cellSizes() {
            double[] sizes = new double[3];
            for (int level = 0; level < 3; level++) {
                FarHullLevel held = drawable(level);
                sizes[level] = held == null ? Double.NaN : held.cellSize();
            }
            return sizes;
        }

        /** @return whether she can be drawn: a fresh update and a level */
        public boolean ready(double now) {
            if (!motion.fresh(now)) {
                return false;
            }
            for (int level = 0; level < 3; level++) {
                if (drawable(level) != null) {
                    return true;
                }
            }
            return false;
        }

        /**
         * @return the client's seconds when she last jumped into view (an update flagged
         *     {@link FarHullEntry#ARRIVED}: a warp arrival or another jump), or NaN when she flew into it
         */
        public double arrivedAt() {
            return arrivedAt;
        }

        /** @return the level drawn last frame, or -1; kept for the level choice's hysteresis */
        public int drawnLevel() {
            return drawnLevel;
        }

        /** @param level the level drawn this frame, or -1 */
        public void drawnLevel(int level) {
            this.drawnLevel = level;
        }

        /** @return the bytes her held levels take on the wire (an estimate of what she cost to receive) */
        public long bytes() {
            long total = 0;
            for (FarHullLevel level : levels) {
                if (level != null) {
                    total += (long) level.quadCount() * FarHullWire.QUAD_BYTES + 4L * level.paletteCount() + 40;
                }
            }
            return total;
        }

        private void retarget(FarHullEntry.Update update) {
            if (update.incarnation() != incarnation) {
                java.util.Arrays.fill(levels, null);
                java.util.Arrays.fill(previous, null);
                assembling.clear();
                requested.clear();
                drawnLevel = -1;
            } else if (update.revision() != revision) {
                for (int level = 0; level < 3; level++) {
                    if (levels[level] != null) {
                        previous[level] = levels[level];
                    }
                    levels[level] = null;
                }
                assembling.clear();
                requested.clear();
            }
            incarnation = update.incarnation();
            revision = update.revision();
            radius = update.radius();
        }
    }

    private final Map<Long, Hull> hulls = new LinkedHashMap<>();
    private long dropped;
    private long received;

    /**
     * Takes one motion message.
     *
     * @param motion the decoded message
     * @param now the client's seconds
     * @return the ids that went away, for the caller to forget their ownership and buffers
     */
    public List<Long> accept(FarHullWire.Motion motion, double now) {
        Objects.requireNonNull(motion, "motion");
        List<Long> gone = new ArrayList<>();
        for (FarHullEntry entry : motion.entries()) {
            if (entry instanceof FarHullEntry.Gone) {
                if (hulls.remove(entry.id()) != null) {
                    gone.add(entry.id());
                }
                continue;
            }
            FarHullEntry.Update update = (FarHullEntry.Update) entry;
            Hull hull = hulls.get(update.id());
            if (hull == null) {
                if (hulls.size() >= MAX_HULLS) {
                    dropped++;
                    continue;
                }
                hull = new Hull(update.id());
                hull.incarnation = update.incarnation() - 1; // so the first update counts as a new incarnation
                hulls.put(update.id(), hull);
                hull.retarget(update);
                restore(hull, now);
            } else {
                hull.retarget(update);
            }
            if (update.arrived()) {
                hull.arrivedAt = now;
            }
            hull.motion.accept(update, now);
        }
        return gone;
    }

    /**
     * Takes one piece of a level.
     *
     * @param piece the decoded piece
     * @return the hull whose level it completed, or empty
     */
    public Optional<Hull> accept(FarHullWire.Piece piece) {
        Objects.requireNonNull(piece, "piece");
        Hull hull = hulls.get(piece.id());
        if (hull == null || piece.incarnation() != hull.incarnation || piece.revision() != hull.revision) {
            dropped++;
            return Optional.empty();
        }
        byte[] whole;
        try {
            FarHullWire.Assembler assembler = hull.assembling.get(piece.level());
            if (assembler == null) {
                assembler = new FarHullWire.Assembler(piece);
                whole = assembler.whole(); // a level of one piece is complete at its first
                if (whole == null) {
                    hull.assembling.put(piece.level(), assembler);
                }
            } else {
                whole = assembler.add(piece);
            }
        } catch (FarHullWire.MalformedFarHullPayloadException malformed) {
            hull.assembling.remove(piece.level());
            dropped++;
            return Optional.empty();
        }
        if (whole == null) {
            return Optional.empty();
        }
        hull.assembling.remove(piece.level());
        FarHullLevel level;
        try {
            level = FarHullWire.decodeLevel(piece.level(), whole);
        } catch (FarHullWire.MalformedFarHullPayloadException malformed) {
            dropped++;
            return Optional.empty();
        }
        hull.levels[piece.level()] = level;
        hull.previous[piece.level()] = null;
        hull.requested.remove(piece.level());
        received++;
        return Optional.of(hull);
    }

    /**
     * The levels to ask for now: for each drawable-or-soon hull, her coarsest level first (cheap, and enough to draw
     * her at once), then the level she would be drawn at; at most {@link FarHullWire#MAX_REQUESTS}.
     *
     * @param now the client's seconds
     * @param wanted the level each hull should be drawn at from the nearest view, 0 to 2
     * @return the requests
     */
    public List<FarHullWire.Request> requests(double now, ToIntFunction<Hull> wanted) {
        List<FarHullWire.Request> out = new ArrayList<>();
        for (Hull hull : hulls.values()) {
            if (!hull.motion.fresh(now)) {
                continue;
            }
            int want = Math.max(0, Math.min(2, wanted.applyAsInt(hull)));
            for (int level : want == 2 ? new int[] {2} : new int[] {2, want}) {
                if (out.size() >= FarHullWire.MAX_REQUESTS) {
                    return out;
                }
                if (hull.levels[level] != null || hull.assembling.containsKey(level)) {
                    continue;
                }
                Double at = hull.requested.get(level);
                if (at != null && now - at < REQUEST_RETRY_SECONDS) {
                    continue;
                }
                hull.requested.put(level, now);
                out.add(new FarHullWire.Request(hull.id, hull.incarnation, hull.revision, level));
            }
        }
        return out;
    }

    /**
     * Forgets hulls nobody has heard of for {@link #FORGET_SECONDS}.
     *
     * @return the ids forgotten
     */
    public List<Long> expire(double now) {
        List<Long> gone = new ArrayList<>();
        for (Iterator<Hull> it = hulls.values().iterator(); it.hasNext(); ) {
            Hull hull = it.next();
            if (hull.motion.age(now) > FORGET_SECONDS) {
                gone.add(hull.id);
                it.remove();
            }
        }
        return gone;
    }

    /** The most shapes kept for hulls away in warp ({@link #keepShape}); the oldest goes first. */
    public static final int KEPT_SHAPES = 16;
    /** How long a kept shape waits for her return. */
    public static final double KEPT_SECONDS = 600.0;

    /** One kept shape: her levels as they were, for the incarnation and revision they belong to. */
    private record Kept(int incarnation, int revision, FarHullLevel[] levels, double at) { }

    private final Map<Long, Kept> kept = new LinkedHashMap<>();

    /**
     * Keeps her shape as it is now, for when she comes back: a ship seen to warp away is dropped by the stream at her
     * snap, and told of again as new where she arrives. If she comes back with the same incarnation and revision
     * within {@link #KEPT_SECONDS}, her levels are hers again with her first update, so she can be drawn at once
     * rather than when they have been asked for and sent again. At most {@link #KEPT_SHAPES}; the shapes are shared,
     * not copied (they are immutable).
     *
     * @param id her engine id
     * @param now the client's seconds
     */
    public void keepShape(long id, double now) {
        Hull hull = hulls.get(id);
        if (hull == null) {
            return;
        }
        FarHullLevel[] levels = new FarHullLevel[3];
        boolean any = false;
        for (int level = 0; level < 3; level++) {
            levels[level] = hull.levels[level];
            any |= levels[level] != null;
        }
        kept.remove(id);
        if (!any) {
            return;
        }
        if (kept.size() >= KEPT_SHAPES) {
            Iterator<Long> oldest = kept.keySet().iterator();
            oldest.next();
            oldest.remove();
        }
        kept.put(id, new Kept(hull.incarnation, hull.revision, levels, now));
    }

    /**
     * Forgets her kept shape: her stealth field hides her from this player, and nothing of her is kept (ADR-0148).
     *
     * @param id her engine id
     */
    public void forgetShape(long id) {
        kept.remove(id);
    }

    /** Gives a hull told of anew her kept shape, if it is of her incarnation and revision and not too old. */
    private void restore(Hull hull, double now) {
        Kept shape = kept.remove(hull.id);
        if (shape == null || shape.incarnation() != hull.incarnation || shape.revision() != hull.revision
                || now - shape.at() > KEPT_SECONDS) {
            return;
        }
        for (int level = 0; level < 3; level++) {
            hull.levels[level] = shape.levels()[level];
        }
    }

    /** @return her, if known */
    public Optional<Hull> hull(long id) {
        return Optional.ofNullable(hulls.get(id));
    }

    /** @return every hull known */
    public Collection<Hull> hulls() {
        return Collections.unmodifiableCollection(hulls.values());
    }

    /** Forgets everything: a dimension change, a disconnect, or far hulls switched off. */
    public void clear() {
        hulls.clear();
        kept.clear();
    }

    /** @return the counters, for diagnostics */
    public String describe() {
        long bytes = 0;
        for (Hull hull : hulls.values()) {
            bytes += hull.bytes();
        }
        return "hulls=" + hulls.size() + " levelsReceived=" + received + " dropped=" + dropped + " bytesHeld=" + bytes;
    }
}
