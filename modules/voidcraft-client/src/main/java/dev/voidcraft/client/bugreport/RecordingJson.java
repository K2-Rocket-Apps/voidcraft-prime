package dev.voidcraft.client.bugreport;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * The replay artifact (ADR-0159 D6): a recording as versioned JSON, {@code "format": "voidcraft.bugrecording",
 * "version": 1}, and back. Reading is strict about the format and version and refuses anything else by name.
 */
public final class RecordingJson {

    /** Largest file read back. */
    public static final int MAX_CHARS = 64 * 1024 * 1024;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private RecordingJson() {
    }

    /** One recording as JSON. */
    public static String write(BugRecording recording) {
        Objects.requireNonNull(recording, "recording");
        JsonObject root = new JsonObject();
        root.addProperty("format", BugRecording.FORMAT);
        root.addProperty("version", BugRecording.VERSION);
        root.addProperty("id", recording.id());
        root.addProperty("scope", recording.scope());
        root.addProperty("started_epoch_millis", recording.startedEpochMillis());
        root.addProperty("dropped", recording.dropped());
        root.addProperty("replay_of", recording.replayedFrom());
        JsonObject environment = new JsonObject();
        recording.environment().forEach(environment::addProperty);
        root.add("environment", environment);
        JsonArray events = new JsonArray();
        for (RecordedEvent event : recording.events()) {
            JsonObject entry = new JsonObject();
            entry.addProperty("source", event.source());
            entry.addProperty("kind", event.kind());
            entry.addProperty("client_tick", event.clientTick());
            entry.addProperty("millis", event.millis());
            entry.addProperty("server_tick", event.serverTick());
            entry.addProperty("action", event.actionId());
            JsonObject fields = new JsonObject();
            event.fields().forEach(fields::addProperty);
            entry.add("fields", fields);
            events.add(entry);
        }
        root.add("events", events);
        return GSON.toJson(root);
    }

    /**
     * Reads one recording back.
     *
     * @throws IllegalArgumentException when it is not a version 1 Bug Recorder file
     */
    public static BugRecording read(String json) {
        Objects.requireNonNull(json, "json");
        if (json.length() > MAX_CHARS) {
            throw new IllegalArgumentException("recording file is larger than " + MAX_CHARS + " characters");
        }
        JsonObject root;
        try {
            root = JsonParser.parseString(json).getAsJsonObject();
        } catch (RuntimeException malformed) {
            throw new IllegalArgumentException("not JSON: " + malformed.getMessage(), malformed);
        }
        if (!BugRecording.FORMAT.equals(text(root, "format"))) {
            throw new IllegalArgumentException("not a " + BugRecording.FORMAT + " file");
        }
        int version = root.has("version") ? root.get("version").getAsInt() : -1;
        if (version != BugRecording.VERSION) {
            throw new IllegalArgumentException("recording version " + version + "; this build reads version "
                    + BugRecording.VERSION);
        }
        BugRecording recording = new BugRecording(text(root, "id"), text(root, "scope"),
                root.has("started_epoch_millis") ? root.get("started_epoch_millis").getAsLong() : 0L);
        if (root.has("environment")) {
            for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject("environment").entrySet()) {
                recording.environment(entry.getKey(), entry.getValue().getAsString());
            }
        }
        if (!text(root, "replay_of").isEmpty()) {
            recording.replayOf(text(root, "replay_of"));
        }
        for (JsonElement element : root.getAsJsonArray("events")) {
            JsonObject entry = element.getAsJsonObject();
            Map<String, String> fields = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> field : entry.getAsJsonObject("fields").entrySet()) {
                fields.put(field.getKey(), field.getValue().getAsString());
            }
            recording.add(new RecordedEvent(text(entry, "source"), text(entry, "kind"),
                    entry.get("client_tick").getAsLong(), entry.get("millis").getAsLong(),
                    entry.get("server_tick").getAsLong(), entry.get("action").getAsLong(), fields));
        }
        recording.dropped(root.has("dropped") ? root.get("dropped").getAsLong() : 0L);
        return recording;
    }

    private static String text(JsonObject object, String key) {
        JsonElement element = object.get(key);
        return element == null || element.isJsonNull() ? "" : element.getAsString();
    }
}
