package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorCommandResult;
import dev.voidcraft.domain.tractor.TractorDesignations;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0119 Amendment 1: the Operations console's master keys, one order for every emitter aboard, decided by a real
 * {@link dev.voidcraft.domain.tractor.TractorSystem} against two fake hulls ({@link TractorWorld}).
 *
 * <p>The source carries the fixture emitter pointing +X at the target and others pointing elsewhere. An order
 * latches every emitter in position; those out of position stand by without a fault while any other latched, and
 * say why when none could. A designated order turns an emitter whose cone does not hold the target aside the same
 * way, changes the mode of a link already on the target, and Release lets go of everything.
 */
class TractorMasterOrderTest {

    /** Tractor v2: a cold emitter boots and charges before it latches (60 ticks standard), with room to spare. */
    private static final int START = 70;

    private static final ModelVector MINUS_X = new ModelVector(-1, 0, 0);
    private static final ModelVector PLUS_Z = new ModelVector(0, 0, 1);
    private static final BlockCell AFT = new BlockCell(0, 1, 2);
    private static final BlockCell SIDE = new BlockCell(2, 1, 4);
    private static final ObserverId SEAT = new ObserverId(7L);

    @Test
    @DisplayName("Hold all latches the emitter that bears and leaves the one facing away standing by, unfaulted")
    void holdAllUsesOnlyTheEmittersInPosition() {
        TractorWorld world = new TractorWorld();
        ComponentKey aft = world.installEmitter(world.source, AFT, MINUS_X);

        assertTrue(order(world, TractorMode.HOLD, TractorAim.BORESIGHT).isApplied());
        world.ticks(START);

        TractorViews.Emitter bow = view(world, world.emitter);
        TractorViews.Emitter away = view(world, aft);
        assertTrue(bow.link().isPresent(), "the emitter facing the target latched");
        assertEquals(TractorMode.HOLD, bow.link().orElseThrow().mode());
        assertTrue(away.link().isEmpty(), "the emitter facing away latched nothing");
        assertEquals(Optional.empty(), away.lastFault(), "and stood by without a fault, since another latched");
        assertTrue(away.pendingMode().isEmpty(), "and is no longer waiting");
    }

    @Test
    @DisplayName("an order no emitter can carry out says why on each, as a single press would")
    void anOrderNothingCanCarryOutIsNotSilent() {
        TractorWorld world = new TractorWorld(dev.voidcraft.domain.ship.ShieldFieldLookup.none(), false);
        ComponentKey aft = world.installEmitter(world.source, AFT, MINUS_X);
        ComponentKey side = world.installEmitter(world.source, SIDE, PLUS_Z);

        assertTrue(order(world, TractorMode.PULL, TractorAim.BORESIGHT).isApplied());
        world.ticks(START);

        assertEquals(Optional.of(TractorFaultCode.NO_HULL_ON_LINE), view(world, aft).lastFault());
        assertEquals(Optional.of(TractorFaultCode.NO_HULL_ON_LINE), view(world, side).lastFault());
        assertTrue(world.tractors.emittersOf(world.source).stream().allMatch(e -> e.link().isEmpty()));
    }

    @Test
    @DisplayName("an order member released by its own key before it resolves still lets the order say why it failed")
    void aMemberDroppedEarlyDoesNotSilenceTheOrder() {
        TractorWorld world = new TractorWorld(dev.voidcraft.domain.ship.ShieldFieldLookup.none(), false);
        ComponentKey aft = world.installEmitter(world.source, AFT, MINUS_X);
        ComponentKey side = world.installEmitter(world.source, SIDE, PLUS_Z);

        assertTrue(order(world, TractorMode.HOLD, TractorAim.BORESIGHT).isApplied());
        assertTrue(world.tractors.requestMode(TractorCommandOrigin.SERVER, world.handle(world.source), side,
                TractorMode.RELEASE, TractorAim.BORESIGHT, Optional.empty(), Optional.empty(), world.world.tick())
                .isApplied());
        world.ticks(5);

        assertEquals(Optional.of(TractorFaultCode.NO_HULL_ON_LINE), view(world, aft).lastFault(),
                "nothing of the order latched, so the emitter that stood by says why");
        assertEquals(Optional.empty(), view(world, side).lastFault(), "the released one was never aimed");
    }

    @Test
    @DisplayName("a designated order passes over an emitter whose cone does not hold the target")
    void aDesignatedOrderPassesOverAnEmitterOutOfArc() {
        TractorWorld world = new TractorWorld();
        ComponentKey side = world.installEmitter(world.source, SIDE, PLUS_Z);
        world.useDesignations(designating(world));

        TractorCommandResult result = world.tractors.requestModeAll(TractorCommandOrigin.SERVER,
                world.handle(world.source), TractorMode.TOW, TractorAim.DESIGNATED, Optional.of(SEAT),
                Optional.empty(), world.world.tick());
        assertTrue(result.isApplied());
        world.ticks(START);

        assertEquals(TractorMode.TOW, view(world, world.emitter).link().orElseThrow().mode());
        assertTrue(view(world, side).link().isEmpty());
        assertEquals(Optional.empty(), view(world, side).lastFault());
    }

    @Test
    @DisplayName("a designated order with no designation is refused as a whole, by name, and queues nothing")
    void aDesignatedOrderWithoutADesignationIsRefused() {
        TractorWorld world = new TractorWorld();

        TractorCommandResult result = world.tractors.requestModeAll(TractorCommandOrigin.SERVER,
                world.handle(world.source), TractorMode.HOLD, TractorAim.DESIGNATED, Optional.of(SEAT),
                Optional.empty(), world.world.tick());

        assertEquals(Optional.of(TractorFaultCode.NO_DESIGNATION), result.refusal());
        assertTrue(view(world, world.emitter).pendingMode().isEmpty());
    }

    @Test
    @DisplayName("an order changes the mode of a link already held, and Release all lets go of everything")
    void anOrderChangesHeldLinksAndReleaseAllLetsGo() {
        TractorWorld world = new TractorWorld();
        world.press(TractorMode.HOLD);
        world.ticks(5);
        assertTrue(view(world, world.emitter).link().isPresent());

        assertTrue(order(world, TractorMode.PULL, TractorAim.BORESIGHT).isApplied());
        world.tick();
        assertEquals(TractorMode.PULL, view(world, world.emitter).link().orElseThrow().mode());

        assertTrue(order(world, TractorMode.RELEASE, TractorAim.BORESIGHT).isApplied());
        world.tick();
        assertFalse(view(world, world.emitter).link().isPresent());
        assertEquals(0, world.tractors.linkCount());
    }

    @Test
    @DisplayName("a ship with no emitter refuses the order by name")
    void aShipWithNoEmitterRefuses() {
        TractorWorld world = new TractorWorld(dev.voidcraft.domain.ship.ShieldFieldLookup.none(), false);

        assertEquals(Optional.of(TractorFaultCode.NO_EMITTER),
                order(world, TractorMode.HOLD, TractorAim.BORESIGHT).refusal());
    }

    private static TractorCommandResult order(TractorWorld world, TractorMode mode, TractorAim aim) {
        return world.tractors.requestModeAll(TractorCommandOrigin.SERVER, world.handle(world.source), mode, aim,
                Optional.empty(), Optional.empty(), world.world.tick());
    }

    private static TractorViews.Emitter view(TractorWorld world, ComponentKey emitter) {
        return world.tractors.emittersOf(world.source).stream()
                .filter(e -> e.emitter().equals(emitter)).findFirst().orElseThrow();
    }

    /** The seat's designation: the target hull, aimed at the middle of the face the fixture emitter looks at. */
    private static TractorDesignations designating(TractorWorld world) {
        return (observer, source, tick) -> TractorDesignations.Resolution.of(world.target,
                new WorldPoint(30.5, 101.5, 2.5));
    }
}
