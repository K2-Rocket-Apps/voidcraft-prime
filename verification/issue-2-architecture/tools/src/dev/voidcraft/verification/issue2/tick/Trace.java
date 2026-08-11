package dev.voidcraft.verification.issue2.tick;

import java.util.ArrayList;
import java.util.List;

/** Ordered record of what happened in which tick and phase. */
public final class Trace {

    public record Entry(long tick, Phase phase, String kind, String detail) {

        String render() {
            return "t" + tick + " " + (phase == null ? "-" : phase.name()) + " " + kind + " " + detail;
        }
    }

    private final List<Entry> entries = new ArrayList<>();

    void add(long tick, Phase phase, String kind, String detail) {
        entries.add(new Entry(tick, phase, kind, detail));
    }

    public List<Entry> entries() {
        return List.copyOf(entries);
    }

    public List<String> render() {
        List<String> lines = new ArrayList<>(entries.size());
        for (Entry entry : entries) {
            lines.add(entry.render());
        }
        return lines;
    }

    /** True when {@code first} is recorded before {@code second} anywhere in the trace. */
    public boolean orderedBefore(String first, String second) {
        int firstIndex = indexOf(first);
        int secondIndex = indexOf(second);
        return firstIndex >= 0 && secondIndex >= 0 && firstIndex < secondIndex;
    }

    public int indexOf(String kindOrDetailFragment) {
        for (int index = 0; index < entries.size(); index++) {
            Entry entry = entries.get(index);
            if (entry.kind().contains(kindOrDetailFragment) || entry.detail().contains(kindOrDetailFragment)) {
                return index;
            }
        }
        return -1;
    }

    public Entry find(String kindOrDetailFragment) {
        int index = indexOf(kindOrDetailFragment);
        return index < 0 ? null : entries.get(index);
    }

    /** Index of the first entry recorded during {@code tick} matching the fragment, or -1. */
    public int indexOfInTick(long tick, String kindOrDetailFragment) {
        for (int index = 0; index < entries.size(); index++) {
            Entry entry = entries.get(index);
            if (entry.tick() == tick && matches(entry, kindOrDetailFragment)) {
                return index;
            }
        }
        return -1;
    }

    public long countInTick(long tick, String kindOrDetailFragment) {
        return entries.stream()
                .filter(entry -> entry.tick() == tick && matches(entry, kindOrDetailFragment))
                .count();
    }

    public Phase phaseOf(long tick, String kindOrDetailFragment) {
        int index = indexOfInTick(tick, kindOrDetailFragment);
        return index < 0 ? null : entries.get(index).phase();
    }

    private static boolean matches(Entry entry, String fragment) {
        return entry.kind().contains(fragment) || entry.detail().contains(fragment);
    }

    public long count(String kindOrDetailFragment) {
        return entries.stream()
                .filter(entry -> entry.kind().contains(kindOrDetailFragment)
                        || entry.detail().contains(kindOrDetailFragment))
                .count();
    }
}
