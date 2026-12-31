package dev.voidcraft.verification.issue2.boundary;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Runs the seeded fixture trees of {@code verification/issue-2-architecture} on every build. Until now only that
 * folder's own script did, by hand, so a rule could stop seeing its fixture and the build would stay green.
 */
final class BoundaryFixtureTest {

    private static final Path RULES = Path.of(System.getProperty("voidcraft.moduleRules"));
    private static final Path FIXTURES = RULES.getParent().resolveSibling("fixtures");

    @Test
    void everySeededViolationIsFoundAndNothingElse() throws IOException {
        List<String> expected = Files.readAllLines(FIXTURES.resolve("violating/expected-violations.txt")).stream()
                .map(String::trim).filter(line -> !line.isEmpty() && !line.startsWith("#")).sorted().toList();
        assertEquals(String.join("\n", expected), String.join("\n", violationsIn("violating")));
    }

    @Test
    void theApprovedLayoutIsClean() throws IOException {
        assertEquals(List.of(), violationsIn("compliant"));
    }

    private static List<String> violationsIn(String tree) throws IOException {
        ModuleRules rules = ModuleRules.parse(RULES);
        Path root = FIXTURES.resolve(tree);
        List<BoundaryRuleCheck.Violation> found = new ArrayList<>(
                BoundaryRuleCheck.analyse(rules, BoundaryRuleCheck.collectSources(root, rules.referenceRoots())));
        found.addAll(BoundaryRuleCheck.analyseResources(rules, root, BoundaryRuleCheck.collectResources(root)));
        return found.stream().map(BoundaryRuleCheck.Violation::render).sorted().toList();
    }
}
