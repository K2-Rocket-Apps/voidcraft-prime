package dev.voidcraft.client.bugreport;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * One entry of a Bug Recorder recording (ADR-0159 D1): something the client did or the server observed.
 *
 * @param source {@code client} or {@code server}
 * @param kind what happened, e.g. {@code button} or {@code server.drain}
 * @param clientTick client ticks since the recording started
 * @param millis milliseconds since the recording started, when the client stored it
 * @param serverTick the server tick for a server event, else -1
 * @param actionId the client action it belongs to, or 0
 * @param fields named words, in order
 */
public record RecordedEvent(String source, String kind, long clientTick, long millis, long serverTick,
        long actionId, Map<String, String> fields) {

    /** A client event. */
    public static final String CLIENT = "client";
    /** A server event. */
    public static final String SERVER = "server";

    public RecordedEvent {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(kind, "kind");
        fields = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(fields, "fields")));
    }

    /** One field, or the empty string. */
    public String field(String key) {
        return fields.getOrDefault(key, "");
    }

    /**
     * Whether this is the client sending an action the replay runner can perform again.
     *
     * <p>A withheld payload is not: its contents were never recorded, and Lumen's client sends its own requests
     * on its own timing (on joining, on opening a console), so counting them as steps would only misalign a replay.
     */
    public boolean replayable() {
        if (!source.equals(CLIENT)) {
            return false;
        }
        if (kind.equals(Kinds.PAYLOAD)) {
            return !"true".equals(field("withheld"));
        }
        return kind.equals(Kinds.USE_BLOCK) || kind.equals(Kinds.BUTTON) || kind.equals(Kinds.COMMAND)
                || kind.equals(Kinds.SCREEN_CLOSE);
    }

    /** The kinds a recording holds. */
    public static final class Kinds {

        public static final String SCREEN_OPEN = "screen.open";
        public static final String SCREEN_CLOSE = "screen.close";
        public static final String USE_BLOCK = "use.block";
        public static final String BUTTON = "button";
        public static final String PAYLOAD = "payload";
        public static final String COMMAND = "command";
        public static final String MENU_DATA = "menu.data";
        public static final String MARK = "mark";
        public static final String PERF = "perf.client";
        public static final String SERVER_BUTTON = "server.button";
        public static final String SERVER_SUBMIT = "server.submit";
        public static final String SERVER_DRAIN = "server.drain";
        public static final String SERVER_FIRE = "server.fire_result";
        public static final String SERVER_SNAPSHOT = "server.snapshot";
        public static final String SERVER_REFUSED = "server.refused";
        public static final String SERVER_OVERFLOW = "server.overflow";
        public static final String SERVER_LOG = "server.log";
        public static final String SERVER_TICK = "server.tick";

        private Kinds() {
        }
    }
}
