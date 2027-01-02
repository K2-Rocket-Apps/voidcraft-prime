package dev.voidcraft.client.profile;

import dev.voidcraft.contract.profile.ProfileFrame;
import dev.voidcraft.contract.profile.TickOverview;
import dev.voidcraft.contract.profile.TickSummary;
import dev.voidcraft.model.profile.TickWork;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.ToDoubleFunction;

/**
 * Everything the overlay and dashboard draw, read from the frames the server sent. Client thread only.
 *
 * <p>Numbers are calm: every time is an exponential average over about {@link #SMOOTHING_MS} ms of server time,
 * two rows swap places only when one is clearly above the other ({@link #clearlyAbove}), and a system or ship that
 * stops fades to zero and then leaves. Peaks are the worst tick of the last {@link #PEAK_WINDOW_MS} ms, and the graph's
 * ticks are raw. The average is linear and what leaves is carried in the rest, so listed rows and their rest always
 * make their total: systems and rest make Voidcraft, ships and rest make the ships' time, and Minecraft, Valkyrien
 * Skies 2, Voidcraft and other make the total.
 *
 * <p>A share is a fraction of the nominal 50 ms tick ({@code 0.1} is 10 %), and a time's part of the TPS is that
 * share of {@link #NOMINAL_TPS} ({@link #tpsPart}).
 *
 * <p>Ordering, generations and ageing follow the rules of the version-one history: a frame for another request, an
 * older generation or an out-of-order sequence is ignored; a newer generation starts afresh; data older than
 * {@link #STALE_MS} is stale and older than {@link #EXPIRE_MS} is cleared, frozen or not; a denial clears everything.
 */
public final class TickBoard {
    public enum State { OFF, UNSUPPORTED, WARMING, LIVE, PAUSED, FROZEN, STALE, DENIED }

    /** One system, or (with {@code work == null}) one family. */
    public record Line(TickWork work, SystemFamily family, double ms, double peakMs, double share, boolean pinned) { }

    /** One ship; {@code top} is her costliest systems, whose peaks are not known (0). */
    public record ShipLine(int id, String name, double ms, double peakMs, double share, List<Line> top) { }

    /**
     * The tick's time: {@code totalMs = minecraftMs + skiesMs + voidcraftMs + otherMs}, free is what 50 ms leaves.
     * {@code skiesMs} is Valkyrien Skies 2's own work on the server thread; {@code minecraftMs} does not hold it.
     */
    public record Budget(double minecraftMs, double skiesMs, double voidcraftMs, double otherMs, double totalMs,
            double freeMs) { }

    public static final double NOMINAL_MS = 50;
    /** The ticks a second a server runs at when every tick fits in {@link #NOMINAL_MS}. */
    public static final double NOMINAL_TPS = 20;
    public static final double SMOOTHING_MS = 3000;
    public static final long PEAK_WINDOW_MS = 10_000;
    public static final long KEEP_MS = 60_000;
    public static final long STALE_MS = 3000;
    public static final long EXPIRE_MS = 12_000;
    /** Below this a row that is no longer reported has faded and leaves. */
    public static final double LEAVE_MS = .005;
    private static final TickWork[] WORKS = TickWork.values();

    private int request;
    private boolean denied, expired, limited;
    private long lastArrival;
    private ProfileFrame latest;
    private long listMillis = -1;
    private final Map<TickWork, Series> systems = new EnumMap<>(TickWork.class);
    private final Map<Integer, Vessel> ships = new HashMap<>();
    private final List<TickWork> systemOrder = new ArrayList<>();
    private final List<SystemFamily> familyOrder = new ArrayList<>();
    private final List<Integer> shipOrder = new ArrayList<>();
    private double minecraft, skies, voidcraft, other, shipsTime;
    private boolean budgetKnown;
    private Optional<TickOverview> lastOverview = Optional.empty();
    private final ArrayDeque<Stamped> ticks = new ArrayDeque<>();
    private View live = View.EMPTY;
    private View frozen;

    // ----- input -----

    /** Starts afresh for a new subscription. */
    public void expect(int requestId) {
        clear();
        request = requestId;
    }

    /**
     * Follows a renewed or changed subscription without dropping what is shown: a focus change, or the switch
     * between the public and operator views. After a denial it starts afresh.
     */
    public void follow(int requestId) {
        if (denied) {
            expect(requestId);
        } else {
            request = requestId;
        }
    }

    public void clear() {
        denied = expired = false;
        latest = null;
        frozen = null;
        forget();
    }

    /** Drops everything derived from operator data; the rate summary stays. */
    private void forget() {
        systems.clear();
        ships.clear();
        systemOrder.clear();
        familyOrder.clear();
        shipOrder.clear();
        ticks.clear();
        minecraft = skies = voidcraft = other = shipsTime = 0;
        budgetKnown = false;
        lastOverview = Optional.empty();
        listMillis = -1;
        live = latest == null ? View.EMPTY : rebuild();
    }

    /** Whether the server refused the operator view, so only the public summary arrives. */
    public void limited(boolean summaryOnly) {
        if (summaryOnly != limited) {
            limited = summaryOnly;
            forget();
        }
    }

    public void accept(ProfileFrame frame, long now) {
        if (frame.requestId() != request) {
            return;
        }
        if (frame.denied()) {
            clear();
            denied = true;
            return;
        }
        if (latest != null && frame.generation() > latest.generation()) {
            clear();
        }
        if (denied || latest != null && (frame.generation() < latest.generation()
                || frame.sequence() <= latest.sequence() || frame.millis() <= latest.millis())) {
            return;
        }
        expired = false;
        lastArrival = now;
        latest = frame;
        frame.overview().ifPresentOrElse(o -> update(frame.millis(), o), () -> {
            if (limited) {
                // Only the public summary: one bar a second, that second's mean tick, not split.
                keep(frame.millis(), List.of(new TickOverview.Tick(frame.interval().meanUs(), 0, 0, 0)));
            }
        });
        live = rebuild();
    }

    public State state(long now) {
        if (denied) {
            return State.DENIED;
        }
        if (expired || latest != null && now - lastArrival >= EXPIRE_MS) {
            clear();
            expired = true;
            return State.STALE;
        }
        if (latest == null || latest.summary().one() == 0) {
            return State.WARMING;
        }
        if (now - lastArrival > STALE_MS) {
            return State.STALE;
        }
        return frozen != null ? State.FROZEN : State.LIVE;
    }

    public void freeze(boolean on) {
        frozen = on && latest != null ? live : null;
    }

    public boolean frozen() {
        return frozen != null;
    }

    public boolean limited() {
        return limited;
    }

    // ----- smoothing -----

    private void update(long millis, TickOverview o) {
        double alpha = listMillis < 0 ? 1 : 1 - Math.exp(-Math.min(10_000, Math.max(1, millis - listMillis))
                / SMOOTHING_MS);
        listMillis = millis;
        minecraft = ease(minecraft, ms(o.minecraftUs()), alpha);
        skies = ease(skies, ms(o.skiesUs()), alpha);
        voidcraft = ease(voidcraft, ms(o.voidcraftUs()), alpha);
        other = ease(other, ms(o.otherUs()), alpha);
        budgetKnown = true;
        lastOverview = Optional.of(o);

        // Voidcraft and the ships' time are averaged by themselves. The average is linear, so what the server left
        // out by rounding, and what fades out of a list, is exactly the difference: the rest is never negative.
        var raw = new EnumMap<TickWork, TickOverview.Work>(TickWork.class);
        for (var w : o.systems()) {
            raw.put(WORKS[w.id()], w);
        }
        for (var w : raw.keySet()) {
            systems.computeIfAbsent(w, key -> new Series());
        }
        for (var it = systems.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            var w = raw.get(e.getKey());
            Series s = e.getValue();
            s.value = ease(s.value, w == null ? 0 : ms(w.meanUs()), alpha);
            if (w != null) {
                s.peak(millis, w.peakUs());
            }
            s.prune(millis);
            if (w == null && s.value < LEAVE_MS) {
                it.remove();
            }
        }

        var seen = new HashMap<Integer, TickOverview.Ship>();
        for (var ship : o.ships()) {
            seen.put(ship.id(), ship);
        }
        shipsTime = ease(shipsTime, ms(o.shipsUs()), alpha);
        for (var ship : o.ships()) {
            ships.computeIfAbsent(ship.id(), id -> new Vessel());
        }
        for (var it = ships.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            var ship = seen.get(e.getKey());
            Vessel v = e.getValue();
            v.total.value = ease(v.total.value, ship == null ? 0 : ms(ship.meanUs()), alpha);
            if (ship != null) {
                v.name = ship.name();
                v.total.peak(millis, ship.peakUs());
                for (var share : ship.top()) {
                    v.shares.computeIfAbsent(WORKS[share.work()], key -> new Series());
                }
            }
            v.total.prune(millis);
            for (var shares = v.shares.entrySet().iterator(); shares.hasNext(); ) {
                var s = shares.next();
                int now = 0;
                if (ship != null) {
                    for (var share : ship.top()) {
                        if (share.work() == s.getKey().ordinal()) {
                            now = share.meanUs();
                        }
                    }
                }
                s.getValue().value = ease(s.getValue().value, ms(now), alpha);
                if (now == 0 && s.getValue().value < LEAVE_MS) {
                    shares.remove();
                }
            }
            if (ship == null && v.total.value < LEAVE_MS) {
                it.remove();
            }
        }

        order(systemOrder, systems.keySet(), w -> systems.get(w).value);
        var families = new EnumMap<SystemFamily, Double>(SystemFamily.class);
        systems.forEach((w, s) -> families.merge(SystemFamily.of(w), s.value, Double::sum));
        order(familyOrder, families.keySet(), families::get);
        order(shipOrder, ships.keySet(), id -> ships.get(id).total.value);
        keep(millis, o.recent());
    }

    private static double ease(double current, double target, double alpha) {
        return current + (target - current) * alpha;
    }

    private static double ms(long micros) {
        return micros / 1000.0;
    }

    /** Whether {@code a} is far enough above {@code b} to take its place in a list: 10% and 10 microseconds. */
    static boolean clearlyAbove(double a, double b) {
        return a > b * 1.1 + .01;
    }

    /**
     * Orders the keys so that no key is clearly below any key under it, moving as few as that needs: each place takes
     * the first key, in the previous order, that none of those still to place is clearly above. Keys a little apart
     * keep their places, so near-equal rows do not flicker, and an unchanged order is kept as it is. New keys arrive
     * from the bottom, sorted. At most a few dozen keys, once a frame.
     */
    private static <K> void order(List<K> order, java.util.Set<K> present, ToDoubleFunction<K> value) {
        order.retainAll(present);
        var arriving = new ArrayList<K>();
        for (K key : present) {
            if (!order.contains(key)) {
                arriving.add(key);
            }
        }
        arriving.sort((a, b) -> Double.compare(value.applyAsDouble(b), value.applyAsDouble(a)));
        order.addAll(arriving);
        var left = new ArrayList<>(order);
        order.clear();
        while (!left.isEmpty()) {
            double top = Double.NEGATIVE_INFINITY;
            for (K key : left) {
                top = Math.max(top, value.applyAsDouble(key));
            }
            int pick = 0;
            while (pick + 1 < left.size() && clearlyAbove(top, value.applyAsDouble(left.get(pick)))) {
                pick++;
            }
            order.add(left.remove(pick));
        }
    }

    private void keep(long millis, List<TickOverview.Tick> recent) {
        if (!recent.isEmpty()) {
            ticks.addLast(new Stamped(millis, recent));
        }
        while (!ticks.isEmpty() && ticks.peekFirst().millis <= millis - KEEP_MS) {
            ticks.removeFirst();
        }
    }

    private View rebuild() {
        var systemLines = new ArrayList<Line>(systemOrder.size());
        for (var w : systemOrder) {
            var s = systems.get(w);
            systemLines.add(new Line(w, SystemFamily.of(w), s.value, s.peakMs(listMillis), s.value / NOMINAL_MS,
                    false));
        }
        var familyLines = new ArrayList<Line>(familyOrder.size());
        for (var f : familyOrder) {
            double sum = 0, peak = 0;
            for (var line : systemLines) {
                if (line.family() == f) {
                    sum += line.ms();
                    peak = Math.max(peak, line.peakMs());
                }
            }
            familyLines.add(new Line(null, f, sum, peak, sum / NOMINAL_MS, false));
        }
        var shipLines = new ArrayList<ShipLine>(shipOrder.size());
        for (int id : shipOrder) {
            var v = ships.get(id);
            var top = new ArrayList<Line>();
            v.shares.entrySet().stream().sorted((a, b) -> Double.compare(b.getValue().value, a.getValue().value))
                    .limit(TickOverview.TOP).forEach(e -> top.add(new Line(e.getKey(), SystemFamily.of(e.getKey()),
                            e.getValue().value, 0, e.getValue().value / NOMINAL_MS, false)));
            shipLines.add(new ShipLine(id, v.name, v.total.value, v.total.peakMs(listMillis),
                    v.total.value / NOMINAL_MS, List.copyOf(top)));
        }
        var overview = lastOverview;
        int count = overview.map(o -> o.ships().size() + o.moreShips()).orElse(0);
        double total = minecraft + skies + voidcraft + other;
        var budget = budgetKnown ? Optional.of(new Budget(minecraft, skies, voidcraft, other, total,
                Math.max(0, NOMINAL_MS - total))) : Optional.<Budget>empty();
        return new View(Optional.ofNullable(latest).map(ProfileFrame::summary), budget,
                overview, List.copyOf(systemLines), List.copyOf(familyLines),
                List.copyOf(shipLines), count, voidcraft, shipsTime, List.copyOf(ticks),
                ticks.isEmpty() ? 0 : ticks.peekLast().millis);
    }

    // ----- what is drawn -----

    private View shown() {
        return frozen != null ? frozen : live;
    }

    /** What the overlay lists: pinned first, then the costliest, up to {@code systemRows}; families when asked. */
    public List<Line> systems(OverlaySettings settings) {
        return shown().systems(settings);
    }

    /** The Voidcraft time that {@link #systems(OverlaySettings)} does not list. */
    public double systemsRestMs(OverlaySettings settings) {
        var view = shown();
        double listed = 0;
        for (var line : view.systems(settings)) {
            listed += line.ms();
        }
        return Math.max(0, view.voidcraft - listed);
    }

    /** Every {@link TickWork}, idle ones too (at 0, in declaration order), costliest first. */
    public List<Line> allSystems() {
        var view = shown();
        var out = new ArrayList<>(view.systems);
        for (var w : WORKS) {
            if (view.systems.stream().noneMatch(line -> line.work() == w)) {
                out.add(new Line(w, SystemFamily.of(w), 0, 0, 0, false));
            }
        }
        return out;
    }

    /** Every family, idle ones too, costliest first. */
    public List<Line> allFamilies() {
        var view = shown();
        var out = new ArrayList<>(view.families);
        for (var f : SystemFamily.values()) {
            if (view.families.stream().noneMatch(line -> line.family() == f)) {
                out.add(new Line(null, f, 0, 0, 0, false));
            }
        }
        return out;
    }

    public List<ShipLine> ships(int limit) {
        var all = shown().ships;
        return all.subList(0, Math.min(Math.max(0, limit), all.size()));
    }

    /** @return how many ships did Voidcraft work in the latest interval */
    public int shipCount() {
        return shown().shipCount;
    }

    /**
     * How many of the latest interval's ships {@link #ships(int)} leaves out, for the same {@code limit} and view.
     *
     * <p>A row the overview names is one of them. A row it does not name is either a ship that has left and is still
     * fading, or one of the {@code moreShips} the server counts without naming (she fell out of its costliest
     * {@link TickOverview#SHIPS} and is still there), and the client cannot tell which: both fade alike. So up to
     * {@code moreShips} such rows count as listed. When an unnamed row is a ship that left while a counted ship has no
     * row, the count is short by one for each such row; it is never more than the ships truly left out.
     */
    public int shipsUnlisted(int limit) {
        var view = shown();
        if (view.overview.isEmpty()) {
            return 0;
        }
        var overview = view.overview.get();
        var named = new HashSet<Integer>();
        overview.ships().forEach(ship -> named.add(ship.id()));
        int listedNamed = 0;
        int unnamed = 0;
        for (var line : ships(limit)) {
            if (named.contains(line.id())) {
                listedNamed++;
            } else {
                unnamed++;
            }
        }
        return Math.max(0, view.shipCount - listedNamed - Math.min(overview.moreShips(), unnamed));
    }

    /** The ships' time that {@link #ships(int)} does not list. */
    public double shipsRestMs(int limit) {
        var view = shown();
        double listed = 0;
        for (var line : ships(limit)) {
            listed += line.ms();
        }
        return Math.max(0, view.shipsTime - listed);
    }

    public Optional<Budget> budget() {
        return shown().budget;
    }

    /**
     * The part of the {@link #NOMINAL_TPS} a time takes: {@code 20 * ms / 50}. It adds up: while the tick fits in
     * 50 ms, Minecraft's, Valkyrien Skies 2's and Voidcraft's parts, other's and free's make 20.
     *
     * @param ms a time per tick; a negative or unknown one takes none
     * @return ticks a second, 0 or more
     */
    public static double tpsPart(double ms) {
        return ms > 0 ? NOMINAL_TPS * ms / NOMINAL_MS : 0;
    }

    /**
     * What the server could run at without {@code ms} of work in each tick: {@code min(20, 1000 / (totalMs - ms))}
     * on the shown budget. Without a budget, or when nothing would be left of the tick, it is {@link #NOMINAL_TPS}:
     * a server never runs faster than that.
     *
     * @param ms the work taken away, per tick
     * @return ticks a second, at most 20
     */
    public double tpsWithout(double ms) {
        var known = shown().budget;
        if (known.isEmpty()) {
            return NOMINAL_TPS;
        }
        double left = known.get().totalMs() - Math.max(0, ms);
        return left > 0 && Double.isFinite(left) ? Math.min(NOMINAL_TPS, 1000 / left) : NOMINAL_TPS;
    }

    public Optional<TickSummary> summary() {
        return shown().summary;
    }

    /**
     * The ticks of the last {@code seconds}, oldest first, raw, from every frame kept (up to a minute). With only
     * the public summary there is one entry a second: that second's mean tick, with no Minecraft or Voidcraft
     * split.
     */
    public List<TickOverview.Tick> ticks(int seconds) {
        return shown().ticks(seconds);
    }

    /** @return the latest frame's overview, raw, focus included */
    public Optional<TickOverview> overview() {
        return shown().overview;
    }

    // ----- state -----

    private static final class Series {
        double value;
        private final ArrayDeque<long[]> peaks = new ArrayDeque<>();

        void peak(long millis, int micros) {
            peaks.addLast(new long[] {millis, micros});
            while (peaks.size() > 64) {
                peaks.removeFirst();
            }
        }

        void prune(long millis) {
            while (!peaks.isEmpty() && peaks.peekFirst()[0] <= millis - PEAK_WINDOW_MS) {
                peaks.removeFirst();
            }
        }

        double peakMs(long millis) {
            long worst = 0;
            for (long[] p : peaks) {
                if (p[0] > millis - PEAK_WINDOW_MS) {
                    worst = Math.max(worst, p[1]);
                }
            }
            return worst / 1000.0;
        }
    }

    private static final class Vessel {
        final Series total = new Series();
        final Map<TickWork, Series> shares = new LinkedHashMap<>();
        String name = "";
    }

    private record Stamped(long millis, List<TickOverview.Tick> ticks) { }

    /** One immutable picture: what a freeze holds and every read draws from. */
    private static final class View {
        static final View EMPTY = new View(Optional.empty(), Optional.empty(), Optional.empty(), List.of(),
                List.of(), List.of(), 0, 0, 0, List.of(), 0);
        final Optional<TickSummary> summary;
        final Optional<Budget> budget;
        final Optional<TickOverview> overview;
        final List<Line> systems, families;
        final List<ShipLine> ships;
        final int shipCount;
        final double voidcraft, shipsTime;
        final List<Stamped> stamped;
        final long newest;
        private OverlaySettings askedBy;
        private List<Line> asked;
        private int askedSeconds = -1;
        private List<TickOverview.Tick> askedTicks;

        View(Optional<TickSummary> summary, Optional<Budget> budget, Optional<TickOverview> overview,
                List<Line> systems, List<Line> families, List<ShipLine> ships, int shipCount, double voidcraft,
                double shipsTime, List<Stamped> stamped, long newest) {
            this.summary = summary;
            this.budget = budget;
            this.overview = overview;
            this.systems = systems;
            this.families = families;
            this.ships = ships;
            this.shipCount = shipCount;
            this.voidcraft = voidcraft;
            this.shipsTime = shipsTime;
            this.stamped = stamped;
            this.newest = newest;
        }

        List<Line> systems(OverlaySettings settings) {
            if (settings.equals(askedBy)) {
                return asked;
            }
            var out = new ArrayList<Line>();
            int rows = settings.systemRows();
            if (settings.families()) {
                var pinnedFamilies = java.util.EnumSet.noneOf(SystemFamily.class);
                settings.pinned().forEach(w -> pinnedFamilies.add(SystemFamily.of(w)));
                for (var pass : new boolean[] {true, false}) {
                    for (var line : families) {
                        if (pinnedFamilies.contains(line.family()) == pass && out.size() < rows) {
                            out.add(new Line(null, line.family(), line.ms(), line.peakMs(), line.share(), pass));
                        }
                    }
                    if (pass) {
                        for (var f : pinnedFamilies) {
                            if (families.stream().noneMatch(l -> l.family() == f) && out.size() < rows) {
                                out.add(new Line(null, f, 0, 0, 0, true));
                            }
                        }
                    }
                }
            } else {
                for (var line : systems) {
                    if (settings.pinned().contains(line.work()) && out.size() < rows) {
                        out.add(new Line(line.work(), line.family(), line.ms(), line.peakMs(), line.share(), true));
                    }
                }
                for (var w : settings.pinned()) {
                    if (systems.stream().noneMatch(l -> l.work() == w) && out.size() < rows) {
                        out.add(new Line(w, SystemFamily.of(w), 0, 0, 0, true));
                    }
                }
                for (var line : systems) {
                    if (!settings.pinned().contains(line.work()) && out.size() < rows) {
                        out.add(line);
                    }
                }
            }
            askedBy = settings;
            asked = List.copyOf(out);
            return asked;
        }

        List<TickOverview.Tick> ticks(int seconds) {
            if (seconds == askedSeconds) {
                return askedTicks;
            }
            long from = newest - Math.min(KEEP_MS, Math.max(0, seconds) * 1000L);
            var out = new ArrayList<TickOverview.Tick>();
            for (var s : stamped) {
                if (s.millis > from) {
                    out.addAll(s.ticks);
                }
            }
            askedSeconds = seconds;
            askedTicks = List.copyOf(out);
            return askedTicks;
        }
    }
}
