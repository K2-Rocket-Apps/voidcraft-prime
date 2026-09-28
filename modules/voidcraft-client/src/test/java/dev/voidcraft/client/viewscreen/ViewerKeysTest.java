package dev.voidcraft.client.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.tactical.TargetStatus;
import dev.voidcraft.model.viewscreen.ViewerRequest;
import dev.voidcraft.model.viewscreen.ViewerSectorState;
import dev.voidcraft.model.viewscreen.ViewerView;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0078: every string the viewer's controls and header draw is a translation key with an English
 * string, and the header says camera, zoom and mode in that order.
 */
class ViewerKeysTest {

    @Test
    @DisplayName("every key the viewer can ask for has an English string")
    void everyKeyHasAString() throws IOException, IllegalAccessException {
        Map<String, String> lang = english();
        List<String> keys = new ArrayList<>();
        for (Field field : ViewerKeys.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) && Modifier.isPublic(field.getModifiers())
                    && field.getType() == String.class && !field.getName().endsWith("_PREFIX")) {
                keys.add((String) field.get(null));
            }
        }
        for (ViewerView view : ViewerView.values()) {
            keys.add(ViewerKeys.cameraKey(view));
        }
        for (ViewerSectorState state : ViewerSectorState.values()) {
            keys.add(ViewerKeys.stateKey(state));
        }
        for (ViewerControl control : ViewerControl.values()) {
            keys.add(control.labelKey());
        }
        keys.add("voidcraft.viewer.reason");
        keys.add("block.voidcraft.viewscreen_console");
        Set<String> missing = new TreeSet<>();
        for (String key : keys) {
            if (!lang.containsKey(key)) {
                missing.add(key);
            }
        }
        assertTrue(missing.isEmpty(), "missing English strings: " + missing);
        // The empty string is the one key allowed to say nothing: it fills an unused header slot.
        lang.forEach((key, value) -> assertTrue(!key.startsWith("voidcraft.viewer.") || !value.isBlank()
                || key.equals(ViewerKeys.EMPTY), key));
    }

    @Test
    @DisplayName("each control asks for the request its label names; TRACK turns tracking off when it is on")
    void controlsNameTheirRequests() {
        for (ViewerView view : ViewerView.values()) {
            ViewerControl control = ViewerControl.values()[view.ordinal()];
            assertEquals(Optional.of(view), control.view());
            assertEquals(ViewerRequest.show(view), control.request(Optional.empty()));
        }
        assertEquals(ViewerRequest.TRACK_ON, ViewerControl.TRACK.request(Optional.empty()));
        assertEquals(ViewerRequest.ZOOM_IN, ViewerControl.ZOOM_IN.request(Optional.empty()));
        assertEquals(ViewerRequest.ZOOM_OUT, ViewerControl.ZOOM_OUT.request(Optional.empty()));
        assertEquals(ViewerRequest.RESET, ViewerControl.RESET.request(Optional.empty()));
    }

    @Test
    @DisplayName("the header reads camera, zoom, then what tracking is doing")
    void headerOrder() {
        ConsoleText plain = ViewerHeader.left(ViewerView.PORT, 1, ViewerHeader.Track.OFF);
        assertEquals(ViewerKeys.HEADER, plain.key());
        assertEquals(List.of(ConsoleText.of(ViewerKeys.cameraKey(ViewerView.PORT)), ConsoleText.of(ViewerKeys.EMPTY),
                ConsoleText.of(ViewerKeys.EMPTY)), plain.args());
        ConsoleText zoomed = ViewerHeader.left(ViewerView.CHASE, 4, ViewerHeader.Track.OUT_OF_ARC);
        assertEquals(List.of(ConsoleText.of(ViewerKeys.cameraKey(ViewerView.CHASE)), ConsoleText.of(ViewerKeys.ZOOM, 4),
                ConsoleText.of(ViewerKeys.TRACK_OUT_OF_ARC)), zoomed.args());
        assertEquals(ConsoleText.of(ViewerKeys.TRACK_NO_TARGET),
                ViewerHeader.left(ViewerView.FWD, 1, ViewerHeader.Track.NO_TARGET).args().get(2));
        assertEquals(ConsoleText.of(ViewerKeys.TRACK), ViewerHeader.left(ViewerView.FWD, 1,
                ViewerHeader.Track.CENTRED).args().get(2));
        assertEquals(ConsoleText.of(ViewerKeys.TACTICAL_MANNED), ViewerHeader.tactical(TargetStatus.Source.PICTURE));
        assertEquals(ConsoleText.of(ViewerKeys.TACTICAL_UNMANNED),
                ViewerHeader.tactical(TargetStatus.Source.UNMANNED));
        assertEquals(ConsoleText.of(ViewerKeys.TACTICAL_UNKNOWN),
                ViewerHeader.tactical(TargetStatus.Source.NO_PICTURE));
    }

    /**
     * The client's English strings under {@code voidcraft.viewer.}, {@code voidcraft.overlay.} and the
     * console's own keys.
     *
     * @return key to English string
     * @throws IOException when the file cannot be read
     */
    static Map<String, String> english() throws IOException {
        try (InputStream in = ViewerKeysTest.class.getResourceAsStream("/assets/voidcraft/lang/en_us.json")) {
            if (in == null) {
                throw new IllegalStateException("en_us.json is not on the test classpath");
            }
            try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
                Map<String, String> entries = new HashMap<>();
                for (Map.Entry<String, JsonElement> entry : json.entrySet()) {
                    String key = entry.getKey();
                    if (key.startsWith("voidcraft.viewer.") || key.startsWith("voidcraft.overlay.")
                            || key.contains("viewscreen_console")) {
                        entries.put(key, entry.getValue().getAsString());
                    }
                }
                return entries;
            }
        }
    }
}
