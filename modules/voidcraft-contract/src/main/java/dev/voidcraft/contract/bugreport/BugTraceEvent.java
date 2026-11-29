package dev.voidcraft.contract.bugreport;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * One fact the server observed for a player who is recording a bug (ADR-0159).
 *
 * <p>Deliberately a kind and a bounded map of named text fields rather than one record per kind: the recorder
 * observes many subsystems, and what a report needs from each is its words, not a typed copy of its state. The
 * bounds are the wire's, so an event that would not fit is truncated where it is made, never refused later.
 *
 * @param kind what happened, e.g. {@code server.submit}
 * @param serverTick the server tick it was observed on
 * @param actionId the client action id it is attributed to, or 0 for none
 * @param fields named words, in insertion order
 */
public record BugTraceEvent(String kind, long serverTick, long actionId, Map<String, String> fields) {

    /** A committed server-side damage patch described for an authorized recording. */
    public static final String CONTACT_DAMAGE = "server.collision_contact_damage";

    /** Longest kind. */
    public static final int MAX_KIND = 48;
    /** Most fields in one event. */
    public static final int MAX_FIELDS = 24;
    /** Longest field name. */
    public static final int MAX_KEY = 32;
    /** Longest field value; longer values are cut and end with an ellipsis. */
    public static final int MAX_VALUE = 512;

    public BugTraceEvent {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(fields, "fields");
        if (kind.isEmpty() || kind.length() > MAX_KIND) {
            throw new IllegalArgumentException("kind must be 1.." + MAX_KIND + " characters");
        }
        if (fields.size() > MAX_FIELDS) {
            throw new IllegalArgumentException("at most " + MAX_FIELDS + " fields, got " + fields.size());
        }
        LinkedHashMap<String, String> copy = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : fields.entrySet()) {
            String key = Objects.requireNonNull(entry.getKey(), "field name");
            String value = Objects.requireNonNull(entry.getValue(), "field value");
            if (key.isEmpty() || key.length() > MAX_KEY) {
                throw new IllegalArgumentException("field name must be 1.." + MAX_KEY + " characters");
            }
            if (value.length() > MAX_VALUE) {
                throw new IllegalArgumentException("field " + key + " is longer than " + MAX_VALUE);
            }
            copy.put(key, value);
        }
        fields = Collections.unmodifiableMap(copy);
    }

    /** One field, or the empty string. */
    public String field(String key) {
        return fields.getOrDefault(key, "");
    }

    /** A builder that truncates rather than refuses, for the server's own observers. */
    public static Builder builder(String kind, long serverTick) {
        return new Builder(kind, serverTick);
    }

    /** Collects fields, cutting each value to {@link #MAX_VALUE} and dropping fields past {@link #MAX_FIELDS}. */
    public static final class Builder {

        private final String kind;
        private final long serverTick;
        private long actionId;
        private final LinkedHashMap<String, String> fields = new LinkedHashMap<>();

        private Builder(String kind, long serverTick) {
            this.kind = Objects.requireNonNull(kind, "kind");
            this.serverTick = serverTick;
        }

        /** Attributes the event to a client action. */
        public Builder action(long id) {
            this.actionId = id;
            return this;
        }

        /** Adds one field; a null value is written as the empty string. */
        public Builder put(String key, Object value) {
            if (fields.size() < MAX_FIELDS || fields.containsKey(key)) {
                fields.put(key, cut(value == null ? "" : String.valueOf(value)));
            }
            return this;
        }

        /** The event. */
        public BugTraceEvent build() {
            return new BugTraceEvent(kind, serverTick, actionId, fields);
        }
    }

    /** Cuts text to {@link #MAX_VALUE}, ending a cut value with an ellipsis. */
    public static String cut(String text) {
        if (text.length() <= MAX_VALUE) {
            return text;
        }
        return text.substring(0, MAX_VALUE - 1) + "…";
    }
}
