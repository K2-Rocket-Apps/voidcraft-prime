package dev.voidcraft.domain.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.farhull.FarHullEntry;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * One player's far hulls of a break-in (ADR-0187): sent at once, at no place, with her coarsest level first, kept while
 * shown, and taken away when she is not, without a server.
 */
class FarHullBreachStreamTest {

    private static final int ALL = 0b111;

    private static FarHullBreachStream.Shown host(int revision, int levels) {
        return new FarHullBreachStream.Shown(22, 3, revision, 150, levels);
    }

    @Test
    void sheIsSentAtOnceAtNoPlaceAndHerCoarsestLevelGoesFirst() {
        FarHullBreachStream stream = new FarHullBreachStream();
        FarHullBreachStream.Plan plan = stream.plan(100, List.of(host(7, ALL)));
        assertEquals(1, plan.entries().size());
        FarHullEntry.Update update = assertInstanceOf(FarHullEntry.Update.class, plan.entries().get(0));
        // Red if her corridor slot went out with her: the pose is never used, so it says nothing.
        assertEquals(WorldPoint.ORIGIN, update.worldAnchor());
        assertEquals(ModelPoint.ORIGIN, update.modelAnchor());
        assertEquals(Rotation.IDENTITY, update.rotation());
        assertEquals(WorldVector.ZERO, update.velocity());
        assertEquals(WorldVector.ZERO, update.angularVelocity());
        assertEquals(150f, update.radius());
        assertEquals(List.of(new FarHullBreachStream.Push(22, 3, 7, 2), new FarHullBreachStream.Push(22, 3, 7, 1),
                new FarHullBreachStream.Push(22, 3, 7, 0)), plan.pushes());
    }

    @Test
    void sheIsKeptFreshAndHerLevelsAreNotSentTwice() {
        FarHullBreachStream stream = new FarHullBreachStream();
        stream.plan(100, List.of(host(7, ALL)));
        FarHullBreachStream.Plan soon = stream.plan(102, List.of(host(7, ALL)));
        assertTrue(soon.entries().isEmpty());
        assertTrue(soon.pushes().isEmpty(), "red if each pass sent her whole shape again");
        FarHullBreachStream.Plan kept = stream.plan(100 + FarHullBreachStream.KEEP_TICKS, List.of(host(7, ALL)));
        assertEquals(1, kept.entries().size(), "red if she went stale on the client while still shown");
        assertTrue(kept.pushes().isEmpty());
    }

    @Test
    void aNewRevisionIsSentAgainWithItsLevels() {
        FarHullBreachStream stream = new FarHullBreachStream();
        stream.plan(100, List.of(host(7, ALL)));
        FarHullBreachStream.Plan changed = stream.plan(102, List.of(host(8, ALL)));
        assertEquals(1, changed.entries().size());
        assertEquals(3, changed.pushes().size());
        assertEquals(8, changed.pushes().get(0).revision());
        assertEquals(2, changed.pushes().get(0).level());
    }

    @Test
    void aLevelHerShapeLacksIsSentOnceItIsMade() {
        FarHullBreachStream stream = new FarHullBreachStream();
        FarHullBreachStream.Plan first = stream.plan(100, List.of(host(7, 0b100)));
        assertEquals(List.of(new FarHullBreachStream.Push(22, 3, 7, 2)), first.pushes());
        FarHullBreachStream.Plan later = stream.plan(102, List.of(host(7, ALL)));
        assertEquals(List.of(new FarHullBreachStream.Push(22, 3, 7, 1), new FarHullBreachStream.Push(22, 3, 7, 0)),
                later.pushes());
    }

    @Test
    void sheIsTakenAwayWhenNoLongerShown() {
        FarHullBreachStream stream = new FarHullBreachStream();
        stream.plan(100, List.of(host(7, ALL)));
        assertFalse(stream.idle());
        FarHullBreachStream.Plan gone = stream.plan(102, List.of());
        assertEquals(1, gone.entries().size());
        FarHullEntry.Gone entry = assertInstanceOf(FarHullEntry.Gone.class, gone.entries().get(0));
        assertEquals(22, entry.id());
        assertTrue(stream.idle(), "red if a player kept a stream after the break-in ended");
        assertTrue(stream.plan(104, List.of()).entries().isEmpty());
    }

    @Test
    void levelsLostOnTheWayAreSentAgainWhenAskedTo() {
        FarHullBreachStream stream = new FarHullBreachStream();
        stream.plan(100, List.of(host(7, ALL)));
        stream.resend();
        FarHullBreachStream.Plan again = stream.plan(102, List.of(host(7, ALL)));
        assertEquals(3, again.pushes().size());
        assertEquals(1, again.entries().size(), "red if her update were not told again first: a client takes a level"
                + " only for a ship it was told of");
    }
}
