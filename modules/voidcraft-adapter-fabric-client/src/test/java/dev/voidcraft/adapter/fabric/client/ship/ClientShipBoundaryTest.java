package dev.voidcraft.adapter.fabric.client.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.VoidcraftClientBootstrap;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Only {@code VsClientShipEngine} may tie the client to a ship engine. Everything else in the two client modules asks
 * {@code ClientShips.engine()}, so replacing Valkyrien Skies changes one class and not the renderers, consoles,
 * cameras and sounds that draw ships.
 *
 * <p>ADR-0002's module gates hold the shipped code to this. They let a test name what it checks and take a comment for
 * prose, and here neither may name the engine, so this scan reads both. The source scan reads every file whole, so an
 * import, a fully qualified name, a mixin target written as a string and a stale comment all count. The class scan
 * reads the compiled constant pools, which also hold the types the compiler inferred and no source file spells out.
 */
class ClientShipBoundaryTest {

    /** Written in two pieces, so that this file is not itself an offender. */
    private static final String ENGINE = "valkyrien" + "skies";
    private static final String ENGINE_ADAPTER = "dev.voidcraft.adapter." + "vs";

    /** The engine by any name it can be reached by: its packages, its mod id, or Voidcraft's adapters for it. */
    private static final Pattern NAMES_THE_ENGINE =
            Pattern.compile("(?i:" + ENGINE + ")|" + ENGINE_ADAPTER.replace(".", "[./]") + "\\b");

    /** The one class allowed to name the engine's adapter. */
    private static final String BINDING = "dev/voidcraft/adapter/fabric/client/ship/VsClientShipEngine";

    /** Pictures, sounds and meshes hold no names. Everything else is read, so a new kind of text file is not missed. */
    private static final List<String> BINARY_ENDINGS = List.of(".png", ".ogg", ".vmesh");

    private static final Path MODULES = Path.of("modules");
    private static final List<String> CLIENT_MODULES = List.of("voidcraft-adapter-fabric-client", "voidcraft-client");
    private static final List<String> CLIENT_PACKAGES =
            List.of("dev/voidcraft/adapter/fabric/client", "dev/voidcraft/client");

    @Test
    @DisplayName("no client source, test or resource names the ship engine outside the binding")
    void onlyTheBindingNamesTheEngineInSource() throws IOException {
        for (String module : CLIENT_MODULES) {
            assertTrue(textFiles(MODULES.resolve(module).resolve("src")).size() > 100, module + " was not scanned");
        }
        List<String> offenders = sourceOffenders(MODULES);
        assertEquals(List.of(), offenders, offenders.size() + " files name the ship engine or its adapter; ask "
                + "ClientShips.engine() instead:\n" + String.join("\n", offenders) + "\n");
    }

    @Test
    @DisplayName("no compiled client class links to the ship engine outside the binding")
    void onlyTheBindingLinksToTheEngineInBytecode() throws IOException, URISyntaxException {
        Path classes = Path.of(VoidcraftClientBootstrap.class.getProtectionDomain().getCodeSource().getLocation()
                .toURI());
        for (String root : CLIENT_PACKAGES) {
            assertTrue(classFiles(classes.resolve(root)).size() > 100, root + " was not scanned");
        }
        List<String> offenders = classOffenders(classes);
        assertEquals(List.of(), offenders, offenders.size() + " classes link to the ship engine or its adapter:\n"
                + String.join("\n", offenders) + "\n");
    }

    @Test
    @DisplayName("the binding exists, is one class, and is what the exemption is for")
    void theBindingIsOneClassThatNeedsItsExemption() throws IOException {
        Path source = MODULES.resolve("voidcraft-adapter-fabric-client/src/main/java").resolve(BINDING + ".java");
        assertTrue(Files.exists(source), source + " does not exist");
        assertTrue(NAMES_THE_ENGINE.matcher(read(source)).find(), "the binding no longer names an engine; drop it");
    }

    @Test
    @DisplayName("the source scan reports an import, a qualified name, a string, a comment and a resource")
    void theSourceScanBites(@TempDir Path modules) throws IOException {
        String fabricClient = "voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/";
        write(modules, fabricClient + "Imports.java", "import " + ENGINE_ADAPTER + ".client.shield.Held;\n");
        write(modules, fabricClient + "StaticImport.java", "import static " + ENGINE_ADAPTER + ".client.Held.of;\n");
        write(modules, fabricClient + "Qualified.java", "class Qualified {\n    long id = " + ENGINE_ADAPTER
                + ".client.shield.Held.id();\n}\n");
        write(modules, fabricClient + "MixinTarget.java", "@Mixin(targets = \"org." + ENGINE + ".mod.Thing\")\n");
        write(modules, fabricClient + "Descriptor.java", "String at = \"Lorg/" + ENGINE + "/mod/Thing;a()V\";\n");
        write(modules, fabricClient + "Comment.java", "/** Mirrors {@code " + ENGINE_ADAPTER + ".client.Held}. */\n");
        write(modules, "voidcraft-client/src/main/java/dev/voidcraft/client/Presentation.java",
                "Valkyrien" + "Skies.api();\n");
        write(modules, "voidcraft-client/src/test/java/dev/voidcraft/client/PresentationTest.java",
                "// a test is held to it too: " + ENGINE_ADAPTER + ";\n");
        write(modules, "voidcraft-client/src/main/resources/voidcraft.client.mixins.json",
                "{\"package\": \"" + ENGINE_ADAPTER + ".client.mixin\"}\n");
        // No kind of text file is left out, nor one without an ending. Only what holds no text is.
        String resources = "voidcraft-client/src/main/resources/";
        List<String> texts = List.of("META-INF/services/dev.voidcraft.client.Engine", "engine.json5", "engine.kt",
                "engine.md", "engine.toml", "pack.mcmeta");
        for (String text : texts) {
            write(modules, resources + text, "engine = " + ENGINE_ADAPTER + ".client.Held\n");
        }
        write(modules, resources + "picture.png", ENGINE);
        // None of these name it: prose, a longer package, another module, and the binding itself.
        write(modules, fabricClient + "Prose.java", "// Valkyrien Skies draws her blocks\n");
        write(modules, fabricClient + "LongerPackage.java", "import " + ENGINE_ADAPTER + "other.Held;\n");
        write(modules, "voidcraft-adapter-vs-client/src/main/java/Held.java", "package " + ENGINE_ADAPTER + ".client;");
        write(modules, "voidcraft-adapter-fabric-client/src/main/java/" + BINDING + ".java",
                "import " + ENGINE_ADAPTER + ".client.shield.Held;\n");

        List<String> expected = new ArrayList<>(texts.stream().map(text -> resources + text + ":1").toList());
        expected.addAll(List.of(
                fabricClient + "Comment.java:1",
                fabricClient + "Descriptor.java:1",
                fabricClient + "Imports.java:1",
                fabricClient + "MixinTarget.java:1",
                fabricClient + "Qualified.java:2",
                fabricClient + "StaticImport.java:1",
                "voidcraft-client/src/main/java/dev/voidcraft/client/Presentation.java:1",
                "voidcraft-client/src/main/resources/voidcraft.client.mixins.json:1",
                "voidcraft-client/src/test/java/dev/voidcraft/client/PresentationTest.java:1"));
        assertEquals(expected.stream().sorted().toList(), sourceOffenders(modules).stream().sorted().toList());
    }

    @Test
    @DisplayName("the class scan reports a type the compiler inferred and no source names")
    void theClassScanBites(@TempDir Path work) throws IOException {
        Path sources = work.resolve("src");
        Path held = write(sources, "Held.java", "package " + ENGINE_ADAPTER + ".client;\n"
                + "public class Held { public long id; }\n");
        Path maker = write(sources, "Maker.java", "package dev.voidcraft.between;\n"
                + "public class Maker { public static " + ENGINE_ADAPTER + ".client.Held make() { return null; } }\n");
        Path inferred = write(sources, "Inferred.java", "package dev.voidcraft.client;\n"
                + "class Inferred { long id() { var held = dev.voidcraft.between.Maker.make(); return held.id; } }\n");
        Path clean = write(sources, "Clean.java", "package dev.voidcraft.client;\nclass Clean { long id; }\n");
        Path classes = Files.createDirectories(work.resolve("classes"));
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", classes.toString(),
                held.toString(), maker.toString(), inferred.toString(), clean.toString()));

        assertTrue(!NAMES_THE_ENGINE.matcher(read(inferred)).find(), "the source scan cannot see this one");
        assertEquals(List.of("dev/voidcraft/client/Inferred.class"), classOffenders(classes));
    }

    /** Every file of the client modules under a modules directory that names the engine, with the lines that do. */
    private static List<String> sourceOffenders(Path modules) throws IOException {
        List<String> offenders = new ArrayList<>();
        for (String module : CLIENT_MODULES) {
            for (Path file : textFiles(modules.resolve(module).resolve("src"))) {
                String path = modules.relativize(file).toString().replace('\\', '/');
                if (path.endsWith("/src/main/java/" + BINDING + ".java")) {
                    continue;
                }
                List<String> lines = read(file).lines().toList();
                List<String> hits = new ArrayList<>();
                for (int line = 0; line < lines.size(); line++) {
                    if (NAMES_THE_ENGINE.matcher(lines.get(line)).find()) {
                        hits.add(Integer.toString(line + 1));
                    }
                }
                if (!hits.isEmpty()) {
                    offenders.add(path + ":" + String.join(",", hits));
                }
            }
        }
        return offenders;
    }

    /** Every compiled client class whose constant pool names the engine; pool strings are stored as plain UTF-8. */
    private static List<String> classOffenders(Path classes) throws IOException {
        List<String> offenders = new ArrayList<>();
        for (String root : CLIENT_PACKAGES) {
            for (Path file : classFiles(classes.resolve(root))) {
                String path = classes.relativize(file).toString().replace('\\', '/');
                if (!path.equals(BINDING + ".class") && !path.startsWith(BINDING + "$")
                        && NAMES_THE_ENGINE.matcher(read(file)).find()) {
                    offenders.add(path);
                }
            }
        }
        return offenders;
    }

    private static List<Path> textFiles(Path root) throws IOException {
        return files(root, name -> BINARY_ENDINGS.stream().noneMatch(name::endsWith));
    }

    private static List<Path> classFiles(Path root) throws IOException {
        return files(root, name -> name.endsWith(".class"));
    }

    private static List<Path> files(Path root, Predicate<String> named) throws IOException {
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(Files::isRegularFile)
                    .filter(file -> named.test(file.getFileName().toString()))
                    .sorted().toList();
        }
    }

    /** Byte for byte, so that a class file can be searched as text and no odd byte in a source can stop the scan. */
    private static String read(Path file) throws IOException {
        return new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
    }

    private static Path write(Path root, String path, String text) throws IOException {
        Path file = root.resolve(path);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, text);
    }
}
