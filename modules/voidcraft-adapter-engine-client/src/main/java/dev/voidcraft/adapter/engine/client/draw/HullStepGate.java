package dev.voidcraft.adapter.engine.client.draw;

import dev.voidcraft.model.hull.ShipId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** One client-thread publication barrier per contact group. Time is monotonic nanoseconds. */
public final class HullStepGate {
    public record Section(ShipId ship, int number) {
    }

    /** Each ticket covers all render layers of one section. Old completions cannot satisfy a newer request. */
    public record Ticket(Section section, long step) {
    }

    /** Apply these changes at one frame boundary before displaying poses and effects at this step. */
    public record Frame(long step, Set<Ticket> install, Set<Section> hide, boolean missed) {
        public Frame {
            install = Set.copyOf(install);
            hide = Set.copyOf(hide);
        }
    }

    private static final long WAIT = 100_000_000L;
    private final Map<Section, Ticket> jobs = new HashMap<>();
    private final Set<Section> required = new HashSet<>();
    private final Set<Ticket> finished = new HashSet<>();
    private final Set<Section> removed = new HashSet<>();
    private long drawn = -1;
    private long pending = -1;
    private long since;
    private long misses;

    /** Submit a complete group when its step is due. Queue later steps at the playback clock. */
    public List<Ticket> begin(long step, List<HullMeshPlan> plans, long now) {
        if (pending >= 0) {
            throw new IllegalStateException("still waiting for the previous hull step");
        }
        if (step <= drawn) {
            throw new IllegalArgumentException("hull steps must advance");
        }
        var seen = new HashSet<ShipId>();
        for (var plan : plans) {
            if (!seen.add(plan.ship()) || !java.util.Collections.disjoint(plan.remove(), plan.rebuild())) {
                throw new IllegalArgumentException("conflicting mesh changes for one ship");
            }
        }
        pending = step;
        since = now;
        List<Ticket> result = new ArrayList<>();
        for (var plan : plans) {
            for (int number : plan.remove()) {
                var key = new Section(plan.ship(), number);
                cancel(key);
                removed.add(key);
            }
            for (int number : plan.rebuild()) {
                var key = new Section(plan.ship(), number);
                cancel(key);
                var job = new Ticket(key, step);
                jobs.put(key, job);
                required.add(key);
                result.add(job);
            }
        }
        return List.copyOf(result);
    }

    private void cancel(Section key) {
        Ticket previous = jobs.remove(key);
        if (previous != null) {
            finished.remove(previous);
        }
    }

    /** Return the original ticket on the client thread. Discard results refused here. */
    public boolean ready(Ticket ticket) {
        if (jobs.get(ticket.section()) != ticket || !finished.add(ticket)) {
            return false;
        }
        required.remove(ticket.section());
        return true;
    }

    /** Hide stale geometry on a timeout. A late completion can fill its hole until another edit supersedes it. */
    public Optional<Frame> frame(long now) {
        if (pending < 0 && finished.isEmpty() || !required.isEmpty() && now - since < WAIT) {
            return Optional.empty();
        }
        boolean missed = !required.isEmpty();
        if (missed) {
            misses++;
            removed.addAll(required);
            required.clear();
        }
        if (pending >= 0) {
            drawn = pending;
            pending = -1;
        }
        var result = new Frame(drawn, finished, removed, missed);
        finished.forEach(job -> jobs.remove(job.section()));
        finished.clear();
        removed.clear();
        return Optional.of(result);
    }

    public long drawnStep() {
        return drawn;
    }

    public long misses() {
        return misses;
    }
}
