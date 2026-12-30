package dev.voidcraft.domain.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The Cosco hang (2026-12-29): every warp move fences her and resumes her, and on the resume every cell of her (1.18
 * million) was queued to be classified again, though no block of hers changed. A fence drops only queued work; what
 * the mirror already holds is still hers. So the resume queues the whole ship again only when the fence dropped work,
 * and a change made while she is fenced is classified as any change is.
 */
class CompartmentFenceCarryTest {

    private static final ShipKey SHIP = new ShipKey(281L);
    private static final BlockCell ORIGIN = new BlockCell(0, 0, 0);

    private static AtmosphereScenario sealedHull() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        scenario.world.placeBox(SHIP, ORIGIN, 8, 5, 4, AtmosphereTypes.HULL_PLATING);
        scenario.extent(ORIGIN, new BlockCell(7, 4, 3));
        scenario.admit();
        return scenario;
    }

    /** What a warp move does: ACTIVE to RECONCILING when she is fenced, and back when she is resumed. */
    private static void fence(AtmosphereScenario scenario) {
        ShipHandle before = scenario.handle;
        ShipLifecycleTransition fenced = new ShipLifecycleTransition(before,
                new ShipHandle(before.ship(), before.epoch().next()), ShipLifecycleState.ACTIVE,
                ShipLifecycleState.RECONCILING, LifecycleReason.DIMENSION_CHANGED, scenario.world.tick());
        scenario.world.publish(fenced);
        scenario.handle = fenced.after();
    }

    private static void resume(AtmosphereScenario scenario) {
        ShipHandle before = scenario.handle;
        ShipLifecycleTransition active = new ShipLifecycleTransition(before,
                new ShipHandle(before.ship(), before.epoch().next()), ShipLifecycleState.RECONCILING,
                ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED, scenario.world.tick());
        scenario.world.publish(active);
        scenario.handle = active.after();
    }

    @Test
    @DisplayName("a move that changed nothing queues nothing, and her rooms are what a rebuild makes")
    void anUnchangedHullIsNotClassifiedAgain() {
        AtmosphereScenario scenario = sealedHull();
        CompartmentPublishedView before = scenario.settle();
        fence(scenario);
        assertFalse(scenario.system.published(SHIP).orElseThrow().ownershipValid(), "nothing solved while fenced");
        resume(scenario);
        assertFalse(scenario.system.wholeShipPending(SHIP), "her cells are not queued again");
        assertEquals(0L, scenario.system.pendingCells(SHIP));
        CompartmentPublishedView after = scenario.settle();
        assertTrue(after.ownershipValid());
        assertEquals(before.compartments().size(), after.compartments().size());
        scenario.assertMatchesOracle();
        scenario.assertMirrorMatchesWorld();
    }

    @Test
    @DisplayName("work the fence dropped is done again, the whole ship over")
    void droppedWorkIsRedone() {
        AtmosphereScenario scenario = sealedHull();
        scenario.settle();
        // A wall across her middle, not yet classified when she is fenced.
        for (int y = 1; y <= 3; y++) {
            for (int z = 1; z <= 2; z++) {
                scenario.world.authoredEdit(scenario.handle, new BlockCell(4, y, z), AtmosphereTypes.HULL_PLATING);
            }
        }
        fence(scenario);
        resume(scenario);
        assertTrue(scenario.system.wholeShipPending(SHIP), "what was dropped is not lost");
        CompartmentPublishedView after = scenario.settle();
        assertEquals(2, after.compartments().size(), "the wall made two rooms");
        scenario.assertMatchesOracle();
        scenario.assertMirrorMatchesWorld();
    }

    @Test
    @DisplayName("a block changed while she is fenced is classified after it")
    void aChangeWhileFencedIsClassified() {
        AtmosphereScenario scenario = sealedHull();
        scenario.settle();
        fence(scenario);
        for (int y = 1; y <= 3; y++) {
            for (int z = 1; z <= 2; z++) {
                scenario.world.authoredEdit(scenario.handle, new BlockCell(4, y, z), AtmosphereTypes.HULL_PLATING);
            }
        }
        resume(scenario);
        CompartmentPublishedView after = scenario.settle();
        assertEquals(2, after.compartments().size());
        scenario.assertMatchesOracle();
        scenario.assertMirrorMatchesWorld();
    }

    @Test
    @DisplayName("a block changed under her old handle is not lost: the resume classifies the whole ship")
    void aChangeUnderTheOldHandleIsNotLost() {
        AtmosphereScenario scenario = sealedHull();
        scenario.settle();
        ShipHandle old = scenario.handle;
        fence(scenario);
        // Refused as stale, as ever; the block is in the world all the same.
        for (int y = 1; y <= 3; y++) {
            for (int z = 1; z <= 2; z++) {
                scenario.world.authoredEdit(old, new BlockCell(4, y, z), AtmosphereTypes.HULL_PLATING);
            }
        }
        resume(scenario);
        assertTrue(scenario.system.wholeShipPending(SHIP));
        CompartmentPublishedView after = scenario.settle();
        assertEquals(2, after.compartments().size());
        scenario.assertMatchesOracle();
        scenario.assertMirrorMatchesWorld();
    }
}
