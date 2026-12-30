package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import java.util.TreeSet;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * What {@code ChunkMapSpawnCheckMixin} takes for granted: the game's two spawning questions ask the same three
 * things, and Valkyrien Skies changes only the one the shortcut replaces, in exactly the two ways it accounts for.
 */
class SpawnCheckShortcutContractTest {

    private static final String PLAYERS_NEARBY = "net/minecraft/server/level/ChunkMap$DistanceManager.hasPlayersNearby";
    private static final String PLAYERS = "net/minecraft/server/level/PlayerMap.getPlayers";
    private static final String CLOSE_ENOUGH = "net/minecraft/server/level/ChunkMap.playerIsCloseEnoughForSpawning";

    @Test
    @DisplayName("the game's yes-or-no and its list ask the same: players nearby, then each player close enough")
    void bothQuestionsAskTheSame() throws IOException {
        List<String> any = calls(method("anyPlayerCloseEnoughForSpawning"));
        List<String> list = calls(method("getPlayersCloseForSpawning"));
        List<String> asked = List.of(PLAYERS_NEARBY, PLAYERS, CLOSE_ENOUGH);
        assertEquals(asked, any.stream().filter(asked::contains).toList(), "anyPlayerCloseEnoughForSpawning: " + any);
        assertEquals(asked, list.stream().filter(asked::contains).toList(), "getPlayersCloseForSpawning: " + list);
        // Nothing else of the game's is asked by either: only the key, the set's iterator and the list's builder.
        for (String call : any) {
            assertEquals(true, asked.contains(call) || call.startsWith("java/util/") || call.endsWith(".toLong"),
                    "anyPlayerCloseEnoughForSpawning also calls " + call);
        }
    }

    @Test
    @DisplayName("Valkyrien Skies changes the yes-or-no twice, in the two mixins the shortcut accounts for, and never "
            + "the list")
    void valkyrienSkiesChangesOnlyTheYesOrNo() throws IOException {
        TreeSet<String> touching = new TreeSet<>();
        for (String config : List.of("valkyrienskies-common.mixins.json", "valkyrienskies-fabric.mixins.json")) {
            JsonObject json = json(config);
            String pkg = json.get("package").getAsString();
            for (String key : List.of("mixins", "server", "client")) {
                JsonArray names = json.has(key) ? json.getAsJsonArray(key) : new JsonArray();
                for (JsonElement name : names) {
                    ClassNode mixin = read(pkg.replace('.', '/') + "/" + name.getAsString().replace('.', '/'));
                    for (MethodNode handler : mixin.methods) {
                        for (String target : targets(handler)) {
                            if (target.contains("PlayersClose") || target.contains("PlayerCloseEnough")) {
                                touching.add(mixin.name.substring(mixin.name.indexOf("mixin/") + 6) + " "
                                        + handler.name + " -> " + target);
                            }
                        }
                    }
                }
            }
        }
        assertEquals(new TreeSet<>(List.of(
                "feature/tick_ship_chunks/MixinChunkMap noPlayersCloseForSpawning -> anyPlayerCloseEnoughForSpawning",
                "server/world/MixinChunkMap onHasPlayersNearby -> anyPlayerCloseEnoughForSpawning")), touching);
    }

    @Test
    @DisplayName("with Valkyrien Skies' mixins on ChunkMap and the shortcut's own, the guard finds no other handler, "
            + "so the shortcut answers")
    void valkyrienSkiesAndTheShortcutLeaveNoOtherHandler() throws IOException {
        List<SpawnCheckShortcut.MixinSource> onChunkMap = new ArrayList<>();
        for (String config : List.of("valkyrienskies-common.mixins.json", "valkyrienskies-fabric.mixins.json",
                "voidcraft.spawn-check.mixins.json")) {
            JsonObject json = json(config);
            String pkg = json.get("package").getAsString();
            for (String key : List.of("mixins", "server", "client")) {
                JsonArray names = json.has(key) ? json.getAsJsonArray(key) : new JsonArray();
                for (JsonElement name : names) {
                    String className = pkg + "." + name.getAsString();
                    ClassNode mixin = read(className.replace('.', '/'));
                    if (targetsChunkMap(mixin)) {
                        onChunkMap.add(new SpawnCheckShortcut.MixinSource(className, mixin,
                                java.util.function.UnaryOperator.identity()));
                    }
                }
            }
        }
        assertEquals(true, onChunkMap.size() >= 4, "mixins found on ChunkMap: " + onChunkMap.size());
        assertEquals(List.of(), SpawnCheckShortcut.otherHandlers(onChunkMap));
    }

    private static boolean targetsChunkMap(ClassNode mixin) {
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

    @Test
    @DisplayName("on unless told verify or off; a shipyard chunk with no ship world is left to the method")
    void modesAndTheShipyardWithoutAWorld() {
        assertEquals(SpawnCheckShortcut.Mode.ON, SpawnCheckShortcut.mode("on"));
        assertEquals(SpawnCheckShortcut.Mode.ON, SpawnCheckShortcut.mode("anything"));
        assertEquals(SpawnCheckShortcut.Mode.VERIFY, SpawnCheckShortcut.mode(" Verify "));
        assertEquals(SpawnCheckShortcut.Mode.OFF, SpawnCheckShortcut.mode("off"));
        assertEquals(SpawnCheckShortcut.Mode.OFF, SpawnCheckShortcut.mode("false"));
        assertEquals(SpawnCheckShortcut.Known.LEFT_TO_THE_METHOD,
                SpawnCheckShortcut.classifyShipyard(null, 1, 2, "minecraft:overworld"));
    }

    private static List<String> targets(MethodNode handler) {
        List<String> found = new ArrayList<>();
        List<AnnotationNode> all = new ArrayList<>();
        if (handler.visibleAnnotations != null) {
            all.addAll(handler.visibleAnnotations);
        }
        if (handler.invisibleAnnotations != null) {
            all.addAll(handler.invisibleAnnotations);
        }
        for (AnnotationNode annotation : all) {
            collect(annotation.values, found);
        }
        return found;
    }

    private static void collect(List<Object> values, List<String> found) {
        if (values == null) {
            return;
        }
        for (int i = 1; i < values.size(); i += 2) {
            Object value = values.get(i);
            if (values.get(i - 1).equals("method")) {
                if (value instanceof List<?> list) {
                    list.forEach(each -> found.add(String.valueOf(each)));
                } else {
                    found.add(String.valueOf(value));
                }
            }
        }
    }

    private static List<String> calls(MethodNode method) {
        return StreamSupport.stream(method.instructions.spliterator(), false)
                .filter(MethodInsnNode.class::isInstance).map(MethodInsnNode.class::cast)
                .map(call -> call.owner + "." + call.name).toList();
    }

    private static MethodNode method(String name) throws IOException {
        return read("net/minecraft/server/level/ChunkMap").methods.stream()
                .filter(method -> method.name.equals(name)).findFirst().orElseThrow();
    }

    private static JsonObject json(String resource) throws IOException {
        try (InputStream input = SpawnCheckShortcutContractTest.class.getResourceAsStream("/" + resource)) {
            assertNotNull(input, resource);
            return JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static ClassNode read(String name) throws IOException {
        try (InputStream input = SpawnCheckShortcutContractTest.class.getResourceAsStream("/" + name + ".class")) {
            assertNotNull(input, name);
            ClassNode type = new ClassNode();
            new ClassReader(input).accept(type, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            return type;
        }
    }
}
