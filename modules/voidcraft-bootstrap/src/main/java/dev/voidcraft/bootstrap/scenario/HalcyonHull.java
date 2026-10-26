package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.computer.ComputerCoreTypes;
import dev.voidcraft.domain.gravity.GravityGeneratorTypes;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The Halcyon-class runabout (ADR-0130, plan §8): a fast, light, single-seat escort flown, fought and run from one
 * Conn seat.
 *
 * <p>Nothing here is a fixture or a stand-in. Every system is an ordinary graded block (Issue #271, ADR-0070)
 * that production discovery authors exactly as it would for a craft built by hand, and every load is fed through
 * conduit the hull routes to it. Her one seat is a {@code voidcraft:conn_seat}, whose role holds every command
 * domain, so one pilot works her helm, weapons, shields, power, sensors and airlock through the ordinary station
 * pipeline. Repairs still need a body: the pilot stands up and walks to the damage.
 *
 * <p>Coordinates are relative to the assembler plate's centre: {@code y = 0} is the belly, {@code +Z} the bow,
 * {@code +X} port (ADR-0062), {@code +Y} up. She is eleven wide (with her nacelles), six high and twenty-three long:
 *
 * <ul>
 *   <li><b>Cockpit</b> ({@code z = 6..10}): the Conn seat on the centreline under a wraparound canopy of viewport
 *       panels forward, over and to either side, with a clear deck in front of the seat to stand up into.
 *   <li><b>Cabin</b> ({@code z = -3..5}): a port-side airlock (one cell between an inner and an outer pressure door,
 *       its controller in the lock's deck), the light life-support unit and the gravity generator.
 *   <li><b>Engineering</b> ({@code z = -9..-5}), behind a bulkhead with a walk-through doorway: four light reactor
 *       cores, storage and the ship computer's core (ADR-0136 D2) in the deck. She carries no Computer Station: her
 *       one seat is the Conn, whose role holds every domain, so her pilot talks to the computer from it.
 *   <li><b>Chin</b> ({@code z = 11}): two light phaser arrays either side of a light torpedo launcher and its two
 *       magazines, all facing the bow, so her weapons bear where she points.
 *   <li><b>Nacelles</b> ({@code x = ±5}): structure carrying four of her ten standard lift engines. They are hull, not
 *       warp drive; Voidcraft has none, and the Halcyon claims none.
 *   <li><b>Every axis</b>: two standard directional engines astern, two standard reversing engines at the bow,
 *       a standard strafing engine at each corner, four in the roof, six light shield emitters and a
 *       point-defence mount aft on the roof; a search array and a survey array in blisters on the chin, both
 *       looking forward.
 * </ul>
 */
public final class HalcyonHull {

    /** Her scenario name. */
    public static final String SHIP_NAME = "Halcyon";
    /**
     * The open air she needs: her hull is x -7..7 across her wings, z -10..12 and five high, and her pad x -8..8,
     * z -13..14. The
     * extra height leaves her room to lift off the pad before anyone flies her.
     */
    static final ArenaPlan ARENA = new ArenaPlan(-10, 10, -16, 16, 16);

    static final BlockTypeId PLATING = ScenarioHulls.PLATING;
    /** A clear canopy pane: the cockpit's windshield, sides and roof, so the pilot sees space, not hull. */
    static final BlockTypeId CANOPY = new BlockTypeId("voidcraft", "canopy_glass");
    /** A raked canopy pane: the windshield's top edge and the canopy's shoulders. */
    static final BlockTypeId CANOPY_RAKE = new BlockTypeId("voidcraft", "canopy_slope");
    /** A bevel of plating: the hull's roof, stern, nacelle and wing edges. */
    static final BlockTypeId SLOPE = new BlockTypeId("voidcraft", "hull_slope");
    /** An underside bevel: the belly's edges. */
    static final BlockTypeId SLOPE_UNDER = new BlockTypeId("voidcraft", "hull_slope_inverted");
    static final BlockTypeId LIGHT = ScenarioHulls.LIGHT_STRIP;
    static final BlockTypeId CONDUIT = PowerTypes.CONDUIT_BLOCK;
    /** The Conn seat and its backrest (ADR-0129). */
    public static final BlockTypeId CONN_SEAT = new BlockTypeId("voidcraft", "conn_seat");
    public static final BlockTypeId CONN_SEAT_BACK = new BlockTypeId("voidcraft", "conn_seat_back");

    private static BlockTypeId light(BlockTypeId standard) {
        return GradedBlocks.variant(standard, ComponentGrade.LIGHT);
    }

    /** The outermost hull cell either side of the centreline, the nacelles aside. */
    static final int HALF_WIDTH = 4;
    /** The nacelles' column either side. */
    static final int NACELLE = 5;
    static final int BOW = 10;
    static final int CHIN = 11;
    static final int STERN = -10;
    static final int ROOF = 4;
    /** The bulkhead between the cabin and engineering. */
    static final int BULKHEAD = -4;
    /** The first cockpit row: the canopy covers it and everything forward. */
    static final int CANOPY_FROM = 6;
    /** The wings' outermost column either side: a wing root on each nacelle and a bevelled tip. */
    static final int WING_TIP = 7;
    /** The wings run from here aft... */
    static final int WING_FORE = -3;
    /** ...to here: clear of the airlock's outer door, so nobody stepping out walks into one. */
    static final int WING_AFT = -8;

    /**
     * Her one seat, facing the bow, raised a cell on a plinth: the pilot's eye stands well over the dash, so the
     * windshield is filled with space rather than with the deck in front of the seat.
     */
    public static final BlockCell CONN = new BlockCell(0, 2, 7);
    public static final BlockCell CONN_BACK = new BlockCell(0, 3, 7);
    /** The plinth the seat stands on. */
    public static final BlockCell CONN_PLINTH = new BlockCell(0, 1, 7);
    /** The plinth's step in front of the seat: the floor under the cell a pilot stands up into (ADR-0129 D5). */
    public static final BlockCell CONN_STEP = new BlockCell(0, 1, 8);

    /**
     * Her plant: four light cores (384 W each, ADR-0070), carrying the stronger flight fit even while both
     * phasers and all shield faces recharge. The first is the one her network is traced from.
     */
    public static final List<BlockCell> REACTORS = List.of(new BlockCell(-1, 0, -7), new BlockCell(-1, 0, -6),
            new BlockCell(1, 0, -6), new BlockCell(1, 0, -5));
    public static final BlockCell REACTOR = REACTORS.get(0);
    public static final BlockCell BATTERY = new BlockCell(1, 0, -7);
    public static final BlockCell LIFE_SUPPORT = new BlockCell(-3, 1, 2);
    public static final BlockCell GRAVITY = new BlockCell(-3, 1, -2);
    /**
     * The ship computer's core (ADR-0136 D2), set into engineering's deck beside the spine like her reactors and
     * battery: a belly cell, one block for one (the routed conduit that ran through it before the Lumen computer
     * fit-out now runs round it), preserving that cell's mass and seal. The spine conduit
     * touches it, so it is fed from her reactors.
     */
    public static final BlockCell COMPUTER_CORE = new BlockCell(1, 0, -8);

    public static final BlockCell AIRLOCK_CONTROLLER = new BlockCell(3, 0, -1);
    public static final List<BlockCell> OUTER_HATCH = List.of(new BlockCell(4, 1, -1), new BlockCell(4, 2, -1));
    public static final List<BlockCell> INNER_HATCH = List.of(new BlockCell(2, 1, -1), new BlockCell(2, 2, -1));

    // The chin's weapons sit at deck level, below the pilot's sightline: the windshield looks out over them.
    public static final List<BlockCell> PHASERS = List.of(new BlockCell(-2, 0, CHIN), new BlockCell(2, 0, CHIN));
    public static final BlockCell LAUNCHER = new BlockCell(0, 0, CHIN);
    public static final List<BlockCell> MAGAZINES = List.of(new BlockCell(-1, 0, CHIN), new BlockCell(1, 0, CHIN));
    public static final BlockCell POINT_DEFENSE = new BlockCell(1, ROOF, -9);
    /**
     * The nose sensors: two blisters on the chin either side of its ridge, both looking out over the bow. The
     * survey array is the forward one that can classify (a light search array resolves no more than a bearing and
     * a range band, SensorArrayTuning.inClass), and a lock needs a classified contact.
     */
    public static final BlockCell SEARCH_ARRAY = new BlockCell(1, 1, CHIN);
    public static final BlockCell SURVEY_ARRAY = new BlockCell(-1, 1, CHIN);

    /*
     * An emitter serves the face its cell classifies to against her fitted field box (ADR-0048 D2), by position
     * alone. Her wings widen that box to 9 m either side of a centre 2.5 m above her belly, so a flank emitter at
     * belly level 4 m out reads as ventral; the flank pair stand in the cabin walls at the box's mid-height instead.
     */
    public static final BlockCell FORWARD_EMITTER = new BlockCell(-1, 0, 9);
    public static final BlockCell AFT_EMITTER = new BlockCell(-1, 0, -9);
    public static final BlockCell PORT_EMITTER = new BlockCell(HALF_WIDTH, 2, 4);
    public static final BlockCell STARBOARD_EMITTER = new BlockCell(-HALF_WIDTH, 2, 4);
    public static final BlockCell DORSAL_EMITTER = new BlockCell(-1, ROOF, 0);
    public static final BlockCell VENTRAL_EMITTER = new BlockCell(1, 0, -3);
    public static final List<BlockCell> EMITTERS = List.of(FORWARD_EMITTER, AFT_EMITTER, PORT_EMITTER,
            STARBOARD_EMITTER, DORSAL_EMITTER, VENTRAL_EMITTER);

    public static final List<BlockCell> MAIN_ENGINES = List.of(new BlockCell(-2, 2, STERN), new BlockCell(2, 2, STERN));
    public static final List<BlockCell> LIFT_ENGINES = List.of(new BlockCell(-NACELLE, 0, -8),
            new BlockCell(NACELLE, 0, -8), new BlockCell(-NACELLE, 0, -3), new BlockCell(NACELLE, 0, -3),
            new BlockCell(-3, 0, 8), new BlockCell(3, 0, 8), new BlockCell(-3, 0, 3), new BlockCell(3, 0, 3),
            new BlockCell(-3, 0, -6), new BlockCell(3, 0, -6));
    /** Strafe and yaw: bow and stern arms, exhausting outboard, each fed from the belly beneath it. */
    public static final List<BlockCell> SIDE_THRUSTERS = List.of(
            new BlockCell(-HALF_WIDTH, 1, BOW - 1), new BlockCell(HALF_WIDTH, 1, BOW - 1),
            new BlockCell(-NACELLE, 1, -9), new BlockCell(NACELLE, 1, -9));
    /** Astern: at the bow either side of the canopy, exhausting forward. */
    public static final List<BlockCell> REVERSE_THRUSTERS =
            List.of(new BlockCell(-3, 1, BOW), new BlockCell(3, 1, BOW));
    /**
     * Down: pairs fore and aft, exhausting up. Their combined centroid stays over her centre of mass for descent,
     * while the separated arms let either pair oppose the belly engines for rapid pitch. Bunching all four near
     * the centre limited pitch to about 0.8 rad/s² even when the pilot asked for more.
     */
    public static final List<BlockCell> DOWN_THRUSTERS = List.of(new BlockCell(-3, ROOF, 5), new BlockCell(3, ROOF, 5),
            new BlockCell(-3, ROOF, -6), new BlockCell(3, ROOF, -6));

    private HalcyonHull() {
    }

    /** @return what discovery must author before the Halcyon counts as built */
    static ScenarioBuild.Fitted fitted() {
        return ScenarioBuild.fitted(List.of(StationRoles.CONN),
                PowerTypes.GENERATOR, REACTORS.size(),
                PowerTypes.STORAGE, 1,
                ShieldEmitterTypes.EMITTER, EMITTERS.size(),
                WeaponTypes.PHASER_ARRAY, PHASERS.size(),
                LauncherTypes.LAUNCHER_MOUNT, 1,
                LauncherTypes.MAGAZINE, MAGAZINES.size(),
                PointDefenseTypes.MOUNT, 1,
                SensorTypes.SEARCH_ARRAY, 1,
                SensorTypes.SURVEY_ARRAY, 1,
                ThrusterTypes.LIFT_ENGINE, MAIN_ENGINES.size() + LIFT_ENGINES.size()
                        + SIDE_THRUSTERS.size() + REVERSE_THRUSTERS.size() + DOWN_THRUSTERS.size(),
                AtmosphereTypes.LIFE_SUPPORT, 1,
                AtmosphereTypes.AIRLOCK_CONTROLLER, 1,
                AtmosphereTypes.DOOR, OUTER_HATCH.size() + INNER_HATCH.size(),
                GravityGeneratorTypes.GENERATOR, 1,
                ComputerCoreTypes.CORE, 1);
    }

    /**
     * Her pad, her build and her announcement, at an offset from the arena origin. Nobody boards her to set her
     * up: her one light core runs under its rating (ADR-0070), so no engineer caps it (#241 is the standard core's).
     *
     * @param halcyon her crew record, whose name is her scenario name
     * @param prefix put before every label; empty for a lone Halcyon
     * @param dx blocks east of the arena origin
     * @param dz blocks south of the arena origin
     * @return the setup steps
     */
    static List<ScenarioStep> build(CrewedShip halcyon, String prefix, int dx, int dz) {
        return build(halcyon, prefix, dx, dz, blueprint(), fitted(), true);
    }

    /**
     * {@link #build(CrewedShip, String, int, int)} to a refit of her blueprint (ADR-0138).
     *
     * @param halcyon her crew record, whose name is her scenario name
     * @param prefix put before every label; empty for a lone Halcyon
     * @param dx blocks east of the arena origin
     * @param dz blocks south of the arena origin
     * @param blueprint her blocks
     * @param fitted what discovery must author on her
     * @param ownPad whether to lay her pad; false when the scenario lays one under her
     * @return the setup steps
     */
    static List<ScenarioStep> build(CrewedShip halcyon, String prefix, int dx, int dz, Blueprint blueprint,
            ScenarioBuild.Fitted fitted, boolean ownPad) {
        String name = halcyon.name();
        String pad = prefix.isEmpty() ? "halcyon-pad" : prefix + "-halcyon-pad";
        String built = prefix.isEmpty() ? "halcyon-built" : prefix + "-halcyon-built";
        List<ScenarioStep> steps = new ArrayList<>();
        if (ownPad) {
            steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, pad, r -> {
                BlockCell at = r.context().requireSite().cell(dx, 1, dz);
                return BlockRegion.between(new BlockCell(at.x() - 8, at.y() - 1, at.z() - 13),
                        new BlockCell(at.x() + 8, at.y() - 1, at.z() + 14));
            }));
        }
        steps.addAll(ScenarioBuild.ship(ScenarioLifecycle.SETUP, name, r -> r.context().requireSite().cell(dx, 1, dz),
                (r, ship) -> ship.plateCentre(), (r, ship) -> blueprint, fitted));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, built, "announce the ship",
                r -> r.beat(name + " built: " + blueprint.size() + " blocks, "
                        + r.context().systems().registry().recordsOf(halcyon.ship(r.context()).key()).size()
                        + " components discovered; her Conn seat is free")));
        return steps;
    }

    /**
     * The Halcyon's blocks.
     *
     * @return the blueprint, relative to the plate centre, bow along {@code +Z}
     */
    public static Blueprint blueprint() {
        Builder builder = new Builder();
        builder.structure();
        builder.equipment();
        builder.power();
        builder.dress();
        builder.verify();
        return builder.ship;
    }

    /** The loads the hull feeds: every powered piece of equipment. */
    static List<BlockCell> loads() {
        List<BlockCell> loads = new ArrayList<>();
        loads.add(LIFE_SUPPORT);
        loads.add(GRAVITY);
        loads.add(COMPUTER_CORE);
        loads.add(AIRLOCK_CONTROLLER);
        loads.addAll(OUTER_HATCH);
        loads.addAll(INNER_HATCH);
        loads.addAll(PHASERS);
        loads.add(LAUNCHER);
        loads.addAll(MAGAZINES);
        loads.add(POINT_DEFENSE);
        loads.add(SEARCH_ARRAY);
        loads.add(SURVEY_ARRAY);
        loads.addAll(EMITTERS);
        loads.addAll(MAIN_ENGINES);
        loads.addAll(LIFT_ENGINES);
        loads.addAll(SIDE_THRUSTERS);
        loads.addAll(REVERSE_THRUSTERS);
        loads.addAll(DOWN_THRUSTERS);
        return loads;
    }

    private static final class Builder {

        final Blueprint ship = new Blueprint();
        final Map<BlockCell, BlockTypeId> equipment = new LinkedHashMap<>();

        void structure() {
            // Belly: the whole body, then the chin the weapons stand in.
            ship.fill(new BlockCell(-HALF_WIDTH, 0, STERN), new BlockCell(HALF_WIDTH, 0, BOW), PLATING);
            ship.fill(new BlockCell(-2, 0, CHIN), new BlockCell(2, 0, CHIN), PLATING);
            // Side walls aft of the cockpit, three cells of headroom.
            ship.fill(new BlockCell(-HALF_WIDTH, 1, STERN), new BlockCell(-HALF_WIDTH, 3, CANOPY_FROM - 1), PLATING);
            ship.fill(new BlockCell(HALF_WIDTH, 1, STERN), new BlockCell(HALF_WIDTH, 3, CANOPY_FROM - 1), PLATING);
            // The stern wall.
            ship.fill(new BlockCell(-3, 1, STERN), new BlockCell(3, 3, STERN), PLATING);
            // The cockpit: a canopy of clear glass round the seat, sides, windshield and roof, so the pilot
            // looks out at space from deck to overhead. The windshield's lower corners carry the reverse thrusters.
            ship.fill(new BlockCell(-HALF_WIDTH, 1, CANOPY_FROM), new BlockCell(-HALF_WIDTH, 3, BOW), CANOPY);
            ship.fill(new BlockCell(HALF_WIDTH, 1, CANOPY_FROM), new BlockCell(HALF_WIDTH, 3, BOW), CANOPY);
            ship.fill(new BlockCell(-3, 2, BOW), new BlockCell(3, 3, BOW), CANOPY);
            // The dash: a plated coaming under the windshield, below the pilot's eye, that carries the nose
            // sensor's feed; and the chin's top row the fairing is cut from.
            ship.fill(new BlockCell(-3, 1, BOW), new BlockCell(3, 1, BOW), PLATING);
            ship.fill(new BlockCell(-2, 1, CHIN), new BlockCell(2, 1, CHIN), PLATING);
            // The dash rises to the coaming in one slope across the cockpit, hiding the deck's machinery under it.
            for (int x = -3; x <= 3; x++) {
                ship.set(new BlockCell(x, 1, BOW - 1), SLOPE, BlockFacing.NORTH);
            }
            ship.set(CONN_PLINTH, PLATING);
            ship.set(CONN_STEP, PLATING);
            // The roof: plating aft, glass over the cockpit, raked at the front and bevelled down its shoulders.
            ship.fill(new BlockCell(-HALF_WIDTH, ROOF, STERN), new BlockCell(HALF_WIDTH, ROOF, CANOPY_FROM - 1),
                    PLATING);
            ship.fill(new BlockCell(-3, ROOF, CANOPY_FROM), new BlockCell(3, ROOF, BOW - 1), CANOPY);
            for (int z = CANOPY_FROM; z <= BOW - 1; z++) {
                ship.set(new BlockCell(-HALF_WIDTH, ROOF, z), CANOPY_RAKE, BlockFacing.WEST);
                ship.set(new BlockCell(HALF_WIDTH, ROOF, z), CANOPY_RAKE, BlockFacing.EAST);
            }
            for (int x = -HALF_WIDTH; x <= HALF_WIDTH; x++) {
                ship.set(new BlockCell(x, ROOF, BOW), CANOPY_RAKE, BlockFacing.SOUTH);
            }
            // The bulkhead to engineering, with a doorway on the centreline.
            ship.fill(new BlockCell(-3, 1, BULKHEAD), new BlockCell(3, 3, BULKHEAD), PLATING);
            ship.clear(new BlockCell(0, 1, BULKHEAD));
            ship.clear(new BlockCell(0, 2, BULKHEAD));
            // Nacelles: a column of hull either side aft, from the belly to the second deck row.
            ship.fill(new BlockCell(-NACELLE, 0, STERN), new BlockCell(-NACELLE, 2, -2), PLATING);
            ship.fill(new BlockCell(NACELLE, 0, STERN), new BlockCell(NACELLE, 2, -2), PLATING);
            // Wings off the nacelles, one cell thick, with a bevelled tip and leading edge.
            for (int side : new int[] {-1, 1}) {
                ship.fill(new BlockCell(side * (NACELLE + 1), 1, WING_AFT), new BlockCell(side * (NACELLE + 1), 1,
                        WING_FORE), PLATING);
                BlockFacing outboard = side > 0 ? BlockFacing.EAST : BlockFacing.WEST;
                for (int z = WING_AFT; z <= WING_FORE; z++) {
                    ship.set(new BlockCell(side * WING_TIP, 1, z), SLOPE, outboard);
                }
                ship.set(new BlockCell(side * (NACELLE + 1), 1, WING_FORE + 1), SLOPE, BlockFacing.SOUTH);
            }
            // Balance the port airlock's structure with a short starboard underside strake. At full down thrust,
            // the old 48 mm lateral mass offset caused an unwanted roll; these real blocks bring it below 5 mm.
            for (int z = -7; z <= -3; z++) {
                ship.set(new BlockCell(-NACELLE - 1, 0, z), SLOPE_UNDER, BlockFacing.WEST);
            }
            // The airlock's walls: the lock is one cell (x = 3, z = -1) between the two hatches, and the inner
            // hatch stands in a short wall of its own, with a lintel over it.
            ship.fill(new BlockCell(2, 1, 0), new BlockCell(3, 3, 0), PLATING);
            ship.fill(new BlockCell(2, 1, -2), new BlockCell(3, 3, -2), PLATING);
            ship.fill(new BlockCell(2, 3, -1), new BlockCell(3, 3, -1), PLATING);
        }

        void equipment() {
            place(CONN, CONN_SEAT, BlockFacing.SOUTH);
            place(CONN_BACK, CONN_SEAT_BACK, BlockFacing.SOUTH);
            for (BlockCell core : REACTORS) {
                place(core, light(PowerTypes.REACTOR_CORE_BLOCK), null);
            }
            place(BATTERY, light(PowerTypes.STORAGE_BLOCK), null);
            place(LIFE_SUPPORT, light(AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK), null);
            place(GRAVITY, GravityGeneratorTypes.GENERATOR_BLOCK, null);
            place(COMPUTER_CORE, ComputerCoreTypes.CORE_BLOCK, null);
            place(AIRLOCK_CONTROLLER, AtmosphereTypes.AIRLOCK_CONTROLLER_BLOCK, null);
            for (BlockCell door : OUTER_HATCH) {
                place(door, AtmosphereTypes.PRESSURE_DOOR, null);
            }
            for (BlockCell door : INNER_HATCH) {
                place(door, AtmosphereTypes.PRESSURE_DOOR, null);
            }
            for (BlockCell phaser : PHASERS) {
                place(phaser, light(WeaponTypes.PHASER_ARRAY_BLOCK), BlockFacing.SOUTH);
            }
            place(LAUNCHER, light(LauncherTypes.LAUNCHER_MOUNT_BLOCK), BlockFacing.SOUTH);
            for (BlockCell magazine : MAGAZINES) {
                place(magazine, light(LauncherTypes.MAGAZINE_BLOCK), null);
            }
            place(POINT_DEFENSE, light(PointDefenseTypes.MOUNT_BLOCK), BlockFacing.UP);
            place(SEARCH_ARRAY, light(SensorTypes.SEARCH_ARRAY_BLOCK), BlockFacing.SOUTH);
            place(SURVEY_ARRAY, light(SensorTypes.SURVEY_ARRAY_BLOCK), BlockFacing.SOUTH);
            for (BlockCell emitter : EMITTERS) {
                place(emitter, light(ShieldEmitterTypes.EMITTER_BLOCK), null);
            }
            // Fixed directional lift-family engines can contribute to mixed translation/rotation (ADR-0140).
            // Main engines' alignment cone excludes them on a diagonal request. No nozzle here is a gimbal.
            // The facing is where the exhaust goes (ADR-0046): forward drive aft, lifts down, the rest outboard.
            for (BlockCell engine : MAIN_ENGINES) {
                place(engine, ThrusterTypes.LIFT_ENGINE_BLOCK, BlockFacing.NORTH);
            }
            for (BlockCell engine : LIFT_ENGINES) {
                place(engine, ThrusterTypes.LIFT_ENGINE_BLOCK, BlockFacing.DOWN);
            }
            BlockTypeId thruster = ThrusterTypes.LIFT_ENGINE_BLOCK;
            for (BlockCell cell : SIDE_THRUSTERS) {
                place(cell, ThrusterTypes.LIFT_ENGINE_BLOCK, cell.x() < 0 ? BlockFacing.WEST : BlockFacing.EAST);
            }
            for (BlockCell cell : REVERSE_THRUSTERS) {
                place(cell, thruster, BlockFacing.SOUTH);
            }
            for (BlockCell cell : DOWN_THRUSTERS) {
                place(cell, thruster, BlockFacing.UP);
            }
        }

        private void place(BlockCell cell, BlockTypeId type, BlockFacing facing) {
            if (facing == null) {
                ship.set(cell, type);
            } else {
                ship.set(cell, type, facing);
            }
            equipment.put(cell, type);
        }

        /**
         * A spine of conduit from the reactor, then for each load the shortest run through plain hull to the
         * network, so every load touches conduit the reactor feeds. Conduit only ever replaces plating: never a
         * window, never equipment, never open deck.
         */
        void power() {
            for (int z = STERN + 1; z <= BOW - 1; z++) {
                BlockCell cell = new BlockCell(0, 0, z);
                if (!equipment.containsKey(cell)) {
                    ship.set(cell, CONDUIT);
                }
            }
            for (BlockCell load : loads()) {
                feed(load);
            }
        }

        private void feed(BlockCell load) {
            if (touchesConduit(load)) {
                return;
            }
            Deque<BlockCell> queue = new ArrayDeque<>();
            Map<BlockCell, BlockCell> cameFrom = new HashMap<>();
            Set<BlockCell> seen = new HashSet<>();
            for (BlockCell next : neighbours(load)) {
                if (plain(next)) {
                    queue.add(next);
                    seen.add(next);
                }
            }
            while (!queue.isEmpty()) {
                BlockCell cell = queue.poll();
                if (touchesConduit(cell)) {
                    for (BlockCell step = cell; step != null; step = cameFrom.get(step)) {
                        ship.set(step, CONDUIT);
                    }
                    return;
                }
                for (BlockCell next : neighbours(cell)) {
                    if (plain(next) && seen.add(next)) {
                        cameFrom.put(next, cell);
                        queue.add(next);
                    }
                }
            }
            throw new IllegalStateException("Halcyon: no conduit route reaches the load at " + load);
        }

        private boolean touchesConduit(BlockCell cell) {
            for (BlockCell next : neighbours(cell)) {
                Blueprint.Placement placed = ship.blocks().get(next);
                if (placed != null && placed.type().equals(CONDUIT)) {
                    return true;
                }
            }
            return false;
        }

        private boolean plain(BlockCell cell) {
            Blueprint.Placement placed = ship.blocks().get(cell);
            return placed != null && placed.type().equals(PLATING) && !equipment.containsKey(cell);
        }

        void dress() {
            // Ceiling lights over the cabin and engineering, a strip along each nacelle.
            for (BlockCell cell : List.of(new BlockCell(-2, ROOF, 2), new BlockCell(2, ROOF, 2),
                    new BlockCell(-2, ROOF, -2), new BlockCell(2, ROOF, -2), new BlockCell(0, ROOF, -7))) {
                if (plain(cell)) {
                    ship.set(cell, LIGHT);
                }
            }
            // A light strip down each nacelle's flank, under its bevelled top.
            for (int z = STERN + 3; z <= -3; z += 2) {
                for (int side : new int[] {-NACELLE, NACELLE}) {
                    BlockCell cell = new BlockCell(side, 1, z);
                    if (plain(cell)) {
                        ship.set(cell, LIGHT);
                    }
                }
            }
            // The dash's coaming lights, either side of the centre console, glowing up at the pilot.
            for (int x : new int[] {-2, 2}) {
                BlockCell cell = new BlockCell(x, 1, BOW);
                if (plain(cell)) {
                    ship.set(cell, LIGHT);
                }
            }
            // Running lights down each flank, and a glow under each main engine.
            for (int z = STERN + 1; z <= CANOPY_FROM - 2; z += 3) {
                for (int side : new int[] {-HALF_WIDTH, HALF_WIDTH}) {
                    BlockCell cell = new BlockCell(side, 2, z);
                    if (plain(cell)) {
                        ship.set(cell, LIGHT);
                    }
                }
            }
            for (BlockCell engine : MAIN_ENGINES) {
                BlockCell below = new BlockCell(engine.x(), engine.y() - 1, engine.z());
                if (plain(below)) {
                    ship.set(below, LIGHT);
                }
            }
            sculpt();
        }

        /**
         * Bevels the hull's edges, so she reads as a sculpted craft rather than a box: the roof's shoulders and
         * stern edge, the belly's edges, the nacelles' tops, and the nose's fairing round the sensor. Only plain
         * plating is bevelled: never equipment, never a conduit, never glass. A bevel is one block, as the plate
         * it replaces was, so her mass and seal do not change.
         */
        private void sculpt() {
            for (int z = STERN; z <= CANOPY_FROM - 1; z++) {
                bevel(new BlockCell(-HALF_WIDTH, ROOF, z), SLOPE, BlockFacing.WEST);
                bevel(new BlockCell(HALF_WIDTH, ROOF, z), SLOPE, BlockFacing.EAST);
            }
            for (int x = -3; x <= 3; x++) {
                bevel(new BlockCell(x, ROOF, STERN), SLOPE, BlockFacing.NORTH);
            }
            for (int z = STERN; z <= BOW; z++) {
                bevel(new BlockCell(-HALF_WIDTH, 0, z), SLOPE_UNDER, BlockFacing.WEST);
                bevel(new BlockCell(HALF_WIDTH, 0, z), SLOPE_UNDER, BlockFacing.EAST);
            }
            for (int x = -3; x <= 3; x++) {
                bevel(new BlockCell(x, 0, BOW), SLOPE_UNDER, BlockFacing.SOUTH);
            }
            for (int z = STERN; z <= -2; z++) {
                bevel(new BlockCell(-NACELLE, 2, z), SLOPE, BlockFacing.WEST);
                bevel(new BlockCell(NACELLE, 2, z), SLOPE, BlockFacing.EAST);
            }
            // The chin's lip: a slope ahead of each magazine, so the nose ends in a faired edge between the
            // launcher's and the phasers' muzzles rather than in the magazines' faces.
            for (BlockCell magazine : MAGAZINES) {
                BlockCell lip = new BlockCell(magazine.x(), magazine.y(), magazine.z() + 1);
                if (!ship.blocks().containsKey(lip)) {
                    ship.set(lip, SLOPE, BlockFacing.SOUTH);
                }
            }
            // The nose fairing: the ridge between the sensor blisters and their outboard shoulders, sloping down
            // to the bow.
            for (int x : new int[] {-2, 0, 2}) {
                bevel(new BlockCell(x, 1, CHIN), SLOPE, BlockFacing.SOUTH);
            }
        }

        private void bevel(BlockCell cell, BlockTypeId type, BlockFacing facing) {
            if (plain(cell)) {
                ship.set(cell, type, facing);
            }
        }

        /** Fails loudly if any equipment was overwritten or any load is left dark. */
        void verify() {
            for (Map.Entry<BlockCell, BlockTypeId> entry : equipment.entrySet()) {
                Blueprint.Placement placed = ship.blocks().get(entry.getKey());
                if (placed == null || !placed.type().equals(entry.getValue())) {
                    throw new IllegalStateException("Halcyon: " + entry.getValue() + " at " + entry.getKey()
                            + " was overwritten");
                }
            }
            Set<BlockCell> network = connectedConduit(REACTOR);
            for (BlockCell load : loads()) {
                boolean fed = false;
                for (BlockCell next : neighbours(load)) {
                    fed |= network.contains(next);
                }
                if (!fed) {
                    throw new IllegalStateException(
                            "Halcyon: the load at " + load + " is not on the reactor's network");
                }
            }
        }

        /** Every conduit cell connected to the conduit beside {@code source}. */
        Set<BlockCell> connectedConduit(BlockCell source) {
            Set<BlockCell> network = new HashSet<>();
            Deque<BlockCell> queue = new ArrayDeque<>();
            for (BlockCell next : neighbours(source)) {
                Blueprint.Placement placed = ship.blocks().get(next);
                if (placed != null && placed.type().equals(CONDUIT) && network.add(next)) {
                    queue.add(next);
                }
            }
            while (!queue.isEmpty()) {
                for (BlockCell next : neighbours(queue.poll())) {
                    Blueprint.Placement placed = ship.blocks().get(next);
                    if (placed != null && placed.type().equals(CONDUIT) && network.add(next)) {
                        queue.add(next);
                    }
                }
            }
            return network;
        }
    }

    static List<BlockCell> neighbours(BlockCell cell) {
        return List.of(new BlockCell(cell.x() + 1, cell.y(), cell.z()), new BlockCell(cell.x() - 1, cell.y(), cell.z()),
                new BlockCell(cell.x(), cell.y() + 1, cell.z()), new BlockCell(cell.x(), cell.y() - 1, cell.z()),
                new BlockCell(cell.x(), cell.y(), cell.z() + 1), new BlockCell(cell.x(), cell.y(), cell.z() - 1));
    }
}
