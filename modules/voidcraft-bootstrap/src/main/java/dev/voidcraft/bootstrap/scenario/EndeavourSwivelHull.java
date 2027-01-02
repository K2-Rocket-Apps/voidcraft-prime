package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;

/**
 * The prototype Endeavour of ADR-0197: the {@link EndeavourHull Endeavour} with ten swivel engines in place of her four
 * main engines and six of her side thrusters, and a pilot's chair. Only {@code scenario swivel} builds her. Her
 * other thrusters, her lift engines and her dorsal engines stay, so what is left of her still flies with every swivel
 * engine shot off.
 */
public final class EndeavourSwivelHull {

    /** Her scenario name. */
    public static final String SHIP_NAME = "Swivel Endeavour";

    private static final BlockTypeId CONN_SEAT = new BlockTypeId("voidcraft", "conn_seat");
    private static final BlockTypeId CONN_SEAT_BACK = new BlockTypeId("voidcraft", "conn_seat_back");

    /** The pilot's chair, on the bridge behind the viewscreen: both Endeavours of the comparison have it. */
    static final BlockCell CONN = new BlockCell(0, 2, 14);

    /** One swivel engine, the way its block faces, and the conduit that feeds it. */
    record Mount(BlockCell engine, BlockFacing facing, BlockCell conduit) {
    }

    /** Four across the stern, and three down each side: under the saucer's rim, at her shoulders and by the stern. */
    static final List<Mount> MOUNTS = mounts();

    private EndeavourSwivelHull() {
    }

    private static List<Mount> mounts() {
        List<Mount> all = new ArrayList<>();
        for (int side : new int[] {-1, 1}) {
            BlockFacing out = side < 0 ? BlockFacing.WEST : BlockFacing.EAST;
            all.add(new Mount(new BlockCell(3 * side, 1, -17), BlockFacing.NORTH, new BlockCell(3 * side, 1, -16)));
            all.add(new Mount(new BlockCell(6 * side, 4, -17), BlockFacing.NORTH, new BlockCell(6 * side, 4, -16)));
            all.add(new Mount(new BlockCell(7 * side, 2, 19), out, new BlockCell(6 * side, 2, 19)));
            all.add(new Mount(new BlockCell(9 * side, 2, 13), out, new BlockCell(8 * side, 2, 13)));
            all.add(new Mount(new BlockCell(9 * side, 2, -12), out, new BlockCell(8 * side, 2, -12)));
        }
        return List.copyOf(all);
    }

    /** @return the prototype's blocks */
    public static Blueprint blueprint() {
        Blueprint ship = withChair(EndeavourHull.blueprint());
        EndeavourHull.MAIN_ENGINES.forEach(ship::clear);
        for (int z : new int[] {13, -12}) {
            ship.clear(new BlockCell(-8, 3, z));
            ship.clear(new BlockCell(8, 3, z));
        }
        for (Mount mount : MOUNTS) {
            ship.set(mount.conduit(), PowerTypes.CONDUIT_BLOCK);
            ship.set(mount.engine(), ThrusterTypes.SWIVEL_ENGINE_BLOCK, mount.facing());
        }
        return ship;
    }

    /** @return an ordinary Endeavour with the same pilot's chair, to fly beside the prototype */
    public static Blueprint ordinary() {
        return withChair(EndeavourHull.blueprint());
    }

    private static Blueprint withChair(Blueprint ship) {
        ship.set(CONN, CONN_SEAT, BlockFacing.SOUTH);
        ship.set(CONN.offset(0, 1, 0), CONN_SEAT_BACK, BlockFacing.SOUTH);
        return ship;
    }

    /** @return what discovery must author on the prototype */
    static ScenarioBuild.Fitted fitted() {
        return ordinaryFitted().with(ThrusterTypes.MAIN_ENGINE, EndeavourHull.DORSAL_ENGINES.size())
                .with(ThrusterTypes.MANEUVERING_THRUSTER, 12).with(ThrusterTypes.SWIVEL_ENGINE, MOUNTS.size());
    }

    /** @return what discovery must author on the ordinary one */
    static ScenarioBuild.Fitted ordinaryFitted() {
        return SandboxScenario.fitted().with(StationRoles.CONN);
    }
}
