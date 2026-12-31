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
 * The USS Concordance (NCC-2401), a strategic fleet flagship (ADR-0174, {@code docs/uss-concordance.md}).
 *
 * <p>An annular hull: a full ring, 164 m across, round a vertical command spindle that rises through it, the two
 * joined by four spokes; six propulsion pods sit on the ring's rim, every sixty degrees, and a sensor mast rises forty
 * metres over the spindle's crown. No other hull in the game is a wheel. She is a mobile fleet command, not a
 * breakthrough ship: the heaviest shields in the game on every face, transporter and tractor reach, the fleet's sensor
 * picture, and Nullstars round the whole ring so nothing approaches her from an unguarded bearing.
 *
 * <p>Every graded component aboard is STRATEGIC. Four reactor plants, one at each quadrant of the ring, of which any
 * three carry her essential load; her strategic trunk runs round the ring in every deck's floor with risers at every
 * stair, stitched into one network by the router; the stitches are single runs, so it is not yet proof against a
 * single cut (#844). Her six pods share her mains and
 * warp coils, three mains and one coil each, and her twelve lift engines stand on the ring itself, so losing a pod
 * costs a sixth of her mains and none of her lift. {@code OriginalHullTest} holds her plant and her lift.
 */
public final class ConcordanceHull {

    /** Her scenario and picker name. */
    public static final String SHIP_NAME = "USS Concordance";

    /** Her registry. */
    public static final String REGISTRY = "NCC-2401";

    /** Her class. */
    public static final ComponentGrade GRADE = ComponentGrade.STRATEGIC;

    static final int X_MIN = -100;
    static final int X_MAX = 99;
    static final int Y_MIN = 0;
    static final int Y_MAX = 83;
    /** The spindle's crown, below the sensor mast. */
    static final int SPINDLE_TOP = 40;
    /** The sensor mast's radius over the spindle's crown. */
    static final double MAST_R = 2.5;
    static final int Z_MIN = -100;
    static final int Z_MAX = 99;

    /** The ring's mean radius and half thickness, its keel and crown. */
    static final double RING_R = 70.0;
    static final double RING_HALF = 11.5;
    static final int RING_KEEL = 2;
    static final int RING_CROWN = 24;
    /** The spindle's radius. */
    static final double SPINDLE_R = 14.0;
    /** Pod centres: radius and height, six of them from {@link #POD_PHASE} degrees. */
    static final double POD_R = 86.0;
    static final double POD_RADIUS = 8.0;
    static final int POD_Y = 13;
    static final double POD_PHASE = 30.0;

    static final int[] FLOORS = {6, 11, 16, 21, 26, 31};
    static final int DECKHEAD = 36;

    static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "strategic_hull_plate");
    static final BlockTypeId ARMOUR = new BlockTypeId("voidcraft", "strategic_armor");
    static final BlockTypeId TRUNK = v(PowerTypes.CONDUIT_BLOCK, GRADE);

    private static ShipworksBuild cached;

    /** The router's report on her grid, for her tests. */
    static ShipworksBuild.Report power;

    /** Her two airlock controllers. */
    static List<BlockCell> airlocks = List.of();

    private ConcordanceHull() {
    }

    static double radius(double x, double z) {
        return Math.sqrt(x * x + z * z);
    }

    /** Her shape: ring, spindle, spokes, pods and masts. */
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
            double cy = y + 0.5;
            double cz = z + 0.5;
            double r = radius(cx, cz);
            if (Math.abs(r - RING_R) <= RING_HALF && cy >= RING_KEEL && cy <= RING_CROWN) {
                return true;
            }
            if (r <= SPINDLE_R) {
                double dome = 6.0 * (r / SPINDLE_R) * (r / SPINDLE_R);
                if (cy >= dome * 0.5 && cy <= SPINDLE_TOP - dome) {
                    return true;
                }
            }
            // The sensor mast, rising forty-odd metres over the spindle's crown: her fleet picture is taken from here.
            if (r <= MAST_R && cy > SPINDLE_TOP - 1 && cy <= Y_MAX + 1) {
                return true;
            }
            boolean spokeX = Math.abs(cz) <= 4 && r <= RING_R && r >= SPINDLE_R - 2;
            boolean spokeZ = Math.abs(cx) <= 4 && r <= RING_R && r >= SPINDLE_R - 2;
            if ((spokeX || spokeZ) && cy >= 8 && cy <= 20) {
                return true;
            }
            for (int i = 0; i < 6; i++) {
                double a = Math.toRadians(POD_PHASE + 60 * i);
                double px = POD_R * Math.cos(a);
                double pz = POD_R * Math.sin(a);
                double dx = cx - px;
                double dz = cz - pz;
                double dy = (cy - POD_Y) * 1.3;
                if (dx * dx + dz * dz + dy * dy <= POD_RADIUS * POD_RADIUS) {
                    return true;
                }
            }
            return false;
        }
    };

    /** Her corridors: round the ring, out along every spoke, and round the spindle's core. */
    static final ShipworksBuild.CorridorPlan CORRIDORS = new ShipworksBuild.CorridorPlan() {
        @Override
        public boolean walk(int x, int z) {
            double cx = x + 0.5;
            double cz = z + 0.5;
            double r = radius(cx, cz);
            boolean ring = Math.abs(r - RING_R) <= 1.5;
            boolean spoke = (Math.abs(cz) <= 1.5 || Math.abs(cx) <= 1.5) && r >= 9 && r <= RING_R;
            boolean core = Math.abs(r - 8.0) <= 1.0;
            return ring || spoke || core;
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
            double cx = x + 0.5;
            double cz = z + 0.5;
            double r = radius(cx, cz);
            if (r >= RING_R - RING_HALF) {
                return (int) Math.floor(Math.atan2(cz, cx) * RING_R);
            }
            return (int) Math.floor(r);
        }
    };

    /** @return her blueprint, built once */
    public static synchronized Blueprint blueprint() {
        return build().ship;
    }

    /** @return her whole build, built once */
    static synchronized ShipworksBuild build() {
        if (cached == null) {
            cached = assemble();
        }
        return cached;
    }

    private static ShipworksBuild assemble() {
        // Two layers, strategic plate over strategic armour: her armour's 37,264 EU cells carry the protection a third
        // layer gives a lighter hull, and two keep her under the capital workload line (CapitalHullBound) and light
        // enough to lift.
        ShipworksBuild b = new ShipworksBuild(SHIP_NAME, SHAPE, 3);
        b.shell(d -> switch (d) {
            case 1 -> PLATE;
            case 2 -> ARMOUR;
            default -> null;
        });
        b.decks(FLOORS, DECKHEAD);
        b.partition(CORRIDORS, 14);
        List<int[]> risers = stairs(b);
        rooms(b);
        List<BlockCell> locks = new ArrayList<>();
        locks.add(b.airlock(1, FLOORS[0], 0, 72));
        locks.add(b.airlock(-1, FLOORS[0], -1, -73));
        airlocks = List.copyOf(locks);
        // Forward edge at z = 4: the screen at 5 is backed by the spindle's own core at 6, inside the round corridor.
        ShipworksFit.bridge(b, "flag bridge", FLOORS[4], -5, 4, -7, 4);
        ShipworksFit.bridge(b, "battle bridge", FLOORS[3], -5, 4, -7, 4);
        plants(b);
        weapons(b);
        defences(b);
        propulsion(b);
        sensors(b);
        support(b);
        ShipworksFit.cameras(b, 70, 14, 0);
        b.ringMains(TRUNK, CORRIDORS, risers);
        power = b.route(TRUNK, Set.of(PLATE, ARMOUR, ShipworksBuild.SPALL, ShipworksBuild.DECK, ShipworksBuild.RIB,
                ShipworksBuild.WALL_PANEL, ShipworksBuild.BULKHEAD, ShipworksBuild.LIGHT));
        return b;
    }

    /** A point on the ring at an angle (degrees, 0 = port, 90 = bow) and radius. */
    static int[] at(double degrees, double r) {
        double a = Math.toRadians(degrees);
        return new int[] {(int) Math.floor(r * Math.cos(a)), (int) Math.floor(r * Math.sin(a))};
    }

    /** The cardinal facing nearest the outward normal at an angle. */
    static BlockFacing outward(double degrees) {
        double a = Math.floorMod((int) Math.round(degrees), 360);
        if (a < 45 || a >= 315) {
            return BlockFacing.EAST;
        }
        if (a < 135) {
            return BlockFacing.SOUTH;
        }
        if (a < 225) {
            return BlockFacing.WEST;
        }
        return BlockFacing.NORTH;
    }

    /** Mounts on the ring's outer wall at an angle and height, facing its nearest cardinal. */
    static boolean rim(ShipworksBuild b, BlockTypeId type, double degrees, int y, String what) {
        BlockFacing facing = outward(degrees);
        int[] p = at(degrees, RING_R + RING_HALF);
        return switch (facing) {
            case EAST, WEST -> b.mount(type, facing, y, p[1], what);
            case NORTH, SOUTH -> b.mount(type, facing, p[0], y, what);
            default -> false;
        };
    }

    private static List<int[]> stairs(ShipworksBuild b) {
        List<int[]> risers = new ArrayList<>();
        for (int k = 0; k + 1 < 3; k++) {
            if (b.stairs(63, FLOORS[k], k % 2 == 0 ? 6 : -18)) {
                risers.add(new int[] {62, 10});
            }
            if (b.stairs(-66, FLOORS[k], k % 2 == 0 ? 6 : -18)) {
                risers.add(new int[] {-67, 10});
            }
        }
        for (int k = 0; k + 1 < FLOORS.length; k++) {
            b.stairs(-9, FLOORS[k], -4 + (k % 2));
        }
        risers.add(new int[] {-10, 0});
        risers.add(new int[] {9, 0});
        return risers;
    }

    private static void rooms(ShipworksBuild b) {
        b.room("fleet operations centre", FLOORS[2], -5, 4, -7, 4);
        b.room("arboretum and mess", FLOORS[1], 52, 60, -40, -30);
        b.room("medbay", FLOORS[1], -60, -52, 30, 40);
        b.room("brig", FLOORS[2], 30, 40, 52, 60);
        b.room("armoury", FLOORS[2], -40, -30, -60, -52);
        b.room("port hangar", FLOORS[0], 62, 76, -10, -4);
        b.room("starboard hangar", FLOORS[0], -77, -63, -10, -4);
        b.room("maintenance ring", FLOORS[2], -40, -30, 52, 60);
        for (int deg = 0; deg < 360; deg += 20) {
            int[] p = at(deg, RING_R + 6);
            for (int floor : new int[] {FLOORS[1], FLOORS[2]}) {
                ShipworksFit.quarters(b, floor, p[0], p[1]);
            }
        }
        b.name(new BlockCell(at(10, RING_R + 6)[0], FLOORS[1] + 1, at(10, RING_R + 6)[1]), "crew quarters");
        for (int i = 0; i < 6; i++) {
            int[] p = at(POD_PHASE + 60 * i, POD_R);
            b.name(new BlockCell(p[0], POD_Y, p[1]), "propulsion pod " + (i + 1));
        }
        ShipworksFit.transporterRoom(b, GRADE, FLOORS[1], 0, 62);
        ShipworksFit.transporterRoom(b, GRADE, FLOORS[1], 0, -63);
    }

    private static void plants(ShipworksBuild b) {
        String[] names = {"port-bow reactor plant", "starboard-bow reactor plant", "starboard-aft reactor plant",
                "port-aft reactor plant"};
        double[] angles = {45, 135, 225, 315};
        for (int i = 0; i < 4; i++) {
            int[] p = at(angles[i], RING_R);
            ShipworksFit.plant(b, GRADE, names[i], FLOORS[0], p[0] - 3, p[1], 3);
        }
    }

    private static void weapons(ShipworksBuild b) {
        // The spinal mount through the ring's bow.
        b.mount(v(WeaponTypes.SPINAL_MOUNT_BLOCK, GRADE), BlockFacing.SOUTH, 0, 12, "spinal mount");
        for (int i = 0; i < 6; i++) {
            int[] p = at(60 * i, RING_R);
            b.mount(v(WeaponTypes.NULLSTAR_LAUNCHER_BLOCK, GRADE), BlockFacing.UP, p[0], p[1], "nullstar launcher");
        }
        for (int i = 0; i < 6; i++) {
            int[] p = at(15 + 60 * i, RING_R - 4);
            b.mount(v(WeaponTypes.BEAM_MOUNT_BLOCK, GRADE), BlockFacing.UP, p[0], p[1], "beam turret");
            b.mount(v(WeaponTypes.BEAM_MOUNT_BLOCK, GRADE), BlockFacing.DOWN, p[0], p[1], "beam turret");
        }
        for (int i = 0; i < 24; i++) {
            rim(b, v(WeaponTypes.PHASER_ARRAY_BLOCK, GRADE), 7.5 + 15 * i, 16, "phaser array");
        }
        for (int i = 0; i < 6; i++) {
            rim(b, v(LauncherTypes.LAUNCHER_MOUNT_BLOCK, GRADE), 60 * i, 9, "strategic tube");
            int[] p = at(60 * i, RING_R + 4);
            b.equip(v(LauncherTypes.MAGAZINE_BLOCK, GRADE), null, p[0], FLOORS[0], p[1] + 1, "magazine");
            b.equip(v(LauncherTypes.MAGAZINE_BLOCK, GRADE), null, p[0], FLOORS[0], p[1] - 2, "magazine");
        }
        for (int i = 0; i < 12; i++) {
            int[] outer = at(22.5 + 30 * i, RING_R + 6);
            int[] inner = at(22.5 + 30 * i, RING_R - 8);
            b.mount(v(PointDefenseTypes.MOUNT_BLOCK, GRADE), BlockFacing.UP, outer[0], outer[1], "point defense");
            b.mount(v(PointDefenseTypes.MOUNT_BLOCK, GRADE), BlockFacing.DOWN, inner[0], inner[1], "point defense");
        }
        for (int i = 0; i < 12; i++) {
            int[] p = at(30 * i + 5, RING_R + 8);
            b.mount(v(WeaponTypes.FLAK_CANNON_BLOCK, GRADE), i % 2 == 0 ? BlockFacing.UP : BlockFacing.DOWN, p[0],
                    p[1], "flak cannon");
        }
    }

    private static void defences(ShipworksBuild b) {
        BlockTypeId emitter = v(ShieldEmitterTypes.EMITTER_BLOCK, GRADE);
        // Five a face: forward, aft, port and starboard on the ring at those bearings; dorsal and ventral in the
        // spindle's crown and keel.
        double[] bearings = {90, 270, 0, 180};
        for (double bearing : bearings) {
            for (int k = -2; k <= 2; k++) {
                int[] p = at(bearing + 4 * k, RING_R + 7);
                b.equip(emitter, null, p[0], FLOORS[1], p[1], "shield emitter");
            }
        }
        for (int k = -2; k <= 2; k++) {
            b.fit(new BlockCell(0, 49 + 4 * (k + 2), 1), emitter, null, "shield emitter (dorsal)", true);
            b.equip(emitter, null, 2 * k, FLOORS[0], 3, "shield emitter (ventral)");
        }
        BlockTypeId field = v(HullFieldTypes.EMITTER_BLOCK, GRADE);
        for (int i = 0; i < 16; i++) {
            int[] p = at(11.25 + 22.5 * i, RING_R - 6);
            b.equip(field, null, p[0], FLOORS[2], p[1], "hull field emitter");
        }
        b.equip(v(CloakingDeviceTypes.DEVICE_BLOCK, GRADE), null, 6, FLOORS[1], -4, "cloaking device");
        b.equip(v(CloakingDeviceTypes.DEVICE_BLOCK, GRADE), null, -7, FLOORS[1], 4, "cloaking device");
    }

    private static void propulsion(ShipworksBuild b) {
        BlockTypeId main = v(ThrusterTypes.MAIN_ENGINE_BLOCK, GRADE);
        BlockTypeId thruster = v(ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, GRADE);
        BlockTypeId coil = v(WarpCoilTypes.COIL_BLOCK, GRADE);
        for (int i = 0; i < 6; i++) {
            int[] p = at(POD_PHASE + 60 * i, POD_R);
            for (int dx = -3; dx <= 3; dx += 3) {
                b.mount(main, BlockFacing.NORTH, p[0] + dx, POD_Y, "main engine (pod " + (i + 1) + ")");
            }
            BlockFacing side = p[0] >= 0 ? BlockFacing.EAST : BlockFacing.WEST;
            for (int dz = -3; dz <= 3; dz += 3) {
                b.mount(thruster, side, POD_Y, p[1] + dz, "thruster (pod " + (i + 1) + ")");
            }
            b.mount(thruster, BlockFacing.UP, p[0], p[1], "thruster (pod " + (i + 1) + ")");
            b.mount(thruster, BlockFacing.DOWN, p[0], p[1], "thruster (pod " + (i + 1) + ")");
            b.mount(thruster, BlockFacing.SOUTH, p[0], POD_Y + 3, "thruster (pod " + (i + 1) + ")");
            b.equip(coil, null, p[0], 10, p[1] + 1, "warp coil (pod " + (i + 1) + ")");
        }
        BlockTypeId lift = v(ThrusterTypes.LIFT_ENGINE_BLOCK, GRADE);
        for (int i = 0; i < 12; i++) {
            int[] p = at(30 * i, RING_R + 3);
            b.mount(lift, BlockFacing.DOWN, p[0], p[1], "lift engine");
        }
        for (int i = 0; i < 12; i++) {
            int[] p = at(15 + 30 * i, RING_R);
            b.mount(thruster, BlockFacing.UP, p[0], p[1], "thruster");
            b.mount(thruster, BlockFacing.DOWN, p[0] + 1, p[1] + 1, "thruster");
        }
        for (double bearing : new double[] {0, 90, 180, 270}) {
            rim(b, thruster, bearing + 10, 6, "thruster");
            rim(b, thruster, bearing - 10, 20, "thruster");
        }
    }

    private static void sensors(ShipworksBuild b) {
        for (int i = 0; i < 3; i++) {
            int[] p = at(90 + 120 * i, 8);
            b.mount(v(SensorTypes.SEARCH_ARRAY_BLOCK, GRADE), BlockFacing.UP, p[0], p[1], "search array");
            b.mount(v(SensorTypes.SURVEY_ARRAY_BLOCK, GRADE), BlockFacing.DOWN, p[0], p[1], "survey array");
        }
        b.mount(v(SensorTypes.SEARCH_ARRAY_BLOCK, GRADE), BlockFacing.UP, 0, 0, "search array (mast)");
        b.mount(v(EwarTypes.JAMMER_ARRAY_BLOCK, GRADE), BlockFacing.UP, 0, 3, "jammer");
        b.mount(v(EwarTypes.JAMMER_ARRAY_BLOCK, GRADE), BlockFacing.DOWN, 0, -4, "jammer");
        rim(b, v(EwarTypes.DECOY_LAUNCHER_BLOCK, GRADE), 100, 20, "decoy launcher");
        rim(b, v(EwarTypes.DECOY_LAUNCHER_BLOCK, GRADE), 280, 20, "decoy launcher");
        for (double bearing : new double[] {0, 90, 180, 270}) {
            rim(b, v(TractorTypes.EMITTER_BLOCK, GRADE), bearing + 20, 12, "tractor emitter");
        }
    }

    private static void support(ShipworksBuild b) {
        BlockTypeId gravity = v(GravityGeneratorTypes.GENERATOR_BLOCK, GRADE);
        for (int i = 0; i < 6; i++) {
            int[] p = at(60 * i + 30, RING_R - 7);
            b.equip(gravity, null, p[0], FLOORS[1], p[1], "gravity generator");
        }
        b.equip(gravity, null, 5, FLOORS[2], -5, "gravity generator");
        b.equip(gravity, null, -6, FLOORS[4], -5, "gravity generator");
        BlockTypeId life = v(AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK, GRADE);
        for (int i = 0; i < 10; i++) {
            int[] p = at(36 * i + 18, RING_R - 7);
            b.equip(life, null, p[0], FLOORS[2], p[1], "life support");
        }
        b.equip(life, null, 5, FLOORS[3], -5, "life support");
        b.equip(life, null, -6, FLOORS[5], 5, "life support");
        b.equip(ComputerCoreTypes.CORE_BLOCK, null, 6, FLOORS[4], 5, "computer core");
        b.equip(ComputerCoreTypes.CORE_BLOCK, null, -7, FLOORS[2], 5, "computer core");
    }

    /** @return her stations and every component she must have discovered before she counts as built */
    public static ScenarioBuild.Fitted fitted() {
        return OriginalHulls.fitted(build(), GRADE);
    }
}
