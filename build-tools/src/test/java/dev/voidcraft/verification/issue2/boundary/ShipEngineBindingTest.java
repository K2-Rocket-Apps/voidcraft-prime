package dev.voidcraft.verification.issue2.boundary;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * One package binds Voidcraft to the ship engine it plays on, and nothing else on the server side knows which engine
 * that is. A second engine is then added by writing a second binding, not by editing every hook that asks where a
 * ship is.
 *
 * <p>The first test reads the shipped tree. The rest seed the defect into a small tree, because a scan that has never
 * been seen to fail proves nothing about the tree it passes.
 */
final class ShipEngineBindingTest {

    /** The one package that may name the engine adapter. */
    private static final String BINDING = "dev.voidcraft.bootstrap.engine.vs";
    private static final String CODE = "SHIP_ENGINE_OUTSIDE_BINDING";
    /** The engine's registry namespace, where it is not part of a package name. */
    private static final String NAMESPACE_CODE = "SHIP_ENGINE_NAMESPACE";
    private static final String RESOURCES = "voidcraft-bootstrap/src/main/resources/";
    private static final String HOOK = "voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/Hook.java";

    /** The modules the server side is made of. The two engine adapters and the two client modules are not here. */
    private static final List<String> SERVER_MODULES = List.of("voidcraft-model", "voidcraft-contract",
            "voidcraft-domain", "voidcraft-application", "voidcraft-persistence", "voidcraft-replication",
            "voidcraft-diagnostics", "voidcraft-engine", "voidcraft-adapter-fake", "voidcraft-adapter-fabric",
            "voidcraft-bootstrap");

    /**
     * A string that carries the engine's registry namespace: an item id, a data path, a mod id. This reads one source
     * line at a time, so it is only the quick answer with a line number; the bytecode gate reads the strings the
     * compiler wrote.
     */
    private static final Pattern NAMESPACE_IN_STRING = Pattern.compile("\"[^\"]*valkyrienskies[^\"]*\"");

    private static ModuleRules rules;

    @BeforeAll
    static void loadRules() throws IOException {
        rules = ModuleRules.parse(Path.of(System.getProperty("voidcraft.moduleRules")));
    }

    @Test
    void nothingOutsideTheBindingNamesTheEngineInTheShippedTree() throws IOException {
        Path modules = Path.of(System.getProperty("voidcraft.moduleSources"));
        Map<String, List<String>> offenders = new TreeMap<>();
        int scanned = 0;
        for (SourceUnit unit : BoundaryRuleCheck.collectSources(modules, rules.referenceRoots())) {
            if (SERVER_MODULES.stream().noneMatch(m -> unit.relativePath().startsWith(m + "/src/main/java/"))) {
                continue;
            }
            scanned++;
            if (ModuleRules.prefixMatches(BINDING, unit.declaredPackage())) {
                continue;
            }
            Map<String, Integer> named = new LinkedHashMap<>();
            for (SourceUnit.Reference reference : unit.references()) {
                if (namesTheEngine(reference.symbol())) {
                    named.putIfAbsent(reference.symbol(), reference.line());
                }
            }
            List<String> lines = Files.readAllLines(unit.path(), StandardCharsets.UTF_8);
            for (int index = 0; index < lines.size(); index++) {
                if (!lines.get(index).trim().startsWith("*") && NAMESPACE_IN_STRING.matcher(lines.get(index)).find()) {
                    named.putIfAbsent("the valkyrienskies namespace", index + 1);
                }
            }
            if (!named.isEmpty()) {
                offenders.put(unit.relativePath(), named.entrySet().stream()
                        .map(each -> each.getKey() + " (line " + each.getValue() + ")").toList());
            }
        }
        assertTrue(scanned > 1_000, "the scan must have read the shipped tree, not an empty one: " + scanned);
        StringBuilder listing = new StringBuilder(offenders.size() + " files outside " + BINDING
                + " name the ship engine:");
        offenders.forEach((file, names) -> listing.append("\n  ").append(file).append(": ").append(names));
        assertEquals(0, offenders.size(), listing.toString());
    }

    @Test
    void anImportOfTheAdapterOutsideTheBindingIsRefused(@TempDir Path work) throws IOException {
        assertEquals(List.of(CODE), codesFor(work, HOOK,
                "package dev.voidcraft.bootstrap;\n"
                        + "import dev.voidcraft.adapter.vs.VsShipAdapter;\n"
                        + "final class Hook { }\n"));
    }

    @Test
    void aFullyQualifiedNameOutsideTheBindingIsRefused(@TempDir Path work) throws IOException {
        assertEquals(List.of(CODE), codesFor(work, HOOK,
                "package dev.voidcraft.bootstrap;\n"
                        + "final class Hook {\n"
                        + "    Object bodies = new dev.voidcraft.adapter.vs.VsCollisionBodies(null, null);\n"
                        + "}\n"));
    }

    @Test
    void aClassNameInAStringOutsideTheBindingIsRefused(@TempDir Path work) throws IOException {
        assertEquals(List.of(CODE), codesFor(work, HOOK,
                "package dev.voidcraft.bootstrap;\n"
                        + "final class Hook {\n"
                        + "    String name = \"dev.voidcraft.adapter.vs.VsShipAdapter\";\n"
                        + "}\n"));
    }

    @Test
    void theClientHalfOfTheAdapterIsRefusedInTheCompositionRootToo(@TempDir Path work) throws IOException {
        assertEquals(List.of(CODE), codesFor(work, HOOK,
                "package dev.voidcraft.bootstrap;\n"
                        + "import dev.voidcraft.adapter.vs.client.VsClientShipTransforms;\n"
                        + "final class Hook { }\n"));
    }

    @Test
    void theBindingItselfIsNamedOnlyByTheEnginePackage(@TempDir Path work) throws IOException {
        assertEquals(List.of(CODE), codesFor(work, HOOK,
                "package dev.voidcraft.bootstrap;\n"
                        + "import dev.voidcraft.bootstrap.engine.vs.VsShipEngine;\n"
                        + "final class Hook { }\n"));
        assertEquals(List.of(), codesFor(work.resolve("selector"),
                "voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/engine/ShipEngines.java",
                "package dev.voidcraft.bootstrap.engine;\n"
                        + "import dev.voidcraft.bootstrap.engine.vs.VsShipEngine;\n"
                        + "final class ShipEngines { }\n"));
    }

    @Test
    void theBindingMayNameTheAdapterButNeverTheEngineItself(@TempDir Path work) throws IOException {
        assertEquals(List.of("VS_OUTSIDE_ADAPTER"), codesFor(work,
                "voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/engine/vs/VsShipEngine.java",
                "package dev.voidcraft.bootstrap.engine.vs;\n"
                        + "import dev.voidcraft.adapter.vs.VsShipAdapter;\n"
                        + "import org.valkyrienskies.mod.api.ValkyrienSkies;\n"
                        + "final class VsShipEngine { }\n"));
    }

    @Test
    void aPackageThatOnlyLooksLikeTheBindingIsRefused(@TempDir Path work) throws IOException {
        assertEquals(List.of(CODE), codesFor(work,
                "voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/engine/vsextra/Hook.java",
                "package dev.voidcraft.bootstrap.engine.vsextra;\n"
                        + "import dev.voidcraft.adapter.vs.VsShipAdapter;\n"
                        + "final class Hook { }\n"));
    }

    @Test
    void aNewPackageBelowTheBindingIsRefused(@TempDir Path work) throws IOException {
        assertEquals(List.of(CODE), codesFor(work,
                "voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/engine/vs/hooks/Hook.java",
                "package dev.voidcraft.bootstrap.engine.vs.hooks;\n"
                        + "import dev.voidcraft.adapter.vs.VsShipAdapter;\n"
                        + "final class Hook { }\n"));
    }

    @Test
    void onlyTheSelectorClassMayNameTheBinding(@TempDir Path work) throws IOException {
        assertEquals(List.of(CODE), codesFor(work.resolve("package"),
                "voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/engine/other/Hook.java",
                "package dev.voidcraft.bootstrap.engine.other;\n"
                        + "import dev.voidcraft.bootstrap.engine.vs.VsShipEngine;\n"
                        + "final class Hook { }\n"));
        assertEquals(List.of(CODE), codesFor(work.resolve("class"),
                "voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/engine/ShipEnginesToo.java",
                "package dev.voidcraft.bootstrap.engine;\n"
                        + "import dev.voidcraft.bootstrap.engine.vs.VsShipEngine;\n"
                        + "final class ShipEnginesToo { }\n"));
    }

    @Test
    void theClassesOfTheBindingMayNameEachOther(@TempDir Path work) throws IOException {
        assertEquals(List.of(), codesFor(work,
                "voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/engine/vs/VsShipWorld.java",
                "package dev.voidcraft.bootstrap.engine.vs;\n"
                        + "import dev.voidcraft.bootstrap.engine.vs.VsShipPlates;\n"
                        + "final class VsShipWorld { }\n"));
    }

    @Test
    void aServicesFileNamingTheAdapterIsRefused(@TempDir Path work) throws IOException {
        assertEquals(List.of(CODE), codesForResource(work,
                RESOURCES + "META-INF/services/dev.voidcraft.bootstrap.engine.ShipEngine",
                "dev.voidcraft.adapter.vs.VsShipAdapter\n"));
    }

    @Test
    void aSecondMixinConfigInTheAdaptersPackageIsRefused(@TempDir Path work) throws IOException {
        assertEquals(List.of(CODE), codesForResource(work, RESOURCES + "voidcraft.hooks.mixins.json",
                "{\"package\": \"dev.voidcraft.adapter.vs.mixin\", \"mixins\": [\"HookMixin\"]}\n"));
    }

    @Test
    void anEntrypointNamingTheAdapterIsRefused(@TempDir Path work) throws IOException {
        // The mod metadata may say which engine the game depends on. That does not let it start the engine's classes.
        assertEquals(List.of(CODE), codesForResource(work, RESOURCES + "fabric.mod.json",
                "{\"entrypoints\": {\"main\": [\"dev.voidcraft.adapter.vs.VsEntrypoint\"]}}\n"));
    }

    @Test
    void theSlashFormInAResourceIsRefused(@TempDir Path work) throws IOException {
        assertEquals(List.of(CODE), codesForResource(work.resolve("adapter"), RESOURCES + "voidcraft.accesswidener",
                "accessible class dev/voidcraft/adapter/vs/VsShipAdapter\n"));
        assertEquals(List.of("VS_OUTSIDE_ADAPTER"), codesForResource(work.resolve("engine"),
                RESOURCES + "voidcraft.accesswidener",
                "accessible class org/valkyrienskies/core/api/ships/ServerShip\n"));
    }

    @Test
    void aDataFileNamingTheEnginesNamespaceIsRefused(@TempDir Path work) throws IOException {
        assertEquals(List.of(NAMESPACE_CODE), codesForResource(work.resolve("named"),
                RESOURCES + "data/voidcraft/recipes/plate.json", "{\"item\": \"valkyrienskies:ship_assembler\"}\n"));
        assertEquals(List.of(NAMESPACE_CODE), codesForResource(work.resolve("capital"),
                RESOURCES + "data/voidcraft/recipes/plate.json", "{\"mod\": \"ValkyrienSkies\"}\n"));
        assertEquals(List.of(NAMESPACE_CODE), codesForResource(work.resolve("texture"),
                "voidcraft-adapter-fabric/src/main/resources/assets/valkyrienskies/textures/plate.png", "pixels"));
        assertEquals(List.of(NAMESPACE_CODE), codesForResource(work.resolve("folder"),
                "voidcraft-adapter-fabric/src/main/resources/data/valkyrienskies/vs_mass/plate.json", "[]\n"));
    }

    @Test
    void aResourceOfAnyKindIsRead(@TempDir Path work) throws IOException {
        for (String name : List.of("engine.toml", "engine.json5", "engine.properties", "pack.mcmeta", "engine",
                "engine.md", "assets/voidcraft/shaders/engine.fsh")) {
            assertEquals(List.of(NAMESPACE_CODE), codesForResource(work.resolve(name.replace('/', '-')),
                    RESOURCES + name, "engine = valkyrienskies\n"), name);
        }
    }

    @Test
    void theResourcesTheEngineNeedsTodayAreAllowedByName(@TempDir Path work) throws IOException {
        assertEquals(List.of(), codesForResource(work.resolve("mixins"), RESOURCES + "voidcraft.mixins.json",
                "{\"package\": \"dev.voidcraft.adapter.vs.mixin\", \"mixins\": [\"LevelBlockChangeMixin\"]}\n"));
        assertEquals(List.of(), codesForResource(work.resolve("pace"), RESOURCES + "voidcraft.unload-pace.mixins.json",
                "{\"package\": \"dev.voidcraft.adapter.vs.mixin\", \"mixins\": [\"ChunkMapUnloadPaceMixin\"]}\n"));
        assertEquals(List.of(), codesForResource(work.resolve("spawn"), RESOURCES + "voidcraft.spawn-check.mixins.json",
                "{\"package\": \"dev.voidcraft.adapter.vs.mixin\", \"mixins\": [\"ChunkMapSpawnCheckInvoker\", "
                        + "\"ChunkMapSpawnCheckMixin\"]}\n"));
        assertEquals(List.of(), codesForResource(work.resolve("metadata"), RESOURCES + "fabric.mod.json",
                "{\"depends\": {\"valkyrienskies\": \"*\"}}\n"));
        assertEquals(List.of(), codesForResource(work.resolve("mass"),
                RESOURCES + "data/valkyrienskies/vs_mass/plate.json", "[{\"block\": \"voidcraft:plate\"}]\n"));
        assertEquals(List.of(), codesForResource(work.resolve("test"),
                "voidcraft-bootstrap/src/test/resources/plate.json", "{\"item\": \"valkyrienskies:x\"}\n"));
    }

    /** An exception nobody needs any more is a hole, and the removal of an engine is when they are left behind. */
    @Test
    void everyResourceTheRulesExceptIsStillInTheShippedTree() throws IOException {
        Path modules = Path.of(System.getProperty("voidcraft.moduleSources"));
        List<String> excepted = Files.readAllLines(Path.of(System.getProperty("voidcraft.moduleRules"))).stream()
                .map(line -> line.trim().split("\\s+"))
                .filter(words -> words.length > 3 && (words[0].equals("confine") || words[0].equals("permit-text")))
                .filter(words -> words[3].contains("/"))
                .map(words -> words[1] + "/" + words[3]).toList();
        assertTrue(excepted.size() >= 4, "the rules except the mixin config, the metadata and the data files: "
                + excepted);
        assertEquals(List.of(), excepted.stream().filter(path -> Files.notExists(modules.resolve(path))).toList());
    }

    @Test
    void onlyTheClientBindingMayNameTheAdapter(@TempDir Path work) throws IOException {
        String client = "voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/";
        String use = "import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;\n";
        assertEquals(List.of(CODE), codesFor(work.resolve("renderer"), client + "ShieldRenderer.java",
                "package dev.voidcraft.adapter.fabric.client;\n" + use + "final class ShieldRenderer { }\n"));
        // The same package is not enough: the binding is one class.
        assertEquals(List.of(CODE), codesFor(work.resolve("beside"), client + "ship/ClientShips.java",
                "package dev.voidcraft.adapter.fabric.client.ship;\n" + use + "final class ClientShips { }\n"));
        assertEquals(List.of(), codesFor(work.resolve("binding"), client + "ship/VsClientShipEngine.java",
                "package dev.voidcraft.adapter.fabric.client.ship;\n" + use + "final class VsClientShipEngine { }\n"));
    }

    @Test
    void thePresentationModuleMayNotNameTheAdapterAtAll(@TempDir Path work) throws IOException {
        assertEquals(List.of("DISALLOWED_MODULE_DEPENDENCY"), codesFor(work,
                "voidcraft-client/src/main/java/dev/voidcraft/client/ship/VsClientShipEngine.java",
                "package dev.voidcraft.client.ship;\n"
                        + "import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;\n"
                        + "final class VsClientShipEngine { }\n"));
    }

    @Test
    void aClientMixinConfigInTheAdaptersPackageIsRefused(@TempDir Path work) throws IOException {
        String config = "{\"package\": \"dev.voidcraft.adapter.vs.client.mixin\", \"client\": [\"HookMixin\"]}\n";
        assertEquals(List.of(CODE), codesForResource(work.resolve("fabric"),
                "voidcraft-adapter-fabric-client/src/main/resources/voidcraft.hooks.mixins.json", config));
        assertEquals(List.of("DISALLOWED_MODULE_DEPENDENCY"), codesForResource(work.resolve("presentation"),
                "voidcraft-client/src/main/resources/voidcraft.hooks.mixins.json", config));
    }

    @Test
    void aTestMayStillNameTheAdapter(@TempDir Path work) throws IOException {
        assertEquals(List.of(), codesFor(work,
                "voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/HookTest.java",
                "package dev.voidcraft.bootstrap;\n"
                        + "import dev.voidcraft.adapter.vs.VsShipAdapter;\n"
                        + "final class HookTest { }\n"));
    }

    @Test
    void theFabricAdapterAndAnInwardModuleWereAlreadyRefused(@TempDir Path work) throws IOException {
        assertEquals(List.of("DISALLOWED_MODULE_DEPENDENCY", "VS_OUTSIDE_ADAPTER"), codesFor(work,
                "voidcraft-adapter-fabric/src/main/java/dev/voidcraft/adapter/fabric/Hook.java",
                "package dev.voidcraft.adapter.fabric;\n"
                        + "import dev.voidcraft.adapter.vs.VsShipAdapter;\n"
                        + "import org.valkyrienskies.mod.api.ValkyrienSkies;\n"
                        + "final class Hook { }\n"));
        assertEquals(List.of("DISALLOWED_MODULE_DEPENDENCY", "VS_OUTSIDE_ADAPTER"), codesFor(work.resolve("inward"),
                "voidcraft-domain/src/main/java/dev/voidcraft/domain/Hook.java",
                "package dev.voidcraft.domain;\n"
                        + "final class Hook {\n"
                        + "    dev.voidcraft.adapter.vs.VsShipAdapter ships;\n"
                        + "    org.valkyrienskies.core.api.ships.ServerShip ship;\n"
                        + "}\n"));
    }

    private static boolean namesTheEngine(String symbol) {
        return ModuleRules.prefixMatches("dev.voidcraft.adapter.vs", symbol)
                || ModuleRules.prefixMatches("org.valkyrienskies", symbol);
    }

    private static List<String> codesFor(Path work, String file, String source) throws IOException {
        Path root = write(work, file, source);
        return codesOf(BoundaryRuleCheck.analyse(rules,
                BoundaryRuleCheck.collectSources(root, rules.referenceRoots())));
    }

    private static List<String> codesForResource(Path work, String file, String text) throws IOException {
        Path root = write(work, file, text);
        return codesOf(BoundaryRuleCheck.analyseResources(rules, root, BoundaryRuleCheck.collectResources(root)));
    }

    /** Writes one file of a small modules tree and returns the tree's root. */
    private static Path write(Path work, String file, String text) throws IOException {
        Path root = work.resolve("modules");
        Path target = root.resolve(file);
        Files.createDirectories(target.getParent());
        Files.writeString(target, text, StandardCharsets.UTF_8);
        return root;
    }

    private static List<String> codesOf(List<BoundaryRuleCheck.Violation> violations) {
        return violations.stream().map(BoundaryRuleCheck.Violation::code).distinct().sorted().toList();
    }
}
