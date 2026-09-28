package dev.voidcraft.adapter.fabric.client.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.projectile.ProjectileClientState;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.tractor.TractorBeamCadence;
import dev.voidcraft.model.tractor.TractorBeamPhase;
import dev.voidcraft.model.tractor.TractorBeamSample;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The beam store's clock counts server-side Voidcraft ticks, so in the developer's slow motion
 * (ADR-0059) a held beam survives the gap between two keep-alives — which at 0.25× is 80 client
 * ticks, longer than the 60-tick stale window it would otherwise be retired by.
 */
class TractorBeamClientStateTimescaleTest {

    @AfterEach
    void restore() {
        ProjectileClientState.resetTimescale();
        TractorBeamClientState.reset();
    }

    @Test
    @DisplayName("at a quarter speed a held beam outlives the slowed keep-alive gap, and the animation keeps time")
    void slowMotionKeepsTheBeam() {
        ProjectileClientState.timescale(250);
        TractorBeamClientState.reset();
        TractorBeamSample held = new TractorBeamSample(new ModelPoint(0.5, 1.5, 3.5), 22L,
                new ModelPoint(0.5, 2.5, -30.5), TractorMode.PULL, 1, TractorBeamPhase.HELD);
        TractorBeamClientState.effects().accept(7L, List.of(held), TractorBeamClientState.tick());
        long before = TractorBeamClientState.tick();
        double secondsBefore = TractorBeamClientState.seconds(0.0);

        int slowedKeepAliveGap = TractorBeamCadence.HEARTBEAT_TICKS * 4;
        for (int tick = 0; tick < slowedKeepAliveGap; tick++) {
            TractorBeamClientState.advanceTick();
        }

        assertEquals(before + TractorBeamCadence.HEARTBEAT_TICKS, TractorBeamClientState.tick());
        assertTrue(TractorBeamClientState.tick() - before < TractorBeamCadence.CLIENT_STALE_TICKS);
        List<?> drawn = TractorBeamClientState.effects().beams(TractorBeamClientState.tick(), 0.0);
        assertEquals(1, drawn.size(), "the beam must not go stale between two slowed keep-alives");
        assertFalse(TractorBeamClientState.effects().beams(TractorBeamClientState.tick(), 0.0).get(0).ending());
        assertEquals(slowedKeepAliveGap / 20.0, TractorBeamClientState.seconds(0.0) - secondsBefore, 1e-9,
                "the sweep and the chevron run at the frame rate");
    }
}
