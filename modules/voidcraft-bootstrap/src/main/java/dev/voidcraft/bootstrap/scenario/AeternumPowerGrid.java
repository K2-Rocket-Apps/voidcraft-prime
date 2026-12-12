package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Aeternum's four-bus physical grid. The neutral cells between buses prevent
 * face-adjacency from silently joining them; each open cross-tie is an actual breaker.
 */
final class AeternumPowerGrid {

    static final BlockTypeId TRUNK = PowerTypes.CONDUIT_STRATEGIC_BLOCK;
    private static final Set<BlockTypeId> ROUTABLE = Set.of(AeternumFrame.PLATE, AeternumFrame.ARMOUR,
            ShipworksBuild.SPALL, ShipworksBuild.DECK, ShipworksBuild.RIB, ShipworksBuild.WALL_PANEL,
            ShipworksBuild.BULKHEAD, ShipworksBuild.LIGHT, TRUNK);

    record Lane(int y, int z) {
    }

    record CrossTie(BlockCell cell, AeternumFrame.Bus a, AeternumFrame.Bus b) {
    }

    record Result(Map<AeternumFrame.Bus, ShipworksBuild.Report> networks, List<CrossTie> ties,
            List<BlockCell> unassigned) {
        Result {
            networks = Map.copyOf(networks);
            ties = List.copyOf(ties);
            unassigned = List.copyOf(unassigned);
        }
    }

    private static final List<Lane> LANES = lanes();

    private AeternumPowerGrid() {
    }

    private static List<Lane> lanes() {
        List<Lane> result = new ArrayList<>();
        for (int y : new int[] {22, 37}) {
            for (int z : new int[] {-70, -46, -18, 8, 42, 62}) {
                result.add(new Lane(y, z));
            }
        }
        return List.copyOf(result);
    }

    /**
     * A and B include their respective side of the central hull as well as the wings.
     * C and D occupy separate elevations of the centre; A-B crossing lanes are
     * buffered from both central buses by a full non-conducting cell on every face.
     */
    static AeternumFrame.Bus owner(BlockCell cell) {
        int x = cell.x();
        if (x <= -9) {
            return AeternumFrame.Bus.B;
        }
        if (x >= 9) {
            return AeternumFrame.Bus.A;
        }
        for (Lane lane : LANES) {
            int dy = Math.abs(cell.y() - lane.y());
            int dz = Math.abs(cell.z() - lane.z());
            if (dy <= 1 && dz <= 1) {
                if (dy == 0 && dz == 0 && x != 0) {
                    return x < 0 ? AeternumFrame.Bus.B : AeternumFrame.Bus.A;
                }
                return null;
            }
        }
        if (Math.abs(x) == 8 || cell.y() == 32) {
            return null;
        }
        return cell.y() > 32 ? AeternumFrame.Bus.C : AeternumFrame.Bus.D;
    }

    /** Lay physical mains and ties, then join each bus to its own generation and equipment. */
    static Result install(ShipworksBuild b) {
        rings(b);
        List<CrossTie> ties = new ArrayList<>();
        for (Lane lane : LANES) {
            if (installLane(b, lane)) {
                ties.add(new CrossTie(new BlockCell(0, lane.y(), lane.z()),
                        AeternumFrame.Bus.A, AeternumFrame.Bus.B));
            }
        }
        for (int side : new int[] {-1, 1}) {
            AeternumFrame.Bus wing = side < 0 ? AeternumFrame.Bus.B : AeternumFrame.Bus.A;
            for (AeternumFrame.Bus central : List.of(AeternumFrame.Bus.C, AeternumFrame.Bus.D)) {
                List<BlockCell> candidates = new ArrayList<>();
                for (int z = -100; z <= 100; z += 5) {
                    for (int y : AeternumFrame.FLOORS) {
                        BlockCell cell = new BlockCell(side * 8, y, z);
                        if (validTie(b, cell, wing, central)) {
                            candidates.add(cell);
                        }
                    }
                }
                choose(b, candidates, wing, central, 40, ties);
            }
        }
        List<BlockCell> midplane = new ArrayList<>();
        for (int z = -100; z <= 100; z += 5) {
            for (int x : new int[] {-6, -3, 0, 3, 6}) {
                BlockCell cell = new BlockCell(x, 32, z);
                if (validTie(b, cell, AeternumFrame.Bus.C, AeternumFrame.Bus.D)) {
                    midplane.add(cell);
                }
            }
        }
        choose(b, midplane, AeternumFrame.Bus.C, AeternumFrame.Bus.D, 64, ties);

        Map<AeternumFrame.Bus, List<BlockCell>> loads = new EnumMap<>(AeternumFrame.Bus.class);
        for (AeternumFrame.Bus bus : AeternumFrame.Bus.values()) {
            loads.put(bus, new ArrayList<>());
        }
        List<BlockCell> unassigned = new ArrayList<>();
        for (BlockCell cell : b.powered) {
            AeternumFrame.Bus bus = owner(cell);
            if (bus == null) {
                for (int[] face : ShipworksBuild.FACES) {
                    BlockCell adjacent = offset(cell, face);
                    if (available(b, adjacent) && owner(adjacent) != null) {
                        bus = owner(adjacent);
                        break;
                    }
                }
            }
            if (bus == null) {
                unassigned.add(cell);
            } else {
                loads.get(bus).add(cell);
            }
        }
        for (CrossTie tie : ties) {
            loads.get(tie.a()).add(tie.cell());
            loads.get(tie.b()).add(tie.cell());
        }
        Map<AeternumFrame.Bus, ShipworksBuild.Report> reports = new EnumMap<>(AeternumFrame.Bus.class);
        for (AeternumFrame.Bus bus : AeternumFrame.Bus.values()) {
            reports.put(bus, b.route(TRUNK, ROUTABLE, cell -> owner(cell) == bus, loads.get(bus), true));
        }
        return new Result(reports, ties, unassigned);
    }

    /**
     * Separated longitudinal mains and return trunks, with transverse links and risers.
     * All are laid through the real frame. The regional router stitches surviving runs
     * around obstacles, rather than treating the planned curves as virtual connections.
     */
    private static void rings(ShipworksBuild b) {
        for (int floor : AeternumFrame.FLOORS) {
            for (int z = -110; z <= 110; z++) {
                for (int x : new int[] {-18, -12, -5, 5, 12, 18}) {
                    lay(b, new BlockCell(x, floor, z));
                }
                if (z >= -105 && z <= 65) {
                    int centre = AeternumFrame.wingCentre(z);
                    int previous = AeternumFrame.wingCentre(z - 1);
                    for (int side : new int[] {-1, 1}) {
                        for (int delta : new int[] {-3, 3}) {
                            for (int x = Math.min(centre, previous); x <= Math.max(centre, previous); x++) {
                                lay(b, new BlockCell(side * (x + delta), floor, z));
                            }
                        }
                    }
                }
                if (Math.floorMod(z, 20) == 0) {
                    for (int x = -18; x <= 18; x++) {
                        lay(b, new BlockCell(x, floor, z));
                    }
                    if (z >= -100 && z <= 60) {
                        int centre = AeternumFrame.wingCentre(z);
                        for (int x = centre - 3; x <= centre + 3; x++) {
                            lay(b, new BlockCell(x, floor, z));
                            lay(b, new BlockCell(-x, floor, z));
                        }
                    }
                }
            }
        }
        for (int z : new int[] {-80, -40, 0, 40}) {
            for (int x : new int[] {-18, -12, -5, 5, 12, 18,
                    -AeternumFrame.wingCentre(z), AeternumFrame.wingCentre(z)}) {
                for (int y = 7; y <= 52; y++) {
                    lay(b, new BlockCell(x, y, z));
                }
            }
        }
    }

    private static boolean installLane(ShipworksBuild b, Lane lane) {
        for (int x = -9; x <= 9; x++) {
            BlockCell cell = new BlockCell(x, lane.y(), lane.z());
            if (!available(b, cell)) {
                return false;
            }
        }
        for (int x = -9; x <= 9; x++) {
            BlockCell cell = new BlockCell(x, lane.y(), lane.z());
            if (x == 0) {
                b.fit(cell, PowerTypes.BREAKER_BLOCK, null, "A-B cross-tie", false);
            } else {
                lay(b, cell);
            }
        }
        return true;
    }

    private static boolean available(ShipworksBuild b, BlockCell cell) {
        if (b.depth(cell.x(), cell.y(), cell.z()) < 2 || !b.free(cell)
                || b.clearAt(cell.x(), cell.y(), cell.z())) {
            return false;
        }
        BlockTypeId type = b.at(cell.x(), cell.y(), cell.z());
        return type != null ? ROUTABLE.contains(type) : b.interior(cell.x(), cell.y(), cell.z());
    }

    private static void lay(ShipworksBuild b, BlockCell cell) {
        if (owner(cell) != null && available(b, cell)) {
            b.set(cell.x(), cell.y(), cell.z(), TRUNK);
            b.mains.add(cell);
        }
    }

    private static boolean validTie(ShipworksBuild b, BlockCell cell,
            AeternumFrame.Bus a, AeternumFrame.Bus c) {
        if (owner(cell) != null || !available(b, cell)) {
            return false;
        }
        boolean first = false;
        boolean second = false;
        for (int[] face : ShipworksBuild.FACES) {
            BlockCell adjacent = offset(cell, face);
            AeternumFrame.Bus bus = owner(adjacent);
            if (PowerTypes.BREAKER_BLOCK.equals(b.at(adjacent.x(), adjacent.y(), adjacent.z()))) {
                return false;
            }
            if (bus != null && bus != a && bus != c) {
                return false;
            }
            if (available(b, adjacent)) {
                first |= bus == a;
                second |= bus == c;
            }
        }
        return first && second;
    }

    private static void choose(ShipworksBuild b, List<BlockCell> candidates,
            AeternumFrame.Bus a, AeternumFrame.Bus c, int limit, List<CrossTie> ties) {
        int count = Math.min(limit, candidates.size());
        for (int i = 0; i < count; i++) {
            BlockCell cell = candidates.get(i * candidates.size() / count);
            if (!validTie(b, cell, a, c)) {
                continue;
            }
            for (int[] face : ShipworksBuild.FACES) {
                BlockCell adjacent = offset(cell, face);
                AeternumFrame.Bus bus = owner(adjacent);
                if (bus == a || bus == c) {
                    lay(b, adjacent);
                }
            }
            b.fit(cell, PowerTypes.BREAKER_BLOCK, null, a + "-" + c + " cross-tie", false);
            ties.add(new CrossTie(cell, a, c));
        }
    }

    private static BlockCell offset(BlockCell cell, int[] face) {
        return new BlockCell(cell.x() + face[0], cell.y() + face[1], cell.z() + face[2]);
    }
}
