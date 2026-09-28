package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.block.BlockTypeId;

/**
 * Every block the USS Cosco generator places, in one place, with the mass Valkyrien Skies gives it.
 *
 * <p><b>The capital palette.</b> Her outer skin, armour and lettering want four blocks another lane
 * is adding — {@code voidcraft:capital_hull_plate} (light Starfleet grey), {@code
 * voidcraft:capital_armor} (gunmetal), {@code voidcraft:hull_marking} (near-black) and {@code
 * voidcraft:hull_marking_light}. Until they are registered, a hull that named them would place
 * blocks the game does not know, so {@link #CAPITAL_BLOCKS_REGISTERED} is the one switch: while it is
 * false each falls back to a block that exists today ({@code hull_plate}, {@code belt_armor}, and
 * vanilla black and white concrete for lettering). Flip it when that lane merges; nothing else
 * changes.
 *
 * <p><b>Mass.</b> A Voidcraft block is weighed at 1,000 kg. A vanilla block is weighed at the mass
 * Valkyrien Skies 2.4.11's own {@code data/valkyrienskies/vs_mass} datapack gives it (by block, or by
 * the tag it falls under), so {@link CoscoHull#centreOfMass()} weighs the hull the way the engine
 * will.
 */
public final class CoscoBlocks {

    /**
     * Whether the capital palette's four blocks are registered. False until the lane adding them
     * merges; every capital id below falls back while it is.
     */
    public static final boolean CAPITAL_BLOCKS_REGISTERED = false;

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
        /** A system block the airlocks need now (conduit, controller); every other system is M5b's. */
        SYSTEM
    }

    /** One block of the palette. */
    public enum Block {
        HULL_PLATE(capital("capital_hull_plate", "hull_plate"), Role.HULL),
        ARMOUR(capital("capital_armor", "belt_armor"), Role.HULL),
        MARKING(capitalOr("hull_marking", "minecraft", "black_concrete"), Role.MARKING),
        MARKING_LIGHT(capitalOr("hull_marking_light", "minecraft", "white_concrete"), Role.MARKING),
        SPALL_LINER(voidcraft("spall_liner"), Role.HULL),
        STRUCTURAL_RIB(voidcraft("structural_rib"), Role.HULL),
        BULKHEAD(AtmosphereTypes.BULKHEAD_PLATING, Role.HULL),
        VIEWPORT(AtmosphereTypes.VIEWPORT_PANEL, Role.WINDOW),
        PRESSURE_DOOR(AtmosphereTypes.PRESSURE_DOOR, Role.DOOR),
        BLAST_DOOR(AtmosphereTypes.BLAST_DOOR, Role.DOOR),
        VENT(AtmosphereTypes.ATMOSPHERE_VENT, Role.STRUCTURE),
        AIRLOCK_CONTROLLER(AtmosphereTypes.AIRLOCK_CONTROLLER_BLOCK, Role.SYSTEM),
        CONDUIT(PowerTypes.CONDUIT_BLOCK, Role.SYSTEM),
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
        GRASS_BLOCK(vanilla("grass_block"), Role.FURNISHING, 1_250),
        MOSS_BLOCK(vanilla("moss_block"), Role.FURNISHING, 250),
        FLOWERING_AZALEA(vanilla("flowering_azalea"), Role.FURNISHING, 120),
        AZALEA(vanilla("azalea"), Role.FURNISHING, 120),
        POPPY(vanilla("poppy"), Role.PLANT, 10),
        DANDELION(vanilla("dandelion"), Role.PLANT, 10),
        BLUE_ORCHID(vanilla("blue_orchid"), Role.PLANT, 10),
        OXEYE_DAISY(vanilla("oxeye_daisy"), Role.PLANT, 10),
        CHEST(vanilla("chest"), Role.FURNISHING, 1_000),
        BARREL(vanilla("barrel"), Role.FURNISHING, 400),
        CRAFTING_TABLE(vanilla("crafting_table"), Role.FURNISHING, 800),
        SMITHING_TABLE(vanilla("smithing_table"), Role.FURNISHING, 1_800),
        CARTOGRAPHY_TABLE(vanilla("cartography_table"), Role.FURNISHING, 800),
        BREWING_STAND(vanilla("brewing_stand"), Role.FURNISHING, 800),
        GRINDSTONE(vanilla("grindstone"), Role.FURNISHING, 1_500),
        LECTERN(vanilla("lectern"), Role.FURNISHING, 150),
        IRON_BLOCK(vanilla("iron_block"), Role.FURNISHING, 7_850),
        JUKEBOX(vanilla("jukebox"), Role.FURNISHING, 800);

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
            // A capital fallback onto vanilla concrete weighs what concrete weighs.
            this.massKg = "voidcraft".equals(id.namespace()) ? VOIDCRAFT_MASS_KG
                    : "black_concrete".equals(id.path()) || "white_concrete".equals(id.path()) ? CONCRETE_MASS_KG
                    : vanillaMassKg;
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

    /** Valkyrien Skies' mass for any concrete colour. */
    static final double CONCRETE_MASS_KG = 2_400.0;

    private CoscoBlocks() {
    }

    private static BlockTypeId voidcraft(String path) {
        return new BlockTypeId("voidcraft", path);
    }

    private static BlockTypeId vanilla(String path) {
        return new BlockTypeId("minecraft", path);
    }

    private static BlockTypeId capital(String capitalPath, String fallbackPath) {
        return voidcraft(CAPITAL_BLOCKS_REGISTERED ? capitalPath : fallbackPath);
    }

    private static BlockTypeId capitalOr(String capitalPath, String fallbackNamespace, String fallbackPath) {
        return CAPITAL_BLOCKS_REGISTERED ? voidcraft(capitalPath) : new BlockTypeId(fallbackNamespace, fallbackPath);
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
