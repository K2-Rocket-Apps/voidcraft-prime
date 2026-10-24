package dev.voidcraft.client.lumen;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;

/**
 * What the Lumen screen shows (ADR-0136 D8): the player's words, Lumen's answers, each tool as it is asked and
 * answered, and notices, in order. Bounded to {@value #MAX_ENTRIES} entries; written from the agent's thread and read
 * by the render thread, so every access is synchronized and reads are copies.
 */
public final class ChatLog {

    /** The most entries kept. */
    public static final int MAX_ENTRIES = 200;

    /** Who or what an entry is. */
    public enum Kind {
        /** The player. */
        YOU,
        /** Lumen's answer. */
        LUMEN,
        /** A tool being asked for. */
        TOOL,
        /** A tool's answer. */
        RESULT,
        /** Something the game says: help, a hint. */
        NOTICE,
        /** Something went wrong. */
        ERROR,
        /** A shipwide announcement. */
        ANNOUNCEMENT,
        /** Lumen raising an alert on its own. */
        ALERT
    }

    /**
     * One entry.
     *
     * @param kind what it is
     * @param text its headline
     * @param detail further lines, shown under it
     * @param serial its place in the log, increasing
     */
    public record Entry(Kind kind, String text, List<String> detail, long serial) {

        public Entry {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(text, "text");
            detail = List.copyOf(detail);
        }
    }

    private final Deque<Entry> entries = new ArrayDeque<>();
    private long serial;

    /**
     * Adds one entry.
     *
     * @param kind what it is
     * @param text its headline
     * @param detail further lines
     * @return the entry
     */
    public synchronized Entry add(Kind kind, String text, List<String> detail) {
        Entry entry = new Entry(kind, text, detail, ++serial);
        entries.addLast(entry);
        while (entries.size() > MAX_ENTRIES) {
            entries.removeFirst();
        }
        return entry;
    }

    /**
     * Adds one entry with no detail.
     *
     * @param kind what it is
     * @param text its headline
     * @return the entry
     */
    public Entry add(Kind kind, String text) {
        return add(kind, text, List.of());
    }

    /** @return every entry, oldest first */
    public synchronized List<Entry> entries() {
        return new ArrayList<>(entries);
    }

    /** @return the newest entry's serial, so a screen redraws only when something changed */
    public synchronized long serial() {
        return serial;
    }

    /** Forgets everything shown. */
    public synchronized void clear() {
        entries.clear();
        serial++;
    }
}
