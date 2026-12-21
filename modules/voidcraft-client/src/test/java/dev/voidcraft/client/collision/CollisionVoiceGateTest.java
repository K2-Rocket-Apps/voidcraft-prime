package dev.voidcraft.client.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.collision.CollisionVoiceGate.Decision;
import dev.voidcraft.client.collision.CollisionVoiceGate.Key;
import dev.voidcraft.model.collision.CollisionCue.Band;
import org.junit.jupiter.api.Test;

/** Issue #684: one voice per cluster, a per-tick ceiling, and a 100-contact burst inside it. */
final class CollisionVoiceGateTest {

    @Test
    void anOverloadedFieldNeverSilencesTheHullBreakThatFollowedInTheSameSlice() {
        var gate = new CollisionVoiceGate();
        var key = new Key(7, 1, 3);
        var field = new Key(7, 1, 3, true);
        assertEquals(Decision.SOUND, gate.offer(field, Band.HEAVY, 100));
        assertEquals(Decision.SOUND, gate.offer(key, Band.MODERATE, 100));
        assertEquals(Decision.CLUSTERED, gate.offer(field, Band.HEAVY, 100));
        assertEquals(Decision.CLUSTERED, gate.offer(key, Band.MODERATE, 100));
        assertEquals(2, gate.sounded());
    }

    @Test
    void aClusterIsOneVoiceUnlessItEscalates() {
        CollisionVoiceGate gate = new CollisionVoiceGate();
        Key key = new Key(7, 1, 3);
        assertEquals(Decision.SOUND, gate.offer(key, Band.MODERATE, 100));
        assertEquals(Decision.CLUSTERED, gate.offer(key, Band.LIGHT, 101));
        assertEquals(Decision.CLUSTERED, gate.offer(key, Band.MODERATE, 102));
        assertEquals(Decision.SOUND, gate.offer(key, Band.SEVERE, 103));
        assertEquals(Decision.CLUSTERED, gate.offer(key, Band.HEAVY, 104));
        // The cluster ends CLUSTER_TICKS after it opened, and the episode is heard again.
        assertEquals(Decision.SOUND, gate.offer(key, Band.LIGHT, 100 + CollisionVoiceGate.CLUSTER_TICKS));
    }

    @Test
    void aHundredContactBurstStaysInsideTheCeiling() {
        CollisionVoiceGate gate = new CollisionVoiceGate();
        int sounded = 0;
        for (int i = 0; i < 100; i++) {
            if (gate.offer(new Key(1 + i % 3, 1, i), Band.values()[i % 4], 500) == Decision.SOUND) {
                sounded++;
            }
        }
        assertEquals(CollisionVoiceGate.MAX_PER_TICK, sounded);
        assertEquals(100 - CollisionVoiceGate.MAX_PER_TICK, gate.dropped());
        assertTrue(gate.clusters().size() <= CollisionVoiceGate.MAX_CLUSTERS);
        // The next tick admits again.
        assertEquals(Decision.SOUND, gate.offer(new Key(9, 1, 1), Band.LIGHT, 501));
    }

    @Test
    void aLateSevereImpactSurvivesANoisyTick() {
        CollisionVoiceGate gate = new CollisionVoiceGate();
        for (int i = 1; i < 100; i++) {
            gate.offer(new Key(1, 1, i), Band.LIGHT, 1);
        }
        assertEquals(Decision.SOUND, gate.offer(new Key(1, 1, 100), Band.SEVERE, 1));
        assertEquals(CollisionVoiceGate.MAX_PER_TICK, gate.sounded());
        assertEquals(96, gate.dropped());
    }

    @Test
    void manyEpisodesNeverGrowTheMemoryPastItsCap() {
        CollisionVoiceGate gate = new CollisionVoiceGate();
        for (int i = 0; i < 1000; i++) {
            gate.offer(new Key(1, 1, i), Band.LIGHT, i / 4);
            assertTrue(gate.clusters().size() <= CollisionVoiceGate.MAX_CLUSTERS);
        }
    }
}
