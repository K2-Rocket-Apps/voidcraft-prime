package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.bootstrap.devcommand.DevCascadeHull;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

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
    /**
     * The Computer Station (ADR-0136 D3): the ship computer's own console, of role {@code voidcraft:computer}. Its
     * id is the Fabric adapter's {@code BridgeIds.COMPUTER_STATION}, which this module does not name.
     */
    public static final BlockTypeId COMPUTER_STATION = new BlockTypeId("voidcraft", "computer_station");
    /** The Automation Console (ADR-0147): the ship's automation rules and switches. */
    public static final BlockTypeId AUTOMATION_CONSOLE = new BlockTypeId("voidcraft", "automation_console");
    /** ADR-0148: the Defense Console. */
    public static final BlockTypeId DEFENSE_CONSOLE = new BlockTypeId("voidcraft", "defense_console");
    /** The Transporter Operations console (ADR-0152). */
    public static final BlockTypeId TRANSPORTER_CONSOLE = new BlockTypeId("voidcraft", "transporter_console");
    static final BlockTypeId ARMOUR = new BlockTypeId("minecraft", "reinforced_deepslate");
    static final BlockTypeId PLATING = new BlockTypeId("voidcraft", "hull_plating");
    static final BlockTypeId STONE = new BlockTypeId("minecraft", "stone");

    // ------------------------------------------------------------------ the warship

    /** Deck 1's consoles. Server seats need no standing room, so none moves to the roof. */
    public static final BlockCell WARSHIP_HELM = new BlockCell(5, 1, 6);
    public static final BlockCell WARSHIP_TACTICAL = new BlockCell(6, 1, 6);
    public static final BlockCell WARSHIP_ENGINEERING = new BlockCell(7, 1, 6);
    public static final BlockCell WARSHIP_DAMAGE_CONTROL = new BlockCell(9, 1, 6);

    /** The starboard weapons pod: three cores in a conduit plate outside the starboard armour, high on the flank. */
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

    /**
     * The ambush's patrol ship: {@link #warship()} with two manoeuvring thrusters that push her astern, one on each
     * trunk on Deck 2. Every nozzle the warship has pushes her forward, so she yaws only by pushing one side harder,
     * and a turn is stopped only by pushing the other side: when the raiders' torpedoes take her starboard engines
     * while she turns onto Raider B (review finding 1), nothing is left that stops a turn to starboard, and she
     * swings 45 degrees past the line. An astern nozzle on the port side, behind the trunk the starboard breach
     * cannot reach, stops it; with one on each side she also has a pure couple either way.
     */
    public static final List<BlockCell> PATROL_ASTERN_THRUSTERS =
            List.of(new BlockCell(2, 3, 3), new BlockCell(10, 3, 3));

    /**
     * Six manoeuvring thrusters on her port trunk ({@code x = 10}, the side away from the raiders), each beside one of
     * its conduits, that let ALL STOP hold her in space. Every other nozzle she has pushes along her own z, so nothing
     * pushed her across her x or y or made a couple about her z: live on 2026-12-31 she came out of her turn onto
     * Raider B drifting 0.096 m/s along her +x and rolling at 0.0012 rad/s, ALL STOP asked for 206 kN against the
     * drift and a growing roll torque, and the allocator answered INFEASIBLE with nothing delivered for 30 s. Her
     * spinal mount looks along her -x, so that drift is a drift in range, and the believed point her torpedoes steer
     * at moved a cell between salvos. A pair pushes along x a little below her centre of mass and another a little
     * above it, so between them they give her pure x force or a pure couple about z; a third pair pushes up and down.
     * The yaw and pitch they leave her main engines and astern thrusters take out. Each is exhausting the way it
     * names and pushes the other way (ADR-0046).
     */
    public static final Map<BlockCell, BlockFacing> PATROL_STATION_THRUSTERS = Map.of(
            new BlockCell(10, 5, 1), BlockFacing.EAST,
            new BlockCell(10, 5, 3), BlockFacing.WEST,
            new BlockCell(10, 9, 1), BlockFacing.EAST,
            new BlockCell(10, 9, 3), BlockFacing.WEST,
            new BlockCell(10, 7, 1), BlockFacing.DOWN,
            new BlockCell(10, 7, 3), BlockFacing.UP);

    /**
     * Two more layers of armour outboard of her starboard skin, from her keel to Deck 6 and along her engine room. The
     * raiders lie to starboard, and a guided round steers at her centre of mass, which her main engines are level
     * with: through a skin two blocks thick their torpedoes reached all four engines inside one turn onto Raider B
     * when the masses are the engine's own (review finding 1, ENGINE_MASSES). The belt stops short of the weapons
     * pod above it.
     */
    static final BlockCell PATROL_BELT_LOW = new BlockCell(-2, 1, -1);
    static final BlockCell PATROL_BELT_HIGH = new BlockCell(-1, 12, 9);

    /**
     * @return the patrol ship's blueprint, relative to the hull origin
     * @see #PATROL_ASTERN_THRUSTERS
     * @see #PATROL_STATION_THRUSTERS
     * @see #PATROL_BELT_LOW
     */
    public static Blueprint patrolWarship() {
        Blueprint ship = warship();
        ship.fill(PATROL_BELT_LOW, PATROL_BELT_HIGH, ARMOUR);
        for (BlockCell thruster : PATROL_ASTERN_THRUSTERS) {
            // Exhausting toward the bow, it pushes her astern (ADR-0046).
            ship.set(thruster, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.SOUTH);
        }
        PATROL_STATION_THRUSTERS.forEach((cell, exhaust) ->
                ship.set(cell, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, exhaust));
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
     * and its shot walks through the starboard armour into the critical conduit Issue #31's hull was
     * designed around. The launcher moves one cell up to make room, fed through the armour. The plant
     * stays at Issue #171's two cores: the mount charges more slowly when the tube and array are
     * drawing too, which is the allocator's decision, and a third core made the raider outlast the
     * warship's four torpedoes.
     *
     * @param layout where the launcher stands; see {@link #raiderLayout}
     * @return the blueprint, relative to the plate centre
     */
    public static Blueprint raider(RaiderLayout layout) {
        Blueprint ship = raiderHull(layout);
        dressRaider(ship, layout.launcherY() + 8, layout.launcherZ() - 10, layout.launcherZ() + 19);
        return ship;
    }

    /**
     * The raider without its machinery: the wall, the plant, the trunk, the mounts and the crew, as
     * Issue #171 measured it.
     *
     * @param layout where the launcher stands
     * @return the blueprint, relative to the plate centre
     */
    static Blueprint raiderHull(RaiderLayout layout) {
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

    /**
     * The raider's machinery: both end faces of the wall, each the other turned through the plant.
     *
     * <p>A guided round steers at the centre of mass, and the plant is laid on the raider's measured
     * one, so the dressing must not move it — under Valkyrien Skies' block masses, where stone and
     * armour weigh far more than plating, and under the uniform masses the in-process world uses.
     * One rule holds under any masses: every cell is paired with its reflection through the plant's
     * centre, of the same block. The dressing's own centre of mass is then the plant, so adding it
     * can only pull the ship's centre toward the plant, never away. The roof cannot be dressed that
     * way (its reflections fall inside the ballast), so the ends carry it: armour pillars, a
     * machinery block, weapon ports, a lit window band and glow nodes, the far end the near end
     * turned upside down and back to front. Nothing goes on the front, where the mounts stand, or
     * behind the back run.
     */
    private static void dressRaider(Blueprint ship, int top, int zLow, int zHigh) {
        IndustrialDressing dress = new IndustrialDressing(ship,
                cell -> cell.x() > WALL_FRONT - 1 || cell.x() < WALL_BACK);
        // The pairing needs both y and its reflection 2 * PLANT_Y - y on the face, above the plate.
        int low = Math.max(1, 2 * PLANT_Y - top);
        int high = Math.min(top, 2 * PLANT_Y - 1);
        int face = zLow - 1;
        BiConsumer<BlockCell, BlockTypeId> pair = (cell, type) -> {
            dress.put(cell, type);
            dress.put(throughPlant(cell, zLow, zHigh), type);
        };
        for (int y = low; y <= high; y++) {
            pair.accept(new BlockCell(-8, y, face), IndustrialDressing.ARMOUR);
            pair.accept(new BlockCell(-1, y, face), IndustrialDressing.ARMOUR);
        }
        int third = Math.max(1, (high - low + 1) / 3);
        for (int x = -7; x <= -5; x++) {
            for (int y = low; y < low + third; y++) {
                boolean rim = y == low + third - 1;
                pair.accept(new BlockCell(x, y, face), rim ? IndustrialDressing.VENT : IndustrialDressing.CASING);
            }
        }
        for (int x = -6; x <= -3; x++) {
            pair.accept(new BlockCell(x, high - 1, face), IndustrialDressing.WINDOW);
        }
        pair.accept(new BlockCell(-4, low + 1, face), IndustrialDressing.GLOW);
        pair.accept(new BlockCell(-2, high - 2, face), IndustrialDressing.GLOW);
        for (int y = low + third; y < high - 2; y++) {
            pair.accept(new BlockCell(-3, y, face), IndustrialDressing.VENT);
        }
        // The roof and the back above the plant, re-skinned rather than built on.
        dress.reskin(new BlockCell(WALL_BACK, top, zLow), new BlockCell(WALL_FRONT - 1, top, zHigh));
        dress.reskin(new BlockCell(WALL_BACK, PLANT_Y + 3, zLow), new BlockCell(WALL_BACK, top - 1, zHigh));
        int ports = Math.min(high - 3, low + third + 1);
        for (BlockCell port : List.of(new BlockCell(-6, ports, face), new BlockCell(-2, ports + 2, face))) {
            dress.port(port, BlockFacing.NORTH);
            dress.port(throughPlant(port, zLow, zHigh), BlockFacing.SOUTH);
        }
    }

    /**
     * A cell's reflection through the centre of the raider's plant: across its {@code x} and its
     * {@code y}, and from one end of the wall to the other.
     */
    static BlockCell throughPlant(BlockCell cell, int zLow, int zHigh) {
        return new BlockCell(2 * PLANT_X - cell.x(), 2 * PLANT_Y - cell.y(), zLow + zHigh - cell.z());
    }

    // ------------------------------------------------------------------ the shield-stress rig

    static final BlockTypeId LIGHT_STRIP = new BlockTypeId("voidcraft", "light_strip");
    static final BlockTypeId STRUCTURAL_RIB = new BlockTypeId("voidcraft", "structural_rib");
    static final BlockTypeId BELT_ARMOR = new BlockTypeId("voidcraft", "belt_armor");

    /** The Bastion's box: x and z half-widths of its walls, and its roof, relative to its origin. */
    static final int BASTION_HALF_X = 6;
    static final int BASTION_HALF_Z = 7;
    static final int BASTION_ROOF = 9;

    /**
     * Where an attacker's beam is laid to strike each broadside. The two lines are offset — the starboard
     * one forward and high, the port one aft and low — so a crater one beam digs never opens a
     * clear line for the other.
     */
    public static final BlockCell BASTION_STARBOARD_AIM = new BlockCell(-BASTION_HALF_X, 6, 1);
    public static final BlockCell BASTION_PORT_AIM = new BlockCell(BASTION_HALF_X, 5, -2);

    /**
     * The light face's one emitter, proud of the starboard wall. Three cells aft of the beam's line and two
     * below it, and fed from below, so the crater a breaching beam digs along its line does not cut
     * the emitter's own feed: the face that went down can come back up and go down again.
     */
    public static final BlockCell BASTION_STARBOARD_EMITTER = new BlockCell(-BASTION_HALF_X - 1, 3, 3);

    /** The heavy face's two emitters, proud of the port wall either side of the beam's line. */
    public static final List<BlockCell> BASTION_PORT_EMITTERS = List.of(
            new BlockCell(BASTION_HALF_X + 1, 3, 3), new BlockCell(BASTION_HALF_X + 1, 3, -3));

    public static final BlockCell BASTION_FORWARD_EMITTER = new BlockCell(0, 3, BASTION_HALF_Z + 1);
    public static final BlockCell BASTION_AFT_EMITTER = new BlockCell(0, 3, -BASTION_HALF_Z - 1);
    public static final BlockCell BASTION_DORSAL_EMITTER = new BlockCell(0, BASTION_ROOF + 1, 0);

    /** Four auxiliary generators aft, well off both beams' lines: 256 W for six emitters' 24 W. */
    public static final List<BlockCell> BASTION_GENERATORS = List.of(
            new BlockCell(-3, 2, -5), new BlockCell(-2, 2, -5), new BlockCell(2, 2, -5), new BlockCell(3, 2, -5));

    /**
     * The shield-stress target: a thirteen-by-fifteen plated hull with an uneven shield. Its starboard
     * face has one emitter and its port face two, so the same beam drains one face and not the
     * other; forward, aft and dorsal have one each so every face a watcher flies past is lit.
     *
     * <p>It carries no crew and no weapon. Its power is four auxiliary generators rather than warp
     * cores, so nothing has to cap them (#241) and nobody has to sit aboard: whatever the field does
     * under fire is the shield system recharging from a steady supply. The walls are hull plating,
     * which a beam that has come through a downed face breaches, so the only way a block comes off
     * this hull is through a face that has collapsed.
     *
     * <p>Its broadsides are Issue #134's armour stack — hull plating over two layers of belt armour —
     * and its core is solid stone rather than a room. A shot is weighed against the shield where it
     * first strikes a block, so a hollow or thinly built hull lets a beam that breached one wall
     * bore through the whole ship (a 250 beam clears plating and nine cells of stone), and every
     * later beam then passes down that clear line without striking anything, shield included. Belt
     * armour costs 520 a cell to defeat, so each beam that comes through the downed face chips the
     * crater a little deeper instead, which is also what a watcher expects to see.
     *
     * @return the blueprint, relative to the plate centre: {@code y = 0} is the plate layer
     */
    public static Blueprint bastion() {
        int hx = BASTION_HALF_X;
        int hz = BASTION_HALF_Z;
        Blueprint ship = new Blueprint();
        for (int x : new int[] {-hx, hx}) {
            for (int z : new int[] {-hz, hz}) {
                ship.set(new BlockCell(x, 0, z), STONE);
            }
        }
        ship.fill(new BlockCell(-hx, 1, -hz), new BlockCell(hx, BASTION_ROOF, hz), PLATING);
        for (int x = -hx + 1; x <= hx - 1; x++) {
            for (int y = 2; y <= BASTION_ROOF - 1; y++) {
                for (int z = -hz + 1; z <= hz - 1; z++) {
                    ship.clear(new BlockCell(x, y, z));
                }
            }
        }
        ship.fill(new BlockCell(-hx + 3, 3, -hz + 2), new BlockCell(hx - 3, BASTION_ROOF - 2, hz - 2), STONE);
        for (int x : new int[] {-hx + 1, -hx + 2, hx - 2, hx - 1}) {
            ship.fill(new BlockCell(x, 3, -hz + 1), new BlockCell(x, BASTION_ROOF - 1, hz - 1), BELT_ARMOR);
        }
        // Ribs up each corner and a light band round the roofline, so the hull reads as built.
        for (int x : new int[] {-hx, hx}) {
            for (int z : new int[] {-hz, hz}) {
                ship.fill(new BlockCell(x, 1, z), new BlockCell(x, BASTION_ROOF, z), STRUCTURAL_RIB);
            }
        }
        for (int x = -hx + 1; x <= hx - 1; x++) {
            ship.set(new BlockCell(x, BASTION_ROOF - 1, -hz), LIGHT_STRIP);
            ship.set(new BlockCell(x, BASTION_ROOF - 1, hz), LIGHT_STRIP);
        }
        // A conduit ring on the deck just inside the walls, which every emitter's feed rises from.
        int rx = hx - 1;
        int rz = hz - 1;
        for (int x = -rx; x <= rx; x++) {
            ship.set(new BlockCell(x, 2, -rz), PowerTypes.CONDUIT_BLOCK);
            ship.set(new BlockCell(x, 2, rz), PowerTypes.CONDUIT_BLOCK);
        }
        for (int z = -rz; z <= rz; z++) {
            ship.set(new BlockCell(-rx, 2, z), PowerTypes.CONDUIT_BLOCK);
            ship.set(new BlockCell(rx, 2, z), PowerTypes.CONDUIT_BLOCK);
        }
        for (BlockCell generator : BASTION_GENERATORS) {
            ship.set(generator, PowerTypes.GENERATOR_BLOCK);
        }
        // Each broadside emitter: a riser off the ring, a conduit through the wall, the emitter.
        List<BlockCell> broadside = new java.util.ArrayList<>(BASTION_PORT_EMITTERS);
        broadside.add(BASTION_STARBOARD_EMITTER);
        for (BlockCell emitter : broadside) {
            int inward = emitter.x() < 0 ? 1 : -1;
            ship.set(new BlockCell(emitter.x() + inward * 2, emitter.y(), emitter.z()), PowerTypes.CONDUIT_BLOCK);
            ship.set(new BlockCell(emitter.x() + inward, emitter.y(), emitter.z()), PowerTypes.CONDUIT_BLOCK);
            ship.set(emitter, ShieldEmitterTypes.EMITTER_BLOCK);
        }
        for (BlockCell emitter : List.of(BASTION_FORWARD_EMITTER, BASTION_AFT_EMITTER)) {
            int inward = emitter.z() < 0 ? 1 : -1;
            ship.set(new BlockCell(0, emitter.y(), emitter.z() + inward * 2), PowerTypes.CONDUIT_BLOCK);
            ship.set(new BlockCell(0, emitter.y(), emitter.z() + inward), PowerTypes.CONDUIT_BLOCK);
            ship.set(emitter, ShieldEmitterTypes.EMITTER_BLOCK);
        }
        // The dorsal emitter's feed: up from the aft ring to the deckhead, forward, and through the
        // roof — clear of both broadside beams' line at y = 5.
        for (int y = 3; y <= BASTION_ROOF - 1; y++) {
            ship.set(new BlockCell(0, y, -rz), PowerTypes.CONDUIT_BLOCK);
        }
        for (int z = -rz; z <= 0; z++) {
            ship.set(new BlockCell(0, BASTION_ROOF - 1, z), PowerTypes.CONDUIT_BLOCK);
        }
        ship.set(new BlockCell(0, BASTION_ROOF, 0), PowerTypes.CONDUIT_BLOCK);
        ship.set(BASTION_DORSAL_EMITTER, ShieldEmitterTypes.EMITTER_BLOCK);
        dressBastion(ship);
        return ship;
    }

    /**
     * The Bastion's machinery: roof housings off both beams' lines and away from the dorsal emitter,
     * armour at its corners, and a lit run round its roofline. Its broadsides stay bare, because the
     * stress test's beams are laid on them and its emitters stand proud of them.
     */
    private static void dressBastion(Blueprint ship) {
        int hx = BASTION_HALF_X;
        int hz = BASTION_HALF_Z;
        IndustrialDressing dress = new IndustrialDressing(ship,
                cell -> Math.abs(cell.x()) > hx || (cell.y() <= BASTION_ROOF && Math.abs(cell.z()) > hz)
                        || Math.abs(cell.x()) <= 1 && Math.abs(cell.z()) <= 1);
        dress.reskin(new BlockCell(-hx + 1, BASTION_ROOF, -hz + 1), new BlockCell(hx - 1, BASTION_ROOF, hz - 1));
        dress.housing(new BlockCell(-hx + 1, BASTION_ROOF + 1, -hz + 1), new BlockCell(-2, BASTION_ROOF + 2, -3));
        dress.housing(new BlockCell(3, BASTION_ROOF + 1, 2), new BlockCell(hx - 1, BASTION_ROOF + 1, hz - 1));
        dress.mast(new BlockCell(hx - 1, BASTION_ROOF + 1, -hz + 1), 5);
        dress.run(new BlockCell(-hx, BASTION_ROOF + 1, hz), new BlockCell(hx, BASTION_ROOF + 1, hz));
        dress.run(new BlockCell(-hx, BASTION_ROOF + 1, -hz), new BlockCell(-hx, BASTION_ROOF + 1, 0));
    }

    /**
     * A gunboat that faces {@code +X}: a beam turret on its bow, two warp cores, and a Tactical and
     * an Engineering console in a plated cabin. {@link Blueprint#mirroredX()} turns it to face
     * {@code -X}.
     *
     * <p>The turret stands where {@link FleetGeometry#raiderLayout} says its line meets the aim
     * point, so its fixed axis runs through the middle of the broadside it is laid on. A beam is a
     * ray along that axis; a torpedo would steer, and a spinal shot (4000) would take a whole face at
     * once. A beam's 250 is a quarter of an emitter, and its own heat limits it to about one shot
     * every two seconds once hot, which is the controlled rate the stress test wants.
     *
     * @param layout where the turret stands, plate-relative
     * @return the blueprint, relative to the plate centre
     */
    public static Blueprint gunboat(RaiderLayout layout) {
        int ly = layout.launcherY();
        int lz = layout.launcherZ();
        int top = Math.max(ly + 1, 5);
        int back = -9;
        Blueprint ship = new Blueprint();
        for (int x : new int[] {back, 0}) {
            for (int z : new int[] {lz - 3, lz + 3}) {
                ship.set(new BlockCell(x, 0, z), STONE);
            }
        }
        ship.fill(new BlockCell(back, 1, lz - 3), new BlockCell(0, top, lz + 3), PLATING);
        for (int x = back + 1; x <= -1; x++) {
            for (int y = 2; y <= top - 1; y++) {
                for (int z = lz - 2; z <= lz + 2; z++) {
                    ship.clear(new BlockCell(x, y, z));
                }
            }
        }
        // A tapered nose below and above the turret, and a light band down each flank.
        ship.fill(new BlockCell(1, 1, lz - 1), new BlockCell(1, ly - 1, lz + 1), PLATING);
        for (int x = back + 1; x <= -1; x++) {
            ship.set(new BlockCell(x, top - 1, lz - 3), LIGHT_STRIP);
            ship.set(new BlockCell(x, top - 1, lz + 3), LIGHT_STRIP);
        }
        ship.set(new BlockCell(-6, 2, lz), PowerTypes.REACTOR_CORE_BLOCK);
        ship.set(new BlockCell(-6, 2, lz + 1), PowerTypes.REACTOR_CORE_BLOCK);
        for (int x = -5; x <= -1; x++) {
            ship.set(new BlockCell(x, 2, lz), PowerTypes.CONDUIT_BLOCK);
        }
        for (int y = 3; y <= ly; y++) {
            ship.set(new BlockCell(-1, y, lz), PowerTypes.CONDUIT_BLOCK);
        }
        ship.set(new BlockCell(0, ly, lz), PowerTypes.CONDUIT_BLOCK);
        ship.set(new BlockCell(1, ly, lz), WeaponTypes.BEAM_MOUNT_BLOCK, BlockFacing.EAST);
        ship.set(new BlockCell(-3, 2, lz - 2), TACTICAL_CONSOLE, BlockFacing.EAST);
        ship.set(new BlockCell(-7, 2, lz - 2), ENGINEERING_CONSOLE, BlockFacing.WEST);
        IndustrialDressing dress = new IndustrialDressing(ship, cell -> onMountLine(cell, ly, lz));
        armouredProw(dress, ly, lz, top);
        dress.reskin(new BlockCell(back, top, lz - 3), new BlockCell(-1, top, lz + 3));
        // Starboard: a full-height armour skirt with two ports sunk in it. Port: machinery and a
        // lit conduit run. Uneven on purpose.
        dress.box(new BlockCell(-8, 1, lz - 4), new BlockCell(-1, top - 1, lz - 4), IndustrialDressing.ARMOUR);
        dress.port(new BlockCell(-3, top - 1, lz - 5), BlockFacing.NORTH);
        dress.port(new BlockCell(-6, top - 1, lz - 5), BlockFacing.NORTH);
        dress.housing(new BlockCell(-8, 2, lz + 4), new BlockCell(-5, top, lz + 5));
        dress.run(new BlockCell(-4, top - 1, lz + 4), new BlockCell(-1, top - 1, lz + 4));
        dress.housing(new BlockCell(-6, top + 1, lz - 2), new BlockCell(-3, top + 2, lz));
        dress.mast(new BlockCell(-8, top + 1, lz + 2), 3);
        stern(dress, back, ly, lz, top);
        return ship;
    }

    /** Whether a cell lies on a bow mount's line of fire, ahead of it: the one place never to build. */
    static boolean onMountLine(BlockCell cell, int mountY, int lz) {
        return cell.y() == mountY && cell.z() == lz && cell.x() >= 2;
    }

    /** An armoured prow the bow mount sits sunk into, with a weapon port beside it. */
    private static void armouredProw(IndustrialDressing dress, int mountY, int lz, int top) {
        dress.box(new BlockCell(1, mountY + 1, lz - 1), new BlockCell(2, top, lz + 1), IndustrialDressing.ARMOUR);
        dress.box(new BlockCell(2, 1, lz - 1), new BlockCell(2, mountY - 1, lz + 1), IndustrialDressing.PANEL);
        dress.port(new BlockCell(1, mountY, lz - 1), BlockFacing.EAST);
        dress.port(new BlockCell(1, mountY, lz - 2), BlockFacing.EAST);
    }

    /** A lit exhaust grid across the stern, open where the centre line runs out through it. */
    private static void stern(IndustrialDressing dress, int back, int mountY, int lz, int top) {
        for (int y = 1; y <= top - 1; y++) {
            for (int z = lz - 2; z <= lz + 2; z++) {
                boolean glow = y == 2 && Math.abs(z - lz) == 1;
                dress.put(new BlockCell(back - 1, y, z), glow ? IndustrialDressing.GLOW
                        : Math.abs(z - lz) == 2 ? IndustrialDressing.PANEL : IndustrialDressing.VENT);
            }
        }
    }

    /**
     * The fleet scenario's corvette, facing {@code +X} ({@link Blueprint#turned} faces it anywhere
     * else): a beam turret on its bow, two warp cores, one shield emitter on its bow face, and a
     * Tactical and an Engineering console in a plated cabin.
     *
     * <p>A corvette is a light hull, so it is built from light-class components wherever a light
     * class exists (Issue #271, ADR-0070): {@link #CORVETTE_CORE}, {@link #CORVETTE_TURRET} and
     * {@link #CORVETTE_EMITTER}. Its cores are therefore coolable at their whole declared output and
     * need no #241 cap. It has no thruster or engine to class.
     *
     * <p>Its power runs straight down its centre line at the turret's height: cores, conduit,
     * turret. So whatever it is laid on can cut it. A beam fired back down its own line hits the
     * turret and then the trunk, and a beam across its middle, from a ship that has turned to bring
     * her guns to bear, cuts the trunk. Either leaves the turret with no power, which is how a
     * corvette stops fighting. Nobody decides that but the damage and power systems.
     *
     * @param layout where the turret stands, plate-relative
     * @return the blueprint, relative to the plate centre
     */
    public static Blueprint corvette(RaiderLayout layout) {
        return corvette(layout, false);
    }

    /**
     * The fleet scenario's torpedo boat: the {@link #corvette} hull with a torpedo tube beside its
     * turret, the tube's magazine under it and a search array over the trunk to find what the tube
     * is launched at.
     *
     * <p>The hull's light cores, turret and emitter are the corvette's. The tube and its magazine
     * stay standard, because a light launcher is a missile rack and this boat launches torpedoes,
     * and a magazine feeds only a launcher of its own class; the search array stays standard so it
     * still finds the Endeavour from its 150 m standoff.
     *
     * <p>The tube asks 400 W and the array 64 W, and a single seven-conduit trunk is rated 224 W
     * (32 W a conduit, no breaker): flat out, the unprotected overload rule burned out its feed
     * within seconds of the corvette being built, and the tube read isolated before it ever
     * launched. So the torpedo boat runs a bus of three conduits side by side down its cabin,
     * rated 544 W. It is still cut the same way: a beam down its line or across its middle
     * reaches the bus.
     *
     * @param layout where the turret stands, plate-relative
     * @return the torpedo boat's blocks
     */
    public static Blueprint torpedoBoat(RaiderLayout layout) {
        return corvette(layout, true);
    }

    /** A corvette's two warp cores: the light class, coolable flat out (Issue #271). */
    public static final BlockTypeId CORVETTE_CORE =
            GradedBlocks.variant(PowerTypes.REACTOR_CORE_BLOCK, ComponentGrade.LIGHT);

    /** A corvette's beam turret: the light class. */
    public static final BlockTypeId CORVETTE_TURRET =
            GradedBlocks.variant(WeaponTypes.BEAM_MOUNT_BLOCK, ComponentGrade.LIGHT);

    /** A corvette's shield emitter: the light class. */
    public static final BlockTypeId CORVETTE_EMITTER =
            GradedBlocks.variant(ShieldEmitterTypes.EMITTER_BLOCK, ComponentGrade.LIGHT);

    private static Blueprint corvette(RaiderLayout layout, boolean tube) {
        int ly = Math.max(2, layout.launcherY());
        int lz = layout.launcherZ();
        int top = ly + 2;
        int back = -9;
        Blueprint ship = new Blueprint();
        for (int x : new int[] {back, 0}) {
            for (int z : new int[] {lz - 3, lz + 3}) {
                ship.set(new BlockCell(x, 0, z), STONE);
            }
        }
        ship.fill(new BlockCell(back, 1, lz - 3), new BlockCell(0, top, lz + 3), PLATING);
        for (int x = back + 1; x <= -1; x++) {
            for (int y = 2; y <= top - 1; y++) {
                for (int z = lz - 2; z <= lz + 2; z++) {
                    ship.clear(new BlockCell(x, y, z));
                }
            }
        }
        ship.fill(new BlockCell(1, 1, lz - 1), new BlockCell(1, ly - 1, lz + 1), PLATING);
        for (int x = back + 1; x <= -1; x++) {
            ship.set(new BlockCell(x, top - 1, lz - 3), LIGHT_STRIP);
            ship.set(new BlockCell(x, top - 1, lz + 3), LIGHT_STRIP);
        }
        // The trunk, on the centre line at the turret's height.
        ship.set(new BlockCell(-7, ly, lz), CORVETTE_CORE);
        ship.set(new BlockCell(-6, ly, lz), CORVETTE_CORE);
        for (int x = -5; x <= 0; x++) {
            ship.set(new BlockCell(x, ly, lz), PowerTypes.CONDUIT_BLOCK);
        }
        ship.set(new BlockCell(1, ly, lz), CORVETTE_TURRET, BlockFacing.EAST);
        ship.set(new BlockCell(0, ly, lz + 1), CORVETTE_EMITTER);
        if (tube) {
            // The tube beside the turret, laid the same way, its magazine under it and a search
            // array over the trunk; the trunk doubled either side into a three-conduit bus.
            for (int x = -5; x <= -1; x++) {
                ship.set(new BlockCell(x, ly, lz - 1), PowerTypes.CONDUIT_BLOCK);
                ship.set(new BlockCell(x, ly, lz + 1), PowerTypes.CONDUIT_BLOCK);
            }
            ship.set(new BlockCell(0, ly, lz - 1), PowerTypes.CONDUIT_BLOCK);
            ship.set(new BlockCell(1, ly, lz - 1), LauncherTypes.LAUNCHER_MOUNT_BLOCK, BlockFacing.EAST);
            ship.set(new BlockCell(1, ly - 1, lz - 1), LauncherTypes.MAGAZINE_BLOCK);
            ship.set(new BlockCell(0, ly + 1, lz), SensorTypes.SEARCH_ARRAY_BLOCK, BlockFacing.EAST);
        }
        ship.set(new BlockCell(-3, 2, lz - 2), TACTICAL_CONSOLE, BlockFacing.EAST);
        ship.set(new BlockCell(-7, 2, lz + 2), ENGINEERING_CONSOLE, BlockFacing.WEST);
        // Dressing stays off the mount's line (and a torpedo boat's tube and array lines), off the
        // trunk's height outside both side walls, and off the centre line astern, so a beam down the
        // line, across the cabin or up the stern still reaches the trunk through what it did before:
        // cutting it is how a corvette stops.
        IndustrialDressing dress = new IndustrialDressing(ship, cell -> onMountLine(cell, ly, lz)
                || tube && cell.y() == ly && cell.z() == lz - 1 && cell.x() >= 2
                || tube && cell.y() == ly + 1 && cell.z() == lz && cell.x() >= 1
                || cell.y() == ly && Math.abs(cell.z() - lz) >= 4
                || cell.y() == ly && cell.z() == lz && cell.x() < back);
        armouredProw(dress, ly, lz, top);
        dress.reskin(new BlockCell(back, top, lz - 3), new BlockCell(-1, top, lz + 3));
        // Starboard: a heavy skirt below the trunk and a machinery block above it, with ports.
        dress.box(new BlockCell(-8, 1, lz - 4), new BlockCell(-1, ly - 1, lz - 4), IndustrialDressing.ARMOUR);
        dress.housing(new BlockCell(-8, ly + 1, lz - 5), new BlockCell(-5, top, lz - 4));
        dress.port(new BlockCell(-3, ly + 1, lz - 4), BlockFacing.NORTH);
        dress.port(new BlockCell(-2, ly + 1, lz - 4), BlockFacing.NORTH);
        // Port: an exposed conduit run and a green-lit band along the roofline.
        dress.run(new BlockCell(-8, ly + 1, lz + 4), new BlockCell(-1, ly + 1, lz + 4));
        dress.box(new BlockCell(-7, top, lz + 4), new BlockCell(-2, top, lz + 4), IndustrialDressing.WINDOW);
        // The roof: an off-centre machinery block, a panelled riser and a mast.
        dress.housing(new BlockCell(-7, top + 1, lz - 2), new BlockCell(-4, top + 2, lz));
        dress.box(new BlockCell(-8, top + 1, lz + 1), new BlockCell(-8, top + 1, lz + 2), IndustrialDressing.PANEL);
        dress.mast(new BlockCell(-1, top + 1, lz + 2), 4);
        stern(dress, back, ly, lz, top);
        return ship;
    }

    private ScenarioHulls() {
    }
}
