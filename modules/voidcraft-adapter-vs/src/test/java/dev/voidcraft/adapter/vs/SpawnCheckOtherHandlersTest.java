package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * The shortcut answers both spawning checks for every mixin on the method, so any other mod's handler on either one
 * must make it step aside: {@link SpawnCheckShortcut#otherHandlers} finds them however they are written.
 */
class SpawnCheckOtherHandlersTest {

    private static final String INJECT = "Lorg/spongepowered/asm/mixin/injection/Inject;";
    private static final String REDIRECT = "Lorg/spongepowered/asm/mixin/injection/Redirect;";
    private static final String WRAP = "Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;";
    private static final String RETURN_VALUE = "Lcom/llamalad7/mixinextras/injector/ModifyReturnValue;";
    private static final String OVERWRITE = "Lorg/spongepowered/asm/mixin/Overwrite;";
    private static final String INVOKER = "Lorg/spongepowered/asm/mixin/gen/Invoker;";

    @Test
    @DisplayName("another mod's inject, redirect, wrap, return-value change or overwrite of either check is found, "
            + "by Mojang's name, intermediary's, a wildcard, or through its reference map")
    void everyKindOfOtherHandlerIsFound() {
        UnaryOperator<String> refmap = selector -> Map.of(
                "shouldTick", "Lnet/minecraft/class_3898;method_38783(Lnet/minecraft/class_1923;)Z")
                .getOrDefault(selector, selector);
        List<SpawnCheckShortcut.MixinSource> mixins = List.of(
                mixin("com.other.A", UnaryOperator.identity(),
                        handler("onAny", INJECT, "anyPlayerCloseEnoughForSpawning"),
                        handler("onSave", INJECT, "save")),
                mixin("com.other.B", refmap, handler("wrapTick", WRAP, "shouldTick")),
                mixin("com.other.C", UnaryOperator.identity(),
                        handler("redirectList", REDIRECT,
                                "Lnet/minecraft/class_3898;method_37907(Lnet/minecraft/class_1923;)Ljava/util/List;"),
                        handler("everything", RETURN_VALUE, "*")),
                mixin("com.other.D", UnaryOperator.identity(), handler("method_38783", OVERWRITE, null)),
                mixin("com.other.E", UnaryOperator.identity(),
                        handler("getPlayersCloseForSpawning", OVERWRITE, null)));
        assertEquals(List.of("com.other.A#onAny", "com.other.B#wrapTick", "com.other.C#redirectList",
                "com.other.C#everything", "com.other.D#method_38783", "com.other.E#getPlayersCloseForSpawning"),
                SpawnCheckShortcut.otherHandlers(mixins));
    }

    @Test
    @DisplayName("Valkyrien Skies' two handlers and the shortcut's own, read from the jars' mixin configurations, are "
            + "accounted for, and so are their invoker and their handlers on other methods")
    void theRealRecordLeavesNoOtherHandler() throws IOException {
        List<SpawnCheckShortcut.MixinSource> record = realRecord();
        assertEquals(true, record.stream().anyMatch(SpawnCheckOtherHandlersTest::handlesAnotherMethod),
                "the record holds a handler on a method other than the checks");
        assertEquals(true, record.stream().anyMatch(mixin -> mixin.node().methods.stream()
                .anyMatch(method -> annotated(method, INVOKER))), "the record holds the shortcut's invoker");
        assertEquals(List.of(), SpawnCheckShortcut.otherHandlers(record));
    }

    @Test
    @DisplayName("a new handler on the check in one of Valkyrien Skies' own mixins is found")
    void aNewValkyrienSkiesHandlerIsFound() throws IOException {
        List<SpawnCheckShortcut.MixinSource> record = realRecord();
        SpawnCheckShortcut.MixinSource holder = holding(record, "onHasPlayersNearby");
        holder.node().methods.add(handler("somethingNew", INJECT, "anyPlayerCloseEnoughForSpawning"));
        assertEquals(List.of(holder.className() + "#somethingNew"), SpawnCheckShortcut.otherHandlers(record));
    }

    @Test
    @DisplayName("one of Valkyrien Skies' accounted handlers renamed by a new release is found")
    void aRenamedValkyrienSkiesHandlerIsFound() throws IOException {
        List<SpawnCheckShortcut.MixinSource> record = realRecord();
        SpawnCheckShortcut.MixinSource holder = holding(record, "noPlayersCloseForSpawning");
        MethodNode renamed = holder.node().methods.stream()
                .filter(method -> method.name.equals("noPlayersCloseForSpawning")).findFirst().orElseThrow();
        renamed.name = "noPlayersCloseForSpawningAgain";
        assertEquals(List.of(holder.className() + "#noPlayersCloseForSpawningAgain"),
                SpawnCheckShortcut.otherHandlers(record));
    }

    @Test
    @DisplayName("a record of ChunkMap's mixins that does not hold the shortcut's own is incomplete, so the shortcut "
            + "stays off; with its own and no other handler it answers")
    void aRecordWithoutTheShortcutItselfIsRefused() throws IOException {
        assertEquals(List.of("the record of ChunkMap's mixins does not hold the shortcut's own"),
                SpawnCheckShortcut.refusals(List.of()));
        List<SpawnCheckShortcut.MixinSource> valkyrienSkies =
                ChunkMapMixinsOnClasspath.targetingChunkMap(ChunkMapMixinsOnClasspath.VALKYRIEN_SKIES);
        assertEquals(false, valkyrienSkies.isEmpty(), "Valkyrien Skies' mixins on ChunkMap");
        assertEquals(List.of("the record of ChunkMap's mixins does not hold the shortcut's own"),
                SpawnCheckShortcut.refusals(valkyrienSkies));
        assertEquals(List.of(), SpawnCheckShortcut.refusals(realRecord()));
        assertEquals(List.of("com.other.A#onAny"), SpawnCheckShortcut.refusals(List.of(
                mixin("dev.voidcraft.adapter.vs.mixin.ChunkMapSpawnCheckMixin", UnaryOperator.identity()),
                mixin("com.other.A", UnaryOperator.identity(),
                        handler("onAny", INJECT, "anyPlayerCloseEnoughForSpawning")))));
    }

    /** Every mixin on ChunkMap that Valkyrien Skies' configurations and the shortcut's declare, freshly read. */
    private static List<SpawnCheckShortcut.MixinSource> realRecord() throws IOException {
        List<SpawnCheckShortcut.MixinSource> record = new ArrayList<>(
                ChunkMapMixinsOnClasspath.targetingChunkMap(ChunkMapMixinsOnClasspath.VALKYRIEN_SKIES));
        record.addAll(ChunkMapMixinsOnClasspath.targetingChunkMap(List.of(ChunkMapMixinsOnClasspath.SHORTCUT)));
        return record;
    }

    /** The one mixin in the record with a method of this name. */
    private static SpawnCheckShortcut.MixinSource holding(List<SpawnCheckShortcut.MixinSource> record, String method) {
        List<SpawnCheckShortcut.MixinSource> holders = record.stream()
                .filter(mixin -> mixin.node().methods.stream().anyMatch(each -> each.name.equals(method))).toList();
        assertEquals(1, holders.size(), "mixins with a method " + method);
        return holders.get(0);
    }

    /** Whether the mixin has an injector that, on its own in a class nobody accounts for, is not on either check. */
    private static boolean handlesAnotherMethod(SpawnCheckShortcut.MixinSource mixin) {
        return mixin.node().methods.stream().anyMatch(method -> injector(method)
                && SpawnCheckShortcut.otherHandlers(List.of(new SpawnCheckShortcut.MixinSource("probe", single(method),
                        UnaryOperator.identity()))).isEmpty());
    }

    private static boolean injector(MethodNode method) {
        List<AnnotationNode> all = new ArrayList<>();
        if (method.visibleAnnotations != null) {
            all.addAll(method.visibleAnnotations);
        }
        if (method.invisibleAnnotations != null) {
            all.addAll(method.invisibleAnnotations);
        }
        return all.stream().anyMatch(node -> node.desc.startsWith("Lorg/spongepowered/asm/mixin/injection/")
                || node.desc.contains("/mixinextras/injector/"));
    }

    private static ClassNode single(MethodNode method) {
        ClassNode node = new ClassNode();
        node.name = "probe";
        node.methods = new ArrayList<>(List.of(method));
        return node;
    }

    private static boolean annotated(MethodNode method, String annotation) {
        return method.visibleAnnotations != null
                && method.visibleAnnotations.stream().anyMatch(node -> node.desc.equals(annotation))
                || method.invisibleAnnotations != null
                && method.invisibleAnnotations.stream().anyMatch(node -> node.desc.equals(annotation));
    }

    private static SpawnCheckShortcut.MixinSource mixin(String name, UnaryOperator<String> remap,
            MethodNode... methods) {
        ClassNode node = new ClassNode();
        node.name = name.replace('.', '/');
        node.methods = new ArrayList<>(List.of(methods));
        return new SpawnCheckShortcut.MixinSource(name, node, remap);
    }

    private static MethodNode handler(String name, String annotation, String selector) {
        MethodNode method = new MethodNode(Opcodes.ACC_PRIVATE, name, "()V", null, null);
        AnnotationNode node = new AnnotationNode(annotation);
        if (selector != null) {
            node.values = new ArrayList<>(List.of(annotation.equals(INVOKER) ? "value" : "method",
                    annotation.equals(INVOKER) ? selector : List.of(selector)));
        }
        method.visibleAnnotations = new ArrayList<>(List.of(node));
        return method;
    }
}
