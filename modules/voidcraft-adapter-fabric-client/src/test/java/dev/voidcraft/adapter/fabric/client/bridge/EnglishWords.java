package dev.voidcraft.adapter.fabric.client.bridge;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.LiteralContents;
import net.minecraft.network.chat.contents.TranslatableContents;

/** What a component reads as in the English the mod ships, without a client. */
public final class EnglishWords {

    private static final JsonObject LANG = lang();

    private EnglishWords() {
    }

    public static String of(Component component) {
        StringBuilder out = new StringBuilder();
        if (component.getContents() instanceof TranslatableContents translatable) {
            if (!LANG.has(translatable.getKey())) {
                throw new AssertionError("no English for " + translatable.getKey());
            }
            Object[] args = translatable.getArgs();
            for (int i = 0; i < args.length; i++) {
                args[i] = args[i] instanceof Component nested ? of(nested) : args[i];
            }
            out.append(String.format(Locale.ROOT, LANG.get(translatable.getKey()).getAsString(), args));
        } else if (component.getContents() instanceof LiteralContents literal) {
            out.append(literal.text());
        }
        component.getSiblings().forEach(sibling -> out.append(of(sibling)));
        return out.toString();
    }

    private static JsonObject lang() {
        try (InputStream stream = EnglishWords.class.getResourceAsStream("/assets/voidcraft/lang/en_us.json");
                Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        } catch (IOException unreadable) {
            throw new AssertionError(unreadable);
        }
    }
}
