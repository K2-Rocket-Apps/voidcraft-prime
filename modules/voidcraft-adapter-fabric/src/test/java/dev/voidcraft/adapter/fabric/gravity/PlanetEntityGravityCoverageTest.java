package dev.voidcraft.adapter.fabric.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.jar.JarFile;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * ADR-0176 D6 promises one gravity for a planet's surface. Minecraft has no single place that applies it: each kind of
 * entity takes its own number off its own speed. This reads the pinned game's classes, finds every method that does,
 * and requires a mixin of {@code voidcraft.gravity.mixins.json} on each, so a kind cannot be forgotten.
 */
class PlanetEntityGravityCoverageTest {

    private static final Path CONFIG =
            Path.of("modules/voidcraft-bootstrap/src/main/resources/voidcraft.gravity.mixins.json");
    private static final String ENTITIES = "net/minecraft/world/entity/";

    @Test
    void everythingThatFallsInMinecraftIsScaledOnAPlanet() throws IOException {
        Set<String> falling = fallingMethods();
        // Read by hand from the pinned classes: a scan that found nothing would pass for the wrong reason.
        assertTrue(falling.contains(ENTITIES + "item/ItemEntity.tick"), falling.toString());
        assertTrue(falling.contains(ENTITIES + "LivingEntity.travel"), falling.toString());
        assertTrue(falling.contains(ENTITIES + "projectile/FishingHook.tick"), falling.toString());
        Set<String> missed = new TreeSet<>(falling);
        missed.removeAll(hooks().keySet());
        assertEquals(Set.of(), missed, "these fall at the Overworld's gravity on Luna and Mars");
    }

    @Test
    void everyNumberAHookScalesIsInTheMethodItNames() throws IOException {
        for (Map.Entry<String, List<Double>> hook : hooks().entrySet()) {
            int dot = hook.getKey().lastIndexOf('.');
            MethodNode method = read(hook.getKey().substring(0, dot)).methods.stream()
                    .filter(m -> m.name.equals(hook.getKey().substring(dot + 1))).findFirst().orElse(null);
            assertNotNull(method, hook.getKey());
            for (double number : hook.getValue()) {
                boolean found = false;
                for (AbstractInsnNode instruction : method.instructions) {
                    found |= instruction instanceof LdcInsnNode ldc && ldc.cst.equals(number);
                }
                assertTrue(found, hook.getKey() + " holds no " + number);
            }
        }
    }

    /** Every method of an entity class that decides its own fall: it asks isNoGravity and sets a speed. */
    private static Set<String> fallingMethods() throws IOException {
        Set<String> found = new TreeSet<>();
        var url = PlanetEntityGravityCoverageTest.class.getResource("/" + ENTITIES + "Entity.class");
        assertNotNull(url);
        List<String> classes;
        try (JarFile jar = new JarFile(((JarURLConnection) url.openConnection()).getJarFile().getName())) {
            classes = Collections.list(jar.entries()).stream().map(entry -> entry.getName())
                    .filter(name -> name.startsWith(ENTITIES) && name.endsWith(".class"))
                    .map(name -> name.substring(0, name.length() - ".class".length())).toList();
        }
        for (String name : classes) {
            for (MethodNode method : read(name).methods) {
                if (calls(method, "isNoGravity") && calls(method, "setDeltaMovement")) {
                    found.add(name + "." + method.name);
                }
            }
        }
        // The one kind that falls without asking: a hook in the air always does.
        found.add(ENTITIES + "projectile/FishingHook.tick");
        return found;
    }

    private static boolean calls(MethodNode method, String name) {
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call && call.name.equals(name)) {
                return true;
            }
        }
        return false;
    }

    /** What the config's mixins hook: "class.method" to the numbers they scale there. */
    private static Map<String, List<Double>> hooks() throws IOException {
        Map<String, List<Double>> hooks = new TreeMap<>();
        var config = JsonParser.parseString(Files.readString(CONFIG)).getAsJsonObject();
        String root = config.get("package").getAsString().replace('.', '/') + "/";
        for (var name : config.getAsJsonArray("mixins")) {
            ClassNode mixin = read(root + name.getAsString());
            List<String> targets = new ArrayList<>();
            for (Object target : values(annotation(mixin.invisibleAnnotations, "Lorg/spongepowered/asm/mixin/Mixin;"),
                    "value")) {
                targets.add(((Type) target).getInternalName());
            }
            for (MethodNode handler : mixin.methods) {
                for (AnnotationNode hook : handler.visibleAnnotations == null ? List.<AnnotationNode>of()
                        : handler.visibleAnnotations) {
                    List<Double> numbers = new ArrayList<>();
                    for (Object at : values(hook, "at")) {
                        for (Object arg : values((AnnotationNode) at, "args")) {
                            if (arg.toString().startsWith("doubleValue=")) {
                                numbers.add(Double.parseDouble(arg.toString().substring("doubleValue=".length())));
                            }
                        }
                    }
                    for (Object method : values(hook, "method")) {
                        for (String target : targets) {
                            hooks.computeIfAbsent(target + "." + method.toString().replaceAll("\\(.*", ""),
                                    key -> new ArrayList<>()).addAll(numbers);
                        }
                    }
                }
            }
        }
        return hooks;
    }

    private static AnnotationNode annotation(List<AnnotationNode> all, String type) {
        return all.stream().filter(node -> node.desc.equals(type)).findFirst().orElseThrow();
    }

    private static List<?> values(AnnotationNode node, String name) {
        for (int i = 0; node.values != null && i < node.values.size(); i += 2) {
            if (node.values.get(i).equals(name)) {
                Object value = node.values.get(i + 1);
                return value instanceof List<?> list ? list : List.of(value);
            }
        }
        return List.of();
    }

    private static ClassNode read(String name) throws IOException {
        try (InputStream input = PlanetEntityGravityCoverageTest.class.getResourceAsStream("/" + name + ".class")) {
            assertNotNull(input, name);
            ClassNode node = new ClassNode();
            new ClassReader(input).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            return node;
        }
    }
}
