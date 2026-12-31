package dev.voidcraft.bootstrap.scenario;

import static dev.voidcraft.bootstrap.scenario.ShipworksFit.v;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.computer.ComputerCoreTypes;
import dev.voidcraft.domain.ewar.EwarTypes;
import dev.voidcraft.domain.gravity.GravityGeneratorTypes;
import dev.voidcraft.domain.hullfield.CloakingDeviceTypes;
import dev.voidcraft.domain.hullfield.HullFieldTypes;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.warp.WarpCoilTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The USS Thessaly (NCC-2210), a supercapital line-breaker battlecruiser (ADR-0174, {@code docs/uss-thessaly.md}).
 *
 * <p>Her silhouette is her own: two armoured prow blades either side of an open spinal channel, joined aft into one
 * engineering block, bridged amidships by a raised command keel that carries her bridge over the channel, and crowned
 * at the stern by a dorsal radiator fin. She is built to lead an attack into a defended formation: heavy forward
 * shields, a spinal mount down each blade, siege torpedo tubes in both prows, and Nullstars on the blades' spines.
 *
 * <p>Every graded component aboard is SUPERCAPITAL. Her three reactor plants stand in separate compartments (port and
 * starboard aft on deck 1, centre on deck 2), and any two of them carry her essential load; her trunk is supercapital
 * conduit laid as mains either side of every corridor with risers at the stairs, every fitting joined to it and every
 * fragment stitched into one network by {@link ShipworksBuild#route}. The stitches are single runs, so her trunk is
 * not yet proof against a single cut (#844). {@code OriginalHullTest} holds her plant against her whole combat load,
 * her lift against her weight, each plant's loss against her essential load, and her grid as one network.
 *
 * <p>She is 240 m long, 64 m in beam and five decks deep, and dense rather than tall: about 235,000 blocks in a
 * 645,000-cell bound, so she is a capital hull by workload (ADR-0082), a quarter clear of the cut.
 */
public final class ThessalyHull {

    /** Her scenario and picker name. */
    public static final String SHIP_NAME = "USS Thessaly";

    /** Her registry. */
    public static final String REGISTRY = "NCC-2210";

    /** Her class. */
    public static final ComponentGrade GRADE = ComponentGrade.SUPERCAPITAL;

    static final int X_MIN = -32;
    static final int X_MAX = 31;
    static final int Y_MIN = 0;
    static final int Y_MAX = 41;
    static final int Z_MIN = -120;
    static final int Z_MAX = 119;

    /** Each blade's centreline. */
    static final double BLADE_X = 16.5;
    /** Each blade's half-width before the prow, and the length of the prow's taper. */
    static final double BLADE_HALF = 10.0;
    static final double PROW = 40.0;
    /** Decks 1 to 5, and the deckhead over deck 5. */
    static final int[] FLOORS = {4, 9, 14, 19, 24};
    static final int DECKHEAD = 29;
    /** Where the blades join the engineering block. */
    static final int JOIN_Z = -50;
    /** The command keel over the spinal channel. */
    static final int KEEL_Z_MIN = 10;
    static final int KEEL_Z_MAX = 46;

    static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "supercapital_hull_plate");
    static final BlockTypeId ARMOUR = new BlockTypeId("voidcraft", "supercapital_armor");
    static final BlockTypeId TRUNK = v(PowerTypes.CONDUIT_BLOCK, GRADE);

    private static ShipworksBuild cached;

    private ThessalyHull() {
    }

    /** Her shape: two blades, the engineering block, the command keel and the stern fin. */
    static final ShipworksBuild.Shape SHAPE = new ShipworksBuild.Shape() {
        @Override
        public BlockCell min() {
            return new BlockCell(X_MIN, Y_MIN, Z_MIN);
        }

        @Override
        public BlockCell max() {
            return new BlockCell(X_MAX, Y_MAX, Z_MAX);
        }

        @Override
        public boolean inside(int x, int y, int z) {
            double cx = x + 0.5;
            // The blades: from the engineering block to a chisel prow.
            if (z >= JOIN_Z - 4) {
                double t = Math.max(0, (z - (Z_MAX - PROW)) / PROW);
                double hw = BLADE_HALF - 7.0 * t;
                double top = 33.0 - 15.0 * t;
                double keel = 7.0 * t;
                for (double bx : new double[] {BLADE_X, -BLADE_X}) {
                    if (Math.abs(cx - bx) <= hw && y + 0.5 >= keel && y + 0.5 <= top) {
                        return true;
                    }
                }
            }
            // The engineering block, its stern chamfered top and bottom.
            if (z <= JOIN_Z && z >= Z_MIN) {
                double chamfer = Math.max(0, (Z_MIN + 10 - z) * 1.5);
                if (Math.abs(cx) <= 30 && y + 0.5 >= chamfer * 0.5 && y + 0.5 <= 35 - chamfer) {
                    return true;
                }
            }
            // The command keel, spanning the channel above deck 3.
            if (z >= KEEL_Z_MIN && z <= KEEL_Z_MAX && Math.abs(cx) <= 11 && y >= 16 && y + 0.5 <= 36) {
                return true;
            }
            // The dorsal radiator fin over the stern.
            return z <= -76 && z >= Z_MIN + 5 && Math.abs(cx) <= 1.5 && y >= 34 && y <= Y_MAX;
        }
    };

    /** Her corridors: one down each blade and across the engineering block and the command keel. */
    static final ShipworksBuild.CorridorPlan CORRIDORS = new ShipworksBuild.CorridorPlan() {
        @Override
        public boolean walk(int x, int z) {
            double cx = x + 0.5;
            boolean blade = Math.abs(Math.abs(cx) - BLADE_X) <= 1.5;
            boolean cross = (z >= -66 && z <= -64) || (z >= 26 && z <= 28);
            return blade || cross;
        }

        @Override
        public boolean besideWalk(int x, int z) {
            if (walk(x, z)) {
                return false;
            }
            return walk(x + 1, z) || walk(x - 1, z) || walk(x, z + 1) || walk(x, z - 1);
        }

        @Override
        public int along(int x, int z) {
            return (z >= -67 && z <= -63) || (z >= 25 && z <= 29) ? x : z;
        }
    };

    /** @return her blueprint, built once */
    public static synchronized Blueprint blueprint() {
        return build().ship;
    }

    /** @return her whole build (blueprint, fittings, plants, router report), built once */
    static synchronized ShipworksBuild build() {
        if (cached == null) {
            cached = assemble();
        }
        return cached;
    }

    /** The router's report on her grid, for her tests. */
    static ShipworksBuild.Report power;

    /** Her two airlock controllers, port and starboard, amidships on deck 1. */
    static List<BlockCell> airlocks = List.of();

    private static int blade(int side) {
        return side > 0 ? (int) Math.floor(BLADE_X) : (int) Math.floor(-BLADE_X);
    }

    private static ShipworksBuild assemble() {
        ShipworksBuild b = new ShipworksBuild(SHIP_NAME, SHAPE, 5);
        // Four layers, as the Bastion's belt: supercapital plate over two courses of supercapital armour, then liner.
        b.shell(d -> switch (d) {
            case 1 -> PLATE;
            case 2, 3 -> ARMOUR;
            case 4 -> ShipworksBuild.SPALL;
            default -> null;
        });
        b.decks(FLOORS, DECKHEAD);
        b.partition(CORRIDORS, 8);
        stairs(b);
        rooms(b);
        List<BlockCell> locks = new ArrayList<>();
        locks.add(b.airlock(1, FLOORS[0], 0, 18));
        locks.add(b.airlock(-1, FLOORS[0], 0, -19));
        airlocks = List.copyOf(locks);
        ShipworksFit.bridge(b, "bridge", FLOORS[4], -6, 5, 16, 40);
        plants(b);
        weapons(b);
        defences(b);
        propulsion(b);
        sensors(b);
        support(b);
        ShipworksFit.cameras(b, 0, 16, 0);
        List<int[]> risers = new ArrayList<>();
        for (int side : new int[] {1, -1}) {
            risers.add(new int[] {side * 12, -40});
            risers.add(new int[] {side * 12, 60});
        }
        risers.add(new int[] {0, -90});
        b.ringMains(TRUNK, CORRIDORS, risers);
        power = b.route(TRUNK, Set.of(PLATE, ARMOUR, ShipworksBuild.SPALL, ShipworksBuild.DECK, ShipworksBuild.RIB,
                ShipworksBuild.WALL_PANEL, ShipworksBuild.BULKHEAD, ShipworksBuild.LIGHT));
        return b;
    }

    private static void stairs(ShipworksBuild b) {
        for (int side : new int[] {1, -1}) {
            int x = side > 0 ? 19 : -22;
            for (int k = 0; k + 1 < FLOORS.length; k++) {
                b.stairs(x, FLOORS[k], k % 2 == 0 ? -40 : 54);
            }
        }
        for (int k = 0; k + 1 < FLOORS.length; k++) {
            b.stairs(-1, FLOORS[k], -100 + (k % 2) * 14);
        }
    }

    private static void rooms(ShipworksBuild b) {
        for (int side : new int[] {1, -1}) {
            String s = side > 0 ? "port" : "starboard";
            int bx = blade(side);
            b.room(s + " forward torpedo room", FLOORS[0], bx - 5, bx + 5, 70, 82);
            b.room(s + " shield generator room", FLOORS[1], bx - 5, bx + 5, 30, 44);
            b.room(s + " weapons deck", FLOORS[2], bx - 5, bx + 5, -30, 10);
            for (int z = -46; z <= 66; z += 8) {
                for (int floor : new int[] {FLOORS[1], FLOORS[2], FLOORS[3]}) {
                    ShipworksFit.quarters(b, floor, bx + 4 * side, z + 2);
                }
            }
            b.name(new BlockCell(bx, FLOORS[1] + 1, -14), s + " crew quarters");
        }
        b.room("mess and wardroom", FLOORS[1], -26, -10, -112, -98);
        b.room("medbay", FLOORS[1], 10, 24, -88, -78);
        b.room("hangar", FLOORS[0], -8, 7, -62, -52);
        b.room("maintenance access", FLOORS[4], -26, 25, -110, -104);
        b.name(new BlockCell(0, FLOORS[2] + 1, -80), "engineering spine");
        ShipworksFit.transporterRoom(b, GRADE, FLOORS[1], -18, -84);
    }

    private static void plants(ShipworksBuild b) {
        ShipworksFit.plant(b, GRADE, "port reactor plant", FLOORS[0], 12, -108, 3);
        ShipworksFit.plant(b, GRADE, "starboard reactor plant", FLOORS[0], -20, -108, 3);
        ShipworksFit.plant(b, GRADE, "centre reactor plant", FLOORS[1], -3, -94, 3);
    }

    private static void weapons(ShipworksBuild b) {
        for (int side : new int[] {1, -1}) {
            int bx = blade(side);
            b.mount(v(WeaponTypes.SPINAL_MOUNT_BLOCK, GRADE), BlockFacing.SOUTH, bx, 14, "spinal mount");
            for (int y : new int[] {10, 18}) {
                b.mount(v(LauncherTypes.LAUNCHER_MOUNT_BLOCK, GRADE), BlockFacing.SOUTH, bx, y, "siege tube");
            }
            b.mount(v(LauncherTypes.LAUNCHER_MOUNT_BLOCK, GRADE), BlockFacing.SOUTH, bx + side, 15, "siege tube");
            for (int i = 0; i < 6; i++) {
                b.equip(v(LauncherTypes.MAGAZINE_BLOCK, GRADE), null, bx - 2 + (i % 3) * 2, FLOORS[0], 74 + (i / 3) * 3,
                        "magazine");
            }
            for (int z : new int[] {48, 74}) {
                b.mount(v(WeaponTypes.NULLSTAR_LAUNCHER_BLOCK, GRADE), BlockFacing.UP, bx, z, "nullstar launcher");
            }
            BlockFacing out = side > 0 ? BlockFacing.EAST : BlockFacing.WEST;
            for (int z = -40; z <= 88; z += 16) {
                b.mount(v(WeaponTypes.PHASER_ARRAY_BLOCK, GRADE), out, 16, z, "phaser array");
            }
            b.mount(v(WeaponTypes.BEAM_MOUNT_BLOCK, GRADE), BlockFacing.UP, bx + 4 * side, 0, "beam turret");
            b.mount(v(WeaponTypes.BEAM_MOUNT_BLOCK, GRADE), BlockFacing.UP, bx + 4 * side, -34, "beam turret");
            b.mount(v(WeaponTypes.BEAM_MOUNT_BLOCK, GRADE), BlockFacing.DOWN, bx, 36, "beam turret");
            b.mount(v(WeaponTypes.BEAM_MOUNT_BLOCK, GRADE), out, 24, 56, "beam turret");
            for (int z : new int[] {-36, 18, 62}) {
                b.mount(v(PointDefenseTypes.MOUNT_BLOCK, GRADE), BlockFacing.UP, bx - 4 * side, z, "point defense");
                b.mount(v(PointDefenseTypes.MOUNT_BLOCK, GRADE), BlockFacing.DOWN, bx - 4 * side, z + 4,
                        "point defense");
            }
            for (int z : new int[] {-24, 32}) {
                b.mount(v(WeaponTypes.FLAK_CANNON_BLOCK, GRADE), BlockFacing.UP, bx + 6 * side, z, "flak cannon");
                b.mount(v(WeaponTypes.FLAK_CANNON_BLOCK, GRADE), out, 8, z + 6, "flak cannon");
            }
        }
    }

    private static void defences(ShipworksBuild b) {
        // Shield emitters weighted forward: F6, A3, P3, S3, D2, V1 by where each stands (ADR-0048 Amendment 1).
        BlockTypeId emitter = v(ShieldEmitterTypes.EMITTER_BLOCK, GRADE);
        for (int side : new int[] {1, -1}) {
            int bx = blade(side);
            for (int i = 0; i < 3; i++) {
                b.equip(emitter, null, bx - 1 + i, FLOORS[0], 90, "shield emitter (forward)");
            }
            for (int i = 0; i < 3; i++) {
                b.equip(emitter, null, bx + 5 * side, FLOORS[1], 32 + 3 * i, "shield emitter (flank)");
            }
        }
        for (int i = 0; i < 3; i++) {
            b.equip(emitter, null, -12 + 12 * i, FLOORS[0], -112, "shield emitter (aft)");
        }
        b.fit(new BlockCell(7, 32, -57), emitter, null, "shield emitter (dorsal)", true);
        b.fit(new BlockCell(-8, 32, -57), emitter, null, "shield emitter (dorsal)", true);
        b.equip(emitter, null, 0, FLOORS[0], -76, "shield emitter (ventral)");
        BlockTypeId field = v(HullFieldTypes.EMITTER_BLOCK, GRADE);
        for (int side : new int[] {1, -1}) {
            int bx = blade(side);
            for (int z : new int[] {-30, 10, 50, 82}) {
                b.equip(field, null, bx - 4 * side, FLOORS[2], z, "hull field emitter");
            }
        }
        b.equip(field, null, 12, FLOORS[2], -92, "hull field emitter");
        b.equip(field, null, -13, FLOORS[2], -92, "hull field emitter");
        b.equip(v(CloakingDeviceTypes.DEVICE_BLOCK, GRADE), null, 4, FLOORS[1], -90, "cloaking device");
    }

    private static void propulsion(ShipworksBuild b) {
        BlockTypeId main = v(ThrusterTypes.MAIN_ENGINE_BLOCK, GRADE);
        for (int x = -24; x <= 24; x += 8) {
            for (int y : new int[] {8, 17, 26}) {
                b.mount(main, BlockFacing.NORTH, x, y, "main engine");
            }
        }
        BlockTypeId lift = v(ThrusterTypes.LIFT_ENGINE_BLOCK, GRADE);
        for (int side : new int[] {1, -1}) {
            int bx = blade(side);
            for (int z = -40; z <= 72; z += 14) {
                b.mount(lift, BlockFacing.DOWN, bx, z, "lift engine");
                b.mount(lift, BlockFacing.DOWN, bx + 5 * side, z + 7, "lift engine");
            }
        }
        for (int x = -24; x <= 24; x += 8) {
            for (int z : new int[] {-110, -96, -82, -68}) {
                b.mount(lift, BlockFacing.DOWN, x, z, "lift engine");
            }
        }
        BlockTypeId thruster = v(ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, GRADE);
        for (int side : new int[] {1, -1}) {
            int bx = blade(side);
            BlockFacing out = side > 0 ? BlockFacing.EAST : BlockFacing.WEST;
            for (int z : new int[] {-110, -76, 40, 80}) {
                for (int y : new int[] {10, 24}) {
                    b.mount(thruster, out, y, z, "thruster");
                }
            }
            for (int z : new int[] {-96, 70}) {
                b.mount(thruster, BlockFacing.UP, bx, z, "thruster");
                b.mount(thruster, BlockFacing.DOWN, bx + 3 * side, z, "thruster");
            }
            for (int y : new int[] {12, 16}) {
                b.mount(thruster, BlockFacing.SOUTH, bx + 2 * side, y, "thruster");
            }
            for (int y : new int[] {8, 30}) {
                b.mount(thruster, BlockFacing.NORTH, side * 27, y, "thruster");
            }
            for (int z : new int[] {-112, -58}) {
                b.mount(thruster, BlockFacing.UP, side * 26, z, "thruster");
                b.mount(thruster, BlockFacing.DOWN, side * 26, z, "thruster");
            }
        }
        BlockTypeId coil = v(WarpCoilTypes.COIL_BLOCK, GRADE);
        for (int side : new int[] {1, -1}) {
            int bx = blade(side);
            b.equip(coil, null, bx - 4 * side, FLOORS[0], -20, "warp coil");
            b.equip(coil, null, bx - 4 * side, FLOORS[0], 30, "warp coil");
        }
    }

    private static void sensors(ShipworksBuild b) {
        b.mount(v(SensorTypes.SEARCH_ARRAY_BLOCK, GRADE), BlockFacing.UP, 0, 36, "search array");
        b.mount(v(SensorTypes.SEARCH_ARRAY_BLOCK, GRADE), BlockFacing.DOWN, 0, -90, "search array");
        b.mount(v(SensorTypes.SURVEY_ARRAY_BLOCK, GRADE), BlockFacing.SOUTH, -1, 30, "survey array");
        b.mount(v(SensorTypes.SURVEY_ARRAY_BLOCK, GRADE), BlockFacing.SOUTH, 0, 30, "survey array");
        b.mount(v(EwarTypes.JAMMER_ARRAY_BLOCK, GRADE), BlockFacing.UP, 22, -84, "jammer");
        b.mount(v(EwarTypes.JAMMER_ARRAY_BLOCK, GRADE), BlockFacing.UP, -23, -84, "jammer");
        b.mount(v(EwarTypes.DECOY_LAUNCHER_BLOCK, GRADE), BlockFacing.EAST, 16, -94, "decoy launcher");
        b.mount(v(EwarTypes.DECOY_LAUNCHER_BLOCK, GRADE), BlockFacing.WEST, 16, -94, "decoy launcher");
        b.mount(v(TractorTypes.EMITTER_BLOCK, GRADE), BlockFacing.DOWN, 12, -50, "tractor emitter");
        b.mount(v(TractorTypes.EMITTER_BLOCK, GRADE), BlockFacing.NORTH, -12, 26, "tractor emitter");
    }

    private static void support(ShipworksBuild b) {
        BlockTypeId gravity = v(GravityGeneratorTypes.GENERATOR_BLOCK, GRADE);
        b.equip(gravity, null, 12, FLOORS[1], 0, "gravity generator");
        b.equip(gravity, null, -13, FLOORS[1], 0, "gravity generator");
        b.equip(gravity, null, 5, FLOORS[2], -90, "gravity generator");
        b.equip(gravity, null, 2, FLOORS[4], 20, "gravity generator");
        BlockTypeId life = v(AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK, GRADE);
        for (int side : new int[] {1, -1}) {
            int bx = blade(side);
            b.equip(life, null, bx - 4 * side, FLOORS[1], -4, "life support");
            b.equip(life, null, bx - 4 * side, FLOORS[2], 54, "life support");
            b.equip(life, null, bx - 4 * side, FLOORS[3], 20, "life support");
        }
        b.equip(life, null, 22, FLOORS[2], -100, "life support");
        b.equip(life, null, -23, FLOORS[2], -100, "life support");
        b.equip(ComputerCoreTypes.CORE_BLOCK, null, -4, FLOORS[4], 18, "computer core");
    }

    /** @return her stations and every component she must have discovered before she counts as built */
    public static ScenarioBuild.Fitted fitted() {
        return OriginalHulls.fitted(build(), GRADE);
    }
}
