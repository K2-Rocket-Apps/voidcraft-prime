package dev.voidcraft.adapter.fabric.client.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.transporter.TransportEffectTimeline;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.transporter.TransportCycleEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** One transport as this client follows it, and the scene it makes each frame (#1114). */
class TransportRunTest {

    private static final UUID OPERATION = new UUID(1, 1);
    private static final UUID CREW = new UUID(7, 0x2A0);
    private static final WorldPoint PAD = new WorldPoint(10.5, 65, 10.5);
    private static final WorldPoint AWAY = new WorldPoint(40.5, 65, 10.5);

    /** Places every end where it was told, upright: a client that holds no ship. */
    private static final TransportRun.StandMaker OPEN = (passenger, arriving, end, at, fresh, seed) -> Optional.of(
            new TransportScene.Stand(passenger, arriving, new Vector3d(at.x(), at.y(), at.z()), new Vector3f(0, 1, 0),
                    BeamDeck.OPEN_METRES, false, 1.8, seed));

    private static TransportCycleEvent event(TransportCycleEvent.Kind kind, int tick, boolean committed,
            WorldPoint from, WorldPoint to) {
        return new TransportCycleEvent(kind, OPERATION, tick, List.of(new TransportCycleEvent.Leg(CREW,
                Optional.ofNullable(from).map(TransportCycleEvent.End::new),
                Optional.ofNullable(to).map(TransportCycleEvent.End::new))), TransportCycleEvent.Look.STANDARD, 32,
                committed);
    }

    private static TransportCycleEvent event(TransportCycleEvent.Kind kind, int tick) {
        return event(kind, tick, kind == TransportCycleEvent.Kind.COMMIT || kind == TransportCycleEvent.Kind.COMPLETE,
                PAD, AWAY);
    }

    @Test
    @DisplayName("a committed transport: both stands, the tick with its fraction, nothing cut")
    void aCommit() {
        TransportRun run = new TransportRun(event(TransportCycleEvent.Kind.START, 0), 100);
        run.accept(event(TransportCycleEvent.Kind.COMMIT, 32), 132);
        TransportScene scene = run.scene(133, 0.5f, OPEN);
        assertEquals(33.5, scene.tick(), 1e-9);
        assertTrue(scene.committed());
        assertFalse(scene.aborted());
        assertEquals(TransportEffectTimeline.NOT_CUT, scene.since());
        assertEquals(2, scene.stands().size());
        TransportScene.Stand from = scene.stands().get(0);
        TransportScene.Stand to = scene.stands().get(1);
        assertFalse(from.arriving());
        assertTrue(to.arriving());
        assertEquals(new Vector3d(40.5, 65, 10.5), to.feet());
        assertEquals(from.seed(), to.seed(), "one passenger, one seed");
        assertTrue(from.seed() >= 0 && from.seed() <= 64);
        assertEquals(TransportEffectTimeline.dissolve(33.5, true, -1, -1), run.dissolve(133, 0.5f), 1e-9);
        assertFalse(run.hidden(133));
        assertTrue(run.hidden(132));
    }

    @Test
    @DisplayName("an abort: the scene is held at its cut and fades by the ticks since, never brightening")
    void anAbort() {
        TransportRun run = new TransportRun(event(TransportCycleEvent.Kind.START, 0), 100);
        double before = run.dissolve(127, 0.9f);
        run.accept(event(TransportCycleEvent.Kind.ABORT, 28), 128);
        TransportScene scene = run.scene(130, 0.5f, OPEN);
        assertTrue(scene.aborted());
        assertEquals(28.0, scene.cut(), 1e-9);
        assertEquals(28.0, scene.tick(), 1e-9, "the film stops at the cut");
        assertEquals(2.5, scene.since(), 1e-9);
        assertFalse(scene.committed());
        assertTrue(run.dissolve(128, 0.0f) >= before - 0.07, "the body does not snap back: " + before);
        double previous = run.dissolve(128, 0.0f);
        for (long tick = 128; tick < 150; tick++) {
            for (float partial = 0; partial < 1; partial += 0.25f) {
                double now = run.dissolve(tick, partial);
                assertTrue(now <= previous + 1e-12, "rises at " + tick + "+" + partial);
                previous = now;
                assertFalse(run.hidden(tick), "an aborted passenger is never hidden");
            }
        }
        assertEquals(0.0, previous);
        assertEquals(0.0, TransportEffectTimeline.sourceColumn(scene.tick(), scene.cut(), 12.0));
    }

    @Test
    @DisplayName("a late joiner first told at tick 40 sees the arrival, not a passenger held at the source")
    void aLateJoin() {
        TransportRun run = new TransportRun(event(TransportCycleEvent.Kind.UPDATE, 40, true, null, AWAY), 500);
        TransportScene scene = run.scene(500, 0.0f, OPEN);
        assertEquals(40.0, scene.tick(), 1e-9);
        assertTrue(scene.committed());
        assertEquals(1, scene.stands().size(), "only the end this viewer was told");
        assertTrue(scene.stands().get(0).arriving());
        assertEquals(1.0 - 7.0 / 16.0, run.dissolve(500, 0.0f), 1e-9);
        assertFalse(run.hidden(500));
        assertEquals(0.0, TransportEffectTimeline.flash(scene.tick(), false), "no flash replayed");
        assertEquals(0.0, TransportEffectTimeline.sourceRing(scene.tick(), true, -1, -1), "nor the ring");
        TransportRun early = new TransportRun(event(TransportCycleEvent.Kind.UPDATE, 20, false, PAD, null), 500);
        assertEquals(20.0, early.scene(500, 0.0f, OPEN).tick(), 1e-9);
        assertFalse(early.scene(500, 0.0f, OPEN).committed());
    }

    @Test
    @DisplayName("with no commit from a lagging server the clock holds at the commit, and goes on from there")
    void theClockHoldsAtTheCommit() {
        TransportRun run = new TransportRun(event(TransportCycleEvent.Kind.START, 0), 0);
        for (long tick = 0; tick <= 45; tick++) {
            run.hold(tick);
        }
        TransportScene held = run.scene(45, 0.9f, OPEN);
        assertEquals(32.0, held.tick(), 1e-9, "never past the commit the server has not reported");
        assertTrue(held.raw() <= 32.0);
        assertTrue(run.hidden(45), "the passenger stays between the two places, drawn in neither");
        assertEquals(1.0, run.dissolve(45, 0.9f), 1e-9);
        // The game holds each tick's clock before it hands over an event heard on that tick.
        run.hold(46);
        run.accept(event(TransportCycleEvent.Kind.COMMIT, 32), 46);
        run.hold(47);
        assertEquals(33.0, run.scene(47, 0.0f, OPEN).tick(), 1e-9, "and runs on from the commit once it comes");
    }

    @Test
    @DisplayName("an end is drawn where it was told, moved smoothly to each new place, and quiet ends are named")
    void placesBetweenUpdates() {
        TransportRun run = new TransportRun(event(TransportCycleEvent.Kind.START, 0), 0);
        run.accept(event(TransportCycleEvent.Kind.UPDATE, 2, false, new WorldPoint(12.5, 65, 10.5), AWAY), 2);
        assertEquals(11.5, run.scene(3, 0.0f, OPEN).stands().get(0).feet().x, 1e-9);
        List<Boolean> fresh = new ArrayList<>();
        TransportRun.StandMaker watch = (passenger, arriving, end, at, isFresh, seed) -> {
            fresh.add(isFresh);
            return Optional.empty();
        };
        assertTrue(run.scene(2 + TransportRun.QUIET_TICKS, 0.0f, watch).stands().isEmpty());
        assertEquals(List.of(true, true), fresh);
        fresh.clear();
        run.scene(3 + TransportRun.QUIET_TICKS, 0.0f, watch);
        assertEquals(List.of(false, false), fresh, "told nothing for longer than that");
    }

    @Test
    @DisplayName("the nearest 16 transports and the nearest 24 stands are drawn")
    void limits() {
        List<TransportScene> scenes = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            List<TransportScene.Stand> stands = new ArrayList<>();
            for (int j = 0; j < 2; j++) {
                stands.add(new TransportScene.Stand(new UUID(i, j), j == 1, new Vector3d(i * 10 + j, 64, 0),
                        new Vector3f(0, 1, 0), 7, false, 1.8, 1));
            }
            scenes.add(new TransportScene(TransportCycleEvent.Look.STANDARD, 10, 10, false, -1, -1, stands));
        }
        java.util.Collections.reverse(scenes);
        List<TransportScene> drawn = TransportRun.nearest(scenes, new Vector3d(0, 64, 0));
        assertEquals(12, drawn.size(), "16 transports, and of their 32 stands the nearest 24");
        assertEquals(24, drawn.stream().mapToInt(scene -> scene.stands().size()).sum());
        assertEquals(0.0, drawn.get(0).stands().get(0).feet().x, 1e-9, "nearest first");
        assertTrue(drawn.stream().flatMap(scene -> scene.stands().stream())
                .allMatch(stand -> stand.feet().x < 120), "the far ones are left out");
    }

    @Test
    @DisplayName("an abort and a new transport on one pad: the body follows whichever has dissolved it further")
    void anAbortAndANewOne() {
        TransportRun aborted = new TransportRun(event(TransportCycleEvent.Kind.START, 0), 100);
        aborted.accept(event(TransportCycleEvent.Kind.ABORT, 28), 128);
        TransportRun again = new TransportRun(new TransportCycleEvent(TransportCycleEvent.Kind.START, new UUID(2, 2),
                0, List.of(new TransportCycleEvent.Leg(CREW, PAD, AWAY))), 130);
        assertEquals(aborted, TransportRun.carrying(List.of(again, aborted), CREW, 131, 0.0f).orElseThrow(),
                "the aborted one is still fading");
        assertEquals(again, TransportRun.carrying(List.of(aborted, again), CREW, 170, 0.0f).orElseThrow(),
                "and once it is solid the new one has it");
        assertEquals(Optional.empty(), TransportRun.carrying(List.of(aborted, again), new UUID(9, 9), 131, 0.0f));
    }

    @Test
    @DisplayName("finding 2: a run first heard of after its start plays no cue already past")
    void aLateJoinerHearsNoCueAlreadyPast() {
        TransportRun late = new TransportRun(event(TransportCycleEvent.Kind.UPDATE, 40, true, PAD, AWAY), 500);
        assertEquals(40, late.lastCueTick(), "the cues up to tick 40 are already over");
        assertTrue(TransportEffectTimeline.cues(late.lastCueTick(), late.standard(501), late.committed()).isEmpty(),
                "neither the dematerialize nor the materialize is played again");
        TransportRun committing = new TransportRun(event(TransportCycleEvent.Kind.COMMIT, 32), 500);
        assertEquals(32, committing.lastCueTick());
        assertEquals(List.of(dev.voidcraft.model.audio.CombatCue.TRANSPORTER_MATERIALIZE),
                TransportEffectTimeline.cues(committing.lastCueTick(), 33, true), "what is still to come is played");
        TransportRun started = new TransportRun(event(TransportCycleEvent.Kind.START, 0), 500);
        assertEquals(-1, started.lastCueTick(), "a start hears the energize");
    }

    @Test
    @DisplayName("finding 3: of a 16-passenger transport seen from the last pad, the 24 nearest stands are drawn")
    void theNearestStandsOfABigTransport() {
        List<TransportCycleEvent.Leg> legs = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            legs.add(new TransportCycleEvent.Leg(new UUID(8, i), new WorldPoint(i * 3.0, 65, 0),
                    new WorldPoint(i * 3.0, 65, 6)));
        }
        TransportRun run = new TransportRun(new TransportCycleEvent(TransportCycleEvent.Kind.START, OPERATION, 0,
                legs), 0);
        List<TransportScene> drawn = TransportRun.nearest(List.of(run.scene(0, 0.0f, OPEN)),
                new Vector3d(45.0, 66.6, 0.5));
        List<TransportScene.Stand> stands = drawn.get(0).stands();
        assertEquals(24, stands.size());
        for (int i = 4; i < 16; i++) {
            UUID passenger = new UUID(8, i);
            assertEquals(2, stands.stream().filter(stand -> stand.passenger().equals(passenger)).count(),
                    "passenger " + (i + 1) + " keeps both beams");
        }
        assertTrue(stands.stream().noneMatch(stand -> stand.passenger().equals(new UUID(8, 0))),
                "the farthest go");
    }

    @Test
    @DisplayName("finding 4: first heard at 33, 34 or 35, the clock is where the server is")
    void firstHeardJustAfterTheCommit() {
        for (int tick = 33; tick <= 35; tick++) {
            TransportRun run = new TransportRun(event(TransportCycleEvent.Kind.UPDATE, tick, true, null, AWAY), 900);
            assertEquals(tick, run.tick(900), "first heard at " + tick);
            assertEquals(tick, run.scene(900, 0.0f, OPEN).tick(), 1e-9, "first heard at " + tick);
        }
    }

    @Test
    @DisplayName("finding 5: every other transport carrying the passenger is named, and none allocates nothing")
    void theOtherTransportsCarryingThem() {
        TransportRun aborted = new TransportRun(event(TransportCycleEvent.Kind.START, 0), 100);
        aborted.accept(event(TransportCycleEvent.Kind.ABORT, 28), 128);
        TransportRun again = new TransportRun(new TransportCycleEvent(TransportCycleEvent.Kind.START, new UUID(2, 2),
                0, List.of(new TransportCycleEvent.Leg(CREW, PAD, AWAY))), 130);
        TransportRun stranger = new TransportRun(new TransportCycleEvent(TransportCycleEvent.Kind.START,
                new UUID(3, 3), 0, List.of(new TransportCycleEvent.Leg(new UUID(9, 9), PAD, AWAY))), 130);
        List<TransportRun> runs = List.of(aborted, stranger, again);
        TransportRun chosen = TransportRun.carrying(runs, CREW, 131, 0.0f).orElseThrow();
        assertEquals(List.of(again), TransportRun.others(runs, chosen, CREW));
        assertEquals(List.of(aborted), TransportRun.others(runs, again, CREW));
        assertTrue(TransportRun.others(List.of(again, stranger), again, CREW) == List.<TransportRun>of(),
                "one transport alone allocates no list");
    }
}
