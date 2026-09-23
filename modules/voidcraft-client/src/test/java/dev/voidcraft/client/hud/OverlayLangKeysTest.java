package dev.voidcraft.client.hud;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.IffRelation;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #216: every string the overlay draws is a translation key with an English string, and no
 * overlay source spells a word inline.
 */
class OverlayLangKeysTest {

    private static JsonObject lang() throws IOException {
        try (InputStream in = OverlayLangKeysTest.class.getResourceAsStream("/assets/voidcraft/lang/en_us.json")) {
            if (in == null) {
                throw new IllegalStateException("en_us.json is not on the test classpath");
            }
            try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                return JsonParser.parseReader(reader).getAsJsonObject();
            }
        }
    }

    @Test
    @DisplayName("every key the overlay can ask for has an English string")
    void everyKeyHasAString() throws IOException, IllegalAccessException {
        JsonObject lang = lang();
        List<String> keys = new ArrayList<>();
        for (Field field : OverlayKeys.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == String.class
                    && Modifier.isPublic(field.getModifiers()) && !field.getName().endsWith("_PREFIX")) {
                keys.add((String) field.get(null));
            }
        }
        for (IffRelation relation : IffRelation.values()) {
            keys.add(OverlayKeys.relationKey(relation));
            keys.add(OverlayKeys.relationShortKey(relation));
        }
        keys.add(OverlayKeys.relationKey(null));
        keys.add(OverlayKeys.relationShortKey(null));
        for (OverlayListing.Shape shape : OverlayListing.Shape.values()) {
            keys.add(OverlayKeys.SHAPE_PREFIX + shape.name().toLowerCase(Locale.ROOT));
        }
        for (ContactState state : ContactState.values()) {
            if (state.projectable()) {
                keys.add(OverlayKeys.STATE_PREFIX + state.name().toLowerCase(Locale.ROOT));
            }
        }
        for (InterferenceBand band : InterferenceBand.values()) {
            keys.add("voidcraft.ewar.band." + band.name().toLowerCase(Locale.ROOT));
        }
        for (LockState state : LockState.values()) {
            keys.add("voidcraft.lock.state." + state.name().toLowerCase(Locale.ROOT));
        }
        keys.addAll(List.of("voidcraft.plot.lock", "voidcraft.plot.lock.none", "voidcraft.tactical.view.show",
                "voidcraft.tactical.view.hide", "voidcraft.tactical.view.tooltip"));
        Set<String> missing = new TreeSet<>();
        for (String key : keys) {
            if (!lang.has(key)) {
                missing.add(key);
            }
        }
        assertTrue(missing.isEmpty(), "keys with no English string: " + missing);
    }

    @Test
    @DisplayName("the overlay's renderer draws text only through translation keys")
    void noLiteralText() throws IOException {
        Path root = TacticalOverlayDecoyTest.repositoryRoot().resolve(
                "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/hud");
        Pattern literal = Pattern.compile("Component\\.literal\\(");
        List<String> offenders = new ArrayList<>();
        try (var sources = Files.list(root)) {
            for (Path source : sources.filter(path -> path.toString().endsWith(".java")).toList()) {
                String text = Files.readString(source);
                Matcher matcher = literal.matcher(text);
                while (matcher.find()) {
                    // The one permitted literal is a line the font has already cut short with an ellipsis:
                    // the translated text itself, shortened, not a word of its own.
                    String line = text.substring(text.lastIndexOf('\n', matcher.start()) + 1,
                            text.indexOf('\n', matcher.start()));
                    if (!line.contains("cut + ellipsis")) {
                        offenders.add(source.getFileName() + ": " + line.trim());
                    }
                }
            }
        }
        assertTrue(offenders.isEmpty(), "literal text in the overlay renderer: " + offenders);
    }
}
