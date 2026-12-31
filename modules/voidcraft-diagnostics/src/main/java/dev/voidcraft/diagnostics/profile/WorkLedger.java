package dev.voidcraft.diagnostics.profile;

import dev.voidcraft.contract.profile.ProfilePage;
import dev.voidcraft.contract.profile.WorkDetail;
import dev.voidcraft.contract.profile.WorkDetail.Row;
import dev.voidcraft.model.profile.ShipProbe;
import dev.voidcraft.model.profile.TickWork;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/** Exclusive elapsed time on the server thread. The simulation never reads the measurements. */
public final class WorkLedger implements ShipProbe {
    private static final int WORKS = TickWork.values().length;
    private static final int TOTAL = WORKS;
    private static final int OUTSIDE = -1;
    private static final int UNKNOWN = -2;
    private static final int CAPACITY = 256;
    private final LongSupplier clock;
    private final Counter systems = new Counter(0);
    private final Counter phases = new Counter(0);
    private final Map<ShipHandle, Counter> ships = new HashMap<>();
    private final Map<ShipHandle, Counter> previous = new HashMap<>();
    private final Counter overflow = new Counter(0);
    private final Counter[] parents = new Counter[8];
    private final int[] works = new int[8];
    private int depth, ticks, alias, skipped;
    private long accountedAtStart;
    private long wall, cpu, gc, shared, outside, last, measured;
    private Counter owner;
    private int phase, work;
    private boolean enabled;

    public WorkLedger(LongSupplier clock) {
        this.clock = clock;
    }

    @Override
    public boolean enabled() {
        return enabled;
    }

    public void begin(boolean detailed) {
        enabled = detailed;
        if (enabled) {
            accountedAtStart = measured + outside;
            last = clock.getAsLong();
            depth = phase = 0;
            work = UNKNOWN;
            owner = null;
        }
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
        long now = clock.getAsLong();
        long elapsed = Math.max(0, now - last);
        last = now;
        if (work == OUTSIDE) {
            outside += elapsed;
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
        if (wallNanos < measured + outside - accountedAtStart || depth != 0) {
            // Drop the inconsistent interval. The client ages its previous detail sample.
            reset();
            return;
        }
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
        ticks = skipped = 0;
        wall = shared = outside = cpu = gc = measured = 0;
        systems.clear();
        phases.clear();
        overflow.clear();
        previous.clear();
        ships.values().forEach(Counter::clear);
        previous.putAll(ships);
        ships.clear();
    }

    public void reset() {
        enabled = false;
        ships.clear();
        Arrays.fill(parents, null);
        roll();
    }

    private int mean(long nanos) {
        return TickHistory.micros(nanos / Math.max(1, ticks));
    }

    public WorkDetail page(ProfilePage view, int selector, int requested) {
        var rows = new ArrayList<Row>();
        int count = 0;
        long selection = 0;
        for (Counter ship : ships.values()) {
            if (ship.calls[TOTAL] == 0) {
                continue;
            }
            count++;
            if (view == ProfilePage.SHIPS) {
                rows.add(ship.row(TOTAL, ship.id));
            } else if (view == ProfilePage.SYSTEM && selector >= 0 && selector < WORKS) {
                rows.add(ship.row(selector, ship.id));
            } else if (view == ProfilePage.SHIP && ship.id == selector) {
                selection = ship.sum[TOTAL];
                ship.collect(rows, WORKS);
            }
        }
        if (view == ProfilePage.SYSTEMS) {
            systems.collect(rows, WORKS);
        } else if (view == ProfilePage.PHASES) {
            phases.collect(rows, 11);
        }
        rows.sort(Comparator.comparingInt(Row::meanUs).reversed()
                .thenComparing(Comparator.comparingInt(Row::peakUs).reversed()).thenComparingInt(Row::id));
        int pages = Math.max(1, (rows.size() + WorkDetail.LIMIT - 1) / WorkDetail.LIMIT);
        int page = Math.min(Math.max(0, requested), pages - 1);
        int start = page * WorkDetail.LIMIT;
        long spill = overflow.sum[TOTAL];
        selection = switch (view) {
            case SYSTEM -> selector >= 0 && selector < WORKS ? systems.sum[selector] : 0;
            case SHIPS -> measured - shared;
            case SHIP -> selection;
            default -> measured;
        };
        return new WorkDetail(view, selector, page, pages, ticks, count, mean(wall), cpu < 0 ? -1 : mean(cpu),
                mean(gc), mean(measured - shared - spill), mean(shared), mean(outside),
                mean(wall - outside - measured), mean(spill), mean(selection), ticks - skipped,
                rows.subList(start, Math.min(start + 12, rows.size())));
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

        Row row(int key, int label) {
            return new Row(label, mean(sum[key]), TickHistory.micros(peak[key]), active[key], calls[key], mask[key]);
        }

        void collect(ArrayList<Row> rows, int limit) {
            for (int i = 0; i < limit; i++) {
                rows.add(row(i, i));
            }
        }
    }
}
