package dev.voidcraft.verification.issue2.boundary;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class BoundaryTestPermitTest {

    @Test
    void controllerExceptionRejectsProductionSourceButAllowsTestSource(@TempDir Path work)
            throws IOException {
        ModuleRules rules = ModuleRules.parse(Path.of(System.getProperty("voidcraft.moduleRules")));
        Path root = work.resolve("modules");
        Path production = root.resolve(
                "voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs/ProductionPeek.java");
        Path test = root.resolve(
                "voidcraft-adapter-vs/src/test/java/dev/voidcraft/adapter/vs/ControllerTest.java");
        Files.createDirectories(production.getParent());
        Files.createDirectories(test.getParent());
        Files.writeString(production, "package dev.voidcraft.adapter.vs;\n"
                + "import org.valkyrienskies.core.impl.shadow.Eh;\n"
                + "final class ProductionPeek { Eh held; }\n", StandardCharsets.UTF_8);
        Files.writeString(test, "package dev.voidcraft.adapter.vs;\n"
                + "final class ControllerTest {\n"
                + "    String pinned = \"org.valkyrienskies.core.impl.shadow.Eh\";\n"
                + "}\n", StandardCharsets.UTF_8);

        List<BoundaryRuleCheck.Violation> violations = BoundaryRuleCheck.analyse(rules,
                BoundaryRuleCheck.collectSources(root, rules.referenceRoots()));

        assertEquals(List.of("VS_IMPLEMENTATION_PACKAGE"), violations.stream()
                .filter(violation -> violation.relativePath().endsWith("ProductionPeek.java"))
                .map(BoundaryRuleCheck.Violation::code).distinct().toList());
        assertEquals(List.of(), violations.stream()
                .filter(violation -> violation.relativePath().endsWith("ControllerTest.java"))
                .toList());
    }

    @Test
    void controllerExceptionRejectsUnusedImportInNestedProductionTestPath(@TempDir Path work)
            throws IOException {
        ModuleRules rules = ModuleRules.parse(Path.of(System.getProperty("voidcraft.moduleRules")));
        Path root = work.resolve("modules");
        Path production = root.resolve(
                "voidcraft-adapter-vs/src/main/java/src/test/ProductionPeek.java");
        Files.createDirectories(production.getParent());
        Files.writeString(production, "package dev.voidcraft.adapter.vs;\n"
                + "import org.valkyrienskies.core.impl.shadow.Eh;\n"
                + "final class ProductionPeek {}\n", StandardCharsets.UTF_8);

        List<BoundaryRuleCheck.Violation> violations = BoundaryRuleCheck.analyse(rules,
                BoundaryRuleCheck.collectSources(root, rules.referenceRoots()));

        assertEquals(List.of("VS_IMPLEMENTATION_PACKAGE"),
                violations.stream().map(BoundaryRuleCheck.Violation::code).toList());
    }

    @Test
    void controllerExceptionRejectsNestedProductionResourcePath(@TempDir Path work)
            throws IOException {
        ModuleRules rules = ModuleRules.parse(Path.of(System.getProperty("voidcraft.moduleRules")));
        Path root = work.resolve("modules");
        Path production = root.resolve(
                "voidcraft-adapter-vs/src/main/resources/src/test/drag-controller.json");
        Files.createDirectories(production.getParent());
        Files.writeString(production, "{\"controller\":\"org.valkyrienskies.core.impl.shadow.Eh\"}\n",
                StandardCharsets.UTF_8);

        List<BoundaryRuleCheck.Violation> violations = BoundaryRuleCheck.analyseResources(rules, root,
                BoundaryRuleCheck.collectResources(root));

        assertEquals(List.of("VS_IMPLEMENTATION_PACKAGE"),
                violations.stream().map(BoundaryRuleCheck.Violation::code).toList());
    }
}
