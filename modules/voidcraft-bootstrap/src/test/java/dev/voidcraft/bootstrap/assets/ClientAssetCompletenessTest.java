package dev.voidcraft.bootstrap.assets;

import static org.junit.jupiter.api.Assertions.fail;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.adapter.fabric.bridge.BridgeIds;
import dev.voidcraft.adapter.fabric.bridge.BridgeRegistrations;
import dev.voidcraft.adapter.fabric.ewar.EwarIds;
import dev.voidcraft.adapter.fabric.ewar.EwarRegistrations;
import dev.voidcraft.adapter.fabric.repair.RepairIds;
import dev.voidcraft.adapter.fabric.repair.RepairRegistrations;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import org.junit.jupiter.api.Test;

/**
 * Issue #126: every {@code voidcraft:} block and item id declared by a {@code *Ids} class under
 * {@code dev.voidcraft.adapter.fabric} must have a resolvable blockstate/model and lang key, or it
 * renders as the missing-model checkerboard in game.
 *
 * <p>This lives in {@code voidcraft-bootstrap} rather than in {@code voidcraft-adapter-fabric-client}
 * — the only other module ADR-0002 D1's {@code module-rules.txt} also grants edges to both the
 * registration code ({@code voidcraft-adapter-fabric}) and the client asset resources ({@code
 * voidcraft-client}) — because {@code voidcraft-bootstrap} is the composition root that actually
 * calls every registration entry point ({@code RepairRegistrations#registerAll()}, {@code
 * BridgeRegistrations#registerAll()}); {@code voidcraft-adapter-fabric-client} never does (it only
 * wires {@code MenuScreens} in {@code BridgeClientRegistrations}), so it has no reason to see the
 * server-side registration classes this check reads.
 *
 * <p>This deliberately does NOT bootstrap Minecraft's registries or construct a real {@link Block}/
 * item: outside Fabric Loader's Mixin-transformed launch (which a plain {@code ./gradlew test} JVM
 * is not), {@code net.minecraft.world.level.block.Block}'s constructor fails calling
 * {@code MappedRegistry.createIntrusiveHolder}, and this repo has no {@code fabric-loader-junit} (or
 * equivalent) test-launch infrastructure to construct real game objects in a unit test. Instead it
 * reads {@code *Ids} classes' {@link ResourceLocation} constants (plain data, safe to construct
 * anywhere) via reflection, and classifies each id as a block by matching field NAMES and TYPES on
 * the corresponding {@code *Registrations} class using reflection metadata only ({@link
 * Field#getType()}/{@link Field#getName()}, never {@link Field#get}) — a {@link Field#get} call on a
 * static field would trigger that class's {@code <clinit>}, which is exactly what constructs a real
 * {@code Block} and crashes. A {@code *Registrations} field named {@code FOO_BLOCK} pairs with the
 * {@code *Ids} constant {@code FOO}.
 *
 * <p>A future registration pair must be added to {@link #ID_CLASSES}/{@link #REGISTRATION_CLASSES}
 * or its ids are silently excluded from this check — the point of enumerating ids at all is to avoid
 * that kind of manual per-id upkeep, but a new *class* is a much rarer event than a new id.
 */
final class ClientAssetCompletenessTest {

    private static final String NAMESPACE = "voidcraft";
    private static final String BLOCK_FIELD_SUFFIX = "_BLOCK";

    private static final Class<?>[] ID_CLASSES =
            {RepairIds.class, BridgeIds.class, EwarIds.class};
    private static final Class<?>[] REGISTRATION_CLASSES =
            {RepairRegistrations.class, BridgeRegistrations.class, EwarRegistrations.class};

    @Test
    void everyVoidcraftBlockAndItemHasCompleteClientAssets() {
        List<String> failures = new ArrayList<>();
        JsonObject lang = loadLang(failures);
        Map<String, ResourceLocation> ids = collectIds(failures);
        Set<String> blockFieldNames = collectBlockFieldNames(failures);

        for (Map.Entry<String, ResourceLocation> entry : ids.entrySet()) {
            String path = entry.getValue().getPath();
            boolean isBlock = blockFieldNames.contains(entry.getKey());

            requireResource(failures, "models/item/" + path + ".json", "item model for voidcraft:" + path);

            if (isBlock) {
                requireResource(failures, "blockstates/" + path + ".json", "blockstate for voidcraft:" + path);
                requireResource(failures, "models/block/" + path + ".json", "block model for voidcraft:" + path);
                requireModelTextures(failures, "models/block/" + path + ".json");
                if (lang != null) {
                    requireLangKey(failures, lang, "block.voidcraft." + path, "lang key for voidcraft:" + path);
                }
            } else if (lang != null) {
                // A BlockItem's description id delegates to its block (net.minecraft.world.item.
                // BlockItem#getDescriptionId), so only a standalone item needs its own key here.
                requireLangKey(failures, lang, "item.voidcraft." + path, "lang key for voidcraft:" + path);
            }
        }

        if (!failures.isEmpty()) {
            fail("Missing client assets:\n" + String.join("\n", failures));
        }
    }

    /** Every public static ResourceLocation constant across {@link #ID_CLASSES}, keyed by field name. */
    private static Map<String, ResourceLocation> collectIds(List<String> failures) {
        Map<String, ResourceLocation> ids = new LinkedHashMap<>();
        for (Class<?> idClass : ID_CLASSES) {
            for (Field field : idClass.getFields()) {
                if (field.getType() != ResourceLocation.class || !Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                try {
                    ResourceLocation id = (ResourceLocation) field.get(null);
                    if (ids.put(field.getName(), id) != null) {
                        failures.add("Duplicate id field name \"" + field.getName() + "\" across " + "ID_CLASSES; "
                                + "the block/item classification below assumes field names are unique");
                    }
                } catch (IllegalAccessException e) {
                    failures.add("Could not read " + idClass.getSimpleName() + "." + field.getName() + ": " + e);
                }
            }
        }
        return ids;
    }

    /**
     * The {@code *Ids} field names (with a trailing {@value #BLOCK_FIELD_SUFFIX} stripped) that a
     * {@code *Registrations} class declares as a {@link Block}-typed field. Reflection metadata
     * only — never {@link Field#get} — so this never triggers a registration class's {@code
     * <clinit>} and never constructs a real {@link Block}.
     */
    private static Set<String> collectBlockFieldNames(List<String> failures) {
        Set<String> names = new LinkedHashSet<>();
        for (Class<?> registrationsClass : REGISTRATION_CLASSES) {
            for (Field field : registrationsClass.getFields()) {
                if (!Modifier.isStatic(field.getModifiers()) || !Block.class.isAssignableFrom(field.getType())) {
                    continue;
                }
                String name = field.getName();
                if (!name.endsWith(BLOCK_FIELD_SUFFIX)) {
                    failures.add(registrationsClass.getSimpleName() + "." + name + " is Block-typed but its name "
                            + "doesn't end in \"" + BLOCK_FIELD_SUFFIX + "\"; ClientAssetCompletenessTest's naming "
                            + "convention can't pair it with its *Ids constant");
                    continue;
                }
                names.add(name.substring(0, name.length() - BLOCK_FIELD_SUFFIX.length()));
            }
        }
        return names;
    }

    /**
     * Every {@code voidcraft:} texture a model names must actually exist.
     *
     * <p>Without this the gate passed on a block whose texture had been deleted, and the block
     * shipped as the purple-and-black missing-texture checkerboard. {@code scripts/client-smoke.sh}
     * does catch it, and that script is in no CI workflow, so the only thing standing between a
     * missing PNG and a release was somebody running it by hand.
     *
     * <p>Parsed by hand rather than with a JSON library: this module has none on its test
     * classpath, the file shape is two or three fixed lines, and the assertion only needs the
     * {@code voidcraft:}-namespaced values. A texture in another namespace belongs to Minecraft or
     * to Valkyrien Skies and is not this repository's to guarantee.
     */
    private static void requireModelTextures(List<String> failures, String modelPath) {
        URL model = ClientAssetCompletenessTest.class.getClassLoader()
                .getResource("assets/" + NAMESPACE + "/" + modelPath);
        if (model == null) {
            // The missing model itself is already a failure; nothing further to say.
            return;
        }
        String json;
        try (InputStream in = model.openStream()) {
            json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            failures.add("Unreadable model " + modelPath + ": " + e);
            return;
        }
        Matcher textures = Pattern.compile("\"" + NAMESPACE + ":([A-Za-z0-9_/]+)\"").matcher(json);
        while (textures.find()) {
            String texture = textures.group(1);
            if (texture.startsWith("block/") || texture.startsWith("item/")) {
                requireResource(failures, "textures/" + texture + ".png",
                        "texture " + NAMESPACE + ":" + texture + " named by " + modelPath);
            }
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
