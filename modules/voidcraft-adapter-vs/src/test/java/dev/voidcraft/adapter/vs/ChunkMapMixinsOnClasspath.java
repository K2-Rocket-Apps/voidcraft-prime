package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;

/**
 * The mixins that target {@code ChunkMap}, read from the mixin configurations and classes on the test classpath: the
 * pinned Valkyrien Skies jar's two configurations and the shortcut's own. A test that must know Valkyrien Skies' own
 * mixins reads them here, by the configuration that declares them, rather than naming one of its classes.
 */
final class ChunkMapMixinsOnClasspath {

    /** The pinned Valkyrien Skies jar's mixin configurations. */
    static final List<String> VALKYRIEN_SKIES = List.of("valkyrienskies-common.mixins.json",
            "valkyrienskies-fabric.mixins.json");
    /** The shortcut's own configuration. */
    static final String SHORTCUT = "voidcraft.spawn-check.mixins.json";

    private ChunkMapMixinsOnClasspath() {
    }

    /**
     * @param configs mixin configurations on the classpath
     * @return every mixin they declare whose {@code @Mixin} targets {@code ChunkMap}, freshly read, in declared order
     * @throws IOException when a configuration or class cannot be read
     */
    static List<SpawnCheckShortcut.MixinSource> targetingChunkMap(List<String> configs) throws IOException {
        List<SpawnCheckShortcut.MixinSource> onChunkMap = new ArrayList<>();
        for (String config : configs) {
            JsonObject json = json(config);
            String pkg = json.get("package").getAsString();
            for (String key : List.of("mixins", "server", "client")) {
                JsonArray names = json.has(key) ? json.getAsJsonArray(key) : new JsonArray();
                for (JsonElement name : names) {
                    String className = pkg + "." + name.getAsString();
                    ClassNode mixin = read(className.replace('.', '/'));
                    if (targetsChunkMap(mixin)) {
                        onChunkMap.add(new SpawnCheckShortcut.MixinSource(className, mixin,
                                UnaryOperator.identity()));
                    }
                }
            }
        }
        return onChunkMap;
    }

    static boolean targetsChunkMap(ClassNode mixin) {
        List<AnnotationNode> all = new ArrayList<>();
        if (mixin.visibleAnnotations != null) {
            all.addAll(mixin.visibleAnnotations);
        }
        if (mixin.invisibleAnnotations != null) {
            all.addAll(mixin.invisibleAnnotations);
        }
        for (AnnotationNode annotation : all) {
            if (annotation.desc.equals("Lorg/spongepowered/asm/mixin/Mixin;") && annotation.values != null) {
                String values = annotation.values.toString();
                if (values.contains("net/minecraft/server/level/ChunkMap;")
                        || values.contains("net/minecraft/class_3898;")) {
                    return true;
                }
            }
        }
        return false;
    }

    static JsonObject json(String resource) throws IOException {
        try (InputStream input = ChunkMapMixinsOnClasspath.class.getResourceAsStream("/" + resource)) {
            assertNotNull(input, resource);
            return JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    static ClassNode read(String internalName) throws IOException {
        try (InputStream input = ChunkMapMixinsOnClasspath.class.getResourceAsStream("/" + internalName + ".class")) {
            assertNotNull(input, internalName);
            ClassNode type = new ClassNode();
            new ClassReader(input).accept(type, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            return type;
        }
    }
}
