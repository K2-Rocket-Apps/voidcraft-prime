package dev.voidcraft.adapter.vs.mixin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.valkyrienskies.mod.common.util.EntityDraggingInformation;

/**
 * ADR-0171 Amendment 9 against the pinned Valkyrien Skies 2.4.11 jars on the test classpath, read with javap on
 * 2026-12-28: the order of the engine's own calls that carried a player who had just left her into the corridor with
 * her (live finding 3), and the shape of the two places {@code VsTeleportDragMixin} and {@code VsShipReportFrameMixin}
 * change. Both mixins are required, so a pin that broke one would stop the game at boot; this fails it in a build.
 */
class VsTeleportDragContractTest {

    private static final String DRAGGER = "org/valkyrienskies/mod/common/util/EntityDragger";
    private static final String DRAG = "dragEntitiesWithShips";
    private static final String DRAG_DESCRIPTOR = "(Ljava/lang/Iterable;Z)V";
    private static final String PACKETS = "org/valkyrienskies/mod/common/networking/VSGamePackets";
    private static final String REPORT_HANDLER = "registerHandlers$lambda$11$lambda$8";
    private static final String VEHICLE_HANDLER = "registerHandlers$lambda$11$lambda$9";
    private static final String LOOKUP_OWNER = "org/valkyrienskies/core/internal/ships/VsiQueryableShipData";
    private static final String LOOKUP = "getById";
    private static final String LOOKUP_DESCRIPTOR = "(J)Lorg/valkyrienskies/core/api/ships/Ship;";

    private static ClassNode read(String owner) throws IOException {
        try (InputStream in = VsTeleportDragContractTest.class.getClassLoader()
                .getResourceAsStream(owner + ".class")) {
            assertNotNull(in, owner + " is on the test classpath");
            ClassNode node = new ClassNode();
            new ClassReader(in).accept(node, 0);
            return node;
        }
    }

    private static MethodNode method(ClassNode owner, Predicate<MethodNode> which, String what) {
        List<MethodNode> found = owner.methods.stream().filter(which).toList();
        assertEquals(1, found.size(), () -> what + " in " + owner.name);
        return found.get(0);
    }

    /** Every call a method makes, in order, as "owner.name descriptor". */
    private static List<String> calls(MethodNode method) {
        List<String> calls = new ArrayList<>();
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof MethodInsnNode call) {
                calls.add(call.owner + "." + call.name + call.desc);
            }
        }
        return calls;
    }

    private static int first(List<String> calls, String contains) {
        for (int i = 0; i < calls.size(); i++) {
            if (calls.get(i).contains(contains)) {
                return i;
            }
        }
        return -1;
    }

    @Test
    void theDraggerCarriesAnyoneWhoStoodOnHerInTheLastTwentyFiveTicks() {
        // 0.69 s (14 ticks) after the step off, carried; 2.3 s (46 ticks) after, left where they were (live, bugs2).
        assertEquals(25, EntityDraggingInformation.TICKS_TO_DRAG_ENTITIES);
    }

    @Test
    void onAClientTheShipsNewTransformIsPutInPlaceAndTheEntitiesDraggedInTheSameTickEnd() throws IOException {
        // Valkyrien Skies' Minecraft.tick tail: networking, then the ship world's postTick, then the dragger. A guard
        // at the start of the next client tick (as the warp client's was) runs after the jump has been dragged.
        MethodNode tail = method(read("org/valkyrienskies/mod/mixin/client/MixinMinecraft"),
                m -> m.name.equals("postTick"), "postTick");
        List<String> calls = calls(tail);
        int network = first(calls, "VsiClientShipWorld.tickNetworking");
        int post = first(calls, "VsiClientShipWorld.postTick()V");
        int drag = first(calls, DRAGGER + "." + DRAG + DRAG_DESCRIPTOR);
        assertTrue(network >= 0 && post > network && drag > post, () -> "networking, postTick, drag: " + calls);
        // The core's postTick: previous transform from the current one, then the new one in place.
        MethodNode postTick = method(read("org/valkyrienskies/core/impl/game/ships/ShipObjectClientWorld"),
                m -> m.name.equals("postTick") && m.desc.equals("()V"), "postTick()V");
        List<String> steps = calls(postTick);
        int previous = first(steps, "ShipDataCommon.updatePrevTickShipTransform()V");
        int kinematics = first(steps, "ShipDataCommon.setKinematics(");
        assertTrue(previous >= 0 && kinematics > previous, () -> "prev from current, then the new one: " + steps);
    }

    @Test
    void onTheServerTheDraggerRunsAfterThePipelinesTickAtTheTickEnd() throws IOException {
        MethodNode tail = method(read("org/valkyrienskies/mod/mixin/server/MixinMinecraftServer"),
                m -> m.name.equals("postTick"), "postTick");
        List<String> calls = calls(tail);
        int game = first(calls, "VsiPipeline.postTickGame()V");
        int drag = first(calls, DRAGGER + "." + DRAG + DRAG_DESCRIPTOR);
        assertTrue(game >= 0 && drag > game, () -> "postTickGame, then drag: " + calls);
    }

    @Test
    void theDragHookIsAtTheHeadOfTheDraggerTheTwoSidesCall() throws IOException {
        MethodNode drag = method(read(DRAGGER), m -> m.name.equals(DRAG) && m.desc.equals(DRAG_DESCRIPTOR), DRAG);
        assertEquals(0, drag.access & Opcodes.ACC_STATIC, "an instance method of the Kotlin object");
        ClassNode mixin = read("dev/voidcraft/adapter/vs/mixin/VsTeleportDragMixin");
        AnnotationNode target = annotation(both(mixin.visibleAnnotations, mixin.invisibleAnnotations),
                "Lorg/spongepowered/asm/mixin/Mixin;");
        assertEquals(List.of("org.valkyrienskies.mod.common.util.EntityDragger"), value(target, "targets"));
        MethodNode hook = method(mixin, m -> m.name.equals("voidcraft$noTeleportDrags"), "the hook");
        AnnotationNode inject = annotation(both(hook.visibleAnnotations, hook.invisibleAnnotations),
                "Lorg/spongepowered/asm/mixin/injection/Inject;");
        assertEquals(List.of(DRAG + DRAG_DESCRIPTOR), value(inject, "method"));
        AnnotationNode at = (AnnotationNode) ((List<?>) value(inject, "at")).get(0);
        assertEquals("HEAD", value(at, "value"));
    }

    @Test
    void theReportHandlerLooksHerUpOnceAndMovesNobodyWhenSheIsNotFound() throws IOException {
        MethodNode handler = method(read(PACKETS), m -> m.name.equals(REPORT_HANDLER), REPORT_HANDLER);
        assertTrue((handler.access & Opcodes.ACC_STATIC) != 0, "static, so the wrap's handler is static");
        assertEquals("(Lorg/valkyrienskies/mod/common/networking/PacketPlayerShipMotion;"
                + "Lorg/valkyrienskies/core/internal/world/VsiPlayer;)Lkotlin/Unit;", handler.desc);
        MethodInsnNode lookup = null;
        int lookups = 0;
        AbstractInsnNode setPos = null;
        AbstractInsnNode queued = null;
        for (AbstractInsnNode insn : handler.instructions) {
            if (insn instanceof MethodInsnNode call) {
                if (call.owner.equals(LOOKUP_OWNER) && call.name.equals(LOOKUP)
                        && call.desc.equals(LOOKUP_DESCRIPTOR)) {
                    lookup = call;
                    lookups++;
                } else if (call.name.equals("setPos") || call.name.equals("method_5814")) {
                    setPos = call;
                } else if (call.name.equals("vs_setQueuedPositionUpdate")) {
                    queued = call;
                }
            }
        }
        assertEquals(1, lookups, "the ship is looked up once");
        assertNotNull(setPos, "the report is applied at once when the move packet came first");
        assertNotNull(queued, "or queued behind it");
        int at = handler.instructions.indexOf(lookup);
        assertTrue(handler.instructions.indexOf(setPos) > at && handler.instructions.indexOf(queued) > at,
                "both moves come after the lookup");
        // The lookup's result is stored and tested for null; the null branch jumps past both moves.
        JumpInsnNode none = null;
        for (AbstractInsnNode insn = lookup.getNext(); insn != null && none == null; insn = insn.getNext()) {
            if (insn.getOpcode() == Opcodes.IFNULL) {
                none = (JumpInsnNode) insn;
            }
            if (insn == setPos || insn == queued) {
                break;
            }
        }
        assertNotNull(none, "a null test before either move");
        int skipTo = handler.instructions.indexOf(none.label);
        assertTrue(skipTo > handler.instructions.indexOf(setPos) && skipTo > handler.instructions.indexOf(queued),
                "a ship not found moves nobody");
        ClassNode mixin = read("dev/voidcraft/adapter/vs/mixin/VsShipReportFrameMixin");
        MethodNode wrap = method(mixin, m -> m.name.equals("voidcraft$onlyInHerFrame"), "the wrap");
        AnnotationNode wrapOperation = annotation(both(wrap.visibleAnnotations, wrap.invisibleAnnotations),
                "Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;");
        assertEquals(List.of(REPORT_HANDLER), value(wrapOperation, "method"));
        AnnotationNode target = (AnnotationNode) ((List<?>) value(wrapOperation, "at")).get(0);
        assertEquals("L" + LOOKUP_OWNER + ";" + LOOKUP + LOOKUP_DESCRIPTOR, value(target, "target"));
    }

    @Test
    void theVehicleReportHandlerLooksHerUpOnceAndMovesNothingWhenSheIsNotFound() throws IOException {
        MethodNode handler = method(read(PACKETS), m -> m.name.equals(VEHICLE_HANDLER), VEHICLE_HANDLER);
        assertTrue((handler.access & Opcodes.ACC_STATIC) != 0, "static, so the wrap's handler is static");
        assertEquals("(Lorg/valkyrienskies/mod/common/networking/PacketEntityShipMotion;"
                + "Lorg/valkyrienskies/core/internal/world/VsiPlayer;)Lkotlin/Unit;", handler.desc);
        MethodInsnNode lookup = null;
        int lookups = 0;
        AbstractInsnNode setPos = null;
        for (AbstractInsnNode insn : handler.instructions) {
            if (insn instanceof MethodInsnNode call) {
                if (call.owner.equals(LOOKUP_OWNER) && call.name.equals(LOOKUP)
                        && call.desc.equals(LOOKUP_DESCRIPTOR)) {
                    lookup = call;
                    lookups++;
                } else if (call.name.equals("setPos") || call.name.equals("method_33574")) {
                    setPos = call;
                }
            }
        }
        assertEquals(1, lookups, "the ship is looked up once");
        assertNotNull(setPos, "the vehicle is put where the report says");
        assertTrue(handler.instructions.indexOf(setPos) > handler.instructions.indexOf(lookup),
                "the move comes after the lookup");
        AbstractInsnNode next = lookup.getNext();
        assertEquals(Opcodes.IFNULL, next.getOpcode(), "the lookup is tested for null at once");
        assertTrue(handler.instructions.indexOf(((JumpInsnNode) next).label) > handler.instructions.indexOf(setPos),
                "a ship not found moves nothing");
        ClassNode mixin = read("dev/voidcraft/adapter/vs/mixin/VsShipReportFrameMixin");
        MethodNode wrap = method(mixin, m -> m.name.equals("voidcraft$vehicleOnlyInHerFrame"), "the vehicle wrap");
        AnnotationNode wrapOperation = annotation(both(wrap.visibleAnnotations, wrap.invisibleAnnotations),
                "Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;");
        assertEquals(List.of(VEHICLE_HANDLER), value(wrapOperation, "method"));
        AnnotationNode target = (AnnotationNode) ((List<?>) value(wrapOperation, "at")).get(0);
        assertEquals("L" + LOOKUP_OWNER + ";" + LOOKUP + LOOKUP_DESCRIPTOR, value(target, "target"));
    }

    /**
     * Whoever rides a vehicle (a Voidcraft chair's seat, a boat) is never dragged themselves: the dragger asks for the
     * entity's vehicle before it asks whether it is being dragged. A chair's seat lives in her shipyard and so goes
     * with her; a vehicle that is dragged is handled as an entity of its own, by both hooks.
     */
    @Test
    void theDraggerSkipsWhoeverRidesAVehicleBeforeItDragsAnyone() throws IOException {
        MethodNode drag = method(read(DRAGGER), m -> m.name.equals(DRAG) && m.desc.equals(DRAG_DESCRIPTOR), DRAG);
        List<String> calls = calls(drag);
        int vehicle = -1;
        int dragged = -1;
        for (int i = 0; i < calls.size(); i++) {
            String call = calls.get(i);
            if (vehicle < 0 && (call.contains(".getVehicle(") || call.contains(".method_5854("))) {
                vehicle = i;
            }
            if (dragged < 0 && call.contains("EntityDraggingInformation.isEntityBeingDraggedByAShip(")) {
                dragged = i;
            }
        }
        int v = vehicle;
        assertTrue(v >= 0 && dragged > v, () -> "getVehicle, then isEntityBeingDraggedByAShip: " + calls);
    }

    @Test
    void theRefusalLogIsAConcurrentMapAndNoPlainOne() throws IOException {
        // Review, 2026-12-28: a plain map written from two network threads could be corrupted. ADR-0080 already hands
        // Valkyrien Skies' packets to the server thread; the map is concurrent all the same.
        ClassNode mixin = read("dev/voidcraft/adapter/vs/mixin/VsShipReportFrameMixin");
        List<String> init = calls(method(mixin, m -> m.name.equals("<clinit>"), "<clinit>"));
        assertTrue(init.contains("java/util/concurrent/ConcurrentHashMap.<init>()V"), init::toString);
        assertTrue(init.stream().noneMatch(call -> call.startsWith("java/util/HashMap.")), init::toString);
    }

    /** Mixin's annotations are kept in the class file; which of the two lists holds each is the annotation's own. */
    private static List<AnnotationNode> both(List<AnnotationNode> visible, List<AnnotationNode> invisible) {
        List<AnnotationNode> all = new java.util.ArrayList<>();
        if (visible != null) {
            all.addAll(visible);
        }
        if (invisible != null) {
            all.addAll(invisible);
        }
        return all;
    }

    private static AnnotationNode annotation(List<AnnotationNode> annotations, String descriptor) {
        assertTrue(!annotations.isEmpty(), "annotations kept in the class file");
        return annotations.stream().filter(a -> a.desc.equals(descriptor)).findFirst()
                .orElseThrow(() -> new AssertionError(descriptor + " in " + annotations.stream().map(a -> a.desc)
                        .toList()));
    }

    private static Object value(AnnotationNode annotation, String name) {
        for (int i = 0; i + 1 < annotation.values.size(); i += 2) {
            if (annotation.values.get(i).equals(name)) {
                Object value = annotation.values.get(i + 1);
                return value instanceof String[] pair ? pair[1] : value;
            }
        }
        throw new AssertionError(name + " in " + Map.of("values", String.valueOf(annotation.values)));
    }
}
