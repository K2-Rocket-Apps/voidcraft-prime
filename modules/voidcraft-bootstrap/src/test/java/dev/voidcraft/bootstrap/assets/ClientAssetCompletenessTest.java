package dev.voidcraft.bootstrap.assets;

import static org.junit.jupiter.api.Assertions.fail;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.adapter.fabric.bridge.BridgeRegistrations;
import dev.voidcraft.adapter.fabric.repair.RepairRegistrations;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Issue #126: every {@code voidcraft:} block and item that {@link RepairRegistrations} and
 * {@link BridgeRegistrations} put in {@link BuiltInRegistries#BLOCK}/{@link BuiltInRegistries#ITEM}
 * must have a resolvable blockstate/model and lang key, or it renders as the missing-model
 * checkerboard in game.
 *
 * <p>This lives in {@code voidcraft-bootstrap} because ADR-0002 D1 makes it the only module allowed
 * to depend on both the registration code ({@code voidcraft-adapter-fabric}) and the client asset
 * resources ({@code voidcraft-client}). It enumerates the live registries rather than a
 * hand-maintained id list, so a future registration that forgets its assets fails here instead of
 * only being noticed as a checkerboard in a screenshot.
 */
final class ClientAssetCompletenessTest {

    private static final String NAMESPACE = "voidcraft";

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        BridgeRegistrations.registerAll();
        RepairRegistrations.registerAll();
    }

    @Test
    void everyVoidcraftBlockAndItemHasCompleteClientAssets() {
        List<String> failures = new ArrayList<>();
        JsonObject lang = loadLang(failures);

        for (ResourceLocation id : BuiltInRegistries.BLOCK.keySet()) {
            if (!id.getNamespace().equals(NAMESPACE)) {
                continue;
            }
            String path = id.getPath();
            requireResource(failures, "blockstates/" + path + ".json",
                    "blockstate for voidcraft:" + path);
            requireResource(failures, "models/block/" + path + ".json",
                    "block model for voidcraft:" + path);
            if (lang != null) {
                requireLangKey(failures, lang, "block.voidcraft." + path,
                        "lang key for voidcraft:" + path);
            }
        }

        for (ResourceLocation id : BuiltInRegistries.ITEM.keySet()) {
            if (!id.getNamespace().equals(NAMESPACE)) {
                continue;
            }
            String path = id.getPath();
            requireResource(failures, "models/item/" + path + ".json",
                    "item model for voidcraft:" + path);
            // A BlockItem's description id delegates to its block (net.minecraft.world.item.
            // BlockItem#getDescriptionId), so only a standalone item — one with no same-id block —
            // needs its own item.voidcraft.<path> lang key.
            if (lang != null && !BuiltInRegistries.BLOCK.containsKey(id)) {
                requireLangKey(failures, lang, "item.voidcraft." + path,
                        "lang key for voidcraft:" + path);
            }
        }

        if (!failures.isEmpty()) {
            fail("Missing client assets:\n" + String.join("\n", failures));
        }
    }

    private static void requireResource(List<String> failures, String resourcePath, String description) {
        String classpathPath = "assets/" + NAMESPACE + "/" + resourcePath;
        if (ClientAssetCompletenessTest.class.getClassLoader().getResource(classpathPath) == null) {
            failures.add("Missing " + description + " at " + classpathPath);
        }
    }

    private static void requireLangKey(List<String> failures, JsonObject lang, String key, String description) {
        if (!lang.has(key)) {
            failures.add("Missing " + description + " (lang key \"" + key + "\" in en_us.json)");
        }
    }

    private static JsonObject loadLang(List<String> failures) {
        String resourcePath = "assets/" + NAMESPACE + "/lang/en_us.json";
        try (InputStream in = ClientAssetCompletenessTest.class.getClassLoader()
                .getResourceAsStream(resourcePath)) {
            if (in == null) {
                failures.add("Missing " + resourcePath + " itself");
                return null;
            }
            return JsonParser.parseReader(
                    new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException e) {
            failures.add("Could not read " + resourcePath + ": " + e.getMessage());
            return null;
        }
    }
}
