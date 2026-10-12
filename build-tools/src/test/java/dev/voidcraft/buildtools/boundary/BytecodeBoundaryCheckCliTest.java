package dev.voidcraft.buildtools.boundary;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The Gradle gate consumes this tool through its command line: it passes
 * {@code --rules}, one {@code --classes} root per compiled output directory, and
 * a {@code --report} path, and it decides pass or fail from the exit code. That
 * contract is what these tests cover — a gate that analysed correctly but
 * returned 0 on a violation would let every future violation through.
 */
final class BytecodeBoundaryCheckCliTest {

    private static final String VIOLATING_SOURCE =
            "package dev.voidcraft.domain.tick;\n"
                    + "import net.minecraft.server.MinecraftServer;\n"
                    + "public final class DomainTouchesServer {\n"
                    + "    int read(MinecraftServer server) { return server.tickCount(); }\n"
                    + "}\n";

    private static final String CLEAN_SOURCE =
            "package dev.voidcraft.model;\n"
                    + "public record ShipRuntimeId(long value) { }\n";

    private static String rulesPath() {
        String configured = System.getProperty("voidcraft.moduleRules");
        assertTrue(configured != null && !configured.isBlank(),
                "the voidcraft.moduleRules system property must point at module-rules.txt");
        return configured;
    }

    @Test
    void returnsZeroAndWritesAReportForACleanTree(@TempDir Path work) throws IOException {
        Path classes = FixtureCompiler.compile(work, Map.of(
                "dev/voidcraft/model/ShipRuntimeId.java", CLEAN_SOURCE));
        Path report = work.resolve("reports/bytecode-boundary.txt");

        int status = BytecodeBoundaryCheck.run(new String[] {
            "--rules", rulesPath(),
            "--classes", classes.toString(),
            "--report", report.toString()
        });

        assertEquals(0, status);
        assertTrue(Files.exists(report), "the report CI retains must be written even when clean");
        assertTrue(Files.readString(report, StandardCharsets.UTF_8).contains("violations: 0"));
    }

    @Test
    void returnsOneAndNamesTheViolation(@TempDir Path work) throws IOException {
        Path classes = FixtureCompiler.compile(work, Map.of(
                "dev/voidcraft/domain/tick/DomainTouchesServer.java", VIOLATING_SOURCE));
        Path report = work.resolve("reports/bytecode-boundary.txt");

        int status = BytecodeBoundaryCheck.run(new String[] {
            "--rules", rulesPath(),
            "--classes", classes.toString(),
            "--report", report.toString()
        });

        assertEquals(1, status, "a violation must fail the gate, not merely be reported");
        String rendered = Files.readString(report, StandardCharsets.UTF_8);
        assertTrue(rendered.contains("MINECRAFT_OUTSIDE_PLATFORM"), rendered);
        assertTrue(rendered.contains("voidcraft-domain"), rendered);
    }

    @Test
    void rejectsThePinnedControllerInProductionBytecode(@TempDir Path work) throws IOException {
        Path classes = FixtureCompiler.compile(work, Map.of(
                "dev/voidcraft/adapter/vs/ProductionPeek.java",
                "package dev.voidcraft.adapter.vs;\n"
                        + "final class ProductionPeek {\n"
                        + "    org.valkyrienskies.core.impl.shadow.Eh held;\n"
                        + "}\n"));
        Path report = work.resolve("production-boundary.txt");

        int status = BytecodeBoundaryCheck.run(new String[] {
            "--rules", rulesPath(),
            "--classes", classes.toString(),
            "--report", report.toString()
        });

        assertEquals(1, status);
        String rendered = Files.readString(report, StandardCharsets.UTF_8);
        assertTrue(rendered.contains("VS_IMPLEMENTATION_PACKAGE"), rendered);
        assertTrue(rendered.contains("dev.voidcraft.adapter.vs.ProductionPeek"), rendered);
    }

    @Test
    void permitsThePinnedControllerInTestBytecodeOnly(@TempDir Path work) throws IOException {
        Path classes = FixtureCompiler.compile(work, Map.of(
                "dev/voidcraft/adapter/vs/ControllerTest.java",
                "package dev.voidcraft.adapter.vs;\n"
                        + "final class ControllerTest {\n"
                        + "    org.valkyrienskies.core.impl.shadow.Eh held;\n"
                        + "}\n"));
        Path report = work.resolve("test-boundary.txt");

        int status = BytecodeBoundaryCheck.run(new String[] {
            "--rules", rulesPath(),
            "--classes", work.resolve("no-production-classes").toString(),
            "--test-classes", classes.toString(),
            "--report", report.toString()
        });

        assertEquals(0, status);
        assertTrue(Files.readString(report, StandardCharsets.UTF_8).contains("violations: 0"));
    }

    /**
     * The expectation below is written by hand, not generated from the tool's own
     * output. An expectation the tool produced would pass no matter what the tool
     * decided, which is precisely the failure mode {@code --expect} exists to
     * prevent in the negative fixtures.
     */
    @Test
    void matchesAHandAuthoredExpectationFile(@TempDir Path work) throws IOException {
        Path classes = FixtureCompiler.compile(work, Map.of(
                "dev/voidcraft/domain/tick/DomainTouchesServer.java", VIOLATING_SOURCE));
        Path expectation = work.resolve("expected.txt");
        Files.writeString(expectation,
                "dev.voidcraft.domain.tick.DomainTouchesServer: MINECRAFT_OUTSIDE_PLATFORM"
                        + " module=voidcraft-domain"
                        + " ref=net.minecraft.server.MinecraftServer"
                        + " origin=BYTECODE\n",
                StandardCharsets.UTF_8);

        assertEquals(0, BytecodeBoundaryCheck.run(new String[] {
            "--rules", rulesPath(),
            "--classes", classes.toString(),
            "--expect", expectation.toString()
        }), "an exact expectation match is how a negative fixture proves detection");
    }

    @Test
    void reportsAnExpectationMismatch(@TempDir Path work) throws IOException {
        Path classes = FixtureCompiler.compile(work, Map.of(
                "dev/voidcraft/domain/tick/DomainTouchesServer.java", VIOLATING_SOURCE));
        Path expectation = work.resolve("expected.txt");
        Files.writeString(expectation, "# nothing is expected here\n", StandardCharsets.UTF_8);

        assertEquals(1, BytecodeBoundaryCheck.run(new String[] {
            "--rules", rulesPath(),
            "--classes", classes.toString(),
            "--expect", expectation.toString()
        }));
    }

    @Test
    void rejectsAnIncompleteCommandLine() {
        assertThrows(IllegalArgumentException.class,
                () -> BytecodeBoundaryCheck.run(new String[] {"--rules"}));
        assertThrows(IllegalArgumentException.class,
                () -> BytecodeBoundaryCheck.run(new String[] {"--classes", "somewhere"}));
        assertThrows(IllegalArgumentException.class,
                () -> BytecodeBoundaryCheck.run(new String[] {"--rules", rulesPath()}));
        assertThrows(IllegalArgumentException.class,
                () -> BytecodeBoundaryCheck.run(new String[] {"--unknown", "value"}));
    }

    @Test
    void ignoresAClassRootThatDoesNotExist(@TempDir Path work) throws IOException {
        assertEquals(0, BytecodeBoundaryCheck.run(new String[] {
            "--rules", rulesPath(),
            "--classes", work.resolve("never-compiled").toString()
        }), "a module with no compiled output is not a violation");
    }
}
