package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The prototype's engines are on her, fed, and have room to turn; the ordinary Endeavour has none of them. */
class EndeavourSwivelHullTest {

    @Test
    void everySwivelEngineStandsWhereNothingStoodAndIsFed() {
        Blueprint before = EndeavourHull.blueprint();
        Blueprint ship = EndeavourSwivelHull.blueprint();
        for (EndeavourSwivelHull.Mount mount : EndeavourSwivelHull.MOUNTS) {
            System.out.println(mount + " engine was " + before.blocks().get(mount.engine()) + ", conduit was "
                    + before.blocks().get(mount.conduit()));
            assertNull(before.blocks().get(mount.engine()), mount + " stands on something");
            assertEquals(ThrusterTypes.SWIVEL_ENGINE_BLOCK, ship.blocks().get(mount.engine()).type());
            long fed = List.of(BlockFacing.values()).stream().map(way -> beside(mount.conduit(), way))
                    .filter(cell -> before.blocks().containsKey(cell)
                            && before.blocks().get(cell).type().equals(PowerTypes.CONDUIT_BLOCK))
                    .count();
            assertTrue(fed > 0, mount + " has no conduit to draw from");
        }
    }

    @Test
    void everyNozzleHasRoomToTurn() {
        Blueprint ship = EndeavourSwivelHull.blueprint();
        List<String> met = new ArrayList<>();
        for (EndeavourSwivelHull.Mount mount : EndeavourSwivelHull.MOUNTS) {
            double[] out = {mount.facing().stepX(), mount.facing().stepY(), mount.facing().stepZ()};
            double[] ball = {mount.engine().x() + 0.5 + 1.2 * out[0], mount.engine().y() + 0.5 + 1.2 * out[1],
                mount.engine().z() + 0.5 + 1.2 * out[2]};
            ship.blocks().forEach((cell, block) -> {
                if (cell.equals(mount.engine())) {
                    return;
                }
                // The nearest a block comes to the half-ball the bell sweeps, and a little over its rim.
                double ahead = (cell.x() + 0.5 - ball[0]) * out[0] + (cell.y() + 0.5 - ball[1]) * out[1]
                        + (cell.z() + 0.5 - ball[2]) * out[2] + 0.5;
                double apart = Math.sqrt(square(clear(ball[0], cell.x())) + square(clear(ball[1], cell.y()))
                        + square(clear(ball[2], cell.z())));
                if (ahead > -0.6 && apart < 1.7) {
                    met.add(mount.engine() + " meets " + cell + " " + block.type());
                }
            });
        }
        assertEquals(List.of(), met);
    }

    @Test
    void theOrdinaryOneOnlyGainsTheChair() {
        Blueprint ordinary = EndeavourSwivelHull.ordinary();
        Blueprint before = EndeavourHull.blueprint();
        assertEquals(before.size() + 2, ordinary.size());
        assertNull(before.blocks().get(EndeavourSwivelHull.CONN));
        assertNull(before.blocks().get(EndeavourSwivelHull.CONN.offset(0, 1, 0)));
        assertFalse(ordinary.blocks().values().stream().anyMatch(block -> block.type()
                .equals(ThrusterTypes.SWIVEL_ENGINE_BLOCK)));
    }

    private static BlockCell beside(BlockCell cell, BlockFacing way) {
        return cell.offset(way.stepX(), way.stepY(), way.stepZ());
    }

    private static double square(double value) {
        return value * value;
    }

    private static double clear(double from, int low) {
        return from < low ? low - from : from > low + 1 ? from - low - 1 : 0.0;
    }
}
