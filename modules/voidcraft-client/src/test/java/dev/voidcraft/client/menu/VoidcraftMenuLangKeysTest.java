package dev.voidcraft.client.menu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.client.lumen.chat.ProviderException;
import dev.voidcraft.client.lumen.settings.LumenSettings;
import dev.voidcraft.client.lumen.ui.ComputerActivity;
import dev.voidcraft.model.computer.ComputerAvailability;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * Issue #526: every key the Voidcraft menu and Lumen's screens build from an enum has a string, so no page name,
 * state or answer ever renders as its own key.
 */
class VoidcraftMenuLangKeysTest {

    private static JsonObject lang() throws IOException {
        try (InputStream stream =
                VoidcraftMenuLangKeysTest.class.getResourceAsStream("/assets/voidcraft/lang/en_us.json")) {
            assertNotNull(stream, "en_us.json is on the client classpath");
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                return JsonParser.parseReader(reader).getAsJsonObject();
            }
        }
    }

    @Test
    void everyPageAndGroupHasADistinctName() throws IOException {
        JsonObject lang = lang();
        Set<String> names = new TreeSet<>();
        for (MenuSection section : MenuSection.values()) {
            assertTrue(lang.has(section.key()), section + " has no string for " + section.key());
            names.add(lang.get(section.key()).getAsString());
        }
        assertEquals(MenuSection.values().length, names.size());
        for (MenuSection.Group group : MenuSection.Group.values()) {
            assertTrue(lang.has(group.key()), group + " has no string");
        }
    }

    @Test
    void everyActivityAndAvailabilityReadsAsWords() throws IOException {
        JsonObject lang = lang();
        for (ComputerActivity activity : ComputerActivity.values()) {
            assertTrue(lang.has(activity.key()), activity + " has no string");
        }
        for (ComputerAvailability availability : ComputerAvailability.values()) {
            String key = "screen.voidcraft.lumen.status.availability." + availability.name().toLowerCase(Locale.ROOT);
            assertTrue(lang.has(key), availability + " has no string for " + key);
        }
    }

    @Test
    void everyProviderSourceAndTestFailureHasItsWords() throws IOException {
        JsonObject lang = lang();
        for (LumenSettings.CloudProvider provider : LumenSettings.CloudProvider.values()) {
            String id = provider.name().toLowerCase(Locale.ROOT);
            assertTrue(lang.has("screen.voidcraft.menu.cloud.provider." + id), id);
            assertTrue(lang.has("screen.voidcraft.menu.cloud.model.help." + id), id);
        }
        for (LumenSettings.Mode mode : LumenSettings.Mode.values()) {
            String id = mode.name().toLowerCase(Locale.ROOT);
            for (String suffix : new String[] {"", ".hint", ".about"}) {
                assertTrue(lang.has("screen.voidcraft.menu.ai.choice." + id + suffix), id + suffix);
            }
        }
        for (ProviderException.Kind kind : ProviderException.Kind.values()) {
            String key = "screen.voidcraft.menu.cloud.test.failed." + kind.name().toLowerCase(Locale.ROOT);
            assertTrue(lang.has(key), kind + " has no string for " + key);
        }
    }
}
