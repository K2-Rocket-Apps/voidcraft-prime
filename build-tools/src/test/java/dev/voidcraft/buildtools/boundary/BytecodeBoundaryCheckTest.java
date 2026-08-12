package dev.voidcraft.buildtools.boundary;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.verification.issue2.boundary.ModuleRules;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * ADR-0002 requires Issue #4 to add a bytecode-level dependency check "as the
 * authoritative gate", keeping the source scan as a fast lint. These tests
 * compile real fixtures and assert on the compiled classes, so they fail for the
 * cases a source scan provably cannot see.
 */
final class BytecodeBoundaryCheckTest {

    private static ModuleRules rules;

    @BeforeAll
    static void loadRules() throws IOException {
        String configured = System.getProperty("voidcraft.moduleRules");
        assertTrue(configured != null && !configured.isBlank(),
                "the voidcraft.moduleRules system property must point at module-rules.txt");
        rules = ModuleRules.parse(Path.of(configured));
    }

    @Test
    void reportsNoViolationForACompliantTree(@TempDir Path work) throws IOException {
        List<BytecodeBoundaryCheck.Violation> violations = compileAndAnalyse(work, Map.of(
                "dev/voidcraft/model/ShipRuntimeId.java",
                "package dev.voidcraft.model;\n"
                        + "public record ShipRuntimeId(long value) { }\n",
                "dev/voidcraft/domain/power/PowerSolver.java",
                "package dev.voidcraft.domain.power;\n"
                        + "import dev.voidcraft.model.ShipRuntimeId;\n"
                        + "public final class PowerSolver {\n"
                        + "    public long of(ShipRuntimeId id) { return id.value(); }\n"
                        + "}\n"));

        assertEquals(List.of(), violations, "a compliant tree must produce no violations");
    }

    @Test
    void rejectsMinecraftOutsideAPlatformModule(@TempDir Path work) throws IOException {
        List<BytecodeBoundaryCheck.Violation> violations = compileAndAnalyse(work, Map.of(
                "dev/voidcraft/domain/tick/DomainTouchesServer.java",
                "package dev.voidcraft.domain.tick;\n"
                        + "import net.minecraft.server.MinecraftServer;\n"
                        + "public final class DomainTouchesServer {\n"
                        + "    int read(MinecraftServer server) { return server.tickCount(); }\n"
                        + "}\n"));

        assertEquals(List.of("MINECRAFT_OUTSIDE_PLATFORM"), codesOf(violations));
        assertEquals("voidcraft-domain", violations.get(0).module());
    }

    @Test
    void rejectsAValkyrienSkiesImplementationPackageEvenInsideTheAdapter(@TempDir Path work) throws IOException {
        List<BytecodeBoundaryCheck.Violation> violations = compileAndAnalyse(work, Map.of(
                "dev/voidcraft/adapter/vs/InternalPeek.java",
                "package dev.voidcraft.adapter.vs;\n"
                        + "import org.valkyrienskies.core.impl.ShipObjectServer;\n"
                        + "final class InternalPeek {\n"
                        + "    ShipObjectServer held;\n"
                        + "}\n"));

        assertEquals(List.of("VS_IMPLEMENTATION_PACKAGE"), codesOf(violations));
    }

    @Test
    void allowsTheApprovedValkyrienSkiesSurfaceInsideTheAdapter(@TempDir Path work) throws IOException {
        List<BytecodeBoundaryCheck.Violation> violations = compileAndAnalyse(work, Map.of(
                "dev/voidcraft/adapter/vs/ShipLookup.java",
                "package dev.voidcraft.adapter.vs;\n"
                        + "import org.valkyrienskies.core.api.ships.ServerShip;\n"
                        + "final class ShipLookup {\n"
                        + "    long idOf(ServerShip ship) { return ship.getId(); }\n"
                        + "}\n"));

        assertEquals(List.of(), violations);
    }

    /**
     * The leak ADR-0002 singled out: the adapter hands a raw Valkyrien Skies
     * object to a caller that may not name one.
     */
    @Test
    void rejectsAValkyrienSkiesTypeInAPublicSignature(@TempDir Path work) throws IOException {
        List<BytecodeBoundaryCheck.Violation> violations = compileAndAnalyse(work, Map.of(
                "dev/voidcraft/adapter/vs/LeakyAdapter.java",
                "package dev.voidcraft.adapter.vs;\n"
                        + "import org.valkyrienskies.core.api.ships.ServerShip;\n"
                        + "public final class LeakyAdapter {\n"
                        + "    public ServerShip rawShip() { return null; }\n"
                        + "}\n"));

        assertTrue(codesOf(violations).contains("VS_IN_PUBLIC_SIGNATURE"),
                "expected VS_IN_PUBLIC_SIGNATURE, got " + violations);
    }

    /**
     * This is the case that justifies the whole class. The source never spells a
     * Valkyrien Skies name — the type arrives through {@code var} — so the
     * ADR-0002 source scan cannot see it. The compiled descriptor can.
     */
    @Test
    void rejectsAValkyrienSkiesTypeInferredThroughVarThatNoSourceScanCanSee(@TempDir Path work)
            throws IOException {
        String source = "package dev.voidcraft.bootstrap;\n"
                + "public final class InferredLeak {\n"
                + "    public long wire() {\n"
                + "        var ship = org.valkyrienskies.mod.api.VsApi.lookup();\n"
                + "        return ship == null ? 0L : ship.getId();\n"
                + "    }\n"
                + "}\n";

        // Guard the premise: voidcraft-bootstrap is forbidden Valkyrien Skies,
        // and the local variable's declared type is genuinely absent from the
        // source text, so only the bytecode carries it.
        assertTrue(source.contains("var ship ="));

        List<BytecodeBoundaryCheck.Violation> violations = compileAndAnalyse(work, Map.of(
                "dev/voidcraft/bootstrap/InferredLeak.java", source));

        assertTrue(codesOf(violations).contains("VS_OUTSIDE_ADAPTER"),
                "expected the inferred Valkyrien Skies reference to be caught, got " + violations);
    }

    /**
     * A non-public method whose parameter type is forbidden, with a body that
     * never touches it. The type then appears in exactly one place in the class
     * file: the method descriptor. It is not a {@code CONSTANT_Class} entry,
     * because nothing needs to load it; it is not caught by the public-signature
     * pass, because the method is package-private; and the descriptor is a method
     * descriptor, so it does not have the bare {@code Lsome/Type;} shape.
     *
     * <p>An earlier revision of the reader recorded member descriptors only when
     * the member was exposed, and missed exactly this.</p>
     */
    @Test
    void rejectsAForbiddenTypeThatExistsOnlyInANonPublicMethodDescriptor(@TempDir Path work)
            throws IOException {
        List<BytecodeBoundaryCheck.Violation> violations = compileAndAnalyse(work, Map.of(
                "dev/voidcraft/domain/tick/UnusedParameter.java",
                "package dev.voidcraft.domain.tick;\n"
                        + "final class UnusedParameter {\n"
                        + "    void accept(net.minecraft.server.MinecraftServer server) {\n"
                        + "        // deliberately never touches the parameter\n"
                        + "    }\n"
                        + "}\n"));

        assertEquals(List.of("MINECRAFT_OUTSIDE_PLATFORM"), codesOf(violations));
    }

    /** The same hole in return position. */
    @Test
    void rejectsAForbiddenTypeThatExistsOnlyInANonPublicReturnType(@TempDir Path work)
            throws IOException {
        List<BytecodeBoundaryCheck.Violation> violations = compileAndAnalyse(work, Map.of(
                "dev/voidcraft/domain/tick/UnusedReturn.java",
                "package dev.voidcraft.domain.tick;\n"
                        + "final class UnusedReturn {\n"
                        + "    net.minecraft.server.MinecraftServer supply() {\n"
                        + "        return null;\n"
                        + "    }\n"
                        + "}\n"));

        assertEquals(List.of("MINECRAFT_OUTSIDE_PLATFORM"), codesOf(violations));
    }

    @Test
    void rejectsAnUndeclaredModuleEdge(@TempDir Path work) throws IOException {
        List<BytecodeBoundaryCheck.Violation> violations = compileAndAnalyse(work, Map.of(
                "dev/voidcraft/model/StateVersion.java",
                "package dev.voidcraft.model;\n"
                        + "public record StateVersion(long value) { }\n",
                "dev/voidcraft/domain/graph/Solver.java",
                "package dev.voidcraft.domain.graph;\n"
                        + "public final class Solver { public long solve() { return 1L; } }\n",
                // voidcraft-model may depend on nothing at all.
                "dev/voidcraft/model/Inverted.java",
                "package dev.voidcraft.model;\n"
                        + "public final class Inverted {\n"
                        + "    long call(dev.voidcraft.domain.graph.Solver solver) { return solver.solve(); }\n"
                        + "}\n"));

        assertEquals(List.of("DISALLOWED_MODULE_DEPENDENCY"), codesOf(violations));
        assertEquals("voidcraft-model", violations.get(0).module());
    }

    @Test
    void rejectsAClientOnlyTypeReachedFromADedicatedServerModule(@TempDir Path work) throws IOException {
        List<BytecodeBoundaryCheck.Violation> violations = compileAndAnalyse(work, Map.of(
                "dev/voidcraft/adapter/fabric/ServerTouchesClient.java",
                "package dev.voidcraft.adapter.fabric;\n"
                        + "import net.minecraft.client.Minecraft;\n"
                        + "final class ServerTouchesClient {\n"
                        + "    Minecraft held;\n"
                        + "}\n"));

        assertEquals(List.of("CLIENT_TYPE_ON_SERVER"), codesOf(violations));
    }

    // ------------------------------------------------------------------
    // fixture support
    // ------------------------------------------------------------------

    private static List<String> codesOf(List<BytecodeBoundaryCheck.Violation> violations) {
        return violations.stream()
                .map(BytecodeBoundaryCheck.Violation::code)
                .distinct()
                .sorted()
                .collect(Collectors.toList());
    }

    private static List<BytecodeBoundaryCheck.Violation> compileAndAnalyse(Path work,
                                                                          Map<String, String> sources)
            throws IOException {
        // The stubs compiled alongside the fixture stand in for platform
        // artifacts; they are not Voidcraft modules and must not be analysed as
        // if they were.
        return BytecodeBoundaryCheck.analyse(rules, List.of(FixtureCompiler.compile(work, sources)));
    }
}
