package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.power.BreakerMover;
import dev.voidcraft.model.power.NetworkLoadStatus;
import dev.voidcraft.model.power.ReactorThermalView;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The live overload recipe in docs/dev-commands.md, in process with the same blocks in the same places: on the 7 x 7
 * plate {@code ship spawnfixture} makes, a standard reactor core, one breaker and a supercapital main engine in a
 * row one block above the plate. A lone breaker carries 64 W (ADR-0017 D5) and the engine always draws 256 W, so
 * each fed tick adds 256 * 1000 / 64 - 1000 = 3,000 stress against a trip at 1,000, and the breaker trips.
 */
class OverloadTripRecipeTest {

    private static final BlockTypeId ENGINE = new BlockTypeId("voidcraft", "main_engine_supercapital");

    @Test
    void aSupercapitalEngineBehindOneBreakerTripsIt() {
        ScenarioHarness harness = new ScenarioHarness();
        BlockCell centre = new BlockCell(4_096, 128, 4_096);
        Map<BlockCell, BlockTypeId> plate = new LinkedHashMap<>();
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                plate.put(centre.offset(dx, 0, dz), FakeShipWorld.STONE);
            }
        }
        ShipFrame frame = new ShipFrame(FakeShipWorld.OVERWORLD, centre.centreInModel(), new WorldPoint(0.5, 80, 0.5),
                Rotation.IDENTITY, 1.0);
        ShipKey ship = harness.world.addShip(frame, new MassProperties(49 * 500.0,
                new ModelPoint(centre.x() + 0.5, centre.y() + 0.5, centre.z() + 0.5)), plate,
                BlockRegion.between(centre.offset(-64, -128, -64), centre.offset(63, 191, 63)));
        harness.world.suspend(ship);
        harness.world.reload(ship);
        harness.step(null);
        harness.world.placeOriented(ship, centre.offset(0, 1, 0), PowerTypes.REACTOR_CORE_BLOCK, BlockFacing.NORTH);
        harness.world.placeOriented(ship, centre.offset(0, 1, 1), PowerTypes.BREAKER_BLOCK, BlockFacing.NORTH);
        harness.world.placeOriented(ship, centre.offset(0, 1, 2), ENGINE, BlockFacing.NORTH);

        int overloadedTicks = 0;
        int worstLoad = 0;
        int rating = -1;
        int trippedAt = -1;
        for (int tick = 0; tick < 400 && trippedAt < 0; tick++) {
            harness.step(null);
            ReactorThermalView thermal = harness.systems.reactors().last(ship).orElse(null);
            if (thermal != null) {
                for (NetworkLoadStatus network : thermal.networks().values()) {
                    if (network.evaluated()) {
                        rating = network.ratingWatts();
                        worstLoad = Math.max(worstLoad, network.loadWatts());
                        overloadedTicks += network.overloaded() ? 1 : 0;
                    }
                }
            }
            for (PowerNetworkSystem.BreakerRow row : harness.systems.power().breakerRows(ship).values()) {
                if (!row.closed() && row.lastBy() == BreakerMover.TRIPPED) {
                    trippedAt = tick;
                }
            }
        }
        System.out.printf("OVERLOAD recipe: rating=%d W worst load=%d W overloaded ticks=%d tripped at step %d%n",
                rating, worstLoad, overloadedTicks, trippedAt);
        assertEquals(64, rating, "one breaker and no conduit carry 64 W");
        assertEquals(256, worstLoad, "the supercapital engine draws 256 W through it");
        assertTrue(trippedAt >= 0, "the breaker tripped");
        assertTrue(overloadedTicks <= 2, "a 3,000-per-tick overload trips within a tick or two: " + overloadedTicks);
        for (int i = 0; i < 100; i++) {
            harness.step(null);
        }
        var rows = harness.systems.power().breakerRows(ship).values();
        assertEquals(1, rows.size());
        PowerNetworkSystem.BreakerRow breaker = rows.iterator().next();
        assertFalse(breaker.closed(), "it stays open: nothing closes a tripped breaker but the crew");
        assertEquals(BreakerMover.TRIPPED, breaker.lastBy());
        assertEquals(centre.offset(0, 1, 1), breaker.cell());
    }
}
