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
    private static final String HOOK = "voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/Hook.java";

    /** The modules the server side is made of. The two engine adapters and the two client modules are not here. */
    private static final List<String> SERVER_MODULES = List.of("voidcraft-model", "voidcraft-contract",
            "voidcraft-domain", "voidcraft-application", "voidcraft-persistence", "voidcraft-replication",
            "voidcraft-diagnostics", "voidcraft-adapter-fake", "voidcraft-adapter-fabric", "voidcraft-bootstrap");

    /** A string that carries the engine's registry namespace: an item id, a data path, a mod id. */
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
        Path root = work.resolve("modules");
        Path target = root.resolve(file);
        Files.createDirectories(target.getParent());
        Files.writeString(target, source, StandardCharsets.UTF_8);
        return BoundaryRuleCheck.analyse(rules, BoundaryRuleCheck.collectSources(root, rules.referenceRoots())).stream()
                .map(BoundaryRuleCheck.Violation::code).distinct().sorted().toList();
    }
}
