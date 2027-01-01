package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorLinkHook;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The force ramps in over the first ticks after a latch (ADR-0072 D5's clamps); the strain is the spring's ask past
 * the cap the beam holds with once that ramp is done, not past the ramp's own share. Live on 31 December the tow line
 * film's second bow beam latched a Corvette already running and went from strain 0 to 20 in its first tick
 * ({@code SNAP CANT_HOLD} one tick after {@code SYNC_LATCH}), because the ramp's first tick is a twentieth of the cap.
 */
class TractorLatchRampTest {

    @Test
    @DisplayName("a beam that latches a hull already moving away, slowly enough for the full beam to stop her, holds"
            + " her: it does not snap in the ramp's first ticks")
    void aMovingHullIsNotTornOffByTheRamp() {
        TractorWorld rig = new TractorWorld();
        WorldVector away = new WorldVector(30.0, 0, 0);
        // The film's strength: 30 %, 450 kN, still more than her 20 m/s^2 bound (400 kN), so the full beam stops her.
        assertTrue(rig.tractors.setStrength(TractorCommandOrigin.SERVER, rig.handle(rig.source), rig.emitter, 300,
                rig.world.tick()).isApplied());
        assertTrue(rig.press(TractorMode.HOLD).isApplied());
        List<String> trace = new ArrayList<>();
        boolean latched = false;
        for (int tick = 0; tick < 200; tick++) {
            rig.tick();
            if (!latched && rig.tractors.linkCount() > 0) {
                // The tick the beam takes her, she is already running from it: as the Corvette was when the tow line
                // film's warm beams took her again.
                latched = true;
                rig.world.setVelocities(rig.target, away, WorldVector.ZERO);
            }
            rig.tractors.emittersOf(rig.source).stream().findFirst().ifPresent(view -> trace.add(view.link()
                    .map(link -> "strain=" + Math.round(link.strain()))
                    .orElse("no link " + view.lastFault())));
        }
        assertTrue(latched, trace.toString());
        assertTrue(rig.events.stream().noneMatch(event -> event.kind() == TractorLinkHook.Kind.ENDED),
                "the beam let her go: " + rig.events + " " + trace);
        double apart = rig.world.state().kinematicsOf(rig.handle(rig.target)).orElseThrow()
                .linearVelocityMetresPerSecond().x()
                - rig.world.state().kinematicsOf(rig.handle(rig.source)).orElseThrow()
                        .linearVelocityMetresPerSecond().x();
        assertTrue(Math.abs(apart) < 1.0, "the beam has stopped her running from it: " + apart + " m/s " + trace);
    }
}
