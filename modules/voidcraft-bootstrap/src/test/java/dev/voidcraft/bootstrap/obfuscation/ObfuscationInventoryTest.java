package dev.voidcraft.bootstrap.obfuscation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.computer.SeatProjections;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * The obfuscation rules keep every class whose name the running mod depends on (Issue #702, ADR-0162).
 *
 * <p>This is a source-level check: it proves the committed rules name what the code needs. That ProGuard then
 * honours them is checked on the protected jar itself (Issue #702's later stages), not here.
 */
class ObfuscationInventoryTest {

    private static final Path POSTURE = Path.of("obfuscation/voidcraft.pro");

    @Test
    void theInventoryFindsNothingItCannotAccountFor() {
        ObfuscationInventory.Inventory inventory = ObfuscationInventory.compute();
        assertEquals(List.of(), inventory.problems());
    }

    @Test
    void theCommittedInventoryIsWhatTheCodeRequires() throws IOException {
        String expected = ObfuscationInventory.compute().render();
        String committed = Files.readString(ObfuscationInventory.INVENTORY);
        assertEquals(expected, committed, ObfuscationInventory.INVENTORY
                + " is stale: run ./gradlew writeObfuscationInventory and review the difference");
    }

    @Test
    void theInventoryCoversEveryKnownSurface() {
        ObfuscationInventory.Inventory inventory = ObfuscationInventory.compute();
        String rules = inventory.render();
        List<String> sections = new ArrayList<>(inventory.sections().keySet());
        assertEquals(6, sections.size());
        assertTrue(sections.get(1).startsWith("2. 15 mixin configs, 125 classes"), sections.get(1));
        for (String required : List.of(
                "-keep class dev.voidcraft.bootstrap.VoidcraftBootstrap { *; }",
                "-keep class dev.voidcraft.adapter.fabric.client.VoidcraftClientBootstrap { *; }",
                "-keep class dev.voidcraft.adapter.fabric.client.mixin.ContainerFocusAccessor { *; }",
                "-keep class dev.voidcraft.adapter.fabric.client.mixin.ListFocusAccessor { *; }",
                "-keep class dev.voidcraft.adapter.fabric.client.mixin.PadKeyAccessor { *; }",
                "-keep class dev.voidcraft.adapter.fabric.client.mixin.FogRendererTerrainLodMixin { *; }",
                "-keep class dev.voidcraft.adapter.fabric.client.mixin.GameRendererTerrainLodMixin { *; }",
                "-keep class dev.voidcraft.adapter.fabric.client.mixin.LevelRendererGravityAvatarMixin { *; }",
                "-keep class dev.voidcraft.adapter.fabric.client.mixin.LevelRendererTerrainLodMixin { *; }",
                "-keep class dev.voidcraft.adapter.fabric.client.mixin.LivingEntityRendererGravityMixin { *; }",
                "-keep class dev.voidcraft.adapter.vs.mixin.VsShipDeltaFanOutMixin { *; }",
                // The tick overlay's marks: two carriers and the config plugin that weaves them.
                "-keep class dev.voidcraft.adapter.vs.mixin.tick.MinecraftServerTickMarks { *; }",
                "-keep class dev.voidcraft.adapter.vs.profile.VsTickWeaver { *; }",
                "-keep class dev.voidcraft.adapter.vs.client.mixin.ShipTeleportInterpolationMixin { *; }",
                "-keep class dev.voidcraft.adapter.vs.client.mixin.SoundEngineHideMixin { *; }",
                // The duck interface MinecraftPlayerIdentityMixin copies onto Valkyrien Skies' MinecraftPlayer.
                "-keep class dev.voidcraft.adapter.vs.player.VsPlayerContinuity$Link { *; }",
                // The plan's named legacy hazard: RecordCodec matches the component "handling" by name.
                "-keep class dev.voidcraft.model.helm.HelmIntent { *; }",
                "-keep class dev.voidcraft.model.helm.HelmIntent$Handling { *; }",
                "-keep class dev.voidcraft.model.helm.AssistFlags { *; }",
                // Sealed variants written by simple name.
                "-keep class dev.voidcraft.model.crew.CrewWork { *; }",
                "-keep class dev.voidcraft.model.crew.CrewWork$StationOrder { *; }",
                "-keep class dev.voidcraft.model.station.CommandPayload$HelmIntentPayload { *; }")) {
            assertTrue(rules.contains(required + "\n") || rules.contains(required + "  #"), "missing " + required);
        }
    }

    /**
     * RecordJson's roots are named by hand, so this is what keeps them complete: every projection the Lumen read
     * tools can be handed is one of them.
     */
    @Test
    void recordJsonRootsCoverEveryProjectionReadToolsCanRender() throws Exception {
        Set<String> roots = ObfuscationInventory.RECORD_JSON_ROOTS.stream().map(Class::getName)
                .collect(Collectors.toCollection(TreeSet::new));
        Set<String> handed = new TreeSet<>();
        for (Method method : SeatProjections.class.getDeclaredMethods()) {
            if (Modifier.isPublic(method.getModifiers()) && method.getReturnType() == Optional.class) {
                handed.add(argument(method.getGenericReturnType()).getTypeName());
            }
        }
        Class<?> readTools = Class.forName("dev.voidcraft.bootstrap.computer.ReadTools");
        for (Constructor<?> constructor : readTools.getDeclaredConstructors()) {
            for (Type parameter : constructor.getGenericParameterTypes()) {
                if (parameter instanceof ParameterizedType function && function.getRawType() == Function.class) {
                    handed.add(function.getActualTypeArguments()[1].getTypeName());
                }
            }
        }
        assertEquals(roots, handed, "ObfuscationInventory.RECORD_JSON_ROOTS");
    }

    /** RecordJson is rendered only from ReadTools; another caller would need its roots added. */
    @Test
    void recordJsonIsCalledOnlyFromReadTools() throws IOException {
        Set<String> callers = new TreeSet<>();
        try (Stream<Path> files = Files.walk(Path.of("modules"))) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")
                    && path.toString().replace('\\', '/').contains("/src/main/java/")).toList()) {
                if (Files.readString(file).contains("RecordJson.render(")) {
                    callers.add(file.getFileName().toString());
                }
            }
        }
        assertEquals(Set.of("ReadTools.java"), callers);
    }

    @Test
    void thePostureIsRenameOnlyWithTheAttributesTheModNeeds() throws IOException {
        List<String> lines = Files.readAllLines(POSTURE).stream().map(String::strip)
                .filter(line -> !line.isEmpty() && !line.startsWith("#")).toList();
        for (String required : List.of("-dontshrink", "-dontoptimize", "-dontusemixedcaseclassnames",
                "-keeppackagenames dev.voidcraft", "-renamesourcefileattribute SourceFile")) {
            assertTrue(lines.contains(required), "obfuscation/voidcraft.pro must say " + required);
        }
        for (String line : lines) {
            String directive = line.split("\\s+")[0];
            assertFalse(Set.of("-dontwarn", "-ignorewarnings", "-dontobfuscate", "-repackageclasses",
                    "-flattenpackagehierarchy", "-allowaccessmodification", "-overloadaggressively",
                    "-adaptclassstrings", "-adaptresourcefilenames", "-adaptresourcefilecontents", "-applymapping",
                    "-printmapping", "-injars", "-outjars", "-libraryjars").contains(directive),
                    "obfuscation/voidcraft.pro must not use " + directive + " (" + line + ")");
        }
        Matcher attributes = Pattern.compile("^-keepattributes\\s+(.+)$").matcher("");
        Set<String> kept = new TreeSet<>();
        for (String line : lines) {
            if (attributes.reset(line).matches()) {
                Arrays.stream(attributes.group(1).split(",")).map(String::strip).forEach(kept::add);
            }
        }
        assertEquals(new TreeSet<>(List.of("*Annotation*", "EnclosingMethod", "Exceptions", "InnerClasses",
                "LineNumberTable", "NestHost", "NestMembers", "PermittedSubclasses", "Record", "Signature",
                "SourceFile")), kept, "kept attributes (no local variable or parameter tables)");
    }

    private static Type argument(Type type) {
        return ((ParameterizedType) type).getActualTypeArguments()[0];
    }
}
