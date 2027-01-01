package dev.voidcraft.engine.live;

import dev.voidcraft.engine.StepResult.Origin;
import dev.voidcraft.engine.TickResult;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.live.DamageBatch.Edit;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

/** World writes waiting for the server thread. A seal identifies the frozen copy that the solver read. */
public final class DamageWrites {

    public interface Blocks {
        boolean unchanged(long seal, Edit edit);

        boolean allowed(Edit edit);

        void write(Edit edit);
    }

    public record Result(int written, int waiting, List<Edit> stale, List<Edit> refused) {
        public Result {
            stale = List.copyOf(stale);
            refused = List.copyOf(refused);
        }
    }

    private record Address(long hull, BlockCell cell) {
    }

    private record Pending(Origin origin, Edit edit) {
    }

    private final Thread owner = Thread.currentThread();
    private final int limit;
    private final TreeMap<BodyId, LinkedHashMap<Address, Pending>> groups = new TreeMap<>();
    private final Map<Address, BodyId> index = new HashMap<>();
    private BodyId last;
    private long newest = -1;
    private boolean writing;

    public DamageWrites(int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("the region needs a positive write allowance");
        }
        this.limit = limit;
    }

    /** Replace a waiting dent if the same cell changed again before its turn. */
    public void enqueue(long seal, TickResult tick) {
        checkOwner();
        if (seal <= newest) {
            throw new IllegalArgumentException("write batches must arrive in increasing seal order");
        }
        var batch = DamageBatch.from(tick);
        Map<Change, Origin> origins = new IdentityHashMap<>();
        Map<Long, Map<BodyId, BodyId>> atStep = new HashMap<>();
        for (var step : tick.steps()) {
            step.origins().forEach((index, origin) -> {
                if (origin.seal() > seal) {
                    throw new IllegalArgumentException("a change belongs to a future seal");
                }
                origins.put(step.changes().get(index), origin);
            });
            Map<BodyId, BodyId> byBody = new HashMap<>();
            for (var group : step.groups()) {
                for (BodyId body : group.bodies()) {
                    byBody.put(body, group.bodies().get(0));
                }
            }
            atStep.put(step.step(), byBody);
        }
        for (var address : batch.cancelled()) {
            Address key = new Address(address.body().value(), address.cell());
            BodyId group = index.remove(key);
            if (group != null) {
                remove(group, key);
            }
        }
        for (Edit edit : batch.edits()) {
            var cause = edit.change();
            var group = atStep.getOrDefault(cause.step(), Map.of()).getOrDefault(cause.body(), cause.body());
            put(group, origins.getOrDefault(cause, new Origin(seal, edit.body())), edit);
        }
        newest = seal;
    }

    private void put(BodyId group, Origin origin, Edit edit) {
        Address key = new Address(edit.ground() ? 0L : edit.body().value(), edit.cell());
        BodyId previous = index.put(key, group);
        if (previous != null && !previous.equals(group)) {
            remove(previous, key);
        }
        groups.computeIfAbsent(group, unused -> new LinkedHashMap<>()).put(key, new Pending(origin, edit));
    }

    public record Waiting(BodyId group, Origin origin, Edit edit) {
    }

    public record Snapshot(int limit, long newest, Optional<BodyId> last, List<Waiting> waiting) {
        public Snapshot {
            waiting = List.copyOf(waiting);
        }

        public DamageWrites restore() {
            var queue = new DamageWrites(limit);
            queue.newest = newest;
            queue.last = last.orElse(null);
            for (var item : waiting) {
                if (item.origin().seal() > newest) {
                    throw new IllegalArgumentException("bad waiting seal");
                }
                queue.put(item.group(), item.origin(), item.edit());
            }
            if (queue.index.size() != waiting.size()) {
                throw new IllegalArgumentException("duplicate waiting cell");
            }
            return queue;
        }
    }

    public Snapshot snapshot() {
        checkOwner();
        var waiting = new ArrayList<Waiting>(index.size());
        groups.forEach((group, items) -> items.values().forEach(item ->
                waiting.add(new Waiting(group, item.origin(), item.edit()))));
        return new Snapshot(limit, newest, Optional.ofNullable(last), waiting);
    }

    /** Round-robin admission across ticks. Apply the admitted cells in the same order as an unlimited batch. */
    public Result apply(Blocks blocks) {
        checkOwner();
        Objects.requireNonNull(blocks, "blocks");
        writing = true;
        var chosen = new ArrayList<Pending>();
        while (!groups.isEmpty() && chosen.size() < limit) {
            BodyId next = last == null ? null : groups.higherKey(last);
            last = next == null ? groups.firstKey() : next;
            Address key = groups.get(last).keySet().iterator().next();
            chosen.add(remove(last, key));
            index.remove(key);
        }
        chosen.sort((a, b) -> DamageBatch.ORDER.compare(a.edit(), b.edit()));
        List<Edit> stale = new ArrayList<>();
        List<Edit> refused = new ArrayList<>();
        int written = 0;
        for (Pending pending : chosen) {
            Edit edit = pending.edit();
            Origin origin = pending.origin();
            Edit atSeal = edit.ground() || origin.body().equals(edit.body()) ? edit
                    : new Edit(origin.body(), edit.cell(), edit.change());
            if (!blocks.unchanged(origin.seal(), atSeal)) {
                stale.add(edit);
            } else if (!blocks.allowed(edit)) {
                refused.add(edit);
            } else {
                blocks.write(edit);
                written++;
            }
        }
        // An exception may mean a partial write. Never proceed to the next batch in that state.
        writing = false;
        return new Result(written, index.size(), stale, refused);
    }

    private Pending remove(BodyId group, Address key) {
        var waiting = groups.get(group);
        Pending removed = waiting.remove(key);
        if (waiting.isEmpty()) {
            groups.remove(group);
        }
        return removed;
    }

    private void checkOwner() {
        if (owner != Thread.currentThread() || writing) {
            throw new IllegalStateException("damage writes must run once on the region owner");
        }
    }
}
