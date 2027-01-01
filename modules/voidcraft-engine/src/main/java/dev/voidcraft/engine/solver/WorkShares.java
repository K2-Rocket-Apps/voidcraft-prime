package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.TickResult.GroupTick;
import dev.voidcraft.engine.body.BodyId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * How much each crash may still do in this tick. Work is counted, and no clock is ever read, so the same crash is
 * slowed by the same amount on every machine.
 *
 * <p>There are two limits. Solver work is contacts and changed cells: each crash has its own share of it in every tick.
 * World blocks to be written are one amount for the whole region: the crashes are served in the order of their numbers,
 * each with an equal share, and what one leaves goes to the next. A crash may begin a step while something of its share
 * of work is left and every world block of its last step is written. A step that has begun always finishes, and what it
 * used too much comes off its next ticks. A crash that may not begin one waits, and nothing of it is skipped.
 *
 * <p>A crash is all bodies that touch, with the pieces that broke off them. They stay together until nothing has
 * changed for two seconds, and wait together, so that it makes no difference to a crash how much it is slowed.
 */
final class WorkShares {

    /** Steps without any change after which bodies that do not touch belong to one crash no longer. */
    static final int OVER = 2 * RegionConfig.STEPS_PER_SECOND;
    /** World blocks are shared in parts of a block, so that everybody gets something in every tick. */
    private static final long PARTS = 1000;

    /** What is remembered of one body. */
    static final class Account {

        /** Solver work its crash did beyond its share. */
        long owed;
        /** Parts of world blocks that are still to be written. */
        long toWrite;
        /** World blocks its last step changed. */
        int changed;
        /** Steps since anything of its crash changed. */
        int calm;
        /** Ticks passed over for a whole unit. Priority only, never credit against a future budget. */
        long missedWork;
        long missedWrites;
    }

    private final RegionConfig config;
    private final ContactBook book;
    private final SortedMap<Long, Account> accounts = new TreeMap<>();
    /** Pairs of bodies that belong to one crash. */
    private final Set<ContactBook.Two> together = new HashSet<>();
    /** What bodies that are gone still have to write. */
    private long leftBehind;

    // For the length of one tick
    private long blocksLeft;
    private Share share = Share.all(0);
    private Set<Long> skippedWriters = Set.of();
    private final SortedMap<BodyId, GroupTick> used = new TreeMap<>();

    /**
     * One tick's allocation. Normally every group gets the same amount. When whole units run short,
     * only the named bodies get one. An immutable allocation can be restored after a rejected step,
     * including when the step had already assigned a share to a newly separated wreck.
     */
    private record Share(long units, Set<Long> recipients) {
        static Share all(long units) {
            return new Share(units, Set.of());
        }

        boolean everyone() {
            return recipients.isEmpty();
        }

        boolean covers(long body) {
            return everyone() || recipients.contains(body);
        }

        Share including(List<BodyId> bodies) {
            if (everyone() || bodies.stream().allMatch(id -> covers(id.value()))) {
                return this;
            }
            var extended = new HashSet<>(recipients);
            bodies.forEach(id -> extended.add(id.value()));
            return new Share(units, Set.copyOf(extended));
        }
    }

    /** All bodies of one crash, or one body that flies alone, in one step. */
    static final class Crash {

        final List<BodyId> bodies = new ArrayList<>();
        /** How many of them touch nothing and still move. */
        int flying;
        long completed = Long.MAX_VALUE;
        boolean solved;
        boolean held;

        BodyId first() {
            return bodies.stream().min(Comparator.naturalOrder()).orElseThrow();
        }
    }

    WorkShares(RegionConfig config, ContactBook book) {
        this.config = config;
        this.book = book;
    }

    long leftBehind() {
        return leftBehind;
    }

    void restoreLeftBehind(long work) {
        leftBehind = work;
    }

    /** What a step may change before it is known whether it succeeds. */
    record Books(Map<Long, Long> toWrite, long leftBehind, long blocksLeft, Share share,
            Set<Long> skippedWriters, Map<BodyId, GroupTick> used) {
    }

    Books books() {
        Map<Long, Long> toWrite = new TreeMap<>();
        accounts.forEach((body, account) -> toWrite.put(body, account.toWrite));
        return new Books(toWrite, leftBehind, blocksLeft, share, skippedWriters, new TreeMap<>(used));
    }

    /** Goes back to what the books said before a step that failed. */
    void back(Books before) {
        accounts.keySet().retainAll(before.toWrite.keySet());
        accounts.forEach((body, account) -> account.toWrite = before.toWrite.get(body));
        leftBehind = before.leftBehind;
        blocksLeft = before.blocksLeft;
        share = before.share;
        skippedWriters = before.skippedWriters;
        used.clear();
        used.putAll(before.used);
    }

    Set<ContactBook.Two> together() {
        return together;
    }

    /** What is remembered of a body, or null. */
    Account known(long body) {
        return accounts.get(body);
    }

    void put(long body, Account account) {
        accounts.put(body, account);
    }

    /** The live world has finished the admitted edits. Only private slices still have blocks to publish. */
    void written(Set<BodyId> unfinished) {
        accounts.forEach((number, account) -> {
            if (!unfinished.contains(new BodyId(number))) {
                account.toWrite = 0;
            }
        });
        if (unfinished.isEmpty()) {
            leftBehind = 0;
        }
    }

    void open() {
        blocksLeft = config.worldBlocksPerTick() * PARTS;
        share = Share.all(config.workPerGroupTick());
        skippedWriters = Set.of();
        used.clear();
    }

    /** Ends a tick and tells what each crash used in it. */
    List<GroupTick> close() {
        accounts.forEach((body, account) -> {
            // Count missed turns just once per tick, even across retries and multiple steps.
            boolean served = share.covers(body);
            account.missedWork = !served && used.containsKey(new BodyId(body)) ? account.missedWork + 1 : 0;
            account.missedWrites = skippedWriters.contains(body) ? account.missedWrites + 1 : 0;
            if (served) {
                account.owed = Math.max(0, account.owed - share.units());
            }
        });
        accounts.entrySet().removeIf(entry -> over(entry.getValue())
                && together.stream().noneMatch(two -> two.has(entry.getKey())));
        return List.copyOf(used.values());
    }

    /** Settles who has to wait in this step. */
    void choose(Collection<Crash> crashes) {
        List<Crash> working = new ArrayList<>();
        long flying = 0;
        for (Crash crash : crashes) {
            if (crash.solved || owed(crash) > 0 || toWrite(crash) > 0) {
                working.add(crash);
            } else {
                flying += crash.flying;
            }
        }
        working.sort(Comparator.comparing(Crash::first));
        // Blocks left by removed hulls still get written in ticks with no active crash.
        write(working);
        if (working.isEmpty()) {
            return;
        }
        long available = Math.max(1, config.workPerTick() - flying * config.stepsPerTick());
        if (share.everyone() && available < working.size()) {
            // A ship waiting for terrain can stay at zero completed steps indefinitely.
            // Give the longest wait priority, then the least progress, then the lowest body id.
            var served = new HashSet<Long>();
            working.stream().sorted(Comparator.comparingLong(this::missedWork).reversed()
                    .thenComparingLong(crash -> crash.completed)).limit(available)
                    .forEach(crash -> crash.bodies.forEach(body -> served.add(body.value())));
            share = new Share(1, Set.copyOf(served));
        } else if (share.everyone()) {
            share = Share.all(Math.min(config.workPerGroupTick(), available / working.size()));
        }
        for (Crash crash : working) {
            boolean waiting = !share.everyone() && crash.bodies.stream().noneMatch(id -> share.covers(id.value()));
            crash.held = waiting || owed(crash) >= share.units() || toWrite(crash) > 0;
            if (crash.held) {
                int changed = crash.bodies.stream().mapToInt(id -> account(id).changed).sum();
                used.merge(crash.first(), new GroupTick(crash.first(), 0, 0, changed, 0.0), (now, more) -> now);
            }
        }
    }

    /** Hands out what is left of the world blocks of this tick. */
    private void write(List<Crash> working) {
        long gone = Math.min(leftBehind, blocksLeft);
        leftBehind -= gone;
        blocksLeft -= gone;
        if (blocksLeft == 0) {
            return;
        }
        List<Crash> waiting = working.stream().filter(crash -> toWrite(crash) > 0).toList();
        if (waiting.size() > blocksLeft) {
            // Even a thousandth cannot be split. Keep equal waits in the original body order.
            waiting = waiting.stream().sorted(Comparator.comparingLong(this::missedWrites).reversed()).toList();
            var skipped = new HashSet<Long>();
            for (var crash : waiting.subList((int) blocksLeft, waiting.size())) {
                crash.bodies.forEach(id -> skipped.add(id.value()));
            }
            skippedWriters = Set.copyOf(skipped);
            waiting = waiting.subList(0, (int) blocksLeft);
        }
        for (int at = 0; at < waiting.size(); at++) {
            long part = blocksLeft / (waiting.size() - at);
            for (BodyId id : waiting.get(at).bodies) {
                Account account = accounts.get(id.value());
                if (account != null) {
                    long now = Math.min(part, account.toWrite);
                    account.toWrite -= now;
                    part -= now;
                    blocksLeft -= now;
                }
            }
        }
    }

    private long missedWork(Crash crash) {
        return crash.bodies.stream().mapToLong(id -> accounts.containsKey(id.value())
                ? accounts.get(id.value()).missedWork : 0).max().orElse(0);
    }

    private long missedWrites(Crash crash) {
        return crash.bodies.stream().mapToLong(id -> accounts.containsKey(id.value())
                ? accounts.get(id.value()).missedWrites : 0).max().orElse(0);
    }

    private long owed(Crash crash) {
        return crash.bodies.stream().mapToLong(id -> accounts.containsKey(id.value())
                ? accounts.get(id.value()).owed : 0).max().orElse(0);
    }

    private long toWrite(Crash crash) {
        return crash.bodies.stream().mapToLong(id -> accounts.containsKey(id.value())
                ? accounts.get(id.value()).toWrite : 0).sum();
    }

    private Account account(BodyId id) {
        return accounts.computeIfAbsent(id.value(), missing -> new Account());
    }

    /**
     * Counts what a crash did in one step.
     *
     * @param before  the bodies it had
     * @param after   the bodies it has now, pieces included
     * @param changed whether anything of it was worn, dented or broken
     * @param blocks  the world blocks it changed
     * @param limited whether the step belongs to a tick, so that its work counts
     */
    void did(Crash before, List<BodyId> after, long work, boolean changed, int blocks, double seconds,
            boolean limited) {
        // A lone survivor still has to finish the quiet period after the last other body disappears.
        if (!before.solved && before.bodies.size() == 1 && !accounts.containsKey(before.first().value())) {
            return;
        }
        long owed = owed(before) + (limited ? work : 0);
        int calm = changed ? 0 : 1 + before.bodies.stream().mapToInt(id -> {
            Account previous = accounts.get(id.value());
            return previous == null ? 0 : previous.calm;
        }).min().orElse(0);
        after.stream().sorted().forEach(id -> {
            Account account = account(id);
            account.owed = owed;
            account.calm = calm;
            account.changed = 0;
        });
        if (limited && !after.isEmpty()) {
            if (before.solved) {
                share = share.including(after);
            }
            Account first = account(after.stream().min(Comparator.naturalOrder()).orElseThrow());
            first.toWrite += blocks * PARTS;
            first.changed = blocks;
        } else if (limited) {
            leftBehind += blocks * PARTS;
        }
        if (limited && before.solved) {
            used.merge(before.first(), new GroupTick(before.first(), 1, work, blocks, seconds), (now, more) ->
                    new GroupTick(now.group(), now.steps() + 1, now.solverWork() + work, blocks,
                            now.seconds() + seconds));
        }
        if (calm > OVER) {
            together.removeIf(two -> !book.has(two) && after.contains(new BodyId(two.first()))
                    && after.contains(new BodyId(two.second())));
        }
    }

    /** Two bodies belong to one crash from now on. */
    void join(BodyId one, BodyId other) {
        together.add(new ContactBook.Two(Math.min(one.value(), other.value()), Math.max(one.value(), other.value())));
    }

    /** Whether the crash of these bodies is over, nothing is owed for them, and nobody else belongs to it. */
    boolean over(Set<Long> bodies) {
        return bodies.stream().allMatch(body -> !accounts.containsKey(body) || over(accounts.get(body)))
                && together.stream().allMatch(two -> bodies.contains(two.first()) == bodies.contains(two.second()));
    }

    private static boolean over(Account account) {
        return account.owed == 0 && account.toWrite == 0 && account.missedWork == 0 && account.calm > OVER;
    }

    /** Forgets a body that is gone. What belonged to one crash through it still does. */
    void forget(long body) {
        List<Long> others = together.stream().filter(two -> two.has(body))
                .map(two -> two.first() == body ? two.second() : two.first()).sorted().toList();
        together.removeIf(two -> two.has(body));
        for (int at = 1; at < others.size(); at++) {
            join(new BodyId(others.get(0)), new BodyId(others.get(at)));
        }
        Account account = accounts.remove(body);
        leftBehind += account == null ? 0 : account.toWrite;
    }
}
