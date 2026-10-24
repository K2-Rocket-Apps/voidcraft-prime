package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.computer.ComputerCoreTypes;
import dev.voidcraft.domain.gravity.GravityGeneratorTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.List;

/**
 * The hangar shuttle (ADR-0076): a light-class craft a player boards, flies out of a bay and flies
 * back into it.
 *
 * <p>Nothing here is a fixture. Every system is an ordinary light-class block (Issue #271) and
 * production discovery authors each component from it, exactly as it would for a craft a player
 * built by hand.
 *
 * <p>Coordinates are relative to the assembler plate's centre: {@code y = 0} is the plate layer,
 * which the belly covers exactly, {@code +Z} is the bow, {@code +X} port (ADR-0062), {@code +Y} up.
 * The hull is seven wide, four high and nine long:
 *
 * <ul>
 *   <li><b>Cabin</b> ({@code x = -2..2, z = -1..3}, two cells of headroom over the belly): the Helm
 *       at the bow with the pilot's standing cell behind it, a light life-support unit to starboard
 *       and the artificial gravity generator to port, a windowed bow.
 *   <li><b>Rear hatch</b>: a one-cell airlock ({@code z = -3}) between an inner and an outer
 *       pressure door, its controller in the lock's deck, so the cabin stays pressurised while a
 *       crew member walks in or out.
 *   <li><b>Belly</b>: the light reactor core and storage beside the spine conduit, the ship computer's core
 *       (ADR-0136 D2) two cells aft of the reactor, a cross conduit midships and a rail of conduit down each
 *       side, and eight light lift engines along the rails, nozzles down. She carries no Computer Station: her
 *       one console is the Helm, and her pilot talks to the computer from it.
 *   <li><b>Thrusters on every axis</b>: two light main engines astern (forward), two light
 *       thrusters at the bow corners (astern), a light thruster at each corner of each side (strafe
 *       and yaw) and two on the roof (down).
 * </ul>
 */
public final class ShuttleHull {

    static final BlockTypeId PLATING = ScenarioHulls.PLATING;
    static final BlockTypeId WINDOW = AtmosphereTypes.VIEWPORT_PANEL;
    static final BlockTypeId LIGHT = ScenarioHulls.LIGHT_STRIP;
    static final BlockTypeId CONDUIT = PowerTypes.CONDUIT_BLOCK;
    static final BlockTypeId CORE = GradedBlocks.variant(PowerTypes.REACTOR_CORE_BLOCK, ComponentGrade.LIGHT);
    static final BlockTypeId STORAGE = GradedBlocks.variant(PowerTypes.STORAGE_BLOCK, ComponentGrade.LIGHT);
    static final BlockTypeId THRUSTER =
            GradedBlocks.variant(ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, ComponentGrade.LIGHT);
    static final BlockTypeId MAIN_ENGINE = GradedBlocks.variant(ThrusterTypes.MAIN_ENGINE_BLOCK, ComponentGrade.LIGHT);
    static final BlockTypeId LIFT_ENGINE = GradedBlocks.variant(ThrusterTypes.LIFT_ENGINE_BLOCK, ComponentGrade.LIGHT);
    static final BlockTypeId LIFE_SUPPORT_UNIT =
            GradedBlocks.variant(AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK, ComponentGrade.LIGHT);

    /** The outermost cell either side of the centreline. */
    static final int HALF_WIDTH = 3;
    /** The bow wall. */
    static final int BOW = 4;
    /** The stern wall, which carries the outer hatch and the main engines. */
    static final int STERN = -4;
    /** The roof. */
    static final int ROOF = 3;

    public static final BlockCell HELM = new BlockCell(0, 1, 3);
    /** Where a boarding pilot's feet go: behind the Helm, facing the bow. */
    public static final BlockCell COCKPIT = new BlockCell(0, 1, 2);
    public static final BlockCell LIFE_SUPPORT = new BlockCell(-2, 1, 0);
    public static final BlockCell GRAVITY = new BlockCell(2, 1, 0);
    public static final BlockCell REACTOR = new BlockCell(-1, 0, 1);
    public static final BlockCell BATTERY = new BlockCell(1, 0, 1);
    /**
     * The ship computer's core (ADR-0136 D2), set into the belly where the spine and the midships cross conduit
     * meet, in a cell that was belly plating: one block for one, so her mass, her seal and the shell her carrier
     * keeps of her ({@link HangarCraft#shell}) stand as they were. Two conduits touch it.
     */
    public static final BlockCell COMPUTER_CORE = new BlockCell(-1, 0, -1);

    public static final BlockCell AIRLOCK_CONTROLLER = new BlockCell(0, 0, -3);
    public static final List<BlockCell> OUTER_HATCH = List.of(new BlockCell(0, 1, STERN), new BlockCell(0, 2, STERN));
    public static final List<BlockCell> INNER_HATCH = List.of(new BlockCell(0, 1, -2), new BlockCell(0, 2, -2));

    public static final List<BlockCell> LIFT_ENGINES = liftEngines();
    public static final List<BlockCell> MAIN_ENGINES = List.of(new BlockCell(-2, 1, STERN), new BlockCell(2, 1, STERN));
    /** Strafe and yaw: one at each end of each side, exhausting outboard. */
    public static final List<BlockCell> SIDE_THRUSTERS = List.of(new BlockCell(-HALF_WIDTH, 1, 3),
            new BlockCell(-HALF_WIDTH, 1, -3), new BlockCell(HALF_WIDTH, 1, 3), new BlockCell(HALF_WIDTH, 1, -3));
    /** Astern: at the bow corners, exhausting forward. */
    public static final List<BlockCell> REVERSE_THRUSTERS =
            List.of(new BlockCell(-HALF_WIDTH, 1, BOW), new BlockCell(HALF_WIDTH, 1, BOW));
    /** Down: in the roof, exhausting up. */
    public static final List<BlockCell> DOWN_THRUSTERS = List.of(new BlockCell(-1, ROOF, 0), new BlockCell(1, ROOF, 0));

    /** Where a crew member stands to be cycled in or out, for the hatch keeper. */
    static final HangarCraft.Hatch HATCH = new HangarCraft.Hatch(AIRLOCK_CONTROLLER,
            BlockRegion.between(new BlockCell(0, 1, -3), new BlockCell(0, 2, -3)),
            BlockRegion.between(new BlockCell(-1, -1, -7), new BlockCell(1, ROOF, STERN)),
            BlockRegion.between(new BlockCell(-1, 1, -2), new BlockCell(1, 2, 0)));

    private ShuttleHull() {
    }

    private static List<BlockCell> liftEngines() {
        List<BlockCell> cells = new ArrayList<>();
        for (int z : new int[] {-3, -1, 1, 3}) {
            cells.add(new BlockCell(-2, 0, z));
            cells.add(new BlockCell(2, 0, z));
        }
        return List.copyOf(cells);
    }

    /** @return what discovery must author before the shuttle counts as built */
    static ScenarioBuild.Fitted fitted() {
        return ScenarioBuild.fitted(List.of(StationRoles.HELM),
                PowerTypes.GENERATOR, 1,
                PowerTypes.STORAGE, 1,
                ThrusterTypes.LIFT_ENGINE, LIFT_ENGINES.size(),
                ThrusterTypes.MAIN_ENGINE, MAIN_ENGINES.size(),
                ThrusterTypes.MANEUVERING_THRUSTER,
                SIDE_THRUSTERS.size() + REVERSE_THRUSTERS.size() + DOWN_THRUSTERS.size(),
                AtmosphereTypes.LIFE_SUPPORT, 1,
                AtmosphereTypes.AIRLOCK_CONTROLLER, 1,
                AtmosphereTypes.DOOR, OUTER_HATCH.size() + INNER_HATCH.size(),
                GravityGeneratorTypes.GENERATOR, 1,
                ComputerCoreTypes.CORE, 1);
    }

    /**
     * The shuttle's blocks.
     *
     * @return the blueprint, relative to the plate centre, bow along {@code +Z}
     */
    public static Blueprint blueprint() {
        Blueprint ship = new Blueprint();
        // The belly covers the whole plate and a row either end, so no stone of the plate is left.
        ship.fill(new BlockCell(-HALF_WIDTH, 0, STERN), new BlockCell(HALF_WIDTH, 0, BOW), PLATING);
        // The side walls, bow and stern, two cells high, and the roof over everything.
        ship.fill(new BlockCell(-HALF_WIDTH, 1, STERN), new BlockCell(-HALF_WIDTH, 2, BOW), PLATING);
        ship.fill(new BlockCell(HALF_WIDTH, 1, STERN), new BlockCell(HALF_WIDTH, 2, BOW), PLATING);
        ship.fill(new BlockCell(-2, 1, BOW), new BlockCell(2, 1, BOW), PLATING);
        ship.fill(new BlockCell(-2, 2, BOW), new BlockCell(2, 2, BOW), WINDOW);
        ship.fill(new BlockCell(-2, 1, STERN), new BlockCell(2, 2, STERN), PLATING);
        ship.fill(new BlockCell(-HALF_WIDTH, ROOF, STERN), new BlockCell(HALF_WIDTH, ROOF, BOW), PLATING);
        ship.set(new BlockCell(-HALF_WIDTH, 2, 1), WINDOW);
        ship.set(new BlockCell(HALF_WIDTH, 2, 1), WINDOW);
        ship.set(new BlockCell(-1, ROOF, 2), LIGHT);
        ship.set(new BlockCell(1, ROOF, 2), LIGHT);
        // The aft machinery spaces either side of the lock are solid, and the inner bulkhead.
        ship.fill(new BlockCell(-2, 1, -3), new BlockCell(-1, 2, -3), PLATING);
        ship.fill(new BlockCell(1, 1, -3), new BlockCell(2, 2, -3), PLATING);
        ship.fill(new BlockCell(-2, 1, -2), new BlockCell(2, 2, -2), PLATING);
        power(ship);
        hatch(ship);
        fittings(ship);
        return ship;
    }

    private static void power(Blueprint ship) {
        // The spine, from under the inner hatch to under the Helm.
        for (int z = -2; z <= 3; z++) {
            ship.set(new BlockCell(0, 0, z), CONDUIT);
        }
        // Midships, from rail to rail, under the life support and the gravity generator.
        for (int x = -HALF_WIDTH; x <= HALF_WIDTH; x++) {
            ship.set(new BlockCell(x, 0, 0), CONDUIT);
        }
        // A rail down each side, which the lift engines and the side and bow thrusters sit on.
        for (int z = -3; z <= BOW; z++) {
            ship.set(new BlockCell(-HALF_WIDTH, 0, z), CONDUIT);
            ship.set(new BlockCell(HALF_WIDTH, 0, z), CONDUIT);
        }
        // Astern: under the outer hatch and both main engines, joined to the spine round the lock's
        // controller on both sides.
        for (int x = -2; x <= 2; x++) {
            ship.set(new BlockCell(x, 0, STERN), CONDUIT);
        }
        ship.set(new BlockCell(-1, 0, -3), CONDUIT);
        ship.set(new BlockCell(1, 0, -3), CONDUIT);
        ship.set(new BlockCell(1, 0, -2), CONDUIT);
        // Up the lock's port wall and along the roof over both hatches, so each door's upper leaf
        // touches a conduit (a pressure door is powered only by a conduit it touches), and on
        // forward to the roof thrusters.
        ship.set(new BlockCell(1, 1, -3), CONDUIT);
        ship.set(new BlockCell(1, 2, -3), CONDUIT);
        ship.set(new BlockCell(1, ROOF, -3), CONDUIT);
        for (int z = STERN; z <= 0; z++) {
            ship.set(new BlockCell(0, ROOF, z), CONDUIT);
        }
        ship.set(REACTOR, CORE);
        ship.set(BATTERY, STORAGE);
        ship.set(COMPUTER_CORE, ComputerCoreTypes.CORE_BLOCK);
    }

    private static void hatch(Blueprint ship) {
        ship.set(AIRLOCK_CONTROLLER, AtmosphereTypes.AIRLOCK_CONTROLLER_BLOCK);
        for (BlockCell door : OUTER_HATCH) {
            ship.set(door, AtmosphereTypes.PRESSURE_DOOR);
        }
        for (BlockCell door : INNER_HATCH) {
            ship.set(door, AtmosphereTypes.PRESSURE_DOOR);
        }
    }

    private static void fittings(Blueprint ship) {
        ship.set(HELM, ScenarioHulls.HELM_CONSOLE, BlockFacing.NORTH);
        ship.set(LIFE_SUPPORT, LIFE_SUPPORT_UNIT);
        ship.set(GRAVITY, GravityGeneratorTypes.GENERATOR_BLOCK);
        // Lift engines exhaust down and push up; the facing is where the exhaust goes (ADR-0046).
        for (BlockCell engine : LIFT_ENGINES) {
            ship.set(engine, LIFT_ENGINE, BlockFacing.DOWN);
        }
        for (BlockCell engine : MAIN_ENGINES) {
            ship.set(engine, MAIN_ENGINE, BlockFacing.NORTH);
        }
        for (BlockCell thruster : SIDE_THRUSTERS) {
            ship.set(thruster, THRUSTER, thruster.x() < 0 ? BlockFacing.WEST : BlockFacing.EAST);
        }
        for (BlockCell thruster : REVERSE_THRUSTERS) {
            ship.set(thruster, THRUSTER, BlockFacing.SOUTH);
        }
        for (BlockCell thruster : DOWN_THRUSTERS) {
            ship.set(thruster, THRUSTER, BlockFacing.UP);
        }
    }
}
