package dev.voidcraft.diagnostics.profile;

import dev.voidcraft.contract.profile.FocusKind;
import dev.voidcraft.contract.profile.TickOverview;
import dev.voidcraft.model.profile.ShipProbe;
import dev.voidcraft.model.profile.TickWork;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.LongSupplier;

/**
 * Exclusive elapsed time on the server thread. The simulation never reads the measurements.
 *
 * <p>Every nanosecond of a tick is counted once, in one of four places: Minecraft (outside Voidcraft's callbacks and
 * the engine's calls), the ship engine's own calls ({@link #engineEnter}), Voidcraft's measured systems, or nowhere
 * (gaps inside Voidcraft's callbacks, which the overview reports as other). Voidcraft's work the engine calls from
 * inside one of its calls ({@link #enter(ShipHandle, TickWork)}) is Voidcraft's, not the engine's.
 */
public final class WorkLedger implements ShipProbe {
    private static final int WORKS = TickWork.values().length;
    private static final int TOTAL = WORKS;
    private static final int OUTSIDE = -1;
    private static final int UNKNOWN = -2;
    private static final int ENGINE = -3;
    private static final int CAPACITY = 256;
    private final LongSupplier clock;
    private final Counter systems = new Counter(0);
    private final Counter phases = new Counter(0);
    private final Map<ShipHandle, Counter> ships = new HashMap<>();
    private final Map<ShipHandle, Counter> previous = new HashMap<>();
    private final Counter overflow = new Counter(0);
    private final Counter[] parents = new Counter[8];
    private final int[] works = new int[8];
    private final int[] recentWall = new int[TickOverview.RECENT];
    private final int[] recentOutside = new int[TickOverview.RECENT];
    private final int[] recentMeasured = new int[TickOverview.RECENT];
    private final int[] recentEngine = new int[TickOverview.RECENT];
    private int depth, ticks, alias, skipped, engineDepth;
    private long accountedAtStart, outsideAtStart, measuredAtStart, engineAtStart;
    private long wall, cpu, gc, shared, outside, last, measured, engine;
    private Counter owner, engineOwner;
    private int phase, work, engineWork, enginePhase;
    private boolean enabled;

    public WorkLedger(LongSupplier clock) {
        this.clock = clock;
    }

    @Override
    public boolean enabled() {
        return enabled;
    }

    /** A tick begins now, at Voidcraft's start-of-tick callback; until the next mark its time is nobody's. */
    public void begin(boolean detailed) {
        if (detailed) {
            start(clock.getAsLong(), UNKNOWN, 0);
        } else {
            abandon();
        }
    }

    /**
     * The server's whole tick began at {@code at}, the very reading of this ledger's clock its wall is measured from;
     * until the next mark its time is Minecraft's.
     */
    public void open(boolean detailed, long at) {
        if (detailed) {
            start(at, OUTSIDE, 9);
        } else {
            abandon();
        }
    }

    /**
     * The server's whole tick ended at {@code at}, the very reading its wall is measured to. Nothing after it is
     * counted, so this tick's four parts end where its wall ends; {@link #finish} then only accepts or drops it.
     */
    public void close(long at) {
        if (enabled) {
            settle(at);
            work = UNKNOWN;
            owner = null;
        }
    }

    private void start(long at, int state, int startPhase) {
        // A tick begun before the last one finished left its time in the interval without its tick: drop it.
        abandon();
        enabled = true;
        accountedAtStart = measured + outside + engine;
        outsideAtStart = outside;
        measuredAtStart = measured;
        engineAtStart = engine;
        last = at;
        depth = engineDepth = 0;
        phase = startPhase;
        work = state;
        owner = engineOwner = null;
    }

    private void abandon() {
        if (enabled) {
            discard();
        }
    }

    /**
     * The ship engine's own call begins: until {@link #engineLeave}, time is the engine's, except Voidcraft's work it
     * calls ({@link #enter(ShipHandle, TickWork)}). Calls nest; only the outermost one counts. What the tick was doing
     * before is what it does after.
     */
    public void engineEnter() {
        if (!enabled || engineDepth++ != 0) {
            return;
        }
        settle();
        engineWork = work;
        enginePhase = phase;
        engineOwner = owner;
        work = ENGINE;
        owner = null;
    }

    /** The engine's call ends. */
    public void engineLeave() {
        if (!enabled || engineDepth == 0 || --engineDepth != 0) {
            return;
        }
        settle();
        work = engineWork;
        phase = enginePhase;
        owner = engineOwner;
        engineOwner = null;
    }

    public void next(int phase, TickWork work) {
        next(phase, work, null);
    }

    public void next(int phase, TickWork work, ShipHandle ship) {
        if (enabled) {
            settle();
            this.phase = phase;
            this.work = work.ordinal();
            owner = vessel(ship);
            count();
        }
    }

    public void outside() {
        if (enabled) {
            settle();
            phase = 9;
            work = OUTSIDE;
            owner = null;
        }
    }

    public void unassigned() {
        if (enabled) {
            settle();
            work = UNKNOWN;
            owner = null;
        }
    }

    private Counter vessel(ShipHandle ship) {
        if (ship == null) {
            return null;
        }
        Counter row = ships.get(ship);
        if (row == null) {
            if (ships.size() == CAPACITY) {
                return overflow;
            }
            row = previous.remove(ship);
            if (row == null) {
                alias = alias == Integer.MAX_VALUE ? 1 : alias + 1;
                row = new Counter(alias);
            }
            ships.put(ship, row);
        }
        return row;
    }

    @Override
    public void enter(ShipHandle ship) {
        enter(ship, null);
    }

    @Override
    public void enter(ShipHandle ship, TickWork override) {
        if (!enabled || depth++ > parents.length) {
            return;
        }
        settle();
        if (depth > parents.length) {
            return;
        }
        parents[depth - 1] = owner;
        works[depth - 1] = work;
        owner = vessel(ship);
        if (override != null) {
            work = override.ordinal();
        }
        count();
    }

    @Override
    public void leave() {
        if (!enabled || depth == 0 || --depth > parents.length) {
            return;
        }
        if (depth == parents.length) {
            last = clock.getAsLong();
            return;
        }
        settle();
        owner = parents[depth];
        parents[depth] = null;
        work = works[depth];
    }

    private void count() {
        if (work >= 0) {
            systems.call(work, phase);
            phases.call(phase, phase);
            if (owner != null) {
                owner.call(work, phase);
                owner.call(TOTAL, phase);
            }
        }
    }

    private void settle() {
        settle(clock.getAsLong());
    }

    private void settle(long now) {
        long elapsed = Math.max(0, now - last);
        last = now;
        if (work == OUTSIDE) {
            outside += elapsed;
        } else if (work == ENGINE) {
            engine += elapsed;
        } else if (work >= 0) {
            measured += elapsed;
            systems.add(work, elapsed, ticks);
            phases.add(phase, elapsed, ticks);
            if (owner == null) {
                shared += elapsed;
            } else {
                owner.add(work, elapsed, ticks);
                owner.add(TOTAL, elapsed, ticks);
            }
        }
    }

    public void finish(long wallNanos, long cpuNanos, long gcMillis) {
        if (!enabled) {
            return;
        }
        settle();
        enabled = false;
        if (wallNanos < measured + outside + engine - accountedAtStart || depth != 0 || engineDepth != 0) {
            // Drop the inconsistent interval. The client ages its previous detail sample.
            discard();
            return;
        }
        int slot = ticks % TickOverview.RECENT;
        recentWall[slot] = TickHistory.micros(wallNanos);
        recentOutside[slot] = TickHistory.micros(outside - outsideAtStart);
        recentMeasured[slot] = TickHistory.micros(measured - measuredAtStart);
        recentEngine[slot] = TickHistory.micros(engine - engineAtStart);
        ticks++;
        wall += wallNanos;
        cpu = cpuNanos < 0 || cpu < 0 ? -1 : cpu + cpuNanos;
        gc += gcMillis * 1_000_000;
    }

    public void skippedSolve() {
        if (enabled) {
            skipped++;
        }
    }

    public int ticks() {
        return ticks;
    }

    /** Keep the aliases of active incarnations across consecutive intervals. */
    public void roll() {
        previous.clear();
        clearSamples();
    }

    /**
     * Drops the interval's samples, which cannot be trusted, but not the ships: they are the same incarnations, so each
     * keeps her alias, whether she was seen in this interval or only in the one before.
     */
    private void discard() {
        enabled = false;
        depth = engineDepth = 0;
        Arrays.fill(parents, null);
        owner = engineOwner = null;
        clearSamples();
    }

    private void clearSamples() {
        ticks = skipped = 0;
        wall = shared = outside = cpu = gc = measured = engine = 0;
        systems.clear();
        phases.clear();
        overflow.clear();
        ships.values().forEach(Counter::clear);
        previous.putAll(ships);
        ships.clear();
    }

    /** Forgets everything, the ships' aliases too: a new world, or nobody watching in detail. */
    public void reset() {
        enabled = false;
        depth = engineDepth = 0;
        ships.clear();
        previous.clear();
        Arrays.fill(parents, null);
        owner = engineOwner = null;
        clearSamples();
    }

    private int mean(long nanos) {
        return TickHistory.micros(nanos / Math.max(1, ticks));
    }

    /**
     * The interval so far, for one focus. Called once per published frame and distinct focus, never per tick.
     *
     * @param focus what the subscriber selected
     * @param focusId a ship alias or a {@link TickWork} ordinal
     * @param names the engine's label of each ship in the frame; asked only for ships the frame lists
     * @return the overview
     */
    public TickOverview overview(FocusKind focus, int focusId, ShipLabels names) {
        long spill = overflow.sum[TOTAL];
        int voidcraft = mean(measured), sharedUs = mean(shared), minecraft = mean(outside), skies = mean(engine);
        int wallUs = Math.max(mean(wall), minecraft + skies + voidcraft);
        var systemRows = new ArrayList<TickOverview.Work>();
        systems.collect(systemRows, WORKS);
        var phaseRows = new ArrayList<TickOverview.Work>();
        phases.collect(phaseRows, 11);
        var tracked = new ArrayList<Map.Entry<ShipHandle, Counter>>();
        for (var entry : ships.entrySet()) {
            if (entry.getValue().calls[TOTAL] != 0) {
                tracked.add(entry);
            }
        }
        tracked.sort(Comparator.comparingLong((Map.Entry<ShipHandle, Counter> e) -> e.getValue().sum[TOTAL])
                .reversed().thenComparingInt(e -> e.getValue().id));
        int listed = Math.min(TickOverview.SHIPS, tracked.size());
        long rest = spill;
        for (int i = listed; i < tracked.size(); i++) {
            rest += tracked.get(i).getValue().sum[TOTAL];
        }
        var label = new ShipNames(names);
        for (int i = 0; i < listed; i++) {
            label.add(tracked.get(i).getKey(), tracked.get(i).getValue().id);
        }
        Optional<TickOverview.Focus> selected = Optional.empty();
        if (focus == FocusKind.SHIP) {
            for (var entry : tracked) {
                if (entry.getValue().id == focusId) {
                    label.add(entry.getKey(), focusId);
                    var rows = new ArrayList<TickOverview.Work>();
                    entry.getValue().collect(rows, WORKS);
                    selected = Optional.of(new TickOverview.Focus(FocusKind.SHIP, focusId, label.of(focusId),
                            mean(entry.getValue().sum[TOTAL]), TickHistory.micros(entry.getValue().peak[TOTAL]), 0,
                            sorted(rows), List.of()));
                }
            }
        } else if (focus == FocusKind.SYSTEM && focusId >= 0 && focusId < WORKS) {
            var users = new ArrayList<Map.Entry<ShipHandle, Counter>>();
            long attributed = overflow.sum[focusId];
            for (var entry : tracked) {
                attributed += entry.getValue().sum[focusId];
                if (entry.getValue().calls[focusId] != 0 || entry.getValue().sum[focusId] != 0) {
                    users.add(entry);
                }
            }
            users.sort(Comparator.comparingLong((Map.Entry<ShipHandle, Counter> e) -> e.getValue().sum[focusId])
                    .reversed().thenComparingInt(e -> e.getValue().id));
            var top = users.subList(0, Math.min(TickOverview.SHIPS, users.size()));
            top.forEach(e -> label.add(e.getKey(), e.getValue().id));
            var rows = new ArrayList<TickOverview.Ship>();
            for (var entry : top) {
                var c = entry.getValue();
                rows.add(new TickOverview.Ship(c.id, label.of(c.id), mean(c.sum[focusId]),
                        TickHistory.micros(c.peak[focusId]), List.of()));
            }
            selected = Optional.of(new TickOverview.Focus(FocusKind.SYSTEM, focusId, "", mean(systems.sum[focusId]),
                    TickHistory.micros(systems.peak[focusId]), mean(Math.max(0, systems.sum[focusId] - attributed)),
                    List.of(), rows));
        }
        var shipRows = new ArrayList<TickOverview.Ship>(listed);
        for (int i = 0; i < listed; i++) {
            var c = tracked.get(i).getValue();
            shipRows.add(new TickOverview.Ship(c.id, label.of(c.id), mean(c.sum[TOTAL]),
                    TickHistory.micros(c.peak[TOTAL]), c.top()));
        }
        int more = tracked.size() - listed;
        var recent = new ArrayList<TickOverview.Tick>(Math.min(ticks, TickOverview.RECENT));
        for (int i = Math.max(0, ticks - TickOverview.RECENT); i < ticks; i++) {
            int slot = i % TickOverview.RECENT;
            recent.add(new TickOverview.Tick(recentWall[slot], recentOutside[slot], recentEngine[slot],
                    recentMeasured[slot]));
        }
        return new TickOverview(ticks, ticks - skipped, wallUs, cpu < 0 ? -1 : mean(cpu), mean(gc), minecraft, skies,
                voidcraft, wallUs - minecraft - skies - voidcraft, voidcraft - sharedUs, sharedUs, sorted(systemRows),
                shipRows, more, more == 0 ? 0 : mean(rest), sorted(phaseRows), recent, selected);
    }

    private static List<TickOverview.Work> sorted(ArrayList<TickOverview.Work> rows) {
        rows.removeIf(row -> row.calls() == 0 && row.meanUs() == 0 && row.peakUs() == 0);
        rows.sort(Comparator.comparingInt(TickOverview.Work::meanUs).reversed()
                .thenComparing(Comparator.comparingInt(TickOverview.Work::peakUs).reversed())
                .thenComparingInt(TickOverview.Work::id));
        return rows;
    }

    private final class Counter {
        private final int id;
        private final long[] sum = new long[WORKS + 1], peak = new long[WORKS + 1], current = new long[WORKS + 1];
        private final int[] seen = new int[WORKS + 1], active = new int[WORKS + 1], calls = new int[WORKS + 1];
        private final int[] mask = new int[WORKS + 1];

        Counter(int id) {
            this.id = id;
            clear();
        }

        void call(int key, int phase) {
            calls[key]++;
            mask[key] |= 1 << phase;
        }

        void add(int key, long nanos, int tick) {
            if (seen[key] != tick) {
                seen[key] = tick;
                active[key]++;
                current[key] = 0;
            }
            sum[key] += nanos;
            current[key] += nanos;
            peak[key] = Math.max(peak[key], current[key]);
        }

        void clear() {
            Arrays.fill(sum, 0);
            Arrays.fill(peak, 0);
            Arrays.fill(seen, -1);
            Arrays.fill(active, 0);
            Arrays.fill(calls, 0);
            Arrays.fill(mask, 0);
        }

        TickOverview.Work row(int key) {
            return new TickOverview.Work(key, mean(sum[key]), TickHistory.micros(peak[key]), calls[key],
                    active[key]);
        }

        void collect(ArrayList<TickOverview.Work> rows, int limit) {
            for (int i = 0; i < limit; i++) {
                if (calls[i] != 0 || sum[i] != 0) {
                    rows.add(row(i));
                }
            }
        }

        /** This ship's costliest systems, at most {@link TickOverview#TOP}. */
        List<TickOverview.Share> top() {
            int[] best = new int[TickOverview.TOP];
            int found = 0;
            for (int i = 0; i < WORKS; i++) {
                if (sum[i] == 0) {
                    continue;
                }
                int at = Math.min(found, TickOverview.TOP - 1);
                if (found == TickOverview.TOP && sum[i] <= sum[best[at]]) {
                    continue;
                }
                while (at > 0 && sum[best[at - 1]] < sum[i]) {
                    best[at] = best[at - 1];
                    at--;
                }
                best[at] = i;
                found = Math.min(TickOverview.TOP, found + 1);
            }
            var shares = new ArrayList<TickOverview.Share>(found);
            for (int i = 0; i < found; i++) {
                shares.add(new TickOverview.Share(best[i], mean(sum[best[i]])));
            }
            return shares;
        }
    }
}
