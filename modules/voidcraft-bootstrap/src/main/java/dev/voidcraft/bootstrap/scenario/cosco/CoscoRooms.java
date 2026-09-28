package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.bootstrap.scenario.Blueprint;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * What the Cosco's rooms are for, and the furniture each kind is fitted with.
 *
 * <p>Furniture comes as small {@link Blueprint} templates authored in one frame — {@code +X} toward
 * the room's door, {@code y = 0} the level a player's feet are on — and stamped into a room with
 * {@link Blueprint#turned} so the template faces whichever way that room's door does. A room keeps a
 * clear path from its door: templates are placed only in the part of the room away from it.
 */
public final class CoscoRooms {

    /** What a room is for. */
    public enum Kind {
        BRIDGE("Main Bridge"),
        BATTLE_BRIDGE("Battle Bridge"),
        READY_ROOM("Captain's Ready Room"),
        CONFERENCE("Observation and Conference Room"),
        CAPTAINS_QUARTERS("Captain's Quarters"),
        OBSERVATION_LOUNGE("Observation Lounge"),
        CREW_QUARTERS("Crew Quarters"),
        OFFICER_QUARTERS("Officers' Quarters"),
        MESS_HALL("Mess Hall"),
        LOUNGE("Crew Lounge"),
        ARBORETUM("Arboretum"),
        SICKBAY("Sickbay"),
        SCIENCE_LAB("Science Lab"),
        STELLAR_CARTOGRAPHY("Stellar Cartography"),
        COMPUTER_CORE("Computer Core"),
        TRANSPORTER_ROOM("Transporter Room"),
        CARGO_HOLD("Cargo Hold"),
        MAIN_ENGINEERING("Main Engineering"),
        REACTOR_PLANT("Reactor Plant"),
        SHUTTLE_BAY("Main Shuttle Bay"),
        HANGAR("Hangar"),
        TORPEDO_ROOM("Torpedo Room"),
        SHIELD_GENERATOR("Shield Generator Room"),
        LIFE_SUPPORT("Life Support"),
        SYSTEMS("Environmental Systems"),
        DAMAGE_CONTROL("Damage Control Workshop"),
        SPARE_PARTS("Spare Parts Store"),
        ESCAPE_POD_BAY("Escape Pod Bay"),
        DEFLECTOR_CONTROL("Deflector Control"),
        IMPULSE_ENGINEERING("Impulse Engineering"),
        ENGINE_ROOM("Warp Coil Engine Room"),
        KEEL_ENGINE_ROOM("Keel Lift-Engine Room"),
        OFFICE("Department Office"),
        STORAGE("Stores"),
        BRIEFING("Briefing Room"),
        GYMNASIUM("Gymnasium");

        private final String title;

        Kind(String title) {
            this.title = title;
        }

        /** @return how the room is named on the deck table */
        public String title() {
            return title;
        }
    }

    private static final Map<Kind, List<Blueprint>> TEMPLATES = new EnumMap<>(Kind.class);

    static {
        TEMPLATES.put(Kind.CREW_QUARTERS, List.of(crewQuarters(), bunkPair()));
        TEMPLATES.put(Kind.OFFICER_QUARTERS, List.of(officerQuarters(), crewQuarters()));
        TEMPLATES.put(Kind.CAPTAINS_QUARTERS, List.of(officerQuarters(), office()));
        TEMPLATES.put(Kind.MESS_HALL, List.of(messTables(4), messTables(3), messTables(2), messTables(1)));
        TEMPLATES.put(Kind.LOUNGE, List.of(lounge(), sofaSet()));
        TEMPLATES.put(Kind.SCIENCE_LAB, List.of(labBenches(), labBench()));
        TEMPLATES.put(Kind.SICKBAY, List.of(sickbay(), biobed()));
        TEMPLATES.put(Kind.CARGO_HOLD, List.of(cargoStacks(), crateStack()));
        TEMPLATES.put(Kind.STORAGE, List.of(storeShelves(), crateStack()));
        TEMPLATES.put(Kind.SPARE_PARTS, List.of(storeShelves(), crateStack()));
        TEMPLATES.put(Kind.DAMAGE_CONTROL, List.of(workshop(), workbench()));
        TEMPLATES.put(Kind.OFFICE, List.of(office(), desk()));
        TEMPLATES.put(Kind.BRIEFING, List.of(briefingTable(), desk()));
        TEMPLATES.put(Kind.TRANSPORTER_ROOM, List.of(transporterPad()));
        TEMPLATES.put(Kind.GYMNASIUM, List.of(gym()));
        TEMPLATES.put(Kind.ESCAPE_POD_BAY, List.of(podSeats()));
        TEMPLATES.put(Kind.ENGINE_ROOM, List.of(coilBay(), workbench()));
        TEMPLATES.put(Kind.KEEL_ENGINE_ROOM, List.of(ductBank(), workbench()));
        TEMPLATES.put(Kind.DEFLECTOR_CONTROL, List.of(labBench(), desk()));
        TEMPLATES.put(Kind.SYSTEMS, List.of(ductBank()));
        TEMPLATES.put(Kind.LIFE_SUPPORT, List.of(ductBank()));
        TEMPLATES.put(Kind.SHIELD_GENERATOR, List.of(ductBank()));
        TEMPLATES.put(Kind.OBSERVATION_LOUNGE, List.of(lounge(), sofaSet()));
    }

    private CoscoRooms() {
    }

    /**
     * The templates a kind of room may be fitted with, largest first.
     *
     * @param kind the room's kind
     * @return its templates; empty for rooms laid out by hand
     */
    static List<Blueprint> templates(Kind kind) {
        return TEMPLATES.getOrDefault(kind, List.of());
    }

    /**
     * A template's footprint.
     *
     * @param template a template
     * @return {minX, maxX, minZ, maxZ, maxY} in its own frame
     */
    static int[] extent(Blueprint template) {
        int[] e = {Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, 0};
        for (BlockCell cell : template.blocks().keySet()) {
            e[0] = Math.min(e[0], cell.x());
            e[1] = Math.max(e[1], cell.x());
            e[2] = Math.min(e[2], cell.z());
            e[3] = Math.max(e[3], cell.z());
            e[4] = Math.max(e[4], cell.y());
        }
        return e;
    }

    // ------------------------------------------------------------------ templates

    private static BlockTypeId id(CoscoBlocks.Block block) {
        return block.id();
    }

    private static Blueprint put(Blueprint b, int x, int y, int z, CoscoBlocks.Block block) {
        return b.set(new BlockCell(x, y, z), id(block));
    }

    private static Blueprint put(Blueprint b, int x, int y, int z, CoscoBlocks.Block block, BlockFacing facing) {
        return facing == null ? b.set(new BlockCell(x, y, z), id(block))
                : b.set(new BlockCell(x, y, z), id(block), facing);
    }

    /** A bunk along z at x: pillow at z, blanket at z + 1, a carpet throw on the blanket. */
    private static void bunk(Blueprint b, int x, int z, CoscoBlocks.Block blanket) {
        put(b, x, 0, z, CoscoBlocks.Block.WHITE_WOOL);
        put(b, x, 0, z + 1, blanket);
        put(b, x, 1, z + 1, CoscoBlocks.Block.WHITE_CARPET);
    }

    static Blueprint crewQuarters() {
        Blueprint b = new Blueprint();
        bunk(b, -3, -2, CoscoBlocks.Block.LIGHT_BLUE_WOOL);
        bunk(b, -3, 1, CoscoBlocks.Block.BLUE_WOOL);
        put(b, -3, 0, 0, CoscoBlocks.Block.BOOKSHELF);
        put(b, -1, 0, 2, CoscoBlocks.Block.SPRUCE_SLAB);
        put(b, 0, 0, 2, CoscoBlocks.Block.SPRUCE_STAIRS, BlockFacing.EAST);
        put(b, 0, 0, -2, CoscoBlocks.Block.POTTED_FERN);
        for (int x = -2; x <= -1; x++) {
            for (int z = -1; z <= 1; z++) {
                put(b, x, 0, z, CoscoBlocks.Block.BLUE_CARPET);
            }
        }
        return b;
    }

    static Blueprint bunkPair() {
        Blueprint b = new Blueprint();
        bunk(b, -1, -1, CoscoBlocks.Block.LIGHT_BLUE_WOOL);
        bunk(b, 0, -1, CoscoBlocks.Block.BLUE_WOOL);
        return b;
    }

    static Blueprint officerQuarters() {
        Blueprint b = new Blueprint();
        for (int z = -1; z <= 0; z++) {
            put(b, -4, 0, z, CoscoBlocks.Block.WHITE_WOOL);
            put(b, -3, 0, z, CoscoBlocks.Block.RED_WOOL);
            put(b, -3, 1, z, CoscoBlocks.Block.RED_CARPET);
        }
        put(b, -4, 0, -2, CoscoBlocks.Block.BOOKSHELF);
        put(b, -4, 0, 1, CoscoBlocks.Block.BOOKSHELF);
        put(b, -4, 1, -2, CoscoBlocks.Block.POTTED_AZALEA);
        put(b, -1, 0, 2, CoscoBlocks.Block.DARK_OAK_SLAB);
        put(b, -1, 0, 1, CoscoBlocks.Block.DARK_OAK_SLAB);
        put(b, 0, 0, 2, CoscoBlocks.Block.DARK_OAK_STAIRS, BlockFacing.EAST);
        put(b, -1, 0, -2, CoscoBlocks.Block.DARK_OAK_STAIRS, BlockFacing.SOUTH);
        put(b, 0, 0, -2, CoscoBlocks.Block.POTTED_FERN);
        for (int x = -2; x <= -1; x++) {
            for (int z = -1; z <= 0; z++) {
                put(b, x, 0, z, CoscoBlocks.Block.GRAY_CARPET);
            }
        }
        return b;
    }

    static Blueprint messTables(int rows) {
        Blueprint b = new Blueprint();
        for (int row = 0; row < rows; row++) {
            int x = -1 - 3 * row;
            for (int z = -3; z <= 3; z++) {
                if (z == 0) {
                    continue;
                }
                put(b, x, 0, z, CoscoBlocks.Block.SPRUCE_SLAB);
                put(b, x + 1, 0, z, CoscoBlocks.Block.SPRUCE_STAIRS, BlockFacing.EAST);
                put(b, x - 1, 0, z, CoscoBlocks.Block.SPRUCE_STAIRS, BlockFacing.WEST);
            }
        }
        return b;
    }

    static Blueprint lounge() {
        Blueprint b = new Blueprint();
        for (int z = -2; z <= 2; z++) {
            put(b, -3, 0, z, CoscoBlocks.Block.BIRCH_STAIRS, BlockFacing.WEST);
        }
        put(b, -2, 0, -3, CoscoBlocks.Block.BIRCH_STAIRS, BlockFacing.NORTH);
        put(b, -2, 0, 3, CoscoBlocks.Block.BIRCH_STAIRS, BlockFacing.SOUTH);
        put(b, -1, 0, -1, CoscoBlocks.Block.QUARTZ_SLAB);
        put(b, -1, 0, 1, CoscoBlocks.Block.QUARTZ_SLAB);
        put(b, -1, 0, 0, CoscoBlocks.Block.QUARTZ_SLAB);
        put(b, -3, 0, -3, CoscoBlocks.Block.POTTED_AZALEA);
        put(b, -3, 0, 3, CoscoBlocks.Block.POTTED_FERN);
        put(b, 0, 0, -3, CoscoBlocks.Block.JUKEBOX);
        for (int z = -2; z <= 2; z++) {
            put(b, -2, 0, z, CoscoBlocks.Block.CYAN_CARPET);
        }
        return b;
    }

    static Blueprint sofaSet() {
        Blueprint b = new Blueprint();
        for (int z = -1; z <= 1; z++) {
            put(b, -1, 0, z, CoscoBlocks.Block.BIRCH_STAIRS, BlockFacing.WEST);
        }
        put(b, 0, 0, 0, CoscoBlocks.Block.QUARTZ_SLAB);
        return b;
    }

    static Blueprint labBenches() {
        Blueprint b = new Blueprint();
        for (int row = 0; row < 2; row++) {
            int x = -1 - 3 * row;
            for (int z = -2; z <= 2; z++) {
                put(b, x, 0, z, CoscoBlocks.Block.SMOOTH_QUARTZ);
            }
            put(b, x, 1, -2, CoscoBlocks.Block.BREWING_STAND);
            put(b, x, 1, 2, CoscoBlocks.Block.POTTED_FERN);
            put(b, x + 1, 0, 0, CoscoBlocks.Block.QUARTZ_STAIRS, BlockFacing.EAST);
            put(b, x + 1, 0, -1, CoscoBlocks.Block.QUARTZ_STAIRS, BlockFacing.EAST);
        }
        put(b, -4, 0, 3, CoscoBlocks.Block.LECTERN, BlockFacing.EAST);
        put(b, -1, 0, 3, CoscoBlocks.Block.CARTOGRAPHY_TABLE);
        return b;
    }

    static Blueprint labBench() {
        Blueprint b = new Blueprint();
        for (int z = -1; z <= 1; z++) {
            put(b, -1, 0, z, CoscoBlocks.Block.SMOOTH_QUARTZ);
        }
        put(b, -1, 1, -1, CoscoBlocks.Block.BREWING_STAND);
        put(b, 0, 0, 0, CoscoBlocks.Block.QUARTZ_STAIRS, BlockFacing.EAST);
        return b;
    }

    static Blueprint sickbay() {
        Blueprint b = new Blueprint();
        for (int bed = -1; bed <= 1; bed++) {
            int z = 3 * bed;
            put(b, -4, 0, z, CoscoBlocks.Block.WHITE_WOOL);
            put(b, -3, 0, z, CoscoBlocks.Block.WHITE_WOOL);
            put(b, -3, 1, z, CoscoBlocks.Block.LIGHT_BLUE_CARPET);
            put(b, -4, 0, z + 1, CoscoBlocks.Block.WHITE_CONCRETE);
            put(b, -4, 1, z + 1, CoscoBlocks.Block.BREWING_STAND);
        }
        put(b, -1, 0, -3, CoscoBlocks.Block.SMOOTH_QUARTZ);
        put(b, -1, 0, -2, CoscoBlocks.Block.SMOOTH_QUARTZ);
        put(b, 0, 0, -2, CoscoBlocks.Block.QUARTZ_STAIRS, BlockFacing.EAST);
        return b;
    }

    static Blueprint biobed() {
        Blueprint b = new Blueprint();
        put(b, -1, 0, 0, CoscoBlocks.Block.WHITE_WOOL);
        put(b, 0, 0, 0, CoscoBlocks.Block.WHITE_WOOL);
        put(b, 0, 1, 0, CoscoBlocks.Block.LIGHT_BLUE_CARPET);
        return b;
    }

    static Blueprint cargoStacks() {
        Blueprint b = new Blueprint();
        for (int x = -6; x <= -1; x++) {
            for (int z = -3; z <= 3; z++) {
                if (Math.floorMod(x, 3) == 0 || z == 0) {
                    continue;
                }
                put(b, x, 0, z, CoscoBlocks.Block.BARREL);
                if (Math.floorMod(x + z, 2) == 0) {
                    put(b, x, 1, z, CoscoBlocks.Block.BARREL);
                }
            }
        }
        return b;
    }

    static Blueprint crateStack() {
        Blueprint b = new Blueprint();
        for (int z = -1; z <= 1; z++) {
            put(b, -1, 0, z, CoscoBlocks.Block.BARREL);
        }
        put(b, -1, 1, 0, CoscoBlocks.Block.BARREL);
        return b;
    }

    static Blueprint storeShelves() {
        Blueprint b = new Blueprint();
        for (int row = 0; row < 2; row++) {
            int x = -1 - 3 * row;
            for (int z = -2; z <= 2; z++) {
                put(b, x, 0, z, CoscoBlocks.Block.CHEST, BlockFacing.EAST);
                put(b, x, 1, z, z == 0 ? CoscoBlocks.Block.CHEST : CoscoBlocks.Block.BARREL,
                        z == 0 ? BlockFacing.EAST : null);
            }
        }
        return b;
    }

    static Blueprint workshop() {
        Blueprint b = new Blueprint();
        put(b, -4, 0, -2, CoscoBlocks.Block.SMITHING_TABLE);
        put(b, -4, 0, -1, CoscoBlocks.Block.CRAFTING_TABLE);
        put(b, -4, 0, 0, CoscoBlocks.Block.GRINDSTONE);
        put(b, -4, 0, 1, CoscoBlocks.Block.IRON_BLOCK);
        put(b, -4, 0, 2, CoscoBlocks.Block.CHEST, BlockFacing.EAST);
        put(b, -1, 0, -2, CoscoBlocks.Block.POLISHED_ANDESITE);
        put(b, -1, 0, -1, CoscoBlocks.Block.POLISHED_ANDESITE);
        put(b, -1, 1, -1, CoscoBlocks.Block.CRAFTING_TABLE);
        put(b, 0, 0, -1, CoscoBlocks.Block.QUARTZ_STAIRS, BlockFacing.EAST);
        put(b, -1, 0, 2, CoscoBlocks.Block.CHEST, BlockFacing.EAST);
        return b;
    }

    static Blueprint workbench() {
        Blueprint b = new Blueprint();
        put(b, -1, 0, -1, CoscoBlocks.Block.SMITHING_TABLE);
        put(b, -1, 0, 0, CoscoBlocks.Block.CRAFTING_TABLE);
        put(b, -1, 0, 1, CoscoBlocks.Block.CHEST, BlockFacing.EAST);
        return b;
    }

    static Blueprint office() {
        Blueprint b = new Blueprint();
        put(b, -3, 0, -1, CoscoBlocks.Block.DARK_OAK_SLAB);
        put(b, -3, 0, 0, CoscoBlocks.Block.DARK_OAK_SLAB);
        put(b, -3, 0, 1, CoscoBlocks.Block.DARK_OAK_SLAB);
        put(b, -4, 0, 0, CoscoBlocks.Block.DARK_OAK_STAIRS, BlockFacing.WEST);
        put(b, -2, 0, 0, CoscoBlocks.Block.DARK_OAK_STAIRS, BlockFacing.EAST);
        put(b, -4, 0, -2, CoscoBlocks.Block.BOOKSHELF);
        put(b, -4, 0, 2, CoscoBlocks.Block.BOOKSHELF);
        put(b, -4, 1, -2, CoscoBlocks.Block.BOOKSHELF);
        put(b, 0, 0, 2, CoscoBlocks.Block.POTTED_AZALEA);
        return b;
    }

    static Blueprint desk() {
        Blueprint b = new Blueprint();
        put(b, -1, 0, 0, CoscoBlocks.Block.DARK_OAK_SLAB);
        put(b, 0, 0, 0, CoscoBlocks.Block.DARK_OAK_STAIRS, BlockFacing.EAST);
        return b;
    }

    static Blueprint briefingTable() {
        Blueprint b = new Blueprint();
        for (int x = -5; x <= -2; x++) {
            put(b, x, 0, 0, CoscoBlocks.Block.QUARTZ_SLAB);
            put(b, x, 0, -1, CoscoBlocks.Block.QUARTZ_STAIRS, BlockFacing.NORTH);
            put(b, x, 0, 1, CoscoBlocks.Block.QUARTZ_STAIRS, BlockFacing.SOUTH);
        }
        put(b, -6, 0, 0, CoscoBlocks.Block.QUARTZ_STAIRS, BlockFacing.WEST);
        return b;
    }

    static Blueprint transporterPad() {
        Blueprint b = new Blueprint();
        for (int x = -4; x <= -2; x++) {
            for (int z = -2; z <= 2; z++) {
                boolean pad = (x == -4 || x == -2) && Math.floorMod(z, 2) == 0;
                put(b, x, 0, z, pad ? CoscoBlocks.Block.SEA_LANTERN : CoscoBlocks.Block.QUARTZ_SLAB);
            }
        }
        for (int z = -2; z <= 2; z++) {
            put(b, -5, 0, z, CoscoBlocks.Block.SMOOTH_QUARTZ);
            put(b, -5, 1, z, CoscoBlocks.Block.LIGHT_BLUE_GLASS);
        }
        put(b, 0, 0, -2, CoscoBlocks.Block.LECTERN, BlockFacing.WEST);
        return b;
    }

    static Blueprint gym() {
        Blueprint b = new Blueprint();
        for (int x = -4; x <= -1; x++) {
            for (int z = -2; z <= 2; z++) {
                put(b, x, 0, z, CoscoBlocks.Block.GRAY_CARPET);
            }
        }
        put(b, -4, 0, -3, CoscoBlocks.Block.IRON_BLOCK);
        put(b, -4, 0, 3, CoscoBlocks.Block.IRON_BLOCK);
        return b;
    }

    static Blueprint podSeats() {
        Blueprint b = new Blueprint();
        for (int z = -3; z <= 3; z++) {
            boolean hatch = Math.floorMod(z, 2) == 0;
            put(b, -2, 0, z, hatch ? CoscoBlocks.Block.YELLOW_CONCRETE : CoscoBlocks.Block.BLACK_CONCRETE);
            if (hatch) {
                put(b, -1, 0, z, CoscoBlocks.Block.QUARTZ_STAIRS, BlockFacing.WEST);
            }
        }
        return b;
    }

    static Blueprint coilBay() {
        Blueprint b = new Blueprint();
        for (int z = -2; z <= 2; z++) {
            put(b, -3, 0, z, CoscoBlocks.Block.STRUCTURAL_RIB);
            put(b, -3, 1, z, Math.floorMod(z, 2) == 0 ? CoscoBlocks.Block.SEA_LANTERN
                    : CoscoBlocks.Block.BLUE_GLASS);
            put(b, -3, 2, z, CoscoBlocks.Block.STRUCTURAL_RIB);
        }
        put(b, -1, 0, -2, CoscoBlocks.Block.SMITHING_TABLE);
        return b;
    }

    static Blueprint ductBank() {
        Blueprint b = new Blueprint();
        for (int z = -2; z <= 2; z++) {
            put(b, -2, 2, z, CoscoBlocks.Block.VENT);
        }
        put(b, -2, 0, -2, CoscoBlocks.Block.GRATE);
        put(b, -2, 0, 2, CoscoBlocks.Block.GRATE);
        return b;
    }

    /**
     * Every block a template places, for the palette test.
     *
     * @return the ids
     */
    static List<BlockTypeId> templateIds() {
        List<BlockTypeId> ids = new ArrayList<>();
        for (List<Blueprint> list : TEMPLATES.values()) {
            for (Blueprint b : list) {
                b.blocks().values().forEach(p -> ids.add(p.type()));
            }
        }
        return ids;
    }
}
