package dev.voidcraft.adapter.vs.contact;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class ContactFramesTest {
    private final ContactMaterial.Cell a = cell(0), b = cell(1);
    private final ContactFrames frames = new ContactFrames(List.of(a, b));

    private static ContactMaterial.Cell cell(int side) {
        return new ContactMaterial.Cell(side, 1, 2, 3, "hull", new ContactMaterial.Resistance(100, 0), false);
    }

    private static ShipContact.Residual shape(ContactMaterial.Cell cell, double width) {
        return new ShipContact.Residual(cell, width * 100, width, 1, 1, (1 - width) * .5, 0, 0);
    }

    private static ShipContact.Lattice pose(double x) {
        return new ShipContact.Lattice(x, 0, 0, 0, 0, 0, 0, 0, 0, 1);
    }

    private void send(int step, ShipContact.Residual... changes) {
        frames.accept(new ShipContact.Geometry(step, pose(step), pose(-step), List.of(changes)));
    }

    @Test
    void firstPoseAndChangingGeometryWakeTheServerEvenWhenEditsAreExhausted() {
        var tasks = new java.util.ArrayDeque<Runnable>();
        var observed = new java.util.ArrayList<Long>();
        var stream = new java.util.concurrent.atomic.AtomicReference<ContactFrames>();
        var wake = new EditWindow.Signal(tasks::add, () -> {
            var reader = stream.get();
            var frame = reader.poll();
            if (frame != null) observed.add(frame.last());
            if (reader.finished()) observed.add(-1L);
        });
        var output = new ContactFrames(List.of(a, b), wake);
        stream.set(output);
        output.accept(new ShipContact.Geometry(10, pose(1), pose(-1), List.of()));
        assertEquals(1, tasks.size());
        tasks.remove().run();
        assertEquals(List.of(10L), observed);
        output.accept(new ShipContact.Geometry(11, pose(2), pose(-2), List.of()));
        assertTrue(tasks.isEmpty());
        output.accept(new ShipContact.Geometry(12, pose(3), pose(-3), List.of(shape(a, .5))));
        assertEquals(1, tasks.size());
        output.accept(new ShipContact.Geometry(13, pose(4), pose(-4), List.of(shape(a, 0))));
        assertEquals(1, tasks.size());
        tasks.remove().run();
        assertEquals(List.of(10L, 13L), observed);
        // Residual settling can run for thousands of intervals. Tick polling still
        // carries each latest dent without scheduling a fresh send every substep.
        output.accept(new ShipContact.Geometry(14, pose(5), pose(-5), List.of(shape(b, .9))));
        assertTrue(tasks.isEmpty());
        output.accept(new ShipContact.Geometry(15, pose(6), pose(-6), List.of(shape(b, 0))));
        assertEquals(1, tasks.size());
        tasks.remove().run();
        output.finish();
        tasks.remove().run();
        assertEquals(List.of(10L, 13L, 15L, -1L), observed);
    }

    @Test
    void oneCoalescedWakeSendsTheFinalPoseThenResumesNativeDrawingExactlyOnce() {
        var events = new java.util.ArrayList<String>();
        Runnable drain = () -> frames.sendNext(batch -> events.add("pose " + batch.last()), () -> events.add("resume"));
        drain.run();
        send(9, shape(a, .5));
        send(10, shape(b, 0));
        frames.finish();
        drain.run();
        assertEquals(List.of("pose 10", "resume"), events);
        drain.run();
        assertEquals(2, events.size());
    }

    @Test
    void aFailedFinalSendCannotSignalACompleteHandoff() {
        send(7);
        frames.finish();
        assertThrows(IllegalStateException.class, () -> frames.sendNext(batch -> {
            throw new IllegalStateException("disconnected");
        }, () -> { throw new AssertionError(); }));
        assertTrue(frames.invalid());
        frames.sendNext(batch -> { throw new AssertionError(); }, () -> { throw new AssertionError(); });
        assertFalse(frames.finished());
    }

    @Test
    void releaseWaitsForTheLastBatchAndCannotRestartTheOldSurvey() {
        send(4, shape(a, 0));
        send(5);
        assertFalse(frames.finished());
        frames.finish();
        assertFalse(frames.finished());
        assertEquals(5, frames.poll().last());
        assertTrue(frames.finished());
        frames.finish();
        assertNull(frames.poll());
        send(6);
        assertNull(frames.poll());
        assertTrue(frames.invalid());
    }

    @Test
    void aSlowReaderGetsOneFinalValuePerChangedCellAndTheMatchingPoses() {
        assertNull(frames.poll());
        send(5, shape(a, .75), shape(b, .7));
        send(6, shape(a, 0));
        send(7);
        var batch = frames.poll();
        assertEquals(5, batch.first());
        assertEquals(7, batch.last());
        assertEquals(pose(7), batch.left());
        assertEquals(pose(-7), batch.right());
        assertNull(frames.poll());
        send(8, shape(b, .5));
        assertEquals(List.of(shape(b, .5)), frames.poll().changes());
        send(9);
        assertEquals(List.of(), frames.poll().changes());
        assertEquals(List.of(shape(a, 0), shape(b, .7)), batch.changes());
        assertThrows(UnsupportedOperationException.class, () -> batch.changes().clear());
        assertFalse(frames.invalid());
    }

    @Test
    void discontinuityOrOtherSurveyInvalidatesThePresentationOnly() {
        send(4, shape(a, 0));
        send(6);
        assertTrue(frames.invalid());
        assertNull(frames.poll());
        var other = new ContactFrames(List.of(a, b));
        other.accept(new ShipContact.Geometry(4, pose(4), pose(-4), List.of(shape(cell(0), 0))));
        assertTrue(other.invalid());
        assertNull(other.poll());
        assertThrows(IllegalArgumentException.class, () -> new ContactFrames(List.of(a, a)));
    }

    @Test
    void crossingTheThreadBoundaryNeverSplitsAnInterval() {
        int count = 20000;
        var writer = CompletableFuture.runAsync(() -> {
            for (int i = 1; i <= count; i++) {
                double width = 1 - i / (double) count;
                send(i, shape(a, width), shape(b, width));
            }
        });
        long prior = 0;
        while (prior < count) {
            boolean finished = writer.isDone();
            var batch = frames.poll();
            if (batch == null) {
                if (finished) break;
                Thread.onSpinWait();
                continue;
            }
            assertEquals(prior + 1, batch.first());
            prior = batch.last();
            double width = 1 - prior / (double) count;
            assertEquals(List.of(shape(a, width), shape(b, width)), batch.changes());
            assertEquals(pose(prior), batch.left());
            assertEquals(pose(-prior), batch.right());
        }
        writer.join();
        assertEquals(count, prior);
        assertFalse(frames.invalid());
    }
}
