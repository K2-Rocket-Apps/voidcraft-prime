package dev.voidcraft.buildtools.boundary;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.verification.issue2.boundary.ModuleRules;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The compiled half of {@code ShipEngineBindingTest}: a class outside the binding can hold an engine adapter object
 * without ever spelling its name, and only the class file shows it.
 */
final class ShipEngineBindingBytecodeTest {

    private static final Map<String, String> ADAPTER = Map.of(
            "dev/voidcraft/adapter/vs/VsShipAdapter.java",
            "package dev.voidcraft.adapter.vs;\n"
                    + "public final class VsShipAdapter { public long tick() { return 0L; } }\n",
            "dev/voidcraft/bootstrap/engine/vs/VsShipEngine.java",
            "package dev.voidcraft.bootstrap.engine.vs;\n"
                    + "public final class VsShipEngine {\n"
                    + "    public static dev.voidcraft.adapter.vs.VsShipAdapter attached() {\n"
                    + "        return new dev.voidcraft.adapter.vs.VsShipAdapter();\n"
                    + "    }\n"
                    + "}\n",
            "dev/voidcraft/bootstrap/engine/ShipEngines.java",
            "package dev.voidcraft.bootstrap.engine;\n"
                    + "public final class ShipEngines {\n"
                    + "    public static Object selected() {\n"
                    + "        return dev.voidcraft.bootstrap.engine.vs.VsShipEngine.attached();\n"
                    + "    }\n"
                    + "}\n");

    private static ModuleRules rules;

    @BeforeAll
    static void loadRules() throws IOException {
        rules = ModuleRules.parse(Path.of(System.getProperty("voidcraft.moduleRules")));
    }

    @Test
    void theSelectorMayNotHoldWhatTheBindingWraps(@TempDir Path work) throws IOException {
        // selected() above never names the adapter in its source; the call's descriptor returns it.
        assertEquals(List.of("dev.voidcraft.bootstrap.engine.ShipEngines SHIP_ENGINE_OUTSIDE_BINDING "
                + "dev.voidcraft.adapter.vs.VsShipAdapter"), analyse(work, ADAPTER));
    }

    @Test
    void anAdapterTypeInferredThroughVarOutsideTheBindingIsRefused(@TempDir Path work) throws IOException {
        Map<String, String> sources = new LinkedHashMap<>(ADAPTER);
        sources.remove("dev/voidcraft/bootstrap/engine/ShipEngines.java");
        sources.put("dev/voidcraft/bootstrap/Hook.java",
                "package dev.voidcraft.bootstrap;\n"
                        + "public final class Hook {\n"
                        + "    public long read() {\n"
                        + "        var ships = dev.voidcraft.bootstrap.engine.vs.VsShipEngine.attached();\n"
                        + "        return ships.tick();\n"
                        + "    }\n"
                        + "}\n");
        assertEquals(List.of(
                "dev.voidcraft.bootstrap.Hook SHIP_ENGINE_OUTSIDE_BINDING dev.voidcraft.adapter.vs.VsShipAdapter",
                "dev.voidcraft.bootstrap.Hook SHIP_ENGINE_OUTSIDE_BINDING "
                        + "dev.voidcraft.bootstrap.engine.vs.VsShipEngine"), analyse(work, sources));
    }

    @Test
    void aLambdaInsideTheBindingIsStillInsideIt(@TempDir Path work) throws IOException {
        Map<String, String> sources = new LinkedHashMap<>(ADAPTER);
        sources.remove("dev/voidcraft/bootstrap/engine/ShipEngines.java");
        sources.put("dev/voidcraft/bootstrap/engine/vs/VsShipWorld.java",
                "package dev.voidcraft.bootstrap.engine.vs;\n"
                        + "public final class VsShipWorld {\n"
                        + "    private static final class Nested {\n"
                        + "        final java.util.function.LongSupplier tick = VsShipEngine.attached()::tick;\n"
                        + "    }\n"
                        + "}\n");
        assertEquals(List.of(), analyse(work, sources));
    }

    private static List<String> analyse(Path work, Map<String, String> sources) throws IOException {
        return BytecodeBoundaryCheck.analyse(rules, List.of(FixtureCompiler.compile(work, sources))).stream()
                .map(violation -> violation.className() + " " + violation.code() + " " + violation.symbol())
                .distinct().toList();
    }
}
