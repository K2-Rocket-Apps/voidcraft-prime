package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.computer.ComputerCoreTypes;
import dev.voidcraft.domain.gravity.GravityGeneratorTypes;
import dev.voidcraft.domain.hullfield.HullFieldTypes;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.transporter.TransporterTypes;
import dev.voidcraft.domain.warp.WarpCoilTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.station.StationRoles;
import java.util.List;

/**
 * USS Horizon: an original four-deck STANDARD cruiser. Bow +Z, port +X.
 * The block blueprint is the authority; every system is discovered normally.
 */
public final class HorizonHull {
    public static final String SHIP_NAME = "USS Horizon";
    static final int BOW = 39;
    static final int STERN = -39;
    static final int ROOF = 21;
    static final BlockCell AIRLOCK = new BlockCell(-13, 2, 1);
    private static final BlockTypeId BUS = PowerTypes.CONDUIT_BLOCK;
    private static final BlockTypeId WALL = EndeavourHull.WALL_PANEL;
    private static final BlockTypeId LADDER = new BlockTypeId("minecraft", "ladder");
    private static final BlockTypeId TABLE = new BlockTypeId("minecraft", "smooth_quartz");
    private static final BlockTypeId LOCKER = new BlockTypeId("minecraft", "barrel");

    private HorizonHull() { }

    /** A tapered, rounded-looking stepped planform with broad midships and a narrow nose. */
    static int width(int z) {
        if (z < STERN || z > BOW) {
            return 0;
        }
        if (z < -29) {
            return 9 + (z - STERN) / 2;
        }
        if (z <= 14) {
            return 15;
        }
        return Math.max(5, 15 - (z - 14) / 2);
    }

    private static BlockCell cell(int x, int y, int z) {
        return new BlockCell(x, y, z);
    }

    private static void put(Blueprint b, int x, int y, int z, BlockTypeId type) {
        b.set(cell(x, y, z), type);
    }

    /**
     * Power runs in four deck floors and the roof, with one continuous vertical trunk aft.
     * Each fitted block has a face-adjacent feed in that floor; no virtual components.
     */
    private static void feed(Blueprint b, int x, int floor, int z) {
        for (int i = Math.min(0, x); i <= Math.max(0, x); i++) {
            put(b, i, floor, z, BUS);
        }
    }

    private static void fit(Blueprint b, int x, int floor, int z, BlockTypeId type, BlockFacing facing) {
        feed(b, x, floor, z);
        b.set(cell(x, floor + 1, z), type, facing);
    }

    private static void fit(Blueprint b, int x, int floor, int z, BlockTypeId type) {
        feed(b, x, floor, z);
        put(b, x, floor + 1, z, type);
    }

    public static Blueprint blueprint() {
        Blueprint b = new Blueprint();
        skin(b);
        rooms(b);
        bridge(b);
        plant(b);
        defenses(b);
        propulsion(b);
        airlock(b);
        circulation(b);
        interior(b);
        for (int side : new int[] {-1, 1}) {
            feed(b, side * 8, 16, -28);
            put(b, side * 8, 19, -28, BUS);
            put(b, side * 8, 20, -28, BUS);
            feed(b, side * 8, 21, -28);
        }
        PresetDroneBays.HORIZON.install(b);
        return b;
    }

    private static void skin(Blueprint b) {
        for (int z = STERN; z <= BOW; z++) {
            int w = width(z);
            int inner = Math.min(width(z - 1), width(z + 1));
            for (int x = -w; x <= w; x++) {
                for (int y = 1; y <= ROOF; y++) {
                    boolean edge = z == STERN || z == BOW || Math.abs(x) >= w || Math.abs(x) > inner;
                    boolean deck = (y - 1) % 5 == 0;
                    if (!edge && !deck) {
                        continue;
                    }
                    BlockTypeId type = y == 1 ? StrakeSkin.ARMOUR
                            : y == ROOF ? StrakeSkin.PAINT : edge ? StrakeSkin.PLATING : StrakeSkin.PLATE;
                    if (edge && (y == 6 || y == 11 || y == 16)) {
                        type = StrakeSkin.TRIM;
                    }
                    if (edge && (y == 14 || y == 19) && z % 4 != 0 && z > -25 && z < 29) {
                        type = StrakeSkin.WINDOW;
                    }
                    put(b, x, y, z, type);
                }
            }
        }
        // Five connected buses, from the stern through the bow weapon feed.
        for (int y = 1; y <= ROOF; y += 5) {
            for (int z = STERN; z <= BOW; z++) {
                put(b, 0, y, z, BUS);
            }
        }
        for (int y = 1; y <= ROOF; y++) {
            put(b, 0, y, -30, BUS);
        }
        // Keep the assembler's original plate and connect the hull above it.
        // Nacelles are external pods, not additional crew decks.
        for (int side : new int[] {-1, 1}) {
            for (int z = -43; z <= -10; z++) {
                int r = z > -16 || z < -39 ? 1 : 2;
                for (int dx = -r; dx <= r; dx++) {
                    for (int y = 4; y <= 9; y++) {
                        BlockTypeId type = y == 9 ? StrakeSkin.PAINT : StrakeSkin.PLATING;
                        if (Math.abs(dx) == r && y == 7) {
                            type = StrakeSkin.GLOW;
                        }
                        put(b, side * 18 + dx, y, z, type);
                    }
                }
            }
            for (int z = -27; z <= -20; z++) {
                for (int x = 12; x <= 18; x++) {
                    put(b, side * x, 6, z, StrakeSkin.PAINT);
                    put(b, side * x, 5, z, StrakeSkin.ARMOUR);
                }
            }
            feed(b, side * 18, 6, -25);
            for (int z = -43; z <= -10; z++) {
                put(b, side * 18, 6, z, BUS);
            }
        }
    }

    private static void rooms(Blueprint b) {
        // Transverse bulkheads have a three-wide passage along the central corridor.
        for (int floor : new int[] {1, 6, 11, 16}) {
            for (int z : new int[] {-19, 12}) {
                for (int x = -width(z) + 1; x < width(z); x++) {
                    if (Math.abs(x) <= 1) {
                        continue;
                    }
                    for (int y = floor + 1; y < floor + 5; y++) {
                        put(b, x, y, z, WALL);
                    }
                }
            }
            for (int z = -35; z < 35; z += 5) {
                if (z != -30) {
                    put(b, 0, floor + 4, z, StrakeSkin.LAMP);
                }
            }
        }
        for (int z : new int[] {-12, -5, 5}) {
            for (int side : new int[] {-1, 1}) {
                for (int x = 3; x < 15; x++) {
                    for (int y = 12; y <= 15; y++) {
                        put(b, side * x, y, z, WALL);
                    }
                }
                put(b, side * 9, 12, z + 2, TABLE);
                put(b, side * 12, 12, z + 2, LOCKER);
            }
        }
        b.name(cell(0, 17, 25), "Bridge");
        b.name(cell(0, 17, -24), "Observation lounge");
        b.name(cell(6, 17, 3), "Captain's ready room");
        b.name(cell(6, 12, -8), "Crew quarters");
        b.name(cell(-6, 12, -8), "Medical bay");
        b.name(cell(6, 12, 8), "Science lab");
        b.name(cell(0, 12, 20), "Mess hall");
        b.name(cell(0, 7, -25), "Aft operations hangar");
        b.name(cell(0, 7, 22), "Cargo and transporter");
        b.name(cell(0, 2, -25), "Main engineering");
        b.name(cell(0, 2, 22), "Defense machinery");
    }

    private static void bridge(Blueprint b) {
        fit(b, 0, 16, 20, EndeavourHull.CAPTAIN_CONSOLE, BlockFacing.NORTH);
        fit(b, -3, 16, 25, ScenarioHulls.HELM_CONSOLE, BlockFacing.NORTH);
        fit(b, 3, 16, 25, ScenarioHulls.TACTICAL_CONSOLE, BlockFacing.NORTH);
        fit(b, -7, 16, 20, EndeavourHull.SCIENCE_CONSOLE, BlockFacing.EAST);
        fit(b, 7, 16, 20, ScenarioHulls.ENGINEERING_CONSOLE, BlockFacing.WEST);
        fit(b, -7, 16, 17, ScenarioHulls.DAMAGE_CONTROL_CONSOLE, BlockFacing.EAST);
        fit(b, 7, 16, 17, ScenarioHulls.COMPUTER_STATION, BlockFacing.WEST);
        fit(b, 3, 16, 19, EndeavourHull.OPERATIONS_CONSOLE, BlockFacing.NORTH);
        fit(b, -3, 16, 19, EndeavourHull.VIEWSCREEN_CONSOLE, BlockFacing.NORTH);
        fit(b, -7, 16, 15, ScenarioHulls.DEFENSE_CONSOLE, BlockFacing.EAST);
        fit(b, 7, 16, 15, ScenarioHulls.AUTOMATION_CONSOLE, BlockFacing.WEST);
        for (int x = -3; x <= 3; x++) {
            for (int y = 17; y <= 19; y++) {
                b.set(cell(x, y, 31), EndeavourHull.VIEWSCREEN, BlockFacing.NORTH);
            }
            feed(b, x, 16, 31);
        }
        for (int x = -5; x <= 5; x++) {
            put(b, x, 18, BOW, StrakeSkin.WINDOW);
            put(b, x, 19, BOW, StrakeSkin.WINDOW);
        }
    }

    private static void plant(Blueprint b) {
        // Four banks of four Standard reactor cores and a matching storage bank.
        for (int side : new int[] {-1, 1}) {
            for (int z : new int[] {-33, -28, -25, -22}) {
                fit(b, side * 4, 1, z, PowerTypes.REACTOR_CORE_BLOCK);
                fit(b, side * 7, 1, z, PowerTypes.REACTOR_CORE_BLOCK);
                fit(b, side * 9, 1, z, PowerTypes.STORAGE_BLOCK);
            }
            for (int z : new int[] {-24, 4, 24}) {
                fit(b, side * 3, 6, z, WarpCoilTypes.COIL_BLOCK);
            }
        }
        for (int floor : new int[] {1, 6, 11, 16}) {
            for (int side : new int[] {-1, 1}) {
                fit(b, side * 4, floor, -15, AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK);
                fit(b, side * 4, floor, 7, GravityGeneratorTypes.GENERATOR_BLOCK);
            }
        }
        fit(b, 6, 1, -8, ComputerCoreTypes.CORE_BLOCK, BlockFacing.WEST);
        fit(b, -6, 1, -8, ScenarioHulls.ENGINEERING_CONSOLE, BlockFacing.EAST);
        fit(b, 4, 6, 24, ScenarioHulls.TRANSPORTER_CONSOLE, BlockFacing.WEST);
        fit(b, 6, 6, 24, TransporterTypes.CORE_BLOCK, BlockFacing.WEST);
        fit(b, 6, 6, 26, TransporterTypes.BUFFER_BLOCK, BlockFacing.WEST);
        fit(b, -5, 6, 24, TransporterTypes.PAD_BLOCK);
        feed(b, -5, 11, 24);
        b.set(cell(-5, 10, 24), TransporterTypes.EMITTER_BLOCK, BlockFacing.DOWN);
    }

    private static void defenses(Blueprint b) {
        for (int side : new int[] {-1, 1}) {
            // Shield coverage is distributed across the actual six hull faces.
            fit(b, side * 5, 21, 9, ShieldEmitterTypes.EMITTER_BLOCK);
            fit(b, side * width(-9), 6, -9, ShieldEmitterTypes.EMITTER_BLOCK);
            feed(b, side * 5, 1, 26);
            put(b, side * 5, 0, 26, ShieldEmitterTypes.EMITTER_BLOCK);
            for (int z : new int[] {-25, -8, 8}) {
                fit(b, side * 8, 1, z, HullFieldTypes.EMITTER_BLOCK);
                fit(b, side * 8, 11, z, HullFieldTypes.EMITTER_BLOCK);
            }
            for (int z : new int[] {-20, -6, 6, 20}) {
                fit(b, side * 6, 21, z, WeaponTypes.PHASER_ARRAY_BLOCK,
                        side > 0 ? BlockFacing.EAST : BlockFacing.WEST);
            }
            for (int z : new int[] {-16, 16}) {
                fit(b, side * 4, 21, z, PointDefenseTypes.MOUNT_BLOCK, BlockFacing.UP);
                fit(b, side * 8, 21, z, WeaponTypes.FLAK_CANNON_BLOCK, BlockFacing.UP);
            }
            fit(b, side * 2, 16, BOW, WeaponTypes.BEAM_MOUNT_BLOCK, BlockFacing.SOUTH);
            fit(b, side * 2, 11, BOW, LauncherTypes.LAUNCHER_MOUNT_BLOCK, BlockFacing.SOUTH);
            fit(b, side * 2, 6, BOW, WeaponTypes.NULLSTAR_LAUNCHER_BLOCK, BlockFacing.SOUTH);
            fit(b, side * 4, 11, 32, LauncherTypes.MAGAZINE_BLOCK);
            fit(b, side * 4, 11, 34, LauncherTypes.MAGAZINE_BLOCK);
            fit(b, side * 4, 21, -36, WeaponTypes.BEAM_MOUNT_BLOCK, BlockFacing.NORTH);
        }
        fit(b, 0, 11, BOW, ShieldEmitterTypes.EMITTER_BLOCK);
        fit(b, 0, 6, STERN, ShieldEmitterTypes.EMITTER_BLOCK);
        fit(b, 0, 21, 32, SensorTypes.SEARCH_ARRAY_BLOCK, BlockFacing.SOUTH);
        fit(b, 0, 21, 28, SensorTypes.SURVEY_ARRAY_BLOCK, BlockFacing.SOUTH);
        feed(b, 0, 1, 30);
        b.set(cell(0, 0, 30), TractorTypes.EMITTER_BLOCK, BlockFacing.DOWN);
        fit(b, 0, 16, BOW, EndeavourHull.HULL_CAMERA, BlockFacing.SOUTH);
        fit(b, 0, 11, STERN, EndeavourHull.HULL_CAMERA, BlockFacing.NORTH);
        fit(b, 0, 21, 0, EndeavourHull.HULL_CAMERA, BlockFacing.UP);
        for (int side : new int[] {-1, 1}) {
            fit(b, side * width(0), 11, 0, EndeavourHull.HULL_CAMERA,
                    side > 0 ? BlockFacing.EAST : BlockFacing.WEST);
        }
        feed(b, 0, 1, 15);
        b.set(cell(0, 0, 15), EndeavourHull.HULL_CAMERA, BlockFacing.DOWN);
    }

    private static void propulsion(Blueprint b) {
        for (int side : new int[] {-1, 1}) {
            for (int x = 16; x <= 20; x++) {
                for (int y : new int[] {6, 8}) {
                    // Nozzle faces the open stern. Feed from the nacelle spine.
                    for (int i = 16; i <= 20; i++) {
                        put(b, side * i, y, -42, BUS);
                    }
                    put(b, side * 18, 7, -42, BUS);
                    b.set(cell(side * x, y, -43), ThrusterTypes.MAIN_ENGINE_BLOCK, BlockFacing.NORTH);
                }
            }
            for (int z : new int[] {-25, -17, -9, 9, 17, 25}) {
                for (int x : new int[] {4, 8}) {
                    feed(b, side * x, 1, z);
                    b.set(cell(side * x, 0, z), ThrusterTypes.LIFT_ENGINE_BLOCK, BlockFacing.DOWN);
                    fit(b, side * x, 21, z + 2, ThrusterTypes.MAIN_ENGINE_BLOCK, BlockFacing.UP);
                }
            }
            for (int z : new int[] {-24, -12, 12, 24}) {
                int x = side * width(z);
                fit(b, x, 6, z, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK,
                        side > 0 ? BlockFacing.EAST : BlockFacing.WEST);
                fit(b, x, 11, z, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK,
                        side > 0 ? BlockFacing.EAST : BlockFacing.WEST);
            }
            for (int x : new int[] {1, 3, 5}) {
                fit(b, side * x, 1, BOW, ThrusterTypes.MAIN_ENGINE_BLOCK, BlockFacing.SOUTH);
            }
        }
    }

    private static void airlock(Blueprint b) {
        for (int x = -15; x <= -11; x++) {
            for (int y = 2; y <= 5; y++) {
                put(b, x, y, -1, WALL);
                put(b, x, y, 1, WALL);
            }
            put(b, x, 4, 0, BUS);
            put(b, x, 5, 0, WALL);
            for (int y = 2; y <= 3; y++) {
                b.clear(cell(x, y, 0));
            }
        }
        feed(b, -15, 1, 0);
        for (int y = 1; y <= 4; y++) {
            put(b, -13, y, -1, BUS);
        }
        feed(b, -13, 1, -1);
        for (int x : new int[] {-15, -11}) {
            for (int y = 2; y <= 3; y++) {
                put(b, x, y, 0, AtmosphereTypes.PRESSURE_DOOR);
            }
        }
        fit(b, AIRLOCK.x(), 1, AIRLOCK.z(), AtmosphereTypes.AIRLOCK_CONTROLLER_BLOCK);
    }

    static SandboxScenario.Zone airlockZone(ModelPoint p) {
        if (p.z() >= 0 && p.z() < 1 && p.y() >= 1.5 && p.y() < 4.0
                && p.x() >= -14 && p.x() < -11) {
            return SandboxScenario.Zone.LOCK;
        }
        if (p.z() >= -2 && p.z() < 3 && p.y() >= -1 && p.y() < 4.5) {
            if (p.x() >= -20 && p.x() < -14) {
                return SandboxScenario.Zone.OUTSIDE;
            }
            if (p.x() >= -11 && p.x() < -7) {
                return SandboxScenario.Zone.INSIDE;
            }
        }
        return SandboxScenario.Zone.ELSEWHERE;
    }

    private static void circulation(Blueprint b) {
        // Twin independent ladder shafts. Each opens through every intermediate deck.
        for (int side : new int[] {-1, 1}) {
            int x = side * 3;
            int z = side * 2;
            for (int y = 2; y < ROOF; y++) {
                put(b, x + 1, y, z, WALL);
                b.set(cell(x, y, z), LADDER, BlockFacing.WEST);
            }
        }
    }

    private static void interior(Blueprint b) {
        BlockTypeId bench = new BlockTypeId("minecraft", "polished_andesite");
        BlockTypeId cushion = new BlockTypeId("minecraft", "blue_wool");
        BlockTypeId counter = new BlockTypeId("minecraft", "smooth_quartz");
        BlockTypeId lab = new BlockTypeId("minecraft", "iron_block");
        // Upper deck: observation benches and a ready room with an actual desk.
        for (int side : new int[] {-1, 1}) {
            for (int z = -23; z <= -20; z++) {
                put(b, side * 5, 17, z, bench);
                put(b, side * 5, 18, z, cushion);
            }
            for (int z = 2; z <= 8; z++) {
                put(b, side * 11, 17, z, counter);
            }
            // Crew deck: bunks, lockers, lab benches and a galley along the forward wall.
            for (int z : new int[] {-16, -9, -2}) {
                for (int x = 8; x <= 10; x++) {
                    put(b, side * x, 12, z, bench);
                    put(b, side * x, 13, z, cushion);
                }
                put(b, side * 12, 12, z, LOCKER);
            }
            for (int z = 15; z <= 24; z++) {
                put(b, side * 6, 12, z, counter);
            }
            for (int z = 6; z <= 9; z++) {
                put(b, side * 10, 12, z, lab);
            }
            // Cargo racks and operations workstations, with the aisle left open.
            for (int z : new int[] {-15, -10, -5, 3, 8}) {
                put(b, side * 10, 7, z, LOCKER);
                put(b, side * 11, 7, z, LOCKER);
            }
            // Engineering service benches and visible vertical accents.
            for (int z = -29; z <= -21; z += 2) {
                put(b, side * 11, 4, z, StrakeSkin.LAMP);
            }
        }
    }

    static ScenarioBuild.Fitted fitted() {
        return ScenarioBuild.fitted(List.of(StationRoles.HELM, StationRoles.TACTICAL, StationRoles.ENGINEERING,
                        StationRoles.SCIENCE, StationRoles.CAPTAIN, StationRoles.DAMAGE_CONTROL,
                        StationRoles.VIEWSCREEN,
                        StationRoles.OPERATIONS, StationRoles.COMPUTER, StationRoles.AUTOMATION, StationRoles.DEFENSE,
                        StationRoles.TRANSPORTER),
                PowerTypes.GENERATOR, 16, PowerTypes.STORAGE, 8,
                ShieldEmitterTypes.EMITTER, 8, HullFieldTypes.EMITTER, 12,
                WeaponTypes.BEAM_MOUNT, 4, WeaponTypes.PHASER_ARRAY, 8,
                LauncherTypes.LAUNCHER_MOUNT, 2, LauncherTypes.MAGAZINE, 4,
                PointDefenseTypes.MOUNT, 4, ThrusterTypes.LIFT_ENGINE, 24,
                AtmosphereTypes.LIFE_SUPPORT, 8, GravityGeneratorTypes.GENERATOR, 8,
                SensorTypes.SEARCH_ARRAY, 1, SensorTypes.SURVEY_ARRAY, 1, ComputerCoreTypes.CORE, 1,
                AtmosphereTypes.AIRLOCK_CONTROLLER, 1, AtmosphereTypes.DOOR, 8,
                WeaponTypes.NULLSTAR_MOUNT, 2, WeaponTypes.FLAK_MOUNT, 4,
                ThrusterTypes.MAIN_ENGINE, 50, ThrusterTypes.MANEUVERING_THRUSTER, 16,
                WarpCoilTypes.COIL, 6, TractorTypes.EMITTER, 1,
                TransporterTypes.CORE, 1, TransporterTypes.PAD, 1,
                TransporterTypes.EMITTER, 1, TransporterTypes.PATTERN_BUFFER, 1);
    }
}
