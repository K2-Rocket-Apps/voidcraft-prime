package dev.voidcraft.bootstrap.scenario;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;

/**
 * Everything a run took from the world, with how to give each thing back.
 *
 * <p>Recorded at the moment it is taken — a force-load, a pad, a ship, a camera, a seat, a claim —
 * and released in reverse order, so the last thing built is the first thing removed. Release runs
 * every undo even when one fails, and reports each failure rather than stopping at the first: a
 * stop that gave up halfway would leave exactly the leaked force-loads and orphaned seats it exists
 * to prevent.
 */
public final class ScenarioResources {

    /** One thing held, and how to give it back. */
    private record Held(String what, Runnable release) {
    }

    private final Deque<Held> held = new ArrayDeque<>();

    /**
     * Records something taken.
     *
     * @param what a short description, reported if releasing it fails
     * @param release how to give it back; must be safe to run once
     */
    public void hold(String what, Runnable release) {
        held.push(new Held(Objects.requireNonNull(what, "what"), Objects.requireNonNull(release, "release")));
    }

    /**
     * Gives back everything, newest first.
     *
     * @return one line per release that threw, empty when all succeeded
     */
    public List<String> releaseAll() {
        List<String> failures = new ArrayList<>();
        while (!held.isEmpty()) {
            Held next = held.pop();
            try {
                next.release().run();
            } catch (RuntimeException failed) {
                failures.add(next.what() + ": " + failed.getMessage());
            }
        }
        return failures;
    }

    /** @return how many things are held */
    public int size() {
        return held.size();
    }

    /** @return what is held, newest first */
    public List<String> descriptions() {
        return held.stream().map(Held::what).toList();
    }
}
