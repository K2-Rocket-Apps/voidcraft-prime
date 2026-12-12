package dev.voidcraft.domain.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.collision.CollisionCue;
import dev.voidcraft.model.collision.EpisodeId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Issue #683 (E1): a tick's cues are bounded, and a burst drops what is decorative first. */
class CollisionCueBookTest {
    private static final EpisodeId EPISODE = new EpisodeId(new DimensionKey("minecraft", "overworld"),
            new ShipKey(1), Optional.empty(), 1, 1, 0, new BlockCell(0, 0, 0));

    private static CollisionCue cue(CollisionCue.Kind kind, int i) {
        return new CollisionCue(new ShipKey(1), EPISODE, kind, new ModelPoint(i, 0, 0), new ModelVector(0, -1, 0),
                CollisionCue.Band.LIGHT, Optional.empty(), i);
    }

    @Test
    void aHundredContactBurstKeepsTheCapAndEveryCrushOverEveryScuff() {
        var book = new CollisionCueBook();
        for (int i = 0; i < 60; i++) {
            book.offer(cue(CollisionCue.Kind.CONTACT_CUE, i));
        }
        for (int i = 0; i < 40; i++) {
            assertTrue(book.offer(cue(CollisionCue.Kind.CRUSH, 100 + i)));
        }
        var drained = book.drain();
        assertEquals(CollisionCueBook.MAX_PER_TICK, drained.size());
        assertEquals(40, drained.stream().filter(c -> c.kind() == CollisionCue.Kind.CRUSH).count());
        assertTrue(book.describe().contains("offered=100 dropped=36"), book.describe());
        assertTrue(book.drain().isEmpty());
    }

    @Test
    void aFullBookOfCrushesRefusesTheNextAndCountsIt() {
        var book = new CollisionCueBook();
        for (int i = 0; i < CollisionCueBook.MAX_PER_TICK; i++) {
            book.offer(cue(CollisionCue.Kind.CRUSH, i));
        }
        assertFalse(book.offer(cue(CollisionCue.Kind.CRUSH, 999)));
        assertFalse(book.offer(cue(CollisionCue.Kind.CONTACT_CUE, 999)));
        assertTrue(book.describe().contains("dropped=2"), book.describe());
    }

    @Test
    void bandsFollowTheCommittedJoules() {
        assertEquals(CollisionCue.Band.LIGHT, CollisionCue.Band.of(0));
        assertEquals(CollisionCue.Band.MODERATE, CollisionCue.Band.of(1_000_000));
        assertEquals(CollisionCue.Band.HEAVY, CollisionCue.Band.of(28_666_665));
        assertEquals(CollisionCue.Band.SEVERE, CollisionCue.Band.of(100_000_000));
    }
}
