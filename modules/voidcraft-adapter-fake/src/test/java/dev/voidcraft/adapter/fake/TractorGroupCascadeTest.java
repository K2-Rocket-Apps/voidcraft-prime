package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorLinkHook;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.tractor.TractorTuning;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Plan 3.3 step 7's anti-cascade grace, with shares: the beams of one group carry the same strain, so they reach
 * their limit in the same pass. One goes; the others are given the grace in that same pass and cannot follow it off
 * for {@link TractorTuning#ANTI_CASCADE_TICKS}. Which goes is fixed: the weakest (the least cap with its ramp done),
 * and between equals the one that latched last. The beams, at a tenth of their strength, take a light hull on one
 * tick and she is told to run at 70 m/s: far past what any of them can hold, so all of them strain out in turn. She is
 * anchored, so she stays where she is and in range while the beams see her running, and every beam's end is a strain
 * out. A beam that goes latches again warm and is given the grace as it joins; the second strain out within
 * {@link TractorTuning#CANT_HOLD_TICKS} is {@code CANT_HOLD}, which stops the re-latches.
 */
class TractorGroupCascadeTest {

    private static final List<BlockCell> CELLS = List.of(TractorWorld.EMITTER_CELL, new BlockCell(4, 0, 0),
            new BlockCell(4, 0, 1), new BlockCell(4, 0, 2), new BlockCell(4, 0, 3), new BlockCell(4, 0, 4));

    @ParameterizedTest(name = "{0} beams")
    @ValueSource(ints = {2, 3, 6})
    @DisplayName("beams of one group that reach their limit together go one at a time, the grace apart, the one that"
            + " latched last first")
    void oneGoesAndTheOthersAreGivenTheGrace(int beams) {
        int[] strengths = new int[beams];
        java.util.Arrays.fill(strengths, 100);
        Run run = run(strengths);
        assertEquals(beams, run.ends.size(), "every beam strained out in the end: " + run.rig.events);
        // Every strain out on the hull, a re-latched beam's too, is the grace after the one before.
        for (int index = 1; index < run.allEnds.size(); index++) {
            long gap = run.allEnds.get(index).tick().tick() - run.allEnds.get(index - 1).tick().tick();
            assertTrue(gap >= TractorTuning.ANTI_CASCADE_TICKS, "a beam followed another off " + gap
                    + " ticks later, inside the grace: " + run.allEnds);
        }
        // All latched on one tick, so the one pressed last (the highest link) goes first, and so on down.
        List<Long> order = run.ends.stream().map(TractorLinkHook.Event::link).toList();
        List<Long> expected = new ArrayList<>(run.links);
        expected.sort(java.util.Comparator.reverseOrder());
        assertEquals(expected, order, "the one that latched last goes first");
    }

    @Test
    @DisplayName("of beams at different strengths, the weakest goes first")
    void theWeakestGoesFirst() {
        Run run = run(new int[] {120, 100, 150});
        assertEquals(3, run.ends.size(), "all three strained out in the end: " + run.rig.events);
        List<ComponentKey> order = run.ends.stream().map(TractorLinkHook.Event::emitter).toList();
        assertEquals(List.of(run.keys.get(1), run.keys.get(0), run.keys.get(2)), order,
                "weakest first: " + run.ends);
    }

    private record Run(TractorWorld rig, List<ComponentKey> keys, List<Long> links, List<TractorLinkHook.Event> ends,
            List<TractorLinkHook.Event> allEnds) {
    }

    private static Run run(int[] strengths) {
        TractorWorld rig = new TractorWorld();
        rig.world.anchor(rig.source);
        rig.world.anchor(rig.target);
        rig.tractors.setAutoLevel(TractorCommandOrigin.SERVER, rig.source, TractorAutoLevel.MANUAL);
        List<ComponentKey> keys = new ArrayList<>();
        keys.add(rig.emitter);
        for (int index = 1; index < strengths.length; index++) {
            keys.add(rig.installEmitter(rig.source, CELLS.get(index), TractorWorld.PLUS_X));
        }
        for (int index = 0; index < keys.size(); index++) {
            ComponentKey key = keys.get(index);
            assertTrue(rig.tractors.setStrength(TractorCommandOrigin.SERVER, rig.handle(rig.source), key,
                    strengths[index], rig.world.tick()).isApplied());
            assertTrue(rig.tractors.requestMode(TractorCommandOrigin.SERVER, rig.handle(rig.source), key,
                    TractorMode.HOLD, TractorAim.BORESIGHT, Optional.empty(), Optional.empty(), rig.world.tick())
                    .isApplied());
        }
        int from = -1;
        for (int tick = 0; tick < 600; tick++) {
            rig.tick();
            if (from < 0 && rig.tractors.linkCount() == keys.size()) {
                from = rig.events.size();
                rig.world.setVelocities(rig.target, new WorldVector(70.0, 0, 0), WorldVector.ZERO);
            }
            if (from >= 0 && rig.tractors.linkCount() == 0) {
                break;
            }
        }
        assertTrue(from >= 0, "the beams took her on one tick: " + rig.events);
        List<TractorLinkHook.Event> after = rig.events.subList(from, rig.events.size());
        List<Long> links = rig.events.subList(0, from).stream()
                .filter(event -> event.kind() == TractorLinkHook.Kind.LATCHED).map(TractorLinkHook.Event::link)
                .toList();
        List<TractorLinkHook.Event> allEnds = after.stream()
                .filter(event -> event.kind() == TractorLinkHook.Kind.ENDED
                        && (event.code().orElseThrow() == TractorFaultCode.OVERSTRAINED
                                || event.code().orElseThrow() == TractorFaultCode.CANT_HOLD))
                .toList();
        // The beams that took her on that tick; a warm one latching again later is not one of them.
        List<TractorLinkHook.Event> ends = allEnds.stream().filter(event -> links.contains(event.link())).toList();
        System.out.println("CASCADE " + java.util.Arrays.toString(strengths) + " permille: " + allEnds.stream()
                .map(event -> "link " + event.link() + " " + event.code().orElseThrow() + " at " + event.tick().tick()
                        + " (" + event.strainPermille() + ")")
                .toList());
        return new Run(rig, keys, links, ends, allEnds);
    }
}
