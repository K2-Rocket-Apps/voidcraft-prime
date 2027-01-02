package dev.voidcraft.adapter.fabric.client.computer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;

/**
 * Issue #526: no two of Voidcraft's default key bindings share a key, and push-to-talk's is not one of vanilla's.
 * Minecraft gives one key to one mapping, so a shared default silently takes a key from one of them; push-to-talk's
 * old {@code B} was also the seated pilot's fire-group key.
 *
 * <p>Every default is a {@code GLFW.GLFW_KEY_*} literal in a class that registers key bindings, so the classes are
 * read as source: the defaults are collected without starting a game, and a new binding is checked the day it is
 * written.
 */
class VoidcraftKeyDefaultsTest {

    private static final Path SOURCES = Path.of("modules", "voidcraft-adapter-fabric-client", "src", "main", "java");
    private static final Pattern KEY = Pattern.compile("GLFW\\.(GLFW_KEY_[A-Z0-9_]+)");

    /**
     * Control sets read only in a context of their own, which take the walking keys over by design: the Halcyon's
     * fighter flight is read only while its pilot is seated (ADR-0140), where no other Voidcraft binding is,
     * and the fighter scenario's keys only while it flies her (ADR-0196), when presses are kept from the others. Both
     * are named so that {@code KeyMappingFighterMixin} leaves a shared key with its ordinary binding. They are
     * checked against push-to-talk, which works everywhere, and not against each other's keys.
     */
    private static final Set<String> OWN_CONTEXT = Set.of("FighterFlightInput.java", "FighterKeys.java");

    /** Vanilla 1.20.1's keyboard defaults, as {@code net.minecraft.client.Options} sets them (read with javap). */
    private static final Set<Integer> VANILLA = Set.of(GLFW.GLFW_KEY_W, GLFW.GLFW_KEY_A, GLFW.GLFW_KEY_S,
            GLFW.GLFW_KEY_D, GLFW.GLFW_KEY_SPACE, GLFW.GLFW_KEY_LEFT_SHIFT, GLFW.GLFW_KEY_LEFT_CONTROL, GLFW.GLFW_KEY_E,
            GLFW.GLFW_KEY_F, GLFW.GLFW_KEY_Q, GLFW.GLFW_KEY_T, GLFW.GLFW_KEY_TAB, GLFW.GLFW_KEY_SLASH, GLFW.GLFW_KEY_P,
            GLFW.GLFW_KEY_F2, GLFW.GLFW_KEY_F5, GLFW.GLFW_KEY_F11, GLFW.GLFW_KEY_L, GLFW.GLFW_KEY_C, GLFW.GLFW_KEY_X,
            GLFW.GLFW_KEY_1, GLFW.GLFW_KEY_2, GLFW.GLFW_KEY_3, GLFW.GLFW_KEY_4, GLFW.GLFW_KEY_5, GLFW.GLFW_KEY_6,
            GLFW.GLFW_KEY_7, GLFW.GLFW_KEY_8, GLFW.GLFW_KEY_9);

    @Test
    @DisplayName("no two Voidcraft default key bindings share a key")
    void noTwoShareAKey() throws IOException {
        Map<String, List<String>> where = new LinkedHashMap<>();
        for (Map.Entry<Path, List<String>> registering : defaults().entrySet()) {
            if (OWN_CONTEXT.contains(registering.getKey().getFileName().toString())) {
                assertFalse(registering.getValue().contains("GLFW_KEY_I"), registering.getKey()
                        + " takes push-to-talk's key");
                continue;
            }
            for (String key : registering.getValue()) {
                where.computeIfAbsent(key, any -> new ArrayList<>()).add(registering.getKey().getFileName().toString());
            }
        }
        assertTrue(where.size() > 30, "the defaults were found: " + where.keySet());
        List<String> shared = where.entrySet().stream().filter(entry -> entry.getValue().size() > 1)
                .map(entry -> entry.getKey() + " in " + entry.getValue()).toList();
        assertEquals(List.of(), shared, "each key is the default of one binding only");
    }

    @Test
    @DisplayName("push-to-talk defaults to I, which vanilla leaves free")
    void pushToTalk() throws IOException {
        assertEquals(GLFW.GLFW_KEY_I, LumenClientRegistrations.TALK_DEFAULT_KEY);
        assertFalse(VANILLA.contains(LumenClientRegistrations.TALK_DEFAULT_KEY));
        assertTrue(defaults().values().stream().flatMap(List::stream).anyMatch("GLFW_KEY_I"::equals),
                "and the scan above sees it, so it is checked against every other default");
    }

    /** Every {@code GLFW_KEY_*} in each class that registers a key binding, in order. */
    private static Map<Path, List<String>> defaults() throws IOException {
        Map<Path, List<String>> found = new LinkedHashMap<>();
        try (Stream<Path> files = Files.walk(SOURCES)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).sorted().toList()) {
                String source = Files.readString(file, StandardCharsets.UTF_8);
                if (!source.contains("registerKeyBinding(")) {
                    continue;
                }
                List<String> keys = new ArrayList<>();
                Matcher matcher = KEY.matcher(source);
                while (matcher.find()) {
                    keys.add(matcher.group(1));
                }
                found.put(file, keys);
            }
        }
        return found;
    }
}
