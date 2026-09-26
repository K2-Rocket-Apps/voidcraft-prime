package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.bootstrap.devcommand.DevCascadeHull;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.List;
import java.util.Map;

/**
 * The scenarios' ships, as blocks: Issue #171's live rig, taken out of
 * {@code scripts/combat-scenario-layout.py} and into the server, where one command can build it.
 *
 * <p>Every cell here was placed where it is by a live run, and {@code docs/combat-scenario.md}
 * ("The live rig") says why each one is there. The two differences are both about who sits at the
 * consoles: scripted crews take server seats, so every console stays on Deck 1 where Issue #31's
 * rig put them, and the raider gains an Engineering console so its own engineer can cap its cores.
 */
public final class ScenarioHulls {

    /** The warship's origin relative to the centre of the plate it is built on, as {@code fixture cascade}. */
    public static final BlockCell WARSHIP_FROM_PLATE = new BlockCell(-6, 1, -4);

    public static final BlockTypeId HELM_CONSOLE = new BlockTypeId("voidcraft", "helm_console");
    public static final BlockTypeId TACTICAL_CONSOLE = new BlockTypeId("voidcraft", "tactical_console");
    public static final BlockTypeId ENGINEERING_CONSOLE = new BlockTypeId("voidcraft", "engineering_console");
    public static final BlockTypeId DAMAGE_CONTROL_CONSOLE = new BlockTypeId("voidcraft", "damage_control_console");
    static final BlockTypeId ARMOUR = new BlockTypeId("minecraft", "reinforced_deepslate");
    static final BlockTypeId PLATING = new BlockTypeId("voidcraft", "hull_plating");
    static final BlockTypeId STONE = new BlockTypeId("minecraft", "stone");

    // ------------------------------------------------------------------ the warship

    /** Deck 1's consoles. Server seats need no standing room, so none moves to the roof. */
    public static final BlockCell WARSHIP_HELM = new BlockCell(5, 1, 6);
    public static final BlockCell WARSHIP_TACTICAL = new BlockCell(6, 1, 6);
    public static final BlockCell WARSHIP_ENGINEERING = new BlockCell(7, 1, 6);
    public static final BlockCell WARSHIP_DAMAGE_CONTROL = new BlockCell(9, 1, 6);

    /** The port weapons pod: three cores in a conduit plate outside the port armour, high on the flank. */
    public static final List<BlockCell> POD_REACTORS =
            List.of(new BlockCell(-1, 16, -1), new BlockCell(-1, 16, 0), new BlockCell(-1, 16, 1));
    public static final BlockCell POD_SPINAL = new BlockCell(-2, 17, 1);
    public static final BlockCell POD_LAUNCHER = new BlockCell(-2, 17, 2);
    public static final BlockCell POD_MAGAZINE = new BlockCell(-2, 16, 2);

    /**
     * A second magazine beside the tube. Issue #171's live run needed up to three volleys after the
     * repair, and a guided round that follows the crater its predecessor dug can pass through the
     * raider without touching anything, so four rounds is not always enough to finish the fight.
     */
    public static final BlockCell POD_MAGAZINE_2 = new BlockCell(-2, 18, 2);
    public static final BlockCell POD_ARRAY = new BlockCell(-2, 15, 1);
    public static final BlockCell POD_EMITTER = new BlockCell(-2, 18, 0);

    /**
     * Four main engines level with the fitted hull's centre of mass and balanced about its x, so a
     * burn slides the hull rather than tipping or yawing it; one sits a cell inboard of its twin, fed
     * through {@link #ENGINE_STUB}.
     */
    public static final List<BlockCell> MAIN_ENGINES = List.of(
            new BlockCell(3, 5, 2), new BlockCell(9, 5, 2), new BlockCell(3, 7, 2), new BlockCell(8, 7, 2));
    public static final BlockCell ENGINE_STUB = new BlockCell(9, 7, 2);

    /**
     * Issue #31's cascade hull fitted for a fight: the weapons pod, the main engines, and a console
     * for each of Helm, Tactical, Engineering and Damage Control.
     *
     * @return the blueprint, relative to the hull origin
     */
    public static Blueprint warship() {
        Blueprint ship = new Blueprint();
        for (Map.Entry<BlockCell, BlockTypeId> block : DevCascadeHull.blocks().entrySet()) {
            if (block.getValue().equals(ThrusterTypes.MANEUVERING_THRUSTER_BLOCK)) {
                // Thrusters exhaust along their facing and push the other way (ADR-0046); the
                // cascade's forward stick is ship-local +Z, so they face north.
                ship.set(block.getKey(), block.getValue(), BlockFacing.NORTH);
            } else {
                ship.set(block.getKey(), block.getValue());
            }
        }
        ship.set(WARSHIP_HELM, HELM_CONSOLE);
        ship.set(WARSHIP_TACTICAL, TACTICAL_CONSOLE);
        ship.set(WARSHIP_ENGINEERING, ENGINEERING_CONSOLE);
        ship.set(WARSHIP_DAMAGE_CONTROL, DAMAGE_CONTROL_CONSOLE);
        for (int y = 14; y <= 22; y++) {
            for (int z = -3; z <= 3; z++) {
                BlockCell cell = new BlockCell(-1, y, z);
                ship.set(cell, POD_REACTORS.contains(cell) ? PowerTypes.REACTOR_CORE_BLOCK : PowerTypes.CONDUIT_BLOCK);
            }
        }
        ship.set(POD_SPINAL, WeaponTypes.SPINAL_MOUNT_BLOCK, BlockFacing.WEST);
        ship.set(POD_LAUNCHER, LauncherTypes.LAUNCHER_MOUNT_BLOCK, BlockFacing.WEST);
        ship.set(POD_MAGAZINE, LauncherTypes.MAGAZINE_BLOCK);
        ship.set(POD_MAGAZINE_2, LauncherTypes.MAGAZINE_BLOCK);
        ship.set(POD_ARRAY, SensorTypes.SURVEY_ARRAY_BLOCK, BlockFacing.WEST);
        ship.set(POD_EMITTER, ShieldEmitterTypes.EMITTER_BLOCK);
        ship.set(ENGINE_STUB, PowerTypes.CONDUIT_BLOCK);
        for (BlockCell engine : MAIN_ENGINES) {
            ship.set(engine, ThrusterTypes.MAIN_ENGINE_BLOCK, BlockFacing.NORTH);
        }
        return ship;
    }

    // ------------------------------------------------------------------ the raider

    static final int WALL_FRONT = 0;

    /**
     * Twelve layers, where Issue #171's raider had eight. A guided round steers at the centre of
     * mass, and each one digs its crater a few cells further toward it; in an eight-deep wall the
     * third round's crater came out of the back, and every round after it flew straight through the
     * hull without touching anything. Twelve deep puts the centre of mass on the plant, so the
     * crater leads into the reactor room rather than out the far side.
     */
    static final int WALL_BACK = -11;

    /**
     * The plant's cell, on the wall's centre of mass. A guided round steers at the centre of mass,
     * so its craters dig along the line to it; a plant a block off that line is passed by, and the
     * rounds after it tunnel out of the back. Measured live on a fitted raider (Valkyrien Skies'
     * own masses): the centre of mass sits at ship-local x -4.25, y 9.5, z launcherZ + 5.0, that is
     * in cell (-5, 9, launcherZ + 5). Both ships stand on pads at one height and the raider is laid
     * out from the same offsets every run, so the cell does not move between runs.
     */
    static final int PLANT_X = -5;
    static final int PLANT_Y = 9;
    static final int BACK_RUN_X = WALL_BACK - 1;

    /**
     * Where a raider's mounts stand, relative to its plate centre.
     *
     * @param launcherY the launcher's height above the plate
     * @param launcherZ the launcher's z offset from the plate centre
     */
    public record RaiderLayout(int launcherY, int launcherZ) {

        /** @return the spinal mount's cell, plate-relative: exactly on the line to the aim point */
        public BlockCell spinal() {
            return new BlockCell(WALL_FRONT + 1, launcherY, launcherZ);
        }

        /** @return the launcher's cell, plate-relative, one above the spinal mount */
        public BlockCell launcher() {
            return new BlockCell(WALL_FRONT + 1, launcherY + 1, launcherZ);
        }

        /** @return the survey array's cell */
        public BlockCell array() {
            return new BlockCell(WALL_FRONT + 1, launcherY, launcherZ - 1);
        }

        /** @return the cell of the plant's forward core */
        public BlockCell plant() {
            return new BlockCell(PLANT_X, PLANT_Y, launcherZ + 4);
        }
    }

    /**
     * Issue #171's raider: an armoured wall thirty columns wide on stone ballast, with its plant on the
     * wall's measured centre of mass, and its mounts, array and emitters standing
     * proud of the armour, facing {@code +X}.
     *
     * <p>A guided round steers at its target's centre of mass, so where the mass is decides where the
     * warship's torpedoes land: the first strips armour near the centre, the mounts six cells away
     * can still answer, and later rounds dig through the crater to the plant.
     *
     * <p><b>One addition to Issue #171's raider: a spinal mount.</b> Issue #171's live run found that
     * where a guided round lands on the warship varies by a cell or more, because it steers at a
     * believed position with sensor error, so whether its return fire cut a power run was chance. A
     * spinal mount's ray is geometry: it stands exactly on the line to the warship's Deck 6 aim cell,
     * and its shot walks through the port armour into the critical conduit Issue #31's hull was
     * designed around. The launcher moves one cell up to make room, fed through the armour. The plant
     * stays at Issue #171's two cores: the mount charges more slowly when the tube and array are
     * drawing too, which is the allocator's decision, and a third core made the raider outlast the
     * warship's four torpedoes.
     *
     * @param layout where the launcher stands; see {@link #raiderLayout}
     * @return the blueprint, relative to the plate centre
     */
    public static Blueprint raider(RaiderLayout layout) {
        int ly = layout.launcherY();
        int lz = layout.launcherZ();
        int top = ly + 8;
        int zLow = lz - 10;
        int zHigh = lz + 19;
        Blueprint ship = new Blueprint();
        // Four legs at the wall's corners, level with the assembler's plate. On the 7 x 7 plate
        // alone the wall's centre of mass is behind its support, and a lean of a fraction of a
        // degree walks a fixed mount's line metres off at the standoff. Legs rather than a full
        // skid: a guided round steers at the centre of mass, the plant is laid on it, and a skid's
        // hundreds of blocks at the bottom would pull that centre below the plant.
        for (int x : new int[] {WALL_BACK, WALL_BACK + 1, WALL_FRONT - 1, WALL_FRONT}) {
            for (int z : new int[] {zLow, zLow + 1, zHigh - 1, zHigh}) {
                ship.set(new BlockCell(x, 0, z), STONE);
            }
        }
        ship.fill(new BlockCell(WALL_BACK, 1, zLow), new BlockCell(WALL_FRONT, 4, zHigh), STONE);
        ship.fill(new BlockCell(WALL_FRONT, 5, zLow), new BlockCell(WALL_FRONT, top, zHigh), ARMOUR);
        ship.fill(new BlockCell(WALL_BACK, 5, zLow), new BlockCell(WALL_FRONT - 1, top, zHigh), PLATING);
        int plantY = PLANT_Y;
        int plantZ = lz + 4;
        ship.set(new BlockCell(PLANT_X, plantY, plantZ), PowerTypes.REACTOR_CORE_BLOCK);
        ship.set(new BlockCell(PLANT_X, plantY, plantZ + 1), PowerTypes.REACTOR_CORE_BLOCK);
        // The plant's feed: aft through the plating to the back of the wall, up the back face, and
        // across to the launcher's column, then forward through the wall as a three-wide band that
        // feeds the mounts, the array and the emitters where they stand proud of the armour.
        for (int x = PLANT_X - 1; x >= BACK_RUN_X; x--) {
            ship.set(new BlockCell(x, plantY, plantZ), PowerTypes.CONDUIT_BLOCK);
            ship.set(new BlockCell(x, plantY, plantZ + 1), PowerTypes.CONDUIT_BLOCK);
        }
        for (int y = plantY + 1; y <= ly; y++) {
            ship.set(new BlockCell(BACK_RUN_X, y, plantZ), PowerTypes.CONDUIT_BLOCK);
        }
        for (int z = lz - 2; z < plantZ; z++) {
            ship.set(new BlockCell(BACK_RUN_X, ly, z), PowerTypes.CONDUIT_BLOCK);
        }
        for (int x = WALL_BACK; x <= WALL_FRONT; x++) {
            for (int z = lz - 2; z <= lz; z++) {
                ship.set(new BlockCell(x, ly, z), PowerTypes.CONDUIT_BLOCK);
            }
        }
        for (int z = lz + 1; z <= lz + 10; z++) {
            ship.set(new BlockCell(WALL_FRONT, ly, z), PowerTypes.CONDUIT_BLOCK);
        }
        for (int y = ly + 1; y <= top; y++) {
            ship.set(new BlockCell(WALL_FRONT, y, lz - 2), PowerTypes.CONDUIT_BLOCK);
        }
        ship.set(new BlockCell(WALL_FRONT + 1, ly, lz + 4), ShieldEmitterTypes.EMITTER_BLOCK);
        ship.set(new BlockCell(WALL_FRONT + 1, ly, lz + 9), ShieldEmitterTypes.EMITTER_BLOCK);
        ship.set(new BlockCell(WALL_FRONT, top + 1, lz - 2), ShieldEmitterTypes.EMITTER_BLOCK);
        ship.set(layout.spinal(), WeaponTypes.SPINAL_MOUNT_BLOCK, BlockFacing.EAST);
        ship.set(new BlockCell(WALL_FRONT, ly + 1, lz), PowerTypes.CONDUIT_BLOCK);
        ship.set(layout.launcher(), LauncherTypes.LAUNCHER_MOUNT_BLOCK, BlockFacing.EAST);
        ship.set(new BlockCell(WALL_FRONT + 1, ly - 1, lz), LauncherTypes.MAGAZINE_BLOCK);
        ship.set(layout.array(), SensorTypes.SURVEY_ARRAY_BLOCK, BlockFacing.EAST);
        ship.set(new BlockCell(WALL_FRONT + 1, ly, lz - 2), ShieldEmitterTypes.EMITTER_BLOCK);
        // The crew: Tactical where Issue #171 put it, and an Engineering console beside the wall so
        // the raider's own engineer can cap its cores (#241) through the station pipeline.
        ship.set(new BlockCell(BACK_RUN_X - 1, 5, plantZ), TACTICAL_CONSOLE);
        ship.set(new BlockCell(BACK_RUN_X, 5, plantZ + 2), ENGINEERING_CONSOLE);
        return ship;
    }

    private ScenarioHulls() {
    }
}
