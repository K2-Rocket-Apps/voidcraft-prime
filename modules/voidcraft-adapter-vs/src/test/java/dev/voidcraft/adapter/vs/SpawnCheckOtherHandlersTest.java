package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
    @DisplayName("Valkyrien Skies' two handlers and the shortcut's own are accounted for; an invoker, a handler on "
            + "another method and a new Valkyrien Skies handler on the check are not")
    void onlyTheAccountedHandlersAreLeftOut() {
        List<SpawnCheckShortcut.MixinSource> mixins = List.of(
                mixin("org.valkyrienskies.mod.mixin.feature.tick_ship_chunks.MixinChunkMap", UnaryOperator.identity(),
                        handler("noPlayersCloseForSpawning", INJECT, "anyPlayerCloseEnoughForSpawning"),
                        handler("preDistanceToSqr", INJECT, "euclideanDistanceSquared")),
                mixin("org.valkyrienskies.mod.mixin.server.world.MixinChunkMap", UnaryOperator.identity(),
                        handler("onHasPlayersNearby", WRAP, "anyPlayerCloseEnoughForSpawning"),
                        handler("onEuclideanDistanceSquared", WRAP, "playerIsCloseEnoughForSpawning"),
                        handler("somethingNew", INJECT, "anyPlayerCloseEnoughForSpawning")),
                mixin("dev.voidcraft.adapter.vs.mixin.ChunkMapSpawnCheckMixin", UnaryOperator.identity(),
                        handler("voidcraft$answerWithoutTheConversion", INJECT, "anyPlayerCloseEnoughForSpawning")),
                mixin("dev.voidcraft.adapter.vs.mixin.ChunkMapSpawnCheckInvoker", UnaryOperator.identity(),
                        handler("voidcraft$anyPlayerCloseEnoughForSpawning", INVOKER,
                                "anyPlayerCloseEnoughForSpawning")));
        assertEquals(List.of("org.valkyrienskies.mod.mixin.server.world.MixinChunkMap#somethingNew"),
                SpawnCheckShortcut.otherHandlers(mixins));
    }

    @Test
    @DisplayName("a record of ChunkMap's mixins that does not hold the shortcut's own is incomplete, so the shortcut "
            + "stays off; with its own and no other handler it answers")
    void aRecordWithoutTheShortcutItselfIsRefused() {
        assertEquals(List.of("the record of ChunkMap's mixins does not hold the shortcut's own"),
                SpawnCheckShortcut.refusals(List.of()));
        assertEquals(List.of("the record of ChunkMap's mixins does not hold the shortcut's own"),
                SpawnCheckShortcut.refusals(List.of(mixin("org.valkyrienskies.mod.mixin.server.world.MixinChunkMap",
                        UnaryOperator.identity(), handler("onHasPlayersNearby", WRAP,
                                "anyPlayerCloseEnoughForSpawning")))));
        assertEquals(List.of(), SpawnCheckShortcut.refusals(List.of(mixin(
                "dev.voidcraft.adapter.vs.mixin.ChunkMapSpawnCheckMixin", UnaryOperator.identity(),
                handler("voidcraft$answerWithoutTheConversion", INJECT, "anyPlayerCloseEnoughForSpawning")))));
        assertEquals(List.of("com.other.A#onAny"), SpawnCheckShortcut.refusals(List.of(
                mixin("dev.voidcraft.adapter.vs.mixin.ChunkMapSpawnCheckMixin", UnaryOperator.identity()),
                mixin("com.other.A", UnaryOperator.identity(),
                        handler("onAny", INJECT, "anyPlayerCloseEnoughForSpawning")))));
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
