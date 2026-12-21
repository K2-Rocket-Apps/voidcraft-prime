package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.core.api.ships.DragController;

class VsAirSampleTest {
    @Test
    void noGameThreadControllerEscapesIntoThePhysicsView() throws Exception {
        Class<?> view = Class.forName("dev.voidcraft.adapter.vs.VsShipAdapter$PhysicsShipView");
        assertFalse(Arrays.stream(view.getRecordComponents())
                .anyMatch(c -> DragController.class.isAssignableFrom(c.getType())),
                "DragController is @GameTickOnly");
    }

    @Test
    void publishedLoadDoesNotChangeIfTheEngineReusesTheVectors() {
        Vector3d drag = new Vector3d(3, -4, 5);
        Vector3d lift = new Vector3d(6, 7, 8);
        var controller = new RecordingDragController() {
            @Override
            public Vector3dc getDragForce() {
                return drag;
            }

            @Override
            public Vector3dc getLiftForce() {
                return lift;
            }
        };
        VsAirSample captured = VsAirSample.capture(controller, 400L);
        drag.set(Double.NaN);
        lift.zero();
        assertEquals(400L, captured.readAtNanos());
        assertEquals(3.0, captured.drag().x());
        assertEquals(5.0, captured.drag().z());
        assertEquals(7.0, captured.lift().y());
        VsAirSample partial = VsAirSample.capture(controller, 500L);
        assertFalse(partial.drag().available());
        assertEquals(0.0, partial.drag().z());
        assertTrue(partial.lift().available());
        VsAirSample missing = VsAirSample.capture(null, 600L);
        assertFalse(missing.drag().available());
        assertFalse(missing.lift().available());
    }

    @Test
    void reusedReadingsExposeTheirAgeOnTheIntervalTheyEstimate() {
        var recorder = new VsFlightRecorder(2, 150, 10);
        var reading = VsAirSample.capture(new RecordingDragController(), 2_000_000L);
        for (int k = 0; k <= VsFlightRecorder.AFTER + 2; k++) {
            double[] zero = new double[3];
            recorder.record(1, 1, k, (k + 1) * 10_000_000L, .01, zero,
                    new double[] {0, 0, k < 2 ? 0 : 20}, zero, 1e6, 0, zero, zero, 1, 1, false, reading);
        }
        var rows = new java.util.ArrayList<String>();
        recorder.drain(rows::addAll);
        assertTrue(rows.stream().anyMatch(s -> s.contains(" rel=-1 ")
                && s.contains("aero_source=game_sample aero_read_age_ms=28 drag_known=true lift_known=true")));
        assertTrue(rows.stream().anyMatch(s -> s.contains(" rel=0 ")
                && s.contains("aero_source=game_sample aero_read_age_ms=38")));
        assertTrue(rows.stream().anyMatch(s -> s.contains("aero_source=pending aero_read_age_ms=-1")));
    }
}
