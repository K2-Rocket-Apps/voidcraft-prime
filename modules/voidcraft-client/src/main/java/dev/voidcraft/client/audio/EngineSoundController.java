package dev.voidcraft.client.audio;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.propulsion.ThrusterPlumeCadence;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.random.RandomGenerator;

/**
 * Decides what every ship's engines sound like from what the server says they burn (ADR-0189): up to four loops a
 * ship, one for each sort of engine that burns, and the one-shots of an engine lighting, surging, going out,
 * puffing and coughing.
 *
 * <p><b>The client never decides that an engine burns.</b> The only inputs are the engines the authoritative plume
 * set carries, where they are, and the time. Nothing here reads velocity, a key or a physics result.
 *
 * <p><b>A bank is one sound.</b> Each sort on a ship is one burn, {@code 1 - prod(1 - thrust)}, heard at the
 * thrust-weighted middle of its engines: twelve main engines lighting together are one ignite and one loop.
 *
 * <p><b>Nothing clicks.</b> A loop's level follows its sort's burn eased and slewed, so it fades in and winds down;
 * it is stopped only once it is near silence. The loops of all ships together are held to {@link #MAX_LOOPS},
 * loudest at the ear first. A loop a louder one displaces winds down, and the louder one starts in the slot that
 * frees, so the cap is never exceeded.
 *
 * <p><b>Arrivals are not ignitions.</b> A ship first heard within {@link #WARMUP_SECONDS} of joining, of a dimension
 * change ({@link #reset}) or of the listener jumping {@link #JUMP_METRES}, one that was hidden from the player, and
 * one whose publication was replaced ({@link #forget}) start their loops with no ignite and no puff.
 *
 * <p><b>A pause is not a silence.</b> After a {@link #rebase} every ship's loops go on as they were until she is heard
 * burning again, which is the server's word after the pause, or for {@link #RESUME_HOLD_SECONDS} at most.
 *
 * <p>Pure and single-threaded: the client thread owns one and gives it the time, in seconds.
 */
public final class EngineSoundController {

    /** The most loops sounding for all ships together, winding down ones included. */
    public static final int MAX_LOOPS = 12;
    /** The smallest burn that starts a loop. */
    public static final double START_LEVEL = 0.04;
    /** The level below which a winding loop is stopped; below {@link #START_LEVEL}. */
    public static final double STOP_LEVEL = 0.02;
    /** The most a loop's level moves in a second, up or down. */
    public static final double SLEW_PER_SECOND = 3.0;
    /** A loop's pitch at idle. */
    public static final float IDLE_PITCH = 0.85f;
    /** A loop's pitch at full burn. */
    public static final float FULL_PITCH = 1.12f;
    /** An engine off for less than this never went out: no cut, no ignite, no puff. */
    public static final double OFF_GRACE_SECONDS = 0.15;
    /** The same ship and sort never plays the same one-shot again within this. */
    public static final double REPEAT_SECONDS = 0.4;
    /** How far a main bank's burn must jump to surge. */
    public static final double SURGE_JUMP = 0.25;
    /** Within how long that jump must come: a few ticks. */
    public static final double SURGE_WINDOW_SECONDS = 0.2;
    /** A bank that lit this recently is still igniting, and does not surge. */
    public static final double SURGE_AFTER_IGNITE_SECONDS = 0.5;
    /** The least time between two puffs on one ship: three ticks. */
    public static final double PUFF_GAP_SECONDS = 0.15;
    /** Attitude thrusters hiss only once they have burned for longer than this. */
    public static final double HISS_AFTER_SECONDS = 0.5;
    /** The shortest wait between a damaged engine's coughs. */
    public static final double COUGH_MIN_SECONDS = 0.6;
    /** The longest wait between a damaged engine's coughs. */
    public static final double COUGH_MAX_SECONDS = 1.8;
    /** How long a cough sounds; a ship's next cough waits for it. */
    public static final double COUGH_SECONDS = 0.65;
    /** How long after joining, a reset or a jump a ship first heard is taken to have been burning already. */
    public static final double WARMUP_SECONDS = 1.25;
    /** A listener that moves this far between two updates was put somewhere else. */
    public static final double JUMP_METRES = 64.0;
    /**
     * After a {@link #rebase}, how long a ship's loops keep sounding as they were while nothing fresh is heard of her:
     * the client's own limit for word from the server, {@link ThrusterPlumeCadence#CLIENT_STALE_TICKS}.
     */
    public static final double RESUME_HOLD_SECONDS = ThrusterPlumeCadence.CLIENT_STALE_TICKS * 0.05;

    /** An attitude thruster's three puffs. */
    public static final List<CombatCue> PUFFS = List.of(
            CombatCue.ENGINE_THRUSTER_PUFF_1, CombatCue.ENGINE_THRUSTER_PUFF_2, CombatCue.ENGINE_THRUSTER_PUFF_3);
    /** A damaged engine's two coughs. */
    public static final List<CombatCue> COUGHS = List.of(CombatCue.ENGINE_COUGH_1, CombatCue.ENGINE_COUGH_2);

    private static final double RISE_SECONDS = 0.08;
    private static final double FALL_SECONDS = 0.18;
    private static final double TICK_SECONDS = 0.05;
    private static final double LONGEST_STEP_SECONDS = 0.25;
    private static final double EPSILON = 1.0e-6;
    private static final double LONG_AGO = -1.0e9;

    /**
     * One engine the server says burns.
     *
     * @param at where it is, in the ship's shipyard coordinates: what a sound that follows the ship is placed by
     * @param sort its sort
     * @param thrust how hard it burns, {@code [0, 1]}
     * @param impaired whether damage or power holds it below its rating
     * @param x where it is in the world now
     * @param y where it is in the world now
     * @param z where it is in the world now
     */
    public record Engine(ModelPoint at, EngineSort sort, double thrust, boolean impaired, double x, double y,
            double z) {

        public Engine {
            Objects.requireNonNull(at, "at");
            Objects.requireNonNull(sort, "sort");
            thrust = Double.isFinite(thrust) ? Math.max(0.0, Math.min(1.0, thrust)) : 0.0;
        }
    }

    /**
     * What the client can hear of one ship this update.
     *
     * @param heard false for a ship hidden from the player, or one the client cannot place
     * @param burning the engines the server says burn, empty for none
     */
    public record View(boolean heard, List<Engine> burning) {

        public View {
            burning = List.copyOf(burning);
        }

        /** A ship the player can hear, burning these engines. */
        public static View heard(List<Engine> burning) {
            return new View(true, burning);
        }

        /** A ship the player cannot hear. */
        public static View hidden() {
            return new View(false, List.of());
        }
    }

    /** What to do to one loop. */
    public enum Kind {
        /** Begin it. */
        START,
        /** Move it to a new volume, pitch and place. */
        SUSTAIN,
        /** End it. */
        STOP
    }

    /**
     * One instruction for one ship's loop of one sort.
     *
     * @param kind what to do
     * @param shipId the ship
     * @param sort the sort, which names the cue
     * @param volume the volume, already damped by the viewer's setting
     * @param pitch the pitch
     * @param at the middle of the sort's engines in shipyard coordinates, the last known while it winds down
     * @param x the same place in the world, as of the last update that had it
     * @param y the same place in the world, as of the last update that had it
     * @param z the same place in the world, as of the last update that had it
     */
    public record Loop(Kind kind, long shipId, EngineSort sort, float volume, float pitch, ModelPoint at, double x,
            double y, double z) {
    }

    /**
     * One one-shot to play.
     *
     * @param shipId the ship it belongs to
     * @param play the cue, its volume (already damped) and its pitch
     * @param at where on the ship, in shipyard coordinates
     * @param x the same place in the world now
     * @param y the same place in the world now
     * @param z the same place in the world now
     */
    public record Shot(long shipId, CuePlay play, ModelPoint at, double x, double y, double z) {
    }

    /**
     * Everything one update decided.
     *
     * @param loops the loop instructions, ship and sort order within each kind's pass
     * @param shots the one-shots
     */
    public record Frame(List<Loop> loops, List<Shot> shots) {

        public Frame {
            loops = List.copyOf(loops);
            shots = List.copyOf(shots);
        }
    }

    /** One place on a hull, in both coordinate spaces. */
    private record Place(ModelPoint at, double x, double y, double z) {

        static Place middle(List<Engine> engines) {
            double weight = 0.0;
            double ax = 0.0;
            double ay = 0.0;
            double az = 0.0;
            double wx = 0.0;
            double wy = 0.0;
            double wz = 0.0;
            for (Engine engine : engines) {
                double w = Math.max(engine.thrust(), EPSILON);
                weight += w;
                ax += engine.at().x() * w;
                ay += engine.at().y() * w;
                az += engine.at().z() * w;
                wx += engine.x() * w;
                wy += engine.y() * w;
                wz += engine.z() * w;
            }
            return new Place(new ModelPoint(ax / weight, ay / weight, az / weight), wx / weight, wy / weight,
                    wz / weight);
        }

        static Place of(Engine engine) {
            return new Place(engine.at(), engine.x(), engine.y(), engine.z());
        }
    }

    private static final class EngineState {
        private double offSince = Double.NaN;
    }

    private static final class SortState {
        private boolean on;
        private double offSince = Double.NaN;
        private double burnStart;
        private double ignitedAt = LONG_AGO;
        private double lastBurn;
        private double target;
        private Place place;
        private final List<double[]> history = new ArrayList<>();
        private final Map<CombatCue, Double> played = new EnumMap<>(CombatCue.class);
        /** The loop's eased level, or NaN while no loop runs. */
        private double level = Double.NaN;

        boolean looping() {
            return !Double.isNaN(level);
        }
    }

    private static final class ShipState {
        private final Map<ModelPoint, EngineState> engines = new HashMap<>();
        private final Map<EngineSort, SortState> sorts = new EnumMap<>(EngineSort.class);
        private boolean returning;
        /** Held as she was by a {@link #rebase}, until this time; NaN once the hold has a time, before it has. */
        private boolean held;
        private double heldUntil = Double.NaN;
        private double lastPuff = LONG_AGO;
        private double nextCough = Double.NaN;
        private double coughEnds = LONG_AGO;

        ShipState() {
            for (EngineSort sort : EngineSort.values()) {
                sorts.put(sort, new SortState());
            }
        }

        /** Goes quiet without a sound: hidden, or replaced. Its loops wind down. */
        void silence() {
            held = false;
            engines.clear();
            for (SortState sort : sorts.values()) {
                sort.on = false;
                sort.offSince = Double.NaN;
                sort.target = 0.0;
                sort.history.clear();
            }
            nextCough = Double.NaN;
            returning = true;
        }

        boolean quiet() {
            if (!engines.isEmpty() || !Double.isNaN(nextCough)) {
                return false;
            }
            for (SortState sort : sorts.values()) {
                if (sort.on || sort.looping()) {
                    return false;
                }
            }
            return true;
        }
    }

    private final RandomGenerator random;
    private final Map<Long, ShipState> ships = new TreeMap<>();
    private double lastNow = Double.NaN;
    private double warmUntil = Double.NaN;
    private double[] lastListener;
    /** The puff heard last, on any ship: a ship that went quiet and fires again must not repeat it. */
    private CombatCue lastPuffCue;

    /**
     * @param random where the puffs' and coughs' chance comes from
     */
    public EngineSoundController(RandomGenerator random) {
        this.random = Objects.requireNonNull(random, "random");
    }

    /**
     * Advances every ship's engine sounds to this moment.
     *
     * @param now seconds, never going back
     * @param heard every ship the client holds a plume set for this update; a ship that was heard before and is
     *     absent now burns nothing
     * @param listenerX where the ear is in the world
     * @param listenerY where the ear is in the world
     * @param listenerZ where the ear is in the world
     * @param config the viewer's accessibility settings
     * @return what to do
     */
    public Frame update(double now, Map<Long, View> heard, double listenerX, double listenerY, double listenerZ,
            AccessibilityConfig config) {
        Objects.requireNonNull(heard, "heard");
        Objects.requireNonNull(config, "config");
        double step = Double.isNaN(lastNow) ? TICK_SECONDS : Math.max(0.0, Math.min(LONGEST_STEP_SECONDS,
                now - lastNow));
        lastNow = now;
        double[] listener = {listenerX, listenerY, listenerZ};
        if (Double.isNaN(warmUntil) || lastListener != null && distance(lastListener, listener) > JUMP_METRES) {
            warmUntil = now + WARMUP_SECONDS;
        }
        lastListener = listener;
        List<Shot> shots = new ArrayList<>();
        for (Map.Entry<Long, View> entry : new TreeMap<>(heard).entrySet()) {
            long id = entry.getKey();
            View view = entry.getValue();
            ShipState ship = ships.get(id);
            if (ship != null && ship.held && view.heard() && !hold(ship, view.burning().isEmpty(), now)) {
                continue;
            }
            if (!view.heard()) {
                if (ship == null) {
                    ship = new ShipState();
                    ships.put(id, ship);
                }
                ship.silence();
                continue;
            }
            boolean arrival = ship == null ? now < warmUntil : ship.returning || ship.held;
            if (ship == null) {
                ship = new ShipState();
                ships.put(id, ship);
            }
            ship.returning = false;
            ship.held = false;
            observe(id, ship, view.burning(), now, arrival, listener, config, shots);
        }
        for (Map.Entry<Long, ShipState> entry : ships.entrySet()) {
            ShipState ship = entry.getValue();
            if (!heard.containsKey(entry.getKey()) && ship.held && !hold(ship, true, now)) {
                continue;
            }
            if (!heard.containsKey(entry.getKey()) && !ship.returning) {
                observe(entry.getKey(), entry.getValue(), List.of(), now, false, listener, config, shots);
            }
        }
        List<Loop> loops = mixLoops(step, listener, config);
        ships.entrySet().removeIf(entry -> !heard.containsKey(entry.getKey()) && entry.getValue().quiet());
        return new Frame(loops, shots);
    }

    /**
     * Cuts every loop at once and forgets every ship, for joining, leaving or changing dimension. Ships heard
     * in the next {@link #WARMUP_SECONDS} are arrivals.
     *
     * @return one {@link Kind#STOP} per running loop
     */
    public List<Loop> reset() {
        List<Loop> stops = new ArrayList<>();
        ships.forEach((id, ship) -> ship.sorts.forEach((sort, state) -> {
            if (state.looping()) {
                stops.add(loop(Kind.STOP, id, sort, state, 0.0f));
            }
        }));
        ships.clear();
        lastNow = Double.NaN;
        warmUntil = Double.NaN;
        lastListener = null;
        return List.copyOf(stops);
    }

    /**
     * Carries every running loop over a pause, as it was: no stop, no restart and no one-shot. The time may jump; the
     * listener may have moved. Each ship is held as she was until she is heard burning again, and is then an arrival;
     * one not heard burning within {@link #RESUME_HOLD_SECONDS} goes quiet without a cut. A ship first heard in the
     * next {@link #WARMUP_SECONDS} is an arrival too.
     */
    public void rebase() {
        lastNow = Double.NaN;
        warmUntil = Double.NaN;
        lastListener = null;
        for (ShipState ship : ships.values()) {
            if (!ship.returning) {
                ship.held = true;
                ship.heldUntil = Double.NaN;
            }
        }
    }

    /**
     * Whether a held ship stays held this update: she is still held while nothing burning is heard of her, until the
     * hold is over; then she goes quiet, without a cut.
     *
     * @return true to observe her as usual now; false to leave her as she is
     */
    private static boolean hold(ShipState ship, boolean nothingBurns, double now) {
        if (Double.isNaN(ship.heldUntil)) {
            ship.heldUntil = now + RESUME_HOLD_SECONDS;
        }
        if (!nothingBurns) {
            return true;
        }
        if (now >= ship.heldUntil - EPSILON) {
            ship.silence();
        }
        return false;
    }

    /**
     * Ends one ship's loops, for a publication origin that was replaced: the new one must not inherit the old one's
     * sound. Its next burn is an arrival. No other ship is touched.
     *
     * @param shipId the ship
     * @return one {@link Kind#STOP} per loop it had
     */
    public List<Loop> forget(long shipId) {
        ShipState old = ships.get(shipId);
        if (old == null) {
            return List.of();
        }
        List<Loop> stops = new ArrayList<>();
        old.sorts.forEach((sort, state) -> {
            if (state.looping()) {
                stops.add(loop(Kind.STOP, shipId, sort, state, 0.0f));
            }
        });
        ShipState fresh = new ShipState();
        fresh.returning = true;
        ships.put(shipId, fresh);
        return List.copyOf(stops);
    }

    /** How many loops run, winding down ones included. */
    public int activeLoops() {
        int count = 0;
        for (ShipState ship : ships.values()) {
            for (SortState sort : ship.sorts.values()) {
                count += sort.looping() ? 1 : 0;
            }
        }
        return count;
    }

    private void observe(long id, ShipState ship, List<Engine> burning, double now, boolean arrival,
            double[] listener, AccessibilityConfig config, List<Shot> shots) {
        List<Engine> firings = new ArrayList<>();
        Set<ModelPoint> lit = new HashSet<>();
        for (Engine engine : burning) {
            lit.add(engine.at());
            EngineState state = ship.engines.get(engine.at());
            boolean fresh = state == null || !Double.isNaN(state.offSince) && now - state.offSince
                    >= OFF_GRACE_SECONDS - EPSILON;
            if (state == null) {
                state = new EngineState();
                ship.engines.put(engine.at(), state);
            }
            state.offSince = Double.NaN;
            if (fresh && !arrival && engine.sort() == EngineSort.THRUSTER) {
                firings.add(engine);
            }
        }
        for (Iterator<Map.Entry<ModelPoint, EngineState>> all = ship.engines.entrySet().iterator(); all.hasNext();) {
            Map.Entry<ModelPoint, EngineState> entry = all.next();
            if (lit.contains(entry.getKey())) {
                continue;
            }
            EngineState state = entry.getValue();
            if (Double.isNaN(state.offSince)) {
                state.offSince = now;
            } else if (now - state.offSince >= OFF_GRACE_SECONDS - EPSILON) {
                all.remove();
            }
        }
        for (EngineSort sort : EngineSort.values()) {
            List<Engine> mine = burning.stream().filter(engine -> engine.sort() == sort).toList();
            burn(id, sort, ship.sorts.get(sort), mine, now, arrival, listener, config, shots);
        }
        puff(id, ship, firings, now, listener, config, shots);
        cough(id, ship, burning, now, listener, config, shots);
    }

    private void burn(long id, EngineSort sort, SortState state, List<Engine> mine, double now, boolean arrival,
            double[] listener, AccessibilityConfig config, List<Shot> shots) {
        if (mine.isEmpty()) {
            state.target = 0.0;
            if (state.on) {
                if (Double.isNaN(state.offSince)) {
                    state.offSince = now;
                } else if (now - state.offSince >= OFF_GRACE_SECONDS - EPSILON) {
                    goOut(id, sort, state, now, listener, config, shots);
                }
            }
            return;
        }
        double dark = 1.0;
        for (Engine engine : mine) {
            dark *= 1.0 - engine.thrust();
        }
        double burn = 1.0 - dark;
        state.place = Place.middle(mine);
        if (state.on && !Double.isNaN(state.offSince) && now - state.offSince >= OFF_GRACE_SECONDS - EPSILON) {
            // Out for longer than a flicker with no update between to say so: it went out, and lit again.
            goOut(id, sort, state, now, listener, config, shots);
        }
        if (!state.on) {
            state.on = true;
            state.history.clear();
            if (arrival) {
                state.burnStart = LONG_AGO;
            } else {
                state.burnStart = now;
                state.ignitedAt = now;
                sort.ignite().ifPresent(cue -> shoot(id, cue, burn, state, state.place, now, listener, config,
                        shots));
            }
        }
        state.offSince = Double.NaN;
        state.lastBurn = burn;
        if (sort == EngineSort.MAIN && !arrival) {
            surge(id, state, burn, now, listener, config, shots);
        }
        boolean hissing = sort != EngineSort.THRUSTER || now - state.burnStart > HISS_AFTER_SECONDS + EPSILON;
        state.target = hissing ? burn : 0.0;
    }

    private void goOut(long id, EngineSort sort, SortState state, double now, double[] listener,
            AccessibilityConfig config, List<Shot> shots) {
        state.on = false;
        state.offSince = Double.NaN;
        state.history.clear();
        if (state.place != null) {
            sort.cut().ifPresent(cue -> shoot(id, cue, state.lastBurn, state, state.place, now, listener, config,
                    shots));
        }
    }

    private void surge(long id, SortState state, double burn, double now, double[] listener,
            AccessibilityConfig config, List<Shot> shots) {
        state.history.removeIf(entry -> now - entry[0] > SURGE_WINDOW_SECONDS + EPSILON);
        double lowest = burn;
        for (double[] entry : state.history) {
            lowest = Math.min(lowest, entry[1]);
        }
        state.history.add(new double[] {now, burn});
        if (burn - lowest >= SURGE_JUMP - EPSILON && now - state.ignitedAt >= SURGE_AFTER_IGNITE_SECONDS - EPSILON
                && shoot(id, CombatCue.ENGINE_MAIN_SURGE, burn, state, state.place, now, listener, config, shots)) {
            state.history.clear();
            state.history.add(new double[] {now, burn});
        }
    }

    private void puff(long id, ShipState ship, List<Engine> firings, double now, double[] listener,
            AccessibilityConfig config, List<Shot> shots) {
        if (firings.isEmpty() || now - ship.lastPuff < PUFF_GAP_SECONDS - EPSILON) {
            return;
        }
        Engine strongest = firings.stream().max(Comparator.comparingDouble(Engine::thrust)).orElseThrow();
        List<CombatCue> choices = new ArrayList<>(PUFFS);
        choices.remove(lastPuffCue);
        CombatCue cue = choices.get(random.nextInt(choices.size()));
        ship.lastPuff = now;
        lastPuffCue = cue;
        play(id, cue, strongest.thrust(), Place.of(strongest), listener, config, shots);
    }

    private void cough(long id, ShipState ship, List<Engine> burning, double now, double[] listener,
            AccessibilityConfig config, List<Shot> shots) {
        Engine worst = burning.stream().filter(Engine::impaired).max(Comparator.comparingDouble(Engine::thrust))
                .orElse(null);
        if (worst == null) {
            ship.nextCough = Double.NaN;
            return;
        }
        if (Double.isNaN(ship.nextCough)) {
            ship.nextCough = now + coughWait();
            return;
        }
        if (now < ship.nextCough - EPSILON) {
            return;
        }
        if (now < ship.coughEnds - EPSILON) {
            ship.nextCough = ship.coughEnds;
            return;
        }
        ship.coughEnds = now + COUGH_SECONDS;
        ship.nextCough = now + coughWait();
        play(id, COUGHS.get(random.nextInt(COUGHS.size())), worst.thrust(), Place.of(worst), listener, config, shots);
    }

    private double coughWait() {
        return COUGH_MIN_SECONDS + random.nextDouble() * (COUGH_MAX_SECONDS - COUGH_MIN_SECONDS);
    }

    /** A sort's one-shot, if the same one has not played for this ship and sort within {@link #REPEAT_SECONDS}. */
    private boolean shoot(long id, CombatCue cue, double burn, SortState state, Place place, double now,
            double[] listener, AccessibilityConfig config, List<Shot> shots) {
        Double last = state.played.get(cue);
        if (last != null && now - last < REPEAT_SECONDS - EPSILON) {
            return false;
        }
        state.played.put(cue, now);
        play(id, cue, burn, place, listener, config, shots);
        return true;
    }

    private static void play(long id, CombatCue cue, double burn, Place place, double[] listener,
            AccessibilityConfig config, List<Shot> shots) {
        double range = CombatCueProfile.audibleBlocks(cue);
        if (distance(listener, place) > range) {
            return;
        }
        float volume = (float) config.scaleVolume(
                CombatCueProfile.oneShot(cue).volume() * (0.35 + 0.65 * Math.max(0.0, Math.min(1.0, burn))));
        if (volume > 0.0f) {
            shots.add(new Shot(id, new CuePlay(cue, Math.min(1.0f, volume), 1.0f), place.at(), place.x(), place.y(),
                    place.z()));
        }
    }

    private record Candidate(long id, EngineSort sort, SortState state, double loudness) {
    }

    private List<Loop> mixLoops(double step, double[] listener, AccessibilityConfig config) {
        List<Candidate> candidates = new ArrayList<>();
        int running = 0;
        for (Map.Entry<Long, ShipState> ship : ships.entrySet()) {
            for (Map.Entry<EngineSort, SortState> entry : ship.getValue().sorts.entrySet()) {
                EngineSort sort = entry.getKey();
                SortState state = entry.getValue();
                running += state.looping() ? 1 : 0;
                double floor = state.looping() ? STOP_LEVEL : START_LEVEL;
                if (state.place == null || state.target < floor
                        || !(config.scaleVolume(sort.loopVolume() * state.target) > 0.0)) {
                    continue;
                }
                double distance = distance(listener, state.place);
                double range = sort.audibleBlocks();
                if (distance > range) {
                    continue;
                }
                candidates.add(new Candidate(ship.getKey(), sort, state,
                        state.target * sort.loopVolume() * (1.0 - distance / range)));
            }
        }
        candidates.sort(Comparator.comparingDouble(Candidate::loudness).reversed()
                .thenComparingLong(Candidate::id).thenComparing(Candidate::sort));
        Set<SortState> wanted = new HashSet<>();
        for (int index = 0; index < Math.min(MAX_LOOPS, candidates.size()); index++) {
            wanted.add(candidates.get(index).state());
        }
        List<Loop> loops = new ArrayList<>();
        for (Map.Entry<Long, ShipState> ship : ships.entrySet()) {
            for (Map.Entry<EngineSort, SortState> entry : ship.getValue().sorts.entrySet()) {
                SortState state = entry.getValue();
                if (!state.looping()) {
                    continue;
                }
                boolean keep = wanted.contains(state);
                if (!keep && state.level <= STOP_LEVEL) {
                    loops.add(loop(Kind.STOP, ship.getKey(), entry.getKey(), state, 0.0f));
                    state.level = Double.NaN;
                    running--;
                    continue;
                }
                state.level = ease(state.level, keep ? state.target : 0.0, step);
                loops.add(loop(Kind.SUSTAIN, ship.getKey(), entry.getKey(), state,
                        volume(entry.getKey(), state.level, config)));
            }
        }
        for (Candidate candidate : candidates) {
            if (running >= MAX_LOOPS) {
                break;
            }
            SortState state = candidate.state();
            if (wanted.contains(state) && !state.looping()) {
                state.level = ease(0.0, state.target, step);
                running++;
                loops.add(loop(Kind.START, candidate.id(), candidate.sort(), state,
                        volume(candidate.sort(), state.level, config)));
            }
        }
        return loops;
    }

    private static Loop loop(Kind kind, long id, EngineSort sort, SortState state, float volume) {
        double level = Double.isNaN(state.level) ? 0.0 : state.level;
        Place place = state.place;
        return new Loop(kind, id, sort, volume, (float) (IDLE_PITCH + (FULL_PITCH - IDLE_PITCH) * level),
                place.at(), place.x(), place.y(), place.z());
    }

    private static float volume(EngineSort sort, double level, AccessibilityConfig config) {
        return (float) config.scaleVolume(sort.loopVolume() * level);
    }

    /** Towards the goal, eased, and never faster than {@link #SLEW_PER_SECOND}. */
    private static double ease(double level, double goal, double step) {
        double eased = level + (goal - level) * (1.0 - Math.exp(-step / (goal > level ? RISE_SECONDS : FALL_SECONDS)));
        double most = SLEW_PER_SECOND * step;
        return Math.max(level - most, Math.min(level + most, eased));
    }

    private static double distance(double[] from, double[] to) {
        double dx = to[0] - from[0];
        double dy = to[1] - from[1];
        double dz = to[2] - from[2];
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static double distance(double[] from, Place to) {
        return distance(from, new double[] {to.x(), to.y(), to.z()});
    }
}
