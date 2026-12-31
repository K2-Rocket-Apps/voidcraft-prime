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
 * without ever spelling its name, and only the class file shows it. The class file is also where a name written in a
 * string can be read as one piece, however the source line was laid out.
 */
final class ShipEngineBindingBytecodeTest {

    private static final String ADAPTER_IN_HOOK =
            "dev.voidcraft.bootstrap.Hook SHIP_ENGINE_OUTSIDE_BINDING dev.voidcraft.adapter.vs.VsShipAdapter";
    private static final String NAMESPACE_IN_HOOK =
            "dev.voidcraft.bootstrap.Hook SHIP_ENGINE_NAMESPACE valkyrienskies";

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

    @Test
    void aNewPackageBelowTheBindingIsRefused(@TempDir Path work) throws IOException {
        Map<String, String> sources = new LinkedHashMap<>(ADAPTER);
        sources.remove("dev/voidcraft/bootstrap/engine/ShipEngines.java");
        sources.put("dev/voidcraft/bootstrap/engine/vs/hooks/Hook.java",
                "package dev.voidcraft.bootstrap.engine.vs.hooks;\n"
                        + "final class Hook { dev.voidcraft.adapter.vs.VsShipAdapter ships; }\n");
        assertEquals(List.of("dev.voidcraft.bootstrap.engine.vs.hooks.Hook SHIP_ENGINE_OUTSIDE_BINDING "
                + "dev.voidcraft.adapter.vs.VsShipAdapter"), analyse(work, sources));
    }

    @Test
    void onlyTheSelectorClassMayNameTheBinding(@TempDir Path work) throws IOException {
        Map<String, String> sources = new LinkedHashMap<>(ADAPTER);
        // A second class in the selector's own file, which the source scan takes for the selector.
        sources.put("dev/voidcraft/bootstrap/engine/ShipEngines.java",
                "package dev.voidcraft.bootstrap.engine;\n"
                        + "public final class ShipEngines {\n"
                        + "    static final class Chosen { dev.voidcraft.bootstrap.engine.vs.VsShipEngine it; }\n"
                        + "}\n"
                        + "final class Beside { dev.voidcraft.bootstrap.engine.vs.VsShipEngine it; }\n");
        sources.put("dev/voidcraft/bootstrap/engine/other/Hook.java",
                "package dev.voidcraft.bootstrap.engine.other;\n"
                        + "final class Hook { dev.voidcraft.bootstrap.engine.vs.VsShipEngine it; }\n");
        String refused = " SHIP_ENGINE_OUTSIDE_BINDING dev.voidcraft.bootstrap.engine.vs.VsShipEngine";
        assertEquals(List.of("dev.voidcraft.bootstrap.engine.Beside" + refused,
                "dev.voidcraft.bootstrap.engine.other.Hook" + refused), analyse(work, sources));
    }

    @Test
    void aClassNameJoinedFromConstantsIsRefused(@TempDir Path work) throws IOException {
        assertEquals(List.of(ADAPTER_IN_HOOK), analyseHook(work,
                "Class<?> load() throws Exception {\n"
                        + "    return Class.forName(\"dev.\" + \"voidcraft.adapter.vs.VsShipAdapter\");\n"
                        + "}"));
    }

    @Test
    void theSlashFormOfTheNameInAStringIsRefused(@TempDir Path work) throws IOException {
        assertEquals(List.of(ADAPTER_IN_HOOK), analyseHook(work,
                "String owner = \"dev/voidcraft/adapter/vs/VsShipAdapter\";"));
    }

    @Test
    void aMethodTargetInAStringIsRefused(@TempDir Path work) throws IOException {
        assertEquals(List.of(ADAPTER_IN_HOOK), analyseHook(work,
                "String target = \"Ldev/voidcraft/adapter/vs/VsShipAdapter;of()V\";"));
    }

    /** Annotation values are stored apart from the strings code loads, and a mixin's targets are annotation values. */
    @Test
    void aMixinTargetInAnAnnotationIsRefused(@TempDir Path work) throws IOException {
        assertEquals(List.of(ADAPTER_IN_HOOK), analyseHook(work,
                "@interface At { String target(); }\n"
                        + "@At(target = \"Ldev/voidcraft/adapter/vs/VsShipAdapter;of()V\") void hook() { }"));
    }

    @Test
    void theStartOfANameFinishedAtRunTimeIsRefused(@TempDir Path work) throws IOException {
        assertEquals(List.of("dev.voidcraft.bootstrap.Hook SHIP_ENGINE_OUTSIDE_BINDING dev.voidcraft.adapter.vs"),
                analyseHook(work, "String name(String end) { return \"dev.voidcraft.adapter.vs.\" + end; }"));
    }

    @Test
    void theEnginesNamespaceInAStringIsRefusedHoweverItIsWritten(@TempDir Path work) throws IOException {
        Map<String, String> ways = new LinkedHashMap<>();
        ways.put("plain", "String item = \"valkyrienskies:ship_assembler\";");
        ways.put("textBlock", "String item = \"\"\"\n    {\"id\": 1,\n    valkyrienskies:ship_assembler}\n    \"\"\";");
        ways.put("continuation", "int length = 2\n    * \"valkyrienskies:ship_assembler\".length();");
        ways.put("joined", "String item = \"valkyrien\" + \"skies:ship_assembler\";");
        ways.put("capital", "String mod = \"ValkyrienSkies\";");
        for (Map.Entry<String, String> way : ways.entrySet()) {
            assertEquals(List.of(NAMESPACE_IN_HOOK), analyseHook(work.resolve(way.getKey()), way.getValue()),
                    way.getKey());
        }
    }

    @Test
    void theBindingMayUseTheNamespaceAndProseMayNameTheMod(@TempDir Path work) throws IOException {
        Map<String, String> sources = new LinkedHashMap<>(ADAPTER);
        sources.remove("dev/voidcraft/bootstrap/engine/ShipEngines.java");
        sources.put("dev/voidcraft/bootstrap/engine/vs/VsMasses.java",
                "package dev.voidcraft.bootstrap.engine.vs;\n"
                        + "final class VsMasses { String folder = \"/data/valkyrienskies/vs_mass/\"; }\n");
        sources.put("dev/voidcraft/bootstrap/Hook.java",
                "package dev.voidcraft.bootstrap;\n"
                        + "final class Hook { String said = \"Valkyrien Skies to assemble her\"; }\n");
        assertEquals(List.of(), analyse(work, sources));
    }

    @Test
    void onlyTheClientBindingMayHoldTheAdapter(@TempDir Path work) throws IOException {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("dev/voidcraft/adapter/vs/client/shield/VsClientShipTransforms.java",
                "package dev.voidcraft.adapter.vs.client.shield;\npublic class VsClientShipTransforms { }\n");
        String field = " { dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms ships; }\n";
        sources.put("dev/voidcraft/adapter/fabric/client/ship/VsClientShipEngine.java",
                "package dev.voidcraft.adapter.fabric.client.ship;\nfinal class VsClientShipEngine" + field);
        sources.put("dev/voidcraft/adapter/fabric/client/ship/ClientShips.java",
                "package dev.voidcraft.adapter.fabric.client.ship;\nfinal class ClientShips" + field);
        sources.put("dev/voidcraft/adapter/fabric/client/ShieldRenderer.java",
                "package dev.voidcraft.adapter.fabric.client;\nfinal class ShieldRenderer" + field);
        sources.put("dev/voidcraft/client/ShieldPage.java",
                "package dev.voidcraft.client;\nfinal class ShieldPage" + field);
        String adapter = " dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms";
        assertEquals(List.of(
                "dev.voidcraft.adapter.fabric.client.ShieldRenderer SHIP_ENGINE_OUTSIDE_BINDING" + adapter,
                "dev.voidcraft.adapter.fabric.client.ship.ClientShips SHIP_ENGINE_OUTSIDE_BINDING" + adapter,
                "dev.voidcraft.client.ShieldPage DISALLOWED_MODULE_DEPENDENCY" + adapter), analyse(work, sources));
    }

    private static List<String> analyseHook(Path work, String body) throws IOException {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("dev/voidcraft/bootstrap/Hook.java",
                "package dev.voidcraft.bootstrap;\nfinal class Hook {\n" + body + "\n}\n");
        return analyse(work, sources);
    }

    private static List<String> analyse(Path work, Map<String, String> sources) throws IOException {
        return BytecodeBoundaryCheck.analyse(rules, List.of(FixtureCompiler.compile(work, sources))).stream()
                .map(violation -> violation.className() + " " + violation.code() + " " + violation.symbol())
                .distinct().toList();
    }
}
