package dev.voidcraft.client.bugreport;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * One recording (ADR-0159 D1): its metadata and its bounded list of events, appended on the client thread only.
 *
 * <p>At most {@link #MAX_EVENTS} events are kept; past that each new event is counted in {@link #dropped()} and
 * not stored, so a recording left running costs bounded memory and the report says how much it lost.
 */
public final class BugRecording {

    /** Format name written into every replay file. */
    public static final String FORMAT = "voidcraft.bugrecording";
    /** Version of the replay file. */
    public static final int VERSION = 1;
    /** Most events kept. */
    public static final int MAX_EVENTS = 20_000;

    private final String id;
    private final String scope;
    private final long startedEpochMillis;
    private final Map<String, String> environment = new LinkedHashMap<>();
    private final List<RecordedEvent> events = new ArrayList<>();
    private long dropped;
    private boolean replayOf;
    private String replayedFrom = "";

    /**
     * @param id a stamp naming the recording
     * @param scope {@code NORMAL} or {@code DETAILED}
     * @param startedEpochMillis wall-clock start
     */
    public BugRecording(String id, String scope, long startedEpochMillis) {
        this.id = Objects.requireNonNull(id, "id");
        this.scope = Objects.requireNonNull(scope, "scope");
        this.startedEpochMillis = startedEpochMillis;
    }

    /** Appends one event, or counts it as dropped when full. */
    public void add(RecordedEvent event) {
        Objects.requireNonNull(event, "event");
        if (events.size() >= MAX_EVENTS) {
            dropped++;
            return;
        }
        events.add(event);
    }

    /**
     * Replaces one event, for a mark whose expected and observed text is written after it was made.
     *
     * @param index the event's position
     * @param event its replacement
     */
    public void replace(int index, RecordedEvent event) {
        events.set(index, Objects.requireNonNull(event, "event"));
    }

    /** Puts one environment fact. */
    public void environment(String key, String value) {
        environment.put(key, value == null ? "" : value);
    }

    /** Marks this recording as the replay of another. */
    public void replayOf(String original) {
        replayOf = true;
        replayedFrom = Objects.requireNonNull(original, "original");
    }

    public String id() {
        return id;
    }

    public String scope() {
        return scope;
    }

    public long startedEpochMillis() {
        return startedEpochMillis;
    }

    public long dropped() {
        return dropped;
    }

    /** Sets the dropped count read back from a file. */
    void dropped(long count) {
        dropped = count;
    }

    public boolean isReplay() {
        return replayOf;
    }

    public String replayedFrom() {
        return replayedFrom;
    }

    public Map<String, String> environment() {
        return Collections.unmodifiableMap(environment);
    }

    /** The events, in the order they were recorded. */
    public List<RecordedEvent> events() {
        return Collections.unmodifiableList(events);
    }

    /** An independent copy, safe to hand to another thread. */
    public BugRecording copy() {
        BugRecording copy = new BugRecording(id, scope, startedEpochMillis);
        copy.environment.putAll(environment);
        copy.events.addAll(events);
        copy.dropped = dropped;
        copy.replayOf = replayOf;
        copy.replayedFrom = replayedFrom;
        return copy;
    }

    /** Whether the server sent any of its trace. */
    public boolean hasServerTrace() {
        return events.stream().anyMatch(event -> event.source().equals(RecordedEvent.SERVER)
                && !event.kind().equals(RecordedEvent.Kinds.SERVER_REFUSED));
    }
}
