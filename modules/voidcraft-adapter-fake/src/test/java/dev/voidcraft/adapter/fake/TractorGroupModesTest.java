package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorEmitterSwitch;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Beams in different modes on one hull do not share its load (plan 3.2): a HOLD beside a PUSH pulls what the HOLD
 * alone would. Shared, each beam solved its own spring against both beams' caps and pulled half of it, so under the
 * cap the HOLD pulled half its ask and the PUSH pushed half its push, and each judged its strain against a cap that
 * was not its own. Two rigs are driven alike, both hulls anchored 0.3 m off the HOLD's rest; in the second the PUSH
 * beam is switched off and not pressed, so the HOLD holds alone.
 */
class TractorGroupModesTest {

    private static final BlockCell SECOND = new BlockCell(4, 0, 1);

    @Test
    @DisplayName("a HOLD beside a PUSH on the same hull pulls, tick by tick, what it pulls alone")
    void beamsInOtherModesDoNotShare() {
        TractorWorld both = rig(true);
        TractorWorld alone = rig(false);
        int latched = -1;
        double worst = 0.0;
        for (int tick = 0; tick < 300; tick++) {
            both.tick();
            alone.tick();
            if (latched < 0 && both.tractors.linkCount() == 2) {
                latched = tick;
            }
            double held = force(alone, alone.emitter);
            assertTrue(held > 0.0, "the HOLD alone pulls: " + alone.events);
            worst = Math.max(worst, Math.abs(force(both, both.emitter) / held - 1.0));
        }
        assertTrue(latched >= 0, "the PUSH beam latched: " + both.events);
        assertEquals(1, alone.tractors.linkCount(), "the PUSH beam switched off never latched: " + alone.events);
        assertTrue(worst < 0.001, "beside the PUSH the HOLD pulled off its own pull by " + worst);
    }

    /** Both hulls anchored; the HOLD latched, the hull moved 0.3 m off its rest, and the second beam pressed PUSH. */
    private static TractorWorld rig(boolean pushOn) {
        TractorWorld rig = new TractorWorld();
        rig.world.anchor(rig.source);
        rig.world.anchor(rig.target);
        rig.tractors.setAutoLevel(TractorCommandOrigin.SERVER, rig.source, TractorAutoLevel.MANUAL);
        ComponentKey push = rig.installEmitter(rig.source, SECOND, TractorWorld.PLUS_X);
        if (!pushOn) {
            rig.tractors.setSwitch(TractorCommandOrigin.SERVER, rig.handle(rig.source), Optional.of(push),
                    TractorEmitterSwitch.POWER, false, rig.world.tick());
        }
        assertTrue(rig.press(TractorMode.HOLD).isApplied());
        for (int tick = 0; tick < 400 && rig.tractors.linkCount() == 0; tick++) {
            rig.tick();
        }
        assertEquals(1, rig.tractors.linkCount(), "the HOLD latched: " + rig.events);
        rig.world.reposition(rig.target, new WorldPoint(30.3, 100, 0), Rotation.IDENTITY);
        if (pushOn) {
            assertTrue(rig.tractors.requestMode(TractorCommandOrigin.SERVER, rig.handle(rig.source), push,
                    TractorMode.PUSH, TractorAim.BORESIGHT, Optional.empty(), Optional.empty(), rig.world.tick())
                    .isApplied(), "the PUSH pressed");
        }
        return rig;
    }

    private static double force(TractorWorld rig, ComponentKey emitter) {
        return rig.tractors.emittersOf(rig.source).stream().filter(view -> view.emitter().equals(emitter))
                .flatMap(view -> view.link().stream()).map(TractorViews.Link::force).mapToDouble(WorldVector::length)
                .findFirst().orElse(0.0);
    }
}
