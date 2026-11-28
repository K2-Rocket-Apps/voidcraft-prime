package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.BinaryNode;
import com.fasterxml.jackson.databind.node.TextNode;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.joml.primitives.AABBi;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.valkyrienskies.core.api.VsCoreApi;
import org.valkyrienskies.core.api.attachment.AttachmentRegistration;
import org.valkyrienskies.core.api.attachment.AttachmentSerializer;
import org.valkyrienskies.core.api.attachment.JacksonAttachmentSerializer;
import org.valkyrienskies.core.impl.util.serialization.VSJacksonUtil;

class VsCapitalHullTest {
    private static final AABBi BASTION = new AABBi(-40, 0, -95, 40, 40, 95);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<ObjectMapper> ENGINE_MAPPERS = List.of(VSJacksonUtil.INSTANCE.getDtoMapper(),
            VSJacksonUtil.INSTANCE.getDefaultMapper());

    @Test
    void persistedQualificationProtectsRestartBeforeAnyBoundOrChunkIsAvailable() throws Exception {
        VsCapitalHull saved = roundTrip(new VsCapitalHull(203_415));
        VsCapitalDragState restarted = new VsCapitalDragState("restarted", true, 100);
        saved.restore(restarted);
        var controller = new VsDisabledDragQueueTest.ShapedController();
        controller.blockChanged(1);
        assertTrue(restarted.protect(null, () -> controller, () -> 10));
        assertEquals(203_415, restarted.knownBlocks());
        assertEquals(List.of("disableDrag", "disableLift", "disableRotDrag"), controller.calls);
        assertEquals(1, controller.queued(), "the load callback must not consume an event");
        restarted.reconcile(null, () -> controller, () -> 13);
        assertEquals(1, controller.queued(), "restart still honors the original four-firing gate");
        restarted.reconcile(null, () -> controller, () -> 14);
        assertEquals(0, controller.queued());
    }

    @Test
    void boundQualificationAlsoSurvivesRestartWithoutInventingABlockCount() throws Exception {
        VsCapitalDragState restarted = new VsCapitalDragState("sparse capital", false, 100);
        roundTrip(new VsCapitalHull(0)).restore(restarted);
        assertTrue(restarted.qualified());
        assertEquals(0, restarted.knownBlocks());
        var controller = new VsDisabledDragQueueTest.ShapedController();
        assertTrue(restarted.protect(null, () -> controller, () -> 0));
    }

    @Test
    void workloadIsOneWholePlanAndUnloadDropsObservationWithoutDroppingQualification() {
        VsCapitalDragState state = new VsCapitalDragState("partial legacy", false, 100);
        Object residentChunk = new Object();
        assertTrue(state.workload().begin(BASTION, List.of(residentChunk), false));
        state.workload().finish(new VsOccupiedBlockCount.Result(70_000, false));
        state.prepare(70_000);
        state.prepare(70_000);
        assertEquals(70_000, state.knownBlocks(), "repeated observations are not summed into a false capital");
        assertFalse(state.qualified());
        state.prepare(203_415);
        assertTrue(state.qualified());
        assertTrue(state.workload().begin(BASTION, List.of(residentChunk), false),
                "qualification released the old observation rather than retaining resident chunks");
        state.workload().forget();
        assertTrue(state.workload().begin(BASTION, List.of(residentChunk), false), "unload resets observation");
        assertEquals(203_415, state.knownBlocks());
        assertTrue(state.qualified(), "an unloaded capital remains protected when its controller is replaced");
    }

    @Test
    void explicitObjectSurvivesTheActualEngineMappersAndJsonDiskBoundary(@TempDir Path directory) throws Exception {
        for (ObjectMapper mapper : ENGINE_MAPPERS) {
            JsonNode tree = mapper.valueToTree(new VsCapitalHull(203_367));
            assertTrue(tree.isObject(), "a BinaryNode becomes TextNode across the engine's JSON save boundary");
            Path file = directory.resolve("capital-hull.json");
            Files.write(file, JSON.writeValueAsBytes(tree));
            JsonNode parsed = JSON.readTree(Files.readAllBytes(file));
            assertEquals(JSON.readTree("{\"schema\":1,\"knownBlocks\":203367}"), parsed,
                    "stable field labels must not depend on renamed Java record components");
            assertEquals(new VsCapitalHull(203_367), mapper.treeToValue(parsed, VsCapitalHull.class));
        }
    }

    @Test
    void existingBase64AndBinaryMarkersMigrateToAnObjectAndSurviveAnotherSave() throws Exception {
        byte[] payload = legacy(1, 203_367);
        assertEquals("AAAAAQAAAAAAAxpn", Base64.getEncoder().encodeToString(payload),
                "the exact schema-1 marker retained from the failed real-server restart");
        for (ObjectMapper mapper : ENGINE_MAPPERS) {
            for (JsonNode old : List.of(new TextNode("AAAAAQAAAAAAAxpn"), new BinaryNode(payload))) {
                VsCapitalHull migrated = mapper.treeToValue(old, VsCapitalHull.class);
                assertEquals(new VsCapitalHull(203_367), migrated);
                JsonNode rewritten = mapper.valueToTree(migrated);
                assertTrue(rewritten.isObject());
                assertEquals(migrated, mapper.treeToValue(JSON.readTree(JSON.writeValueAsBytes(rewritten)),
                        VsCapitalHull.class));
            }
        }
    }

    @Test
    void malformedLegacyAndJsonMarkersNeverBecomeQualification() throws Exception {
        List<JsonNode> invalid = List.of(new TextNode(""), new TextNode("AAAAAQAAAAAAAxp"),
                new TextNode("AAAAAQAAAAAAAxpnn"), new TextNode("!!!!!!!!!!!!!!!!"),
                new BinaryNode(new byte[11]), new BinaryNode(new byte[13]),
                new TextNode(Base64.getEncoder().encodeToString(legacy(2, 203_367))),
                new BinaryNode(legacy(1, -1)), JSON.readTree("[]"), JSON.readTree("true"),
                JSON.readTree("{}"), JSON.readTree("{\"schema\":2,\"knownBlocks\":203367}"),
                JSON.readTree("{\"schema\":1.0,\"knownBlocks\":203367}"),
                JSON.readTree("{\"schema\":4294967297,\"knownBlocks\":203367}"),
                JSON.readTree("{\"schema\":1,\"knownBlocks\":-1}"),
                JSON.readTree("{\"schema\":1,\"knownBlocks\":1.5}"),
                JSON.readTree("{\"schema\":1,\"knownBlocks\":9223372036854775808}"),
                JSON.readTree("{\"schema\":1,\"knownBlocks\":\"203367\"}"),
                JSON.readTree("{\"schema\":1,\"knownBlocks\":null}"),
                JSON.readTree("{\"schema\":1,\"knownBlocks\":203367,\"extra\":true}"));
        for (ObjectMapper mapper : ENGINE_MAPPERS) {
            for (JsonNode value : invalid) {
                assertThrows(IOException.class, () -> mapper.treeToValue(value, VsCapitalHull.class), value.toString());
            }
            assertNull(mapper.treeToValue(JSON.getNodeFactory().nullNode(), VsCapitalHull.class),
                    "null is not a qualified marker");
        }
        assertEquals(new VsCapitalHull(Long.MAX_VALUE), roundTrip(new VsCapitalHull(Long.MAX_VALUE)));
        assertThrows(IllegalArgumentException.class, () -> new VsCapitalHull(-1));
    }

    @Test
    @SuppressWarnings("unchecked")
    void registrationUsesThePublicJacksonStrategyAndTheExistingStableKey() {
        AtomicReference<String> key = new AtomicReference<>();
        AtomicReference<AttachmentSerializer> serializer = new AtomicReference<>();
        AtomicReference<AttachmentRegistration<?>> registered = new AtomicReference<>();
        var builder = (AttachmentRegistration.Builder<VsCapitalHull>) Proxy.newProxyInstance(
                VsCoreApi.class.getClassLoader(), new Class<?>[] {AttachmentRegistration.Builder.class},
                (proxy, method, arguments) -> switch (method.getName()) {
                    case "key" -> { key.set((String) arguments[0]); yield proxy; }
                    case "serializer" -> { serializer.set((AttachmentSerializer) arguments[0]); yield proxy; }
                    case "useJacksonSerializer" -> {
                        serializer.set(JacksonAttachmentSerializer.INSTANCE); yield proxy;
                    }
                    case "build" -> Proxy.newProxyInstance(VsCoreApi.class.getClassLoader(),
                            new Class<?>[] {AttachmentRegistration.class},
                            (registration, getter, ignored) -> switch (getter.getName()) {
                                case "getAttachmentClass" -> VsCapitalHull.class;
                                case "getKey" -> key.get();
                                case "getSerializer" -> serializer.get();
                                default -> throw new UnsupportedOperationException(getter.toString());
                            });
                    default -> throw new UnsupportedOperationException(method.toString());
                });
        var api = (VsCoreApi) Proxy.newProxyInstance(VsCoreApi.class.getClassLoader(), new Class<?>[] {VsCoreApi.class},
                (proxy, method, arguments) -> switch (method.getName()) {
                    case "newAttachmentRegistrationBuilder" -> {
                        assertEquals(VsCapitalHull.class, arguments[0]);
                        yield builder;
                    }
                    case "registerAttachment" -> {
                        registered.set((AttachmentRegistration<?>) arguments[0]); yield null;
                    }
                    default -> throw new UnsupportedOperationException(method.toString());
                });
        VsCapitalHull.register(api);
        assertEquals("voidcraft:capital_hull", registered.get().getKey());
        assertEquals(VsCapitalHull.class, registered.get().getAttachmentClass());
        assertSame(JacksonAttachmentSerializer.INSTANCE, registered.get().getSerializer());
    }

    private static byte[] legacy(int schema, long blocks) {
        return ByteBuffer.allocate(12).putInt(schema).putLong(blocks).array();
    }

    private static VsCapitalHull roundTrip(VsCapitalHull saved) throws IOException {
        ObjectMapper mapper = ENGINE_MAPPERS.get(0);
        return mapper.treeToValue(JSON.readTree(JSON.writeValueAsBytes(mapper.valueToTree(saved))),
                VsCapitalHull.class);
    }
}
