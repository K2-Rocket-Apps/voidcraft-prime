package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorLinkHook;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorEmitterSwitch;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Plan 3.2's shares: the beams on one hull pull as one beam with their caps together, each the share of it its own
 * cap gives, and each judges its strain by that share. Live on 31 December the tow line film's two bow beams caught
 * the running Corvette on one tick and both strained out three ticks later ({@code SNAP CANT_HOLD}): each had judged
 * the whole catch against its own cap. The source is held still, as a Tug at her station is.
 */
class TractorGroupShareTest {

    /** A hull running from the beams this fast tears one off but not two that take her together. */
    private static final double RUNNING = 35.0;

    @Test
    @DisplayName("two beams that take a running hull on one tick hold her where one alone tears off and gives her up")
    void twoBeamsCatchingTogetherHoldHer() {
        Caught two = catchAt(RUNNING, true);
        assertTrue(two.ends().isEmpty(), "the two beams let her go: " + two.ends());
        assertEquals(2, two.rig().tractors.linkCount(), "both still hold her");

        // One beam alone, the same catch: it strains out and, taking her again, gives her up, as before the shares.
        Caught one = catchAt(RUNNING, false);
        assertEquals(List.of(TractorFaultCode.OVERSTRAINED, TractorFaultCode.CANT_HOLD), one.ends(),
                "a beam alone tears and gives up exactly as it did");
    }

    @Test
    @DisplayName("a group whose beams together cannot hold her still gives her up")
    void aGroupTooWeakStillGivesUp() {
        Caught two = catchAt(RUNNING, true, 100);
        assertTrue(two.ends().contains(TractorFaultCode.CANT_HOLD), "two weak beams still give up: " + two.ends());
    }

    @Test
    @DisplayName("a beam lost from a group leaves its share to the others: the one left pulls the whole load")
    void aBeamLostRaisesTheOthersShare() {
        Caught two = catchAt(0.0, true);
        TractorWorld rig = two.rig();
        // A steady 300 kN pull, within one beam's 400 kN, held by both.
        WorldVector pull = new WorldVector(300_000.0 / TractorWorld.TARGET_MASS * 0.05, 0, 0);
        for (int tick = 0; tick < 200; tick++) {
            drag(rig, pull);
        }
        double before = force(rig, rig.emitter);
        double other = force(rig, two.second());
        assertEquals(before, other, 0.1 * before, "two equal beams pull half each");
        rig.tractors.setSwitch(TractorCommandOrigin.SERVER, rig.handle(rig.source), Optional.of(two.second()),
                TractorEmitterSwitch.POWER, false, rig.world.tick());
        for (int tick = 0; tick < 200; tick++) {
            drag(rig, pull);
        }
        double after = force(rig, rig.emitter);
        assertEquals(1, rig.tractors.linkCount(), "the second beam went with its power");
        assertTrue(after > 1.7 * before, "the beam left took the whole load: " + before + " N then " + after + " N");
    }

    private record Caught(TractorWorld rig, ComponentKey second, List<TractorFaultCode> ends) {
    }

    private static Caught catchAt(double speed, boolean two) {
        return catchAt(speed, two, 1000);
    }

    /** Both beams pressed on one tick at Manual (nobody called), the hull set running the tick they hold her. */
    private static Caught catchAt(double speed, boolean two, int permille) {
        TractorWorld rig = new TractorWorld();
        rig.tractors.setAutoLevel(TractorCommandOrigin.SERVER, rig.source, TractorAutoLevel.MANUAL);
        ComponentKey second = rig.installEmitter(rig.source, new BlockCell(4, 0, 1), TractorWorld.PLUS_X);
        List<ComponentKey> pressed = two ? List.of(rig.emitter, second) : List.of(rig.emitter);
        for (ComponentKey key : pressed) {
            assertTrue(rig.tractors.setStrength(TractorCommandOrigin.SERVER, rig.handle(rig.source), key, permille,
                    rig.world.tick()).isApplied());
            assertTrue(rig.tractors.requestMode(TractorCommandOrigin.SERVER, rig.handle(rig.source), key,
                    TractorMode.HOLD, TractorAim.BORESIGHT, Optional.empty(), Optional.empty(), rig.world.tick())
                    .isApplied());
        }
        int from = -1;
        for (int tick = 0; tick < 400; tick++) {
            rig.world.setVelocities(rig.source, WorldVector.ZERO, WorldVector.ZERO);
            rig.tick();
            if (from < 0 && rig.tractors.linkCount() == pressed.size()) {
                from = rig.events.size();
                rig.world.setVelocities(rig.target, new WorldVector(speed, 0, 0), WorldVector.ZERO);
            }
            if (from >= 0 && speed == 0.0) {
                break;
            }
        }
        assertTrue(from >= 0, "the beams took her: " + rig.events);
        List<TractorFaultCode> ends = rig.events.subList(from, rig.events.size()).stream()
                .filter(event -> event.kind() == TractorLinkHook.Kind.ENDED)
                .map(event -> event.code().orElseThrow()).toList();
        return new Caught(rig, second, ends);
    }

    private static void drag(TractorWorld rig, WorldVector perTick) {
        rig.world.setVelocities(rig.source, WorldVector.ZERO, WorldVector.ZERO);
        WorldVector now = rig.world.state().kinematicsOf(rig.handle(rig.target)).orElseThrow()
                .linearVelocityMetresPerSecond();
        rig.world.setVelocities(rig.target, now.plus(perTick), WorldVector.ZERO);
        rig.tick();
    }

    private static double force(TractorWorld rig, ComponentKey emitter) {
        return rig.tractors.emittersOf(rig.source).stream().filter(view -> view.emitter().equals(emitter))
                .flatMap(view -> view.link().stream()).map(TractorViews.Link::force).mapToDouble(WorldVector::length)
                .findFirst().orElse(0.0);
    }
}
