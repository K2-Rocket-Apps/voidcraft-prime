package dev.voidcraft.application.vessel;

import static dev.voidcraft.application.vessel.VesselRig.AT_X;
import static dev.voidcraft.application.vessel.VesselRig.AT_Z;
import static dev.voidcraft.application.vessel.VesselRig.KEY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.vessel.VesselRig.Crash;
import dev.voidcraft.application.vessel.VesselRig.Fuse;
import dev.voidcraft.domain.vessel.Labelled;
import dev.voidcraft.domain.vessel.VesselCause;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.content.VesselLabel;
import dev.voidcraft.model.content.VesselLedgerRecord;
import dev.voidcraft.model.content.VesselRecordState;
import dev.voidcraft.model.content.VesselTemplate;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The proof of ADR-0111 D6: stop the process before every observable effect of a whole build, with the engine keeping
 * or losing the ships it had not saved and keeping or minting again every key, start it again over the same world and
 * ledger, and require that there is never more than one ship carrying the vessel's label, that the ledger has
 * progressed, and that a second restart changes nothing.
 */
class VesselSpawnerCrashTest {

    private static final String LABEL = VesselLabel.of(KEY, 1);

    /** What the engine does to a world when the process is killed. */
    private record Kill(boolean engineKeepsUnsavedShips, boolean keysSurvive, boolean worldSavedEveryTick) {
    }

    private static final List<Kill> KILLS = List.of(
            new Kill(true, true, true), new Kill(true, false, true), new Kill(false, true, false),
            new Kill(false, false, false), new Kill(false, true, true));

    private static final int BUILD_TICKS = 1_500;
    private static final int SETTLE_TICKS = 3_000;

    private static VesselSpawner.Declared declared() {
        return VesselRig.declared(KEY, VesselRig.solid(20, 20, 23), 1, AT_X, AT_Z, BlockFacing.SOUTH);
    }

    /** Runs a build to the end, or until the fuse blows; returns the fuse. */
    private static Fuse runUntilBlown(VesselRig rig, boolean saveEveryTick) {
        rig.declare(declared());
        try {
            for (int i = 0; i < BUILD_TICKS; i++) {
                rig.tick();
                if (saveEveryTick) {
                    rig.yard.save();
                }
            }
        } catch (Crash blown) {
            return rig.fuse;
        }
        return rig.fuse;
    }

    /** Everything that should not change across a restart: the ships by label, the ledger, the binding. */
    private static String describe(VesselRig rig) {
        StringBuilder text = new StringBuilder();
        Labelled labelled = rig.yard.shipsLabelled(LABEL);
        text.append("undiscovered=").append(labelled.undiscovered()).append('\n');
        for (ShipKey ship : labelled.ships()) {
            Map<BlockCell, BlockTypeId> blocks = new TreeMap<>(VesselTemplate.CELL_ORDER);
            blocks.putAll(rig.world.placedBlocks(ship));
            text.append("ship ").append(LABEL).append(' ').append(blocks.size()).append(' ').append(blocks.hashCode())
                    .append('\n');
        }
        for (VesselLedgerRecord record : rig.ledger.records()) {
            text.append("ledger ").append(record.key()).append(" r").append(record.revision()).append(' ')
                    .append(record.state()).append('\n');
        }
        ShipKey bound = rig.bound.get(KEY);
        text.append("bound ").append(bound == null ? "none" : rig.yard.labelOf(bound).orElse("stale")).append('\n');
        return text.toString();
    }

    @Test
    @DisplayName("a kill before every effect of a whole build leaves at most one ship, a ledger that progresses, and a "
            + "second restart that changes nothing")
    void killAnywhere() {
        VesselRig dry = new VesselRig();
        dry.fuse = new Fuse(Integer.MAX_VALUE);
        runUntilBlown(dry, true);
        int total = dry.fuse.effects;
        assertTrue(total >= 9, "a 9,200-block build has at least: intent, assemble, hold, three plans, arrived, "
                + "standing, bind; saw " + total + " " + dry.fuse.log);
        for (Kill kill : KILLS) {
            for (int blowAt = 0; blowAt <= total; blowAt++) {
                VesselRig rig = new VesselRig();
                rig.fuse = new Fuse(blowAt);
                Fuse fuse = runUntilBlown(rig, kill.worldSavedEveryTick());
                String context = kill + " blowAt=" + blowAt + " effects before: " + fuse.log;
                rig.crash(kill.engineKeepsUnsavedShips(), !kill.keysSurvive());
                rig.declare(declared());
                for (int i = 0; i < SETTLE_TICKS; i++) {
                    rig.tick();
                    Labelled labelled = rig.yard.shipsLabelled(LABEL);
                    assertTrue(labelled.ships().size() + labelled.undiscovered() <= 1,
                            "never two ships carrying the label at once: " + context);
                }
                assertTrue(rig.yardCalls.getOrDefault("assemble", 0) <= 2,
                        "at most one rebuild after a lost ship: " + context);
                assertEnd(rig, context);
                String settled = describe(rig);
                // The second stop is one the engine had time to save for: a world that was never saved loses its ships
                // to every hard stop, and the ledger then (rightly) reads UNRESOLVED, which is the first assertion's
                // own business. What must hold is that a restart changes nothing the world kept.
                rig.yard.save();
                rig.crash(kill.engineKeepsUnsavedShips(), !kill.keysSurvive());
                rig.declare(declared());
                rig.run(1_000);
                assertEquals(settled, describe(rig), "a second restart changes nothing: " + context);
            }
        }
    }

    private static void assertEnd(VesselRig rig, String context) {
        Optional<VesselLedgerRecord> record = rig.ledger.record(KEY, 1);
        assertTrue(record.isPresent(), "the ledger progressed: " + context);
        assertEquals(VesselRecordState.STANDING, record.get().state(), "never left SPAWNING: " + context);
        List<ShipKey> ships = rig.yard.shipsLabelled(LABEL).ships();
        if (ships.isEmpty()) {
            VesselView view = rig.spawner.view(KEY).orElseThrow();
            assertEquals(Optional.of(VesselCause.NO_SHIP_WITH_LABEL), view.cause(),
                    "the engine lost a ship that stood, which is reported and never rebuilt: " + context);
            return;
        }
        assertEquals(1, ships.size(), context);
        ShipKey ship = ships.get(0);
        VesselTemplate turned = VesselRig.solid(20, 20, 23).turnedBowToward(BlockFacing.SOUTH);
        BlockCell plate = rig.plateCell(ship, AT_X, VesselRig.AT_Y, AT_Z);
        for (VesselTemplate.Block block : turned.blocks()) {
            BlockCell cell = new BlockCell(plate.x() + block.cell().x(), plate.y() + block.cell().y(),
                    plate.z() + block.cell().z());
            assertEquals(block.type(), rig.world.placedBlocks(ship).get(cell), "a block of the template: " + context);
        }
        assertEquals(ship, rig.bound.get(KEY), "bound to the ship the label finds: " + context);
    }

    @Test
    @DisplayName("the dry run itself ends with the ledger at STANDING and one ship, so the harness proves something")
    void dryRunIsComplete() {
        VesselRig rig = new VesselRig();
        rig.fuse = new Fuse(Integer.MAX_VALUE);
        runUntilBlown(rig, true);
        assertEquals(1, rig.yard.shipsLabelled(LABEL).ships().size());
        assertEquals(VesselRecordState.STANDING, rig.recordOf(KEY, 1).state());
        List<String> order = new ArrayList<>(rig.fuse.log);
        assertTrue(order.indexOf("assemble") > order.indexOf("ledger SPAWNING r1"), order.toString());
    }
}
