package dev.voidcraft.verification.issue2.boundary;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Our own ship engine is plain Java (ADR-0183): it may use the shared model and Java, and nothing of the game. In
 * Phase 2 nothing of the game may use it either. Each test plants one line that breaks the rule and sees it refused.
 */
final class EngineModuleBoundaryTest {

    private static final String ENGINE = "voidcraft-engine/src/main/java/dev/voidcraft/engine/Planted.java";

    private static ModuleRules rules;

    @BeforeAll
    static void loadRules() throws IOException {
        rules = ModuleRules.parse(Path.of(System.getProperty("voidcraft.moduleRules")));
    }

    @Test
    void theEngineMayUseTheModelAndJava(@TempDir Path work) throws IOException {
        assertEquals(List.of(), engineNaming(work, "dev.voidcraft.model.space.BlockCell"));
        assertEquals(List.of(), engineNaming(work, "java.util.Arrays"));
    }

    @Test
    void theEngineMayNotNameTheGame(@TempDir Path work) throws IOException {
        assertEquals(List.of("MINECRAFT_OUTSIDE_PLATFORM"), engineNaming(work, "net.minecraft.world.level.Level"));
        assertEquals(List.of("FABRIC_OUTSIDE_PLATFORM"), engineNaming(work, "net.fabricmc.api.ModInitializer"));
        assertEquals(List.of("VS_OUTSIDE_ADAPTER"), engineNaming(work, "org.valkyrienskies.mod.api.ValkyrienSkies"));
        assertEquals(List.of("UNDECLARED_EXTERNAL"), engineNaming(work, "org.joml.Vector3d"));
    }

    @Test
    void theEngineMayNotNameAnotherVoidcraftModule(@TempDir Path work) throws IOException {
        for (String type : List.of("dev.voidcraft.domain.damage.MechanicalMaterialCatalog",
                "dev.voidcraft.contract.ship.ShipCommand", "dev.voidcraft.adapter.vs.VsShipAdapter",
                "dev.voidcraft.adapter.fake.FakeShipPhysicsAdapter", "dev.voidcraft.bootstrap.VoidcraftMod")) {
            assertEquals(List.of("DISALLOWED_MODULE_DEPENDENCY"), engineNaming(work, type), type);
        }
    }

    @Test
    void noOtherModuleMayNameTheEngine(@TempDir Path work) throws IOException {
        for (String module : List.of("model", "contract", "domain", "application", "persistence", "replication",
                "diagnostics", "client")) {
            assertEquals(List.of("DISALLOWED_MODULE_DEPENDENCY"), codesFor(work.resolve(module),
                    "voidcraft-" + module + "/src/main/java/dev/voidcraft/" + module + "/Planted.java",
                    "package dev.voidcraft." + module + ";\nimport dev.voidcraft.engine.EngineRegion;\n"
                            + "final class Planted { }\n"), module);
        }
    }

    @Test
    void theGameMayNotUseTheEngineYetAndItsTestsMay(@TempDir Path work) throws IOException {
        String use = "package dev.voidcraft.bootstrap;\nimport dev.voidcraft.engine.EngineRegion;\n";
        assertEquals(List.of("OWN_ENGINE_NOT_IN_USE"), codesFor(work.resolve("main"),
                "voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/Planted.java",
                use + "final class Planted { }\n"));
        assertEquals(List.of(), codesFor(work.resolve("test"),
                "voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/PlantedTest.java",
                use + "final class PlantedTest { }\n"));
    }

    @Test
    void theEngineModuleHasSourcesForTheRulesToRead() throws IOException {
        Path sources = Path.of(System.getProperty("voidcraft.moduleSources"), "voidcraft-engine", "src", "main",
                "java");
        assertTrue(Files.isDirectory(sources), "no sources at " + sources);
        try (Stream<Path> files = Files.walk(sources)) {
            assertFalse(files.noneMatch(file -> file.toString().endsWith(".java")), "no classes in " + sources);
        }
    }

    private static List<String> engineNaming(Path work, String type) throws IOException {
        return codesFor(work.resolve(type), ENGINE, "package dev.voidcraft.engine;\nimport " + type + ";\n"
                + "final class Planted { }\n");
    }

    private static List<String> codesFor(Path work, String file, String source) throws IOException {
        Path root = work.resolve("modules");
        Path target = root.resolve(file);
        Files.createDirectories(target.getParent());
        Files.writeString(target, source, StandardCharsets.UTF_8);
        return BoundaryRuleCheck.analyse(rules, BoundaryRuleCheck.collectSources(root, rules.referenceRoots()))
                .stream().map(BoundaryRuleCheck.Violation::code).distinct().sorted().toList();
    }
}
