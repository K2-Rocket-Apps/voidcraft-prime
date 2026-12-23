package dev.voidcraft.engine.lab;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * What happened in each step, told by the names of the bodies. Two runs of one crash are the same when their stories
 * are, to the last bit.
 *
 * @param steps  one line for each step of the region
 * @param bodies for each body one line for each step she finished herself, so that a crash can be compared with the
 *               same crash in a region where other crashes run faster or slower
 */
public record Story(List<String> steps, SortedMap<String, List<String>> bodies) {

    public Story {
        steps = List.copyOf(steps);
        SortedMap<String, List<String>> own = new TreeMap<>();
        for (Map.Entry<String, List<String>> entry : bodies.entrySet()) {
            own.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        bodies = Collections.unmodifiableSortedMap(own);
    }

    /** The first thing that differs from another story, as a fault, or empty when they are the same. */
    public Optional<Fault> differsFrom(Story other) {
        return differs("step", steps, other.steps);
    }

    /** The same for one body alone. */
    public Optional<Fault> differsFrom(Story other, String body) {
        if (!bodies.containsKey(body) || !other.bodies.containsKey(body)) {
            throw new IllegalArgumentException("one of the stories has nobody called " + body);
        }
        return differs(body, bodies.get(body), other.bodies.get(body));
    }

    private static Optional<Fault> differs(String what, List<String> mine, List<String> theirs) {
        int both = Math.min(mine.size(), theirs.size());
        for (int step = 0; step < both; step++) {
            if (!mine.get(step).equals(theirs.get(step))) {
                return Optional.of(new Fault(Fault.Kind.ORDER, step + 1L, what + ": one says " + mine.get(step)
                        + " and the other " + theirs.get(step)));
            }
        }
        return mine.size() == theirs.size() ? Optional.empty() : Optional.of(new Fault(Fault.Kind.ORDER, both + 1L,
                what + ": one ran " + mine.size() + " steps and the other " + theirs.size()));
    }
}
