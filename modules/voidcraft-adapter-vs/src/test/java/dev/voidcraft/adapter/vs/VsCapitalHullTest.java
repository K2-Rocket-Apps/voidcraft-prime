package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.UncheckedIOException;
import java.util.List;
import org.joml.primitives.AABBi;
import org.junit.jupiter.api.Test;

class VsCapitalHullTest {
    private static final AABBi BASTION = new AABBi(-40, 0, -95, 40, 40, 95);

    @Test
    void persistedQualificationProtectsRestartBeforeAnyBoundOrChunkIsAvailable() {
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
    void boundQualificationAlsoSurvivesRestartWithoutInventingABlockCount() {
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
    void stableBinaryPayloadRefusesUnsupportedTruncatedAndNegativeData() throws Exception {
        var bytes = new ByteArrayOutputStream();
        var output = new DataOutputStream(bytes);
        var serializer = new VsCapitalHull.Serializer();
        serializer.serialize(new VsCapitalHull(203_415), output);
        assertEquals(12, bytes.size(), "schema and workload only; no Java class/member names or world objects");
        assertEquals(1, new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())).readInt());
        assertEquals("voidcraft:capital_hull", VsCapitalHull.KEY);
        assertThrows(UncheckedIOException.class,
                () -> serializer.deserialize(new DataInputStream(new ByteArrayInputStream(new byte[3]))));
        bytes.reset();
        output.writeInt(2);
        output.writeLong(203_415);
        assertThrows(UncheckedIOException.class,
                () -> serializer.deserialize(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()))));
        bytes.reset();
        output.writeInt(1);
        output.writeLong(-1);
        assertThrows(UncheckedIOException.class,
                () -> serializer.deserialize(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()))));
    }

    private static VsCapitalHull roundTrip(VsCapitalHull saved) {
        var bytes = new ByteArrayOutputStream();
        var serializer = new VsCapitalHull.Serializer();
        serializer.serialize(saved, new DataOutputStream(bytes));
        return serializer.deserialize(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())));
    }
}
