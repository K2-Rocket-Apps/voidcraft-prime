package dev.voidcraft.adapter.vs.profile;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.profile.EngineProbe;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * {@link VsTickWeaving} on a class built here the way Mixin leaves {@code MinecraftServer} once Valkyrien Skies 2's
 * and Fabric's handlers are merged into it, then loaded and run; and the engine's own hooks, read from the pinned
 * Valkyrien Skies 2.4.11 jar on the test classpath, are still where the weaver looks for them.
 */
public class VsTickWeavingTest {

    private static final String NAME = "dev/voidcraft/adapter/vs/profile/WovenServer";
    private static final String LOG = VsTickWeavingTest.class.getName().replace('.', '/');
    private static final Set<String> SERVER_HOOKS = Set.of("preTick", "preConnectionTick", "postTick");
    private static final Set<String> EDGES = Set.of("preTick", "postTick");
    private static final List<String> RAN = new ArrayList<>();

    /** Called by the built class's handlers, from another class loader: so this class is public. */
    public static void log(String what) {
        RAN.add(what);
    }

    @AfterEach
    void tellNobody() {
        VsServerWork.observe(EngineProbe.OFF);
        RAN.clear();
    }

    /** A handler Mixin merged in: it logs its own name. */
    private static MethodNode handler(String name, String mixin) {
        var method = new MethodNode(Opcodes.ACC_PRIVATE, name, "()V", null, null);
        if (mixin != null) {
            var merged = new AnnotationNode("Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;");
            merged.values = new ArrayList<>(List.of("mixin", mixin, "priority", 1000, "sessionId", "test"));
            method.invisibleAnnotations = new ArrayList<>(List.of(merged));
        }
        method.instructions.add(new LdcInsnNode(name.substring(name.lastIndexOf('$') + 1)));
        method.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, LOG, "log", "(Ljava/lang/String;)V"));
        method.instructions.add(new InsnNode(Opcodes.RETURN));
        return method;
    }

    private static InsnList call(String name) {
        var list = new InsnList();
        list.add(new VarInsnNode(Opcodes.ALOAD, 0));
        list.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, NAME, name, "()V"));
        return list;
    }

    private static InsnList callVanilla(String what) {
        var list = new InsnList();
        list.add(new LdcInsnNode(what));
        list.add(new MethodInsnNode(Opcodes.INVOKESTATIC, LOG, "log", "(Ljava/lang/String;)V"));
        return list;
    }

    /**
     * {@code tickServer(boolean early)}: the engine's preTick at its head, an early return, tickChildren, Fabric's end
     * of tick and the engine's postTick at its tail; {@code tickChildren()} calls the engine's preConnectionTick.
     * The preTick handler is named as Fabric's fork names it, without the mod's id, and carries its mixin; the
     * postTick handler carries no annotation and is known by the mod's id in its name. A decoy handler of another mod
     * and one of the engine's level mixin, each with the same hook name, are not the server mixin's.
     */
    private static ClassNode server(boolean withHooks) {
        var node = new ClassNode();
        node.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, NAME, null, "java/lang/Object", null);
        var init = new MethodNode(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        init.instructions.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V"));
        init.instructions.add(new InsnNode(Opcodes.RETURN));
        node.methods.add(init);
        String pre = withHooks ? "handler$zza000$preTick" : "handler$zza000$other";
        node.methods.add(handler(pre, VsTickWeaving.SERVER_MIXIN));
        node.methods.add(handler("handler$zzb000$valkyrienskies$preConnectionTick", null));
        node.methods.add(handler("handler$zzc000$valkyrienskies$postTick", null));
        node.methods.add(handler("handler$zzd000$fabric-lifecycle$onEnd", "net.fabricmc.Mixin"));
        node.methods.add(handler("handler$zze000$othermod$postTick", "com.other.Mixin"));
        node.methods.add(handler("handler$zzf000$valkyrienskies$postTick", VsTickWeaving.LEVEL_MIXIN));

        var children = new MethodNode(Opcodes.ACC_PUBLIC, "tickChildren", "()V", null, null);
        children.instructions.add(callVanilla("children"));
        if (withHooks) {
            children.instructions.add(call("handler$zzb000$valkyrienskies$preConnectionTick"));
        }
        children.instructions.add(new InsnNode(Opcodes.RETURN));
        node.methods.add(children);

        var tick = new MethodNode(Opcodes.ACC_PUBLIC, "tickServer", "(Z)V", null, null);
        var on = new LabelNode();
        tick.instructions.add(call(pre));
        tick.instructions.add(new VarInsnNode(Opcodes.ILOAD, 1));
        tick.instructions.add(new JumpInsnNode(Opcodes.IFEQ, on));
        tick.instructions.add(new InsnNode(Opcodes.RETURN));
        tick.instructions.add(on);
        tick.instructions.add(call("tickChildren"));
        tick.instructions.add(call("handler$zzd000$fabric-lifecycle$onEnd"));
        tick.instructions.add(call("handler$zze000$othermod$postTick"));
        tick.instructions.add(call("handler$zzf000$valkyrienskies$postTick"));
        if (withHooks) {
            tick.instructions.add(call("handler$zzc000$valkyrienskies$postTick"));
        }
        tick.instructions.add(new InsnNode(Opcodes.RETURN));
        node.methods.add(tick);
        return node;
    }

    private static byte[] bytes(ClassNode node) {
        var writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static Object load(byte[] bytes) throws ReflectiveOperationException {
        var loader = new ClassLoader(VsTickWeavingTest.class.getClassLoader()) {
            Class<?> define() {
                return defineClass(NAME.replace('/', '.'), bytes, 0, bytes.length);
            }
        };
        return loader.define().getConstructor().newInstance();
    }

    private static final class Recorder implements EngineProbe {
        @Override
        public void tickOpened() {
            RAN.add("OPEN");
        }

        @Override
        public void tickClosed() {
            RAN.add("CLOSE");
        }

        @Override
        public void engineEnter() {
            RAN.add("[");
        }

        @Override
        public void engineLeave() {
            RAN.add("]");
        }
    }

    @Test
    void theMarksGoRoundTheEnginesHooksAndTheTickEdgesWhereverTheyAre() throws ReflectiveOperationException {
        var node = server(true);
        var woven = VsTickWeaving.weave(node, VsTickWeaving.SERVER_MIXIN, SERVER_HOOKS, EDGES);
        assertEquals("", woven.problem());
        assertEquals("tickServer", woven.edged());
        assertEquals(List.of("tickChildren>handler$zzb000$valkyrienskies$preConnectionTick",
                "tickServer>handler$zza000$preTick", "tickServer>handler$zzc000$valkyrienskies$postTick"),
                woven.calls().stream().sorted().toList());
        assertEquals(List.of("tickOpened", "engineEnter", "handler$zza000$preTick", "engineLeave", "tickClosed",
                "return", "handler$zzd000$fabric-lifecycle$onEnd", "handler$zze000$othermod$postTick",
                "handler$zzf000$valkyrienskies$postTick", "engineEnter",
                "handler$zzc000$valkyrienskies$postTick", "engineLeave", "tickClosed", "return"), woven.order());
        var server = load(bytes(node));
        VsServerWork.observe(new Recorder());
        server.getClass().getMethod("tickServer", boolean.class).invoke(server, false);
        assertEquals(List.of("OPEN", "[", "preTick", "]", "children", "[", "preConnectionTick", "]", "onEnd",
                "postTick", "postTick", "[", "postTick", "]", "CLOSE"), RAN,
                "neither the other mod's postTick nor the level mixin's is the server mixin's");
        RAN.clear();
        server.getClass().getMethod("tickServer", boolean.class).invoke(server, true);
        assertEquals(List.of("OPEN", "[", "preTick", "]", "CLOSE"), RAN, "an early return closes the tick too");
        RAN.clear();
        VsServerWork.observe(null);
        server.getClass().getMethod("tickServer", boolean.class).invoke(server, false);
        assertEquals(List.of("preTick", "children", "preConnectionTick", "onEnd", "postTick", "postTick", "postTick"),
                RAN, "nobody told once the observer is gone");
    }

    @Test
    void aClassWithoutTheEnginesHooksIsLeftExactlyAsItWas() {
        var node = server(false);
        byte[] before = bytes(node);
        var woven = VsTickWeaving.weave(node, VsTickWeaving.SERVER_MIXIN, SERVER_HOOKS, EDGES);
        assertTrue(woven.problem().startsWith("no call to"), woven.problem());
        assertEquals(List.of(), woven.calls());
        assertEquals("", woven.edged());
        assertArrayEquals(before, bytes(node));
    }

    @Test
    void edgeHooksInTwoMethodsLeaveTheClassAsItWas() {
        var node = server(true);
        // The engine's postTick also called from tickChildren: which method is the whole tick is no longer known.
        node.methods.stream().filter(m -> m.name.equals("tickChildren")).findFirst().orElseThrow().instructions
                .insert(call("handler$zzc000$valkyrienskies$postTick"));
        byte[] before = bytes(node);
        var woven = VsTickWeaving.weave(node, VsTickWeaving.SERVER_MIXIN, SERVER_HOOKS, EDGES);
        assertTrue(woven.problem().startsWith("edge hooks in both"), woven.problem());
        assertArrayEquals(before, bytes(node));
    }

    @Test
    void aLevelsHookIsMarkedWithoutEdges() {
        var node = server(true);
        var woven = VsTickWeaving.weave(node, VsTickWeaving.SERVER_MIXIN, Set.of("preConnectionTick"), Set.of());
        assertEquals("", woven.problem());
        assertEquals("", woven.edged());
        assertEquals(List.of("tickChildren>handler$zzb000$valkyrienskies$preConnectionTick"), woven.calls());
    }

    @Test
    void offTheServerThreadVoidcraftsBracketsTellNobody() throws InterruptedException {
        VsServerWork.observe(new EngineProbe() {
            @Override
            public void voidcraftEnter() {
                RAN.add("enter " + Thread.currentThread().getName());
            }

            @Override
            public void voidcraftLeave() {
                RAN.add("leave");
            }
        });
        VsServerWork.voidcraftEnter();
        VsServerWork.voidcraftLeave();
        assertEquals(List.of(), RAN, "before the engine's first hook nobody is the server thread");
        VsServerWork.engineEnter();
        VsServerWork.engineLeave();
        var client = new Thread(() -> {
            VsServerWork.voidcraftEnter();
            VsServerWork.voidcraftLeave();
        }, "client");
        client.start();
        client.join();
        assertEquals(List.of(), RAN, "the client thread's dragger is not the server's");
        VsServerWork.voidcraftEnter();
        VsServerWork.voidcraftLeave();
        assertEquals(List.of("enter " + Thread.currentThread().getName(), "leave"), RAN);
    }

    @Test
    void theProtectedJarKeepsTheNamesTheWovenCallsUse() throws IOException {
        // The weaver writes these calls by name as the game loads, after ProGuard renamed the jar.
        String rules = java.nio.file.Files.readString(java.nio.file.Path.of("obfuscation/voidcraft.pro"));
        int block = rules.indexOf("-keep class " + VsServerWork.class.getName() + " {");
        assertTrue(block >= 0, "voidcraft.pro keeps VsServerWork");
        String kept = rules.substring(block, rules.indexOf('}', block));
        var node = server(true);
        VsTickWeaving.weave(node, VsTickWeaving.SERVER_MIXIN, SERVER_HOOKS, EDGES);
        var marks = new java.util.TreeSet<String>();
        String owner = VsServerWork.class.getName().replace('.', '/');
        node.methods.forEach(m -> m.instructions.forEach(insn -> {
            if (insn instanceof MethodInsnNode call && call.owner.equals(owner)) {
                marks.add(call.name);
            }
        }));
        assertEquals(Set.of("engineEnter", "engineLeave", "tickClosed", "tickOpened"), marks);
        for (String mark : marks) {
            assertTrue(kept.contains("public static void " + mark + "();"), () -> mark + " is kept: " + kept);
        }
    }

    // The pinned engine: the four hooks, where the weaver and the doc say they are.

    private static ClassNode read(String owner) throws IOException {
        try (InputStream in = VsTickWeavingTest.class.getClassLoader().getResourceAsStream(owner + ".class")) {
            assertNotNull(in, owner + " is on the test classpath");
            var node = new ClassNode();
            new ClassReader(in).accept(node, 0);
            return node;
        }
    }

    private static AnnotationNode inject(ClassNode mixin, String name) {
        var methods = mixin.methods.stream().filter(m -> m.name.equals(name)).toList();
        assertEquals(1, methods.size(), () -> name + " in " + mixin.name);
        var method = methods.get(0);
        var all = new ArrayList<AnnotationNode>();
        if (method.visibleAnnotations != null) {
            all.addAll(method.visibleAnnotations);
        }
        if (method.invisibleAnnotations != null) {
            all.addAll(method.invisibleAnnotations);
        }
        return all.stream().filter(a -> a.desc.equals("Lorg/spongepowered/asm/mixin/injection/Inject;")).findFirst()
                .orElseThrow(() -> new AssertionError(name + " is an @Inject"));
    }

    private static Object value(AnnotationNode annotation, String key) {
        for (int i = 0; i + 1 < annotation.values.size(); i += 2) {
            if (annotation.values.get(i).equals(key)) {
                return annotation.values.get(i + 1);
            }
        }
        return null;
    }

    private static String at(AnnotationNode inject) {
        var at = (AnnotationNode) ((List<?>) value(inject, "at")).get(0);
        Object target = value(at, "target");
        return value(at, "value") + (target == null ? "" : " " + target);
    }

    @Test
    void theEnginesFourServerTickHooksAreWhereTheWeaverLooks() throws IOException {
        var server = read(VsTickWeaving.SERVER_MIXIN.replace('.', '/'));
        assertEquals(List.of("tickServer"), value(inject(server, "preTick"), "method"));
        assertEquals("HEAD", at(inject(server, "preTick")));
        assertEquals(List.of("tickServer"), value(inject(server, "postTick"), "method"));
        assertEquals("TAIL", at(inject(server, "postTick")));
        assertEquals(List.of("tickChildren"), value(inject(server, "preConnectionTick"), "method"));
        assertEquals("INVOKE Lnet/minecraft/server/network/ServerConnectionListener;tick()V",
                at(inject(server, "preConnectionTick")));
        var level = read(VsTickWeaving.LEVEL_MIXIN.replace('.', '/'));
        assertEquals(List.of("tick"), value(inject(level, "postTick"), "method"));
        assertEquals("TAIL", at(inject(level, "postTick")));
    }
}
