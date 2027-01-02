package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.ship.ShieldFieldLookup;
import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorCommandResult;
import dev.voidcraft.domain.tractor.TractorDesignations;
import dev.voidcraft.domain.tractor.TractorLinkHook;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The owner's Aeternum bug of 1 January 2027 (tractor v2): at an automatic level the group's lead is chosen among the
 * emitters that can bear on the designated hull, by the geometry the engage itself uses; a lead whose line turns out
 * blocked hands the same order on to the next that bears, until one latches or none is left; an order none can bear
 * on is refused at once, by the most useful name.
 */
class TractorGroupLeadTest {

    private static final int START = 70;
    private static final ObserverId SEAT = new ObserverId(7L);
    private static final ModelVector MINUS_X = new ModelVector(-1, 0, 0);
    /** The target's middle: its box is 5 x 2 x 5 with its model origin at world x 30. */
    private static final WorldPoint AIM = new WorldPoint(32.5, 101.0, 2.5);

    private static TractorWorld rig(WorldPoint aim) {
        TractorWorld rig = new TractorWorld(ShieldFieldLookup.none(), false);
        rig.useDesignations((observer, source, tick) -> TractorDesignations.Resolution.of(rig.target, aim));
        rig.tractors.setAutoLevel(TractorCommandOrigin.SERVER, rig.source, TractorAutoLevel.AUTO_GROUP);
        return rig;
    }

    private static TractorCommandResult group(TractorWorld rig, TractorMode mode) {
        return rig.tractors.requestGroup(TractorCommandOrigin.SERVER, rig.handle(rig.source), mode, Optional.of(SEAT),
                Optional.empty(), rig.world.tick());
    }

    private static List<TractorViews.Emitter> holding(TractorWorld rig, ShipKey target) {
        return rig.tractors.emittersOf(rig.source).stream()
                .filter(e -> e.link().filter(link -> link.target().equals(target)).isPresent()).toList();
    }

    private static long refusals(TractorWorld rig) {
        return rig.events.stream().filter(e -> e.kind() == TractorLinkHook.Kind.REFUSED).count();
    }

    private static void block(TractorWorld rig, BlockCell cell) {
        rig.world.blocks().commit(new BlockMutationPlan(rig.handle(rig.source), new PlanId(9_000L + cell.z()),
                List.of(new BlockMutation.SetBlock(cell, TractorWorld.STONE)))).orElseThrow();
    }

    @Test
    @DisplayName("the lead is the emitter that bears on her, not the first by key that faces away")
    void theLeadIsAnEmitterThatBears() {
        TractorWorld rig = rig(AIM);
        rig.installEmitter(rig.source, new BlockCell(0, 1, 2), MINUS_X);
        ComponentKey facing = rig.installEmitter(rig.source, TractorWorld.EMITTER_CELL, TractorWorld.PLUS_X);
        assertTrue(group(rig, TractorMode.PULL).isApplied());
        rig.ticks(START);
        List<TractorViews.Emitter> holding = holding(rig, rig.target);
        assertEquals(1, holding.size(), rig.tractors.emittersOf(rig.source).toString());
        assertEquals(facing, holding.get(0).emitter());
        assertEquals(0, refusals(rig), "nothing is refused on the way");
    }

    @Test
    @DisplayName("none faces her: refused at once as out of arc; all too far: out of range")
    void noneBearsIsRefusedAtOnce() {
        TractorWorld arc = rig(AIM);
        arc.installEmitter(arc.source, new BlockCell(0, 1, 2), MINUS_X);
        arc.installEmitter(arc.source, new BlockCell(2, 1, 0), new ModelVector(0, 0, -1));
        arc.tick();
        assertEquals(Optional.of(TractorFaultCode.OUT_OF_ARC), group(arc, TractorMode.PULL).refusal());

        TractorWorld far = rig(new WorldPoint(4.5 + 200.0, 101.5, 2.5));
        far.installEmitter(far.source, TractorWorld.EMITTER_CELL, TractorWorld.PLUS_X);
        far.installEmitter(far.source, new BlockCell(0, 1, 2), MINUS_X);
        far.tick();
        assertEquals(Optional.of(TractorFaultCode.OUT_OF_RANGE), group(far, TractorMode.PULL).refusal());
    }

    @Test
    @DisplayName("a lead whose own hull blocks its line hands the order to the next that bears")
    void aBlockedLeadHandsTheOrderOn() {
        TractorWorld rig = rig(AIM);
        ComponentKey blocked = rig.installEmitter(rig.source, TractorWorld.EMITTER_CELL, TractorWorld.PLUS_X);
        ComponentKey clear = rig.installEmitter(rig.source, new BlockCell(4, 1, 0), TractorWorld.PLUS_X);
        block(rig, new BlockCell(6, 1, 2));
        rig.tick();
        assertTrue(group(rig, TractorMode.HOLD).isApplied());
        rig.ticks(START);
        List<TractorViews.Emitter> holding = holding(rig, rig.target);
        assertEquals(1, holding.size(), rig.tractors.emittersOf(rig.source).toString());
        assertEquals(clear, holding.get(0).emitter());
        assertTrue(rig.tractors.emittersOf(rig.source).stream().filter(e -> e.emitter().equals(blocked))
                .allMatch(e -> e.lastFault().isEmpty()), "a lead that handed the order on is not left at fault");
    }

    @Test
    @DisplayName("when every line is blocked the walk ends once, refused by the lead's reason, and never hops again")
    void aWalkWithEveryLineBlockedEnds() {
        TractorWorld rig = rig(AIM);
        rig.installEmitter(rig.source, TractorWorld.EMITTER_CELL, TractorWorld.PLUS_X);
        rig.installEmitter(rig.source, new BlockCell(4, 1, 0), TractorWorld.PLUS_X);
        block(rig, new BlockCell(6, 1, 2));
        block(rig, new BlockCell(6, 1, 0));
        rig.tick();
        assertTrue(group(rig, TractorMode.HOLD).isApplied());
        rig.ticks(START);
        assertTrue(holding(rig, rig.target).isEmpty());
        assertEquals(1, refusals(rig), rig.events.toString());
        assertEquals(Optional.of(TractorFaultCode.OWN_HULL_OCCLUDED), rig.events.stream()
                .filter(e -> e.kind() == TractorLinkHook.Kind.REFUSED).findFirst().orElseThrow().code());
        assertTrue(rig.tractors.emittersOf(rig.source).stream().allMatch(e -> e.pendingMode().isEmpty()),
                "no emitter is left reaching for her");
    }

    @Test
    @DisplayName("Release drops a walking order, and a changed designation ends it without a hop to another hull")
    void releaseAndANewDesignationDropTheWalk() {
        TractorWorld released = rig(AIM);
        released.installEmitter(released.source, TractorWorld.EMITTER_CELL, TractorWorld.PLUS_X);
        released.installEmitter(released.source, new BlockCell(4, 1, 0), TractorWorld.PLUS_X);
        block(released, new BlockCell(6, 1, 2));
        released.tick();
        assertTrue(group(released, TractorMode.HOLD).isApplied());
        assertTrue(group(released, TractorMode.RELEASE).isApplied());
        released.ticks(START);
        assertTrue(holding(released, released.target).isEmpty(), "Release stops the order before it hands on");

        // The seat designates another hull, astern, where the second emitter faces, after the order went out for
        // the first: the order was hers, and it ends; it is not carried to the new designation.
        TractorWorld moved = new TractorWorld(ShieldFieldLookup.none(), false);
        ShipKey other = moved.addShip(-30.0, TractorWorld.box(5, 2, 5), 30_000.0);
        Object[] designated = {moved.target, AIM};
        moved.useDesignations((observer, source, tick) -> TractorDesignations.Resolution.of(
                (ShipKey) designated[0], (WorldPoint) designated[1]));
        moved.tractors.setAutoLevel(TractorCommandOrigin.SERVER, moved.source, TractorAutoLevel.AUTO_GROUP);
        moved.installEmitter(moved.source, TractorWorld.EMITTER_CELL, TractorWorld.PLUS_X);
        moved.installEmitter(moved.source, new BlockCell(0, 1, 2), MINUS_X);
        block(moved, new BlockCell(6, 1, 2));
        moved.tick();
        assertTrue(group(moved, TractorMode.HOLD).isApplied());
        designated[0] = other;
        designated[1] = new WorldPoint(-27.5, 101.0, 2.5);
        moved.ticks(START);
        assertTrue(holding(moved, other).isEmpty(), "an order given for one hull never takes another");
        assertTrue(holding(moved, moved.target).isEmpty(), "nor the one the seat no longer designates");
    }
}
