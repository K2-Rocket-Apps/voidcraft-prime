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
 * starboard aft on deck 1, centre on deck 2), each able to carry her essential load alone; her trunk is supercapital
 * conduit laid as a closed ring in every deck's floor with risers at every stair, so no single cut islands anything,
 * and every fitting is joined to it by {@link ShipworksBuild#route}. {@code ThessalyHullTest} holds her plant against
 * her whole combat load, her lift against her weight, and each plant's loss against her essential load.
 */
public final class ThessalyHull {

    /** Her scenario and picker name. */
    public static final String SHIP_NAME = "USS Thessaly";

    /** Her registry. */
    public static final String REGISTRY = "NCC-2210";

    /** Her class. */
    public static final ComponentGrade GRADE = ComponentGrade.SUPERCAPITAL;

    static final int X_MIN = -26;
    static final int X_MAX = 25;
    static final int Y_MIN = 0;
    static final int Y_MAX = 33;
    static final int Z_MIN = -92;
    static final int Z_MAX = 91;

    /** Each blade's centreline. */
    static final double BLADE_X = 13.5;
    /** Decks 1 to 4, and the deckhead over deck 4. */
    static final int[] FLOORS = {4, 9, 14, 19};
    static final int DECKHEAD = 24;
    /** Where the blades join the engineering block. */
    static final int JOIN_Z = -40;
    /** The command keel over the spinal channel. */
    static final int KEEL_Z_MIN = 6;
    static final int KEEL_Z_MAX = 36;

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
                double t = Math.max(0, (z - 55) / 36.0);
                double hw = 8.0 - 5.5 * t;
                double top = 27.0 - 12.0 * t;
                double keel = 6.0 * t;
                for (double bx : new double[] {BLADE_X, -BLADE_X}) {
                    if (Math.abs(cx - bx) <= hw && y + 0.5 >= keel && y + 0.5 <= top) {
                        return true;
                    }
                }
            }
            // The engineering block, its stern chamfered top and bottom.
            if (z <= JOIN_Z && z >= Z_MIN) {
                double chamfer = Math.max(0, (Z_MIN + 8 - z) * 1.5);
                if (Math.abs(cx) <= 24 && y + 0.5 >= chamfer * 0.5 && y + 0.5 <= 29 - chamfer) {
                    return true;
                }
            }
            // The command keel, spanning the channel above deck 3.
            if (z >= KEEL_Z_MIN && z <= KEEL_Z_MAX && Math.abs(cx) <= 9 && y >= 13 && y + 0.5 <= 30) {
                return true;
            }
            // The dorsal radiator fin over the stern.
            return z <= -60 && z >= Z_MIN + 4 && Math.abs(cx) <= 1.5 && y >= 28 && y <= Y_MAX;
        }
    };

    /** Her corridors: one down each blade and across the engineering block and the command keel. */
    static final ShipworksBuild.CorridorPlan CORRIDORS = new ShipworksBuild.CorridorPlan() {
        @Override
        public boolean walk(int x, int z) {
            double cx = x + 0.5;
            boolean blade = Math.abs(Math.abs(cx) - BLADE_X) <= 1.5;
            boolean cross = (z >= -52 && z <= -50) || (z >= 20 && z <= 22);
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
            return (z >= -53 && z <= -49) || (z >= 19 && z <= 23) ? x : z;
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

    private static ShipworksBuild assemble() {
        ShipworksBuild b = new ShipworksBuild(SHIP_NAME, SHAPE, 4);
        b.shell(d -> switch (d) {
            case 1 -> PLATE;
            case 2 -> ARMOUR;
            case 3 -> ShipworksBuild.SPALL;
            default -> null;
        });
        b.decks(FLOORS, DECKHEAD);
        b.partition(CORRIDORS, 8);
        stairs(b);
        rooms(b);
        List<BlockCell> locks = new ArrayList<>();
        locks.add(b.airlock(1, FLOORS[0], 0, (int) Math.round(BLADE_X) + 1));
        locks.add(b.airlock(-1, FLOORS[0], 0, (int) Math.round(-BLADE_X) - 3));
        airlocks = List.copyOf(locks);
        ShipworksFit.bridge(b, "bridge", FLOORS[3], -6, 5, 12, 33);
        plants(b);
        weapons(b);
        defences(b);
        propulsion(b);
        sensors(b);
        support(b);
        ShipworksFit.cameras(b, 0, 12, 0);
        List<int[]> risers = new ArrayList<>();
        for (int side : new int[] {1, -1}) {
            int bx = (int) Math.round(side * BLADE_X);
            risers.add(new int[] {bx + 2 * side, -30});
            risers.add(new int[] {bx + 2 * side, 50});
        }
        risers.add(new int[] {0, -70});
        b.ringMains(TRUNK, CORRIDORS, risers);
        power = b.route(TRUNK, Set.of(PLATE, ARMOUR, ShipworksBuild.SPALL, ShipworksBuild.DECK, ShipworksBuild.RIB,
                ShipworksBuild.WALL_PANEL, ShipworksBuild.BULKHEAD, ShipworksBuild.LIGHT));
        return b;
    }

    /** Her two airlock controllers, port and starboard, amidships on deck 1. */
    static List<BlockCell> airlocks = List.of();

    private static void stairs(ShipworksBuild b) {
        for (int side : new int[] {1, -1}) {
            int x = (int) Math.round(side * BLADE_X) + (side > 0 ? 2 : -5);
            for (int k = 0; k + 1 < FLOORS.length; k++) {
                b.stairs(x, FLOORS[k], k % 2 == 0 ? -30 : 44);
            }
        }
        for (int k = 0; k + 1 < FLOORS.length; k++) {
            b.stairs(-1, FLOORS[k], -78 + (k % 2) * 12);
        }
    }

    private static void rooms(ShipworksBuild b) {
        for (int side : new int[] {1, -1}) {
            String s = side > 0 ? "port" : "starboard";
            int bx = (int) Math.round(side * BLADE_X);
            b.room(s + " forward torpedo room", FLOORS[0], bx - 4, bx + 4, 58, 70);
            b.room(s + " shield generator room", FLOORS[1], bx - 4, bx + 4, 24, 36);
            b.room(s + " weapons deck", FLOORS[2], bx - 4, bx + 4, -20, 10);
            for (int z = -36; z <= 52; z += 8) {
                for (int floor : new int[] {FLOORS[1], FLOORS[2]}) {
                    ShipworksFit.quarters(b, floor, bx + 3 * side, z + 2);
                }
            }
            b.name(new BlockCell(bx, FLOORS[1] + 1, -12), s + " crew quarters");
        }
        b.room("mess and wardroom", FLOORS[1], -20, -8, -88, -76);
        b.room("medbay", FLOORS[1], 8, 20, -66, -58);
        b.room("hangar", FLOORS[0], -6, 5, -48, -42);
        b.room("maintenance access", FLOORS[3], -22, 21, -90, -84);
        b.name(new BlockCell(0, FLOORS[2] + 1, -64), "engineering spine");
        ShipworksFit.transporterRoom(b, GRADE, FLOORS[1], -14, -64);
    }

    private static void plants(ShipworksBuild b) {
        ShipworksFit.plant(b, GRADE, "port reactor plant", FLOORS[0], 9, -84, 3);
        ShipworksFit.plant(b, GRADE, "starboard reactor plant", FLOORS[0], -16, -84, 3);
        ShipworksFit.plant(b, GRADE, "centre reactor plant", FLOORS[1], -3, -76, 3);
    }

    private static void weapons(ShipworksBuild b) {
        for (int side : new int[] {1, -1}) {
            int bx = (int) Math.floor(side * BLADE_X);
            b.mount(v(WeaponTypes.SPINAL_MOUNT_BLOCK, GRADE), BlockFacing.SOUTH, bx, 10, "spinal mount");
            for (int y : new int[] {8, 12}) {
                b.mount(v(LauncherTypes.LAUNCHER_MOUNT_BLOCK, GRADE), BlockFacing.SOUTH, bx, y, "siege tube");
            }
            b.mount(v(LauncherTypes.LAUNCHER_MOUNT_BLOCK, GRADE), BlockFacing.SOUTH, bx + side, 12, "siege tube");
            for (int i = 0; i < 6; i++) {
                b.equip(v(LauncherTypes.MAGAZINE_BLOCK, GRADE), null, bx - 2 + (i % 3) * 2, FLOORS[0], 62 + (i / 3) * 3,
                        "magazine");
            }
            for (int z : new int[] {38, 62}) {
                b.mount(v(WeaponTypes.NULLSTAR_LAUNCHER_BLOCK, GRADE), BlockFacing.UP, bx, z, "nullstar launcher");
            }
            BlockFacing out = side > 0 ? BlockFacing.EAST : BlockFacing.WEST;
            for (int z = -34; z <= 72; z += 14) {
                b.mount(v(WeaponTypes.PHASER_ARRAY_BLOCK, GRADE), out, 13, z, "phaser array");
            }
            b.mount(v(WeaponTypes.BEAM_MOUNT_BLOCK, GRADE), BlockFacing.UP, bx + 3 * side, 0, "beam turret");
            b.mount(v(WeaponTypes.BEAM_MOUNT_BLOCK, GRADE), BlockFacing.UP, bx + 3 * side, -28, "beam turret");
            b.mount(v(WeaponTypes.BEAM_MOUNT_BLOCK, GRADE), BlockFacing.DOWN, bx, 30, "beam turret");
            b.mount(v(WeaponTypes.BEAM_MOUNT_BLOCK, GRADE), out, 20, 46, "beam turret");
            for (int z : new int[] {-30, 14, 50}) {
                b.mount(v(PointDefenseTypes.MOUNT_BLOCK, GRADE), BlockFacing.UP, bx - 3 * side, z, "point defense");
                b.mount(v(PointDefenseTypes.MOUNT_BLOCK, GRADE), BlockFacing.DOWN, bx - 3 * side, z + 4,
                        "point defense");
            }
            for (int z : new int[] {-20, 26}) {
                b.mount(v(WeaponTypes.FLAK_CANNON_BLOCK, GRADE), BlockFacing.UP, bx + 5 * side, z, "flak cannon");
                b.mount(v(WeaponTypes.FLAK_CANNON_BLOCK, GRADE), out, 6, z + 6, "flak cannon");
            }
        }
    }

    private static void defences(ShipworksBuild b) {
        // Shield emitters weighted forward: F6, A3, P3, S3, D2, V1 by where each stands (ADR-0048 Amendment 1).
        BlockTypeId emitter = v(ShieldEmitterTypes.EMITTER_BLOCK, GRADE);
        for (int side : new int[] {1, -1}) {
            int bx = (int) Math.round(side * BLADE_X);
            for (int i = 0; i < 3; i++) {
                b.equip(emitter, null, bx - 1 + i, FLOORS[0], 74, "shield emitter (forward)");
            }
            for (int i = 0; i < 3; i++) {
                b.equip(emitter, null, bx + 3 * side, FLOORS[1], 26 + 3 * i, "shield emitter (flank)");
            }
        }
        for (int i = 0; i < 3; i++) {
            b.equip(emitter, null, -10 + 10 * i, FLOORS[0], -86, "shield emitter (aft)");
        }
        b.equip(emitter, null, 13, FLOORS[3], -20, "shield emitter (dorsal)");
        b.equip(emitter, null, -14, FLOORS[3], -20, "shield emitter (dorsal)");
        b.equip(emitter, null, 0, FLOORS[0], -60, "shield emitter (ventral)");
        BlockTypeId field = v(HullFieldTypes.EMITTER_BLOCK, GRADE);
        for (int side : new int[] {1, -1}) {
            int bx = (int) Math.round(side * BLADE_X);
            for (int z : new int[] {-24, 8, 40, 66}) {
                b.equip(field, null, bx - 3 * side, FLOORS[2], z, "hull field emitter");
            }
        }
        b.equip(field, null, 10, FLOORS[2], -72, "hull field emitter");
        b.equip(field, null, -11, FLOORS[2], -72, "hull field emitter");
        b.equip(v(CloakingDeviceTypes.DEVICE_BLOCK, GRADE), null, 4, FLOORS[1], -70, "cloaking device");
    }

    private static void propulsion(ShipworksBuild b) {
        BlockTypeId main = v(ThrusterTypes.MAIN_ENGINE_BLOCK, GRADE);
        for (int x = -18; x <= 18; x += 7) {
            for (int y : new int[] {8, 18}) {
                b.mount(main, BlockFacing.NORTH, x, y, "main engine");
            }
        }
        BlockTypeId lift = v(ThrusterTypes.LIFT_ENGINE_BLOCK, GRADE);
        for (int side : new int[] {1, -1}) {
            int bx = (int) Math.round(side * BLADE_X);
            for (int z : new int[] {-30, -16, -2, 12, 26, 40, 54}) {
                b.mount(lift, BlockFacing.DOWN, bx, z, "lift engine");
            }
        }
        for (int x : new int[] {-18, -10, -2, 6, 14}) {
            for (int z : new int[] {-82, -70, -58, -46}) {
                b.mount(lift, BlockFacing.DOWN, x, z, "lift engine");
            }
        }
        BlockTypeId thruster = v(ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, GRADE);
        for (int side : new int[] {1, -1}) {
            int bx = (int) Math.round(side * BLADE_X);
            BlockFacing out = side > 0 ? BlockFacing.EAST : BlockFacing.WEST;
            for (int z : new int[] {-84, -56, 30, 64}) {
                for (int y : new int[] {8, 20}) {
                    b.mount(thruster, out, y, z, "thruster");
                }
            }
            for (int z : new int[] {-76, 56}) {
                b.mount(thruster, BlockFacing.UP, bx, z, "thruster");
                b.mount(thruster, BlockFacing.DOWN, bx + 2 * side, z, "thruster");
            }
            for (int y : new int[] {9, 13}) {
                b.mount(thruster, BlockFacing.SOUTH, bx + 2 * side, y, "thruster");
            }
            for (int y : new int[] {6, 24}) {
                b.mount(thruster, BlockFacing.NORTH, side * 22, y, "thruster");
            }
            for (int z : new int[] {-86, -46}) {
                b.mount(thruster, BlockFacing.UP, side * 20, z, "thruster");
                b.mount(thruster, BlockFacing.DOWN, side * 20, z, "thruster");
            }
        }
        BlockTypeId coil = v(WarpCoilTypes.COIL_BLOCK, GRADE);
        for (int side : new int[] {1, -1}) {
            int bx = (int) Math.round(side * BLADE_X);
            b.equip(coil, null, bx - 3 * side, FLOORS[0], -16, "warp coil");
            b.equip(coil, null, bx - 3 * side, FLOORS[0], 24, "warp coil");
        }
    }

    private static void sensors(ShipworksBuild b) {
        b.mount(v(SensorTypes.SEARCH_ARRAY_BLOCK, GRADE), BlockFacing.UP, 0, 30, "search array");
        b.mount(v(SensorTypes.SEARCH_ARRAY_BLOCK, GRADE), BlockFacing.DOWN, 0, -70, "search array");
        b.mount(v(SensorTypes.SURVEY_ARRAY_BLOCK, GRADE), BlockFacing.SOUTH, -1, 26, "survey array");
        b.mount(v(SensorTypes.SURVEY_ARRAY_BLOCK, GRADE), BlockFacing.SOUTH, 0, 26, "survey array");
        b.mount(v(EwarTypes.JAMMER_ARRAY_BLOCK, GRADE), BlockFacing.UP, 18, -66, "jammer");
        b.mount(v(EwarTypes.JAMMER_ARRAY_BLOCK, GRADE), BlockFacing.UP, -19, -66, "jammer");
        b.mount(v(EwarTypes.DECOY_LAUNCHER_BLOCK, GRADE), BlockFacing.EAST, 14, -74, "decoy launcher");
        b.mount(v(EwarTypes.DECOY_LAUNCHER_BLOCK, GRADE), BlockFacing.WEST, 14, -74, "decoy launcher");
        b.mount(v(TractorTypes.EMITTER_BLOCK, GRADE), BlockFacing.DOWN, 10, -40, "tractor emitter");
        b.mount(v(TractorTypes.EMITTER_BLOCK, GRADE), BlockFacing.NORTH, -10, 20, "tractor emitter");
    }

    private static void support(ShipworksBuild b) {
        BlockTypeId gravity = v(GravityGeneratorTypes.GENERATOR_BLOCK, GRADE);
        b.equip(gravity, null, 10, FLOORS[1], 0, "gravity generator");
        b.equip(gravity, null, -11, FLOORS[1], 0, "gravity generator");
        b.equip(gravity, null, 5, FLOORS[2], -70, "gravity generator");
        b.equip(gravity, null, 2, FLOORS[3], 16, "gravity generator");
        BlockTypeId life = v(AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK, GRADE);
        for (int side : new int[] {1, -1}) {
            int bx = (int) Math.round(side * BLADE_X);
            b.equip(life, null, bx - 3 * side, FLOORS[1], -4, "life support");
            b.equip(life, null, bx - 3 * side, FLOORS[2], 44, "life support");
        }
        b.equip(life, null, 18, FLOORS[2], -80, "life support");
        b.equip(life, null, -19, FLOORS[2], -80, "life support");
        b.equip(ComputerCoreTypes.CORE_BLOCK, null, -4, FLOORS[3], 14, "computer core");
    }

    /** @return her stations and every component she must have discovered before she counts as built */
    public static ScenarioBuild.Fitted fitted() {
        return OriginalHulls.fitted(build(), GRADE);
    }
}
