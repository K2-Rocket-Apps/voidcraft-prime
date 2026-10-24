package dev.voidcraft.bootstrap.scenario.cosco;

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
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.transit.TurboliftTypes;
import dev.voidcraft.domain.viewscreen.HullCameraTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

/**
 * Every block the USS Cosco generator places, in one place, with the mass Valkyrien Skies gives it.
 *
 * <p><b>The capital palette.</b> Her outer skin, armour and lettering are ADR-0070's four capital hull
 * blocks: {@code voidcraft:capital_hull_plate} (light Starfleet grey), {@code voidcraft:capital_armor}
 * (gunmetal), and the two flat paints {@code voidcraft:hull_marking} (near-black) and {@code
 * voidcraft:hull_marking_light} (off-white). None of them authors a component.
 *
 * <p><b>Mass.</b> A Voidcraft block is weighed at 1,000 kg. A vanilla block is weighed at the mass
 * Valkyrien Skies 2.4.11's own {@code data/valkyrienskies/vs_mass} datapack gives it (by block, or by
 * the tag it falls under), so {@link CoscoHull#centreOfMass()} weighs the hull the way the engine
 * will.
 */
public final class CoscoBlocks {

    /** What a block is for, so tests can reason about the hull without naming ids. */
    public enum Role {
        /** Outer skin, armour, liner, bulkheads: the pressure hull. */
        HULL,
        /** Deck floors, walls, lights: interior structure. */
        STRUCTURE,
        /** Lettering and aztec panels in the skin. */
        MARKING,
        /** Windows in the skin. */
        WINDOW,
        /** A door: passable when open, sealing when shut. */
        DOOR,
        /** A stair: a step a player walks up. */
        STAIR,
        /** A slab: a half step. */
        SLAB,
        /** A thin covering a player walks over: carpet, moss. */
        COVERING,
        /** A plant a player walks through. */
        PLANT,
        /** Furniture and fittings: solid. */
        FURNISHING,
        /** Light sources and glowing hull features. */
        GLOW,
        /** A ship system: a component block, a console, a pad, a conduit. */
        SYSTEM
    }

    /** One block of the palette. */
    public enum Block {
        HULL_PLATE(voidcraft("capital_hull_plate"), Role.HULL),
        ARMOUR(voidcraft("capital_armor"), Role.HULL),
        MARKING(voidcraft("hull_marking"), Role.MARKING),
        MARKING_LIGHT(voidcraft("hull_marking_light"), Role.MARKING),
        SPALL_LINER(voidcraft("spall_liner"), Role.HULL),
        STRUCTURAL_RIB(voidcraft("structural_rib"), Role.HULL),
        BULKHEAD(AtmosphereTypes.BULKHEAD_PLATING, Role.HULL),
        VIEWPORT(AtmosphereTypes.VIEWPORT_PANEL, Role.WINDOW),
        PRESSURE_DOOR(AtmosphereTypes.PRESSURE_DOOR, Role.DOOR),
        BLAST_DOOR(AtmosphereTypes.BLAST_DOOR, Role.DOOR),
        VENT(AtmosphereTypes.ATMOSPHERE_VENT, Role.STRUCTURE),
        AIRLOCK_CONTROLLER(AtmosphereTypes.AIRLOCK_CONTROLLER_BLOCK, Role.SYSTEM),
        CONDUIT(PowerTypes.CONDUIT_BLOCK, Role.SYSTEM),
        /** A cross-tie between her A and B buses (Issue #279): placed closed, opened by her engineers. */
        BREAKER(PowerTypes.BREAKER_BLOCK, Role.SYSTEM),
        REACTOR_CORE(capital(PowerTypes.REACTOR_CORE_BLOCK), Role.SYSTEM),
        LIFE_SUPPORT(capital(AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK), Role.SYSTEM),
        GRAVITY_GENERATOR(capital(GravityGeneratorTypes.GENERATOR_BLOCK), Role.SYSTEM),
        SHIELD_EMITTER(capital(ShieldEmitterTypes.EMITTER_BLOCK), Role.SYSTEM),
        BEAM_MOUNT(capital(WeaponTypes.BEAM_MOUNT_BLOCK), Role.SYSTEM),
        PHASER_ARRAY(capital(WeaponTypes.PHASER_ARRAY_BLOCK), Role.SYSTEM),
        SPINAL_MOUNT(capital(WeaponTypes.SPINAL_MOUNT_BLOCK), Role.SYSTEM),
        /**
         * The standard tractor emitter, for now: the capital class is Issue #289's, and when
         * {@code tractor_emitter_capital} lands this is the one line to change.
         */
        TRACTOR_EMITTER(TractorTypes.EMITTER_BLOCK, Role.SYSTEM),
        POINT_DEFENSE(PointDefenseTypes.MOUNT_BLOCK, Role.SYSTEM),
        POINT_DEFENSE_CAPITAL(capital(PointDefenseTypes.MOUNT_BLOCK), Role.SYSTEM),
        LAUNCHER(capital(LauncherTypes.LAUNCHER_MOUNT_BLOCK), Role.SYSTEM),
        MAGAZINE(capital(LauncherTypes.MAGAZINE_BLOCK), Role.SYSTEM),
        SEARCH_ARRAY(capital(SensorTypes.SEARCH_ARRAY_BLOCK), Role.SYSTEM),
        SURVEY_ARRAY(capital(SensorTypes.SURVEY_ARRAY_BLOCK), Role.SYSTEM),
        MAIN_ENGINE(capital(ThrusterTypes.MAIN_ENGINE_BLOCK), Role.SYSTEM),
        LIFT_ENGINE(capital(ThrusterTypes.LIFT_ENGINE_BLOCK), Role.SYSTEM),
        THRUSTER(capital(ThrusterTypes.MANEUVERING_THRUSTER_BLOCK), Role.SYSTEM),
        HULL_CAMERA(HullCameraTypes.HULL_CAMERA_BLOCK, Role.SYSTEM),
        VIEWSCREEN(voidcraft("viewscreen"), Role.SYSTEM),
        HELM_CONSOLE(voidcraft("helm_console"), Role.SYSTEM),
        TACTICAL_CONSOLE(voidcraft("tactical_console"), Role.SYSTEM),
        CAPTAIN_CONSOLE(voidcraft("captain_console"), Role.SYSTEM),
        SCIENCE_CONSOLE(voidcraft("science_console"), Role.SYSTEM),
        DAMAGE_CONTROL_CONSOLE(voidcraft("damage_control_console"), Role.SYSTEM),
        ENGINEERING_CONSOLE(voidcraft("engineering_console"), Role.SYSTEM),
        VIEWSCREEN_CONSOLE(voidcraft("viewscreen_console"), Role.SYSTEM),
        TURBOLIFT(TurboliftTypes.TURBOLIFT_BLOCK, Role.SYSTEM),
        /**
         * The ship computer's core (ADR-0136 D2): built in the standard class only, so a capital hull carries the
         * standard rack. Hers stand in the saucer's Computer Core room, one on each bus.
         */
        COMPUTER_CORE(ComputerCoreTypes.CORE_BLOCK, Role.SYSTEM),
        /** The Computer Station (ADR-0136 D3): one on each bridge, opposite Damage Control. */
        COMPUTER_STATION(voidcraft("computer_station"), Role.SYSTEM),
        WALL_PANEL(voidcraft("wall_panel"), Role.STRUCTURE),
        CATWALK(voidcraft("catwalk"), Role.STRUCTURE),
        GRATE(voidcraft("grate"), Role.STRUCTURE),
        LIGHT_STRIP(voidcraft("light_strip"), Role.GLOW),
        SEA_LANTERN(vanilla("sea_lantern"), Role.GLOW, 2_500),
        SHROOMLIGHT(vanilla("shroomlight"), Role.GLOW, 800),
        RED_GLASS(vanilla("red_stained_glass"), Role.GLOW, 2_000),
        BLUE_GLASS(vanilla("blue_stained_glass"), Role.GLOW, 2_000),
        LIGHT_BLUE_GLASS(vanilla("light_blue_stained_glass"), Role.GLOW, 2_000),
        GLASS(vanilla("glass"), Role.WINDOW, 2_000),
        TINTED_GLASS(vanilla("tinted_glass"), Role.WINDOW, 2_200),
        WHITE_CONCRETE(vanilla("white_concrete"), Role.FURNISHING, 2_400),
        LIGHT_GRAY_CONCRETE(vanilla("light_gray_concrete"), Role.FURNISHING, 2_400),
        GRAY_CONCRETE(vanilla("gray_concrete"), Role.FURNISHING, 2_400),
        BLACK_CONCRETE(vanilla("black_concrete"), Role.FURNISHING, 2_400),
        YELLOW_CONCRETE(vanilla("yellow_concrete"), Role.FURNISHING, 2_400),
        RED_CONCRETE(vanilla("red_concrete"), Role.FURNISHING, 2_400),
        BLUE_CONCRETE(vanilla("blue_concrete"), Role.FURNISHING, 2_400),
        CYAN_CONCRETE(vanilla("cyan_concrete"), Role.FURNISHING, 2_400),
        LIGHT_BLUE_CONCRETE(vanilla("light_blue_concrete"), Role.FURNISHING, 2_400),
        QUARTZ_BLOCK(vanilla("quartz_block"), Role.FURNISHING, 2_400),
        QUARTZ_PILLAR(vanilla("quartz_pillar"), Role.FURNISHING, 2_400),
        SMOOTH_QUARTZ(vanilla("smooth_quartz"), Role.FURNISHING, 2_400),
        QUARTZ_SLAB(vanilla("smooth_quartz_slab"), Role.SLAB, 1_200),
        QUARTZ_STAIRS(vanilla("smooth_quartz_stairs"), Role.STAIR, 1_800),
        STONE_SLAB(vanilla("smooth_stone_slab"), Role.SLAB, 1_250),
        POLISHED_ANDESITE(vanilla("polished_andesite"), Role.FURNISHING, 2_500),
        SPRUCE_STAIRS(vanilla("spruce_stairs"), Role.STAIR, 375),
        SPRUCE_SLAB(vanilla("spruce_slab"), Role.SLAB, 250),
        DARK_OAK_STAIRS(vanilla("dark_oak_stairs"), Role.STAIR, 375),
        DARK_OAK_SLAB(vanilla("dark_oak_slab"), Role.SLAB, 250),
        BIRCH_STAIRS(vanilla("birch_stairs"), Role.STAIR, 375),
        SPRUCE_PLANKS(vanilla("spruce_planks"), Role.FURNISHING, 500),
        BOOKSHELF(vanilla("bookshelf"), Role.FURNISHING, 800),
        WHITE_WOOL(vanilla("white_wool"), Role.FURNISHING, 500),
        LIGHT_BLUE_WOOL(vanilla("light_blue_wool"), Role.FURNISHING, 500),
        BLUE_WOOL(vanilla("blue_wool"), Role.FURNISHING, 500),
        RED_WOOL(vanilla("red_wool"), Role.FURNISHING, 500),
        GRAY_WOOL(vanilla("gray_wool"), Role.FURNISHING, 500),
        WHITE_CARPET(vanilla("white_carpet"), Role.COVERING, 20),
        BLUE_CARPET(vanilla("blue_carpet"), Role.COVERING, 20),
        RED_CARPET(vanilla("red_carpet"), Role.COVERING, 20),
        GRAY_CARPET(vanilla("gray_carpet"), Role.COVERING, 20),
        CYAN_CARPET(vanilla("cyan_carpet"), Role.COVERING, 20),
        LIGHT_BLUE_CARPET(vanilla("light_blue_carpet"), Role.COVERING, 20),
        MOSS_CARPET(vanilla("moss_carpet"), Role.COVERING, 15),
        POTTED_FERN(vanilla("potted_fern"), Role.FURNISHING, 50),
        POTTED_AZALEA(vanilla("potted_azalea_bush"), Role.FURNISHING, 50),
        /** An empty pot: a lab bench's beaker. */
        FLOWER_POT(vanilla("flower_pot"), Role.FURNISHING, 50),
        GRASS_BLOCK(vanilla("grass_block"), Role.FURNISHING, 1_250),
        MOSS_BLOCK(vanilla("moss_block"), Role.FURNISHING, 250),
        FLOWERING_AZALEA(vanilla("flowering_azalea"), Role.FURNISHING, 120),
        AZALEA(vanilla("azalea"), Role.FURNISHING, 120),
        POPPY(vanilla("poppy"), Role.PLANT, 10),
        DANDELION(vanilla("dandelion"), Role.PLANT, 10),
        BLUE_ORCHID(vanilla("blue_orchid"), Role.PLANT, 10),
        OXEYE_DAISY(vanilla("oxeye_daisy"), Role.PLANT, 10),
        /**
         * Her storage: a container with no ticker and no block-entity renderer. A chest has both (its lid
         * animation ticks every client tick, and every chest in range is drawn every frame), and her 4,530
         * of them were measured live as up to a third of the client's render thread (Issue #279,
         * {@code CoscoBlockEntityBudgetTest}).
         */
        BARREL(vanilla("barrel"), Role.FURNISHING, 400),
        CRAFTING_TABLE(vanilla("crafting_table"), Role.FURNISHING, 800),
        SMITHING_TABLE(vanilla("smithing_table"), Role.FURNISHING, 1_800),
        CARTOGRAPHY_TABLE(vanilla("cartography_table"), Role.FURNISHING, 800),
        GRINDSTONE(vanilla("grindstone"), Role.FURNISHING, 1_500),
        /**
         * A lectern has a block-entity renderer, so she keeps only the bridges' ready-room lecterns
         * ({@code BridgeDeck}); {@code CoscoBlockEntityBudgetTest} caps them.
         */
        LECTERN(vanilla("lectern"), Role.FURNISHING, 150),
        IRON_BLOCK(vanilla("iron_block"), Role.FURNISHING, 7_850),
        /** A lounge's music: a note block, which unlike a jukebox has no block entity. */
        NOTE_BLOCK(vanilla("note_block"), Role.FURNISHING, 1_000);

        /** Every block by code; an enum's statics initialise after its constants, so this is safe. */
        private static final Block[] BY_CODE = values();

        private final BlockTypeId id;
        private final Role role;
        private final double massKg;

        Block(BlockTypeId id, Role role) {
            this(id, role, VOIDCRAFT_MASS_KG);
        }

        Block(BlockTypeId id, Role role, double vanillaMassKg) {
            this.id = id;
            this.role = role;
            this.massKg = "voidcraft".equals(id.namespace()) ? VOIDCRAFT_MASS_KG : vanillaMassKg;
        }

        /** @return the block's id */
        public BlockTypeId id() {
            return id;
        }

        /** @return what it is for */
        public Role role() {
            return role;
        }

        /** @return what Valkyrien Skies weighs it at, in kilograms */
        public double massKg() {
            return massKg;
        }

        /** @return the one-byte code a section buffer stores it as: its ordinal plus one */
        public byte code() {
            return (byte) (ordinal() + 1);
        }

        /**
         * The block a section buffer code names.
         *
         * @param code a code from {@link #code()}
         * @return the block
         */
        public static Block ofCode(byte code) {
            return BY_CODE[code - 1];
        }
    }

    /** A Voidcraft block's mass: the figure the owner's brief and ADR-0064's weight both use. */
    public static final double VOIDCRAFT_MASS_KG = 1_000.0;

    private CoscoBlocks() {
    }

    private static BlockTypeId voidcraft(String path) {
        return new BlockTypeId("voidcraft", path);
    }

    private static BlockTypeId capital(BlockTypeId standard) {
        return GradedBlocks.variant(standard, ComponentGrade.CAPITAL);
    }

    private static BlockTypeId vanilla(String path) {
        return new BlockTypeId("minecraft", path);
    }

    /**
     * The component type the production discovery rules author from each palette block that authors
     * one. A scenario promises its fitting from this ({@code CoscoHull#componentCounts}), and
     * {@code CoscoComponentTypesTest} holds every entry, and every absence, to the production rules.
     *
     * <p>A holder of its own: {@link Block}'s constants call this class's statics while they are made,
     * so a map keyed by {@link Block} in this class's own initialiser would be built before them.
     */
    private static final class Components {
        static final Map<Block, ComponentTypeId> MAP = new EnumMap<>(Block.class);

        static {
            MAP.put(Block.PRESSURE_DOOR, AtmosphereTypes.DOOR);
            MAP.put(Block.BLAST_DOOR, AtmosphereTypes.DOOR);
            MAP.put(Block.AIRLOCK_CONTROLLER, AtmosphereTypes.AIRLOCK_CONTROLLER);
            MAP.put(Block.LIFE_SUPPORT, AtmosphereTypes.LIFE_SUPPORT);
            MAP.put(Block.CONDUIT, PowerTypes.CONDUIT);
            MAP.put(Block.BREAKER, PowerTypes.BREAKER);
            MAP.put(Block.REACTOR_CORE, PowerTypes.GENERATOR);
            MAP.put(Block.GRAVITY_GENERATOR, GravityGeneratorTypes.GENERATOR);
            MAP.put(Block.SHIELD_EMITTER, ShieldEmitterTypes.EMITTER);
            MAP.put(Block.BEAM_MOUNT, WeaponTypes.BEAM_MOUNT);
            MAP.put(Block.PHASER_ARRAY, WeaponTypes.PHASER_ARRAY);
            MAP.put(Block.SPINAL_MOUNT, WeaponTypes.SPINAL_MOUNT);
            MAP.put(Block.TRACTOR_EMITTER, TractorTypes.EMITTER);
            MAP.put(Block.POINT_DEFENSE, PointDefenseTypes.MOUNT);
            MAP.put(Block.POINT_DEFENSE_CAPITAL, PointDefenseTypes.MOUNT);
            MAP.put(Block.LAUNCHER, LauncherTypes.LAUNCHER_MOUNT);
            MAP.put(Block.MAGAZINE, LauncherTypes.MAGAZINE);
            MAP.put(Block.SEARCH_ARRAY, SensorTypes.SEARCH_ARRAY);
            MAP.put(Block.SURVEY_ARRAY, SensorTypes.SURVEY_ARRAY);
            MAP.put(Block.MAIN_ENGINE, ThrusterTypes.MAIN_ENGINE);
            MAP.put(Block.LIFT_ENGINE, ThrusterTypes.LIFT_ENGINE);
            MAP.put(Block.THRUSTER, ThrusterTypes.MANEUVERING_THRUSTER);
            MAP.put(Block.HULL_CAMERA, HullCameraTypes.HULL_CAMERA);
            MAP.put(Block.TURBOLIFT, TurboliftTypes.TURBOLIFT);
            MAP.put(Block.COMPUTER_CORE, ComputerCoreTypes.CORE);
        }
    }

    /**
     * The component discovery authors from a palette block.
     *
     * @param block the block
     * @return its component type, or empty for a block that authors none
     */
    public static Optional<ComponentTypeId> componentOf(Block block) {
        return Optional.ofNullable(Components.MAP.get(block));
    }

    /**
     * The palette block with an id, if the generator uses it.
     *
     * @param id a block id
     * @return the block, or null when the generator never places it
     */
    public static Block of(BlockTypeId id) {
        for (Block block : Block.values()) {
            if (block.id().equals(id)) {
                return block;
            }
        }
        return null;
    }
}
