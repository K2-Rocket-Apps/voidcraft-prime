package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.List;

/**
 * Deck 1: the bridge module on the saucer's crown.
 *
 * <p>The main bridge fills the module's forward half under the dome: a viewscreen wall across its
 * front — the largest rectangle of the front wall that faces the bridge's air, found from the hull's own
 * shape (ADR-0083) — Helm and Tactical facing it, the Captain behind them on the centreline, Science and Damage
 * Control along the starboard side and Engineering and the Computer Station to port, with a red aisle from the aft
 * door. To port is the captain's ready room and to starboard the conference room, each with a door off the bridge.
 * Aft is the lobby where the core stairwells and the aft turbolift bank arrive.
 *
 * <p>Console cells are reserved here and filled by the systems pass ({@link CoscoSystems}): the six
 * station consoles, ADR-0078's viewscreen console beside the Captain's, and ADR-0136's Computer Station opposite
 * Damage Control.
 * Positions are given for a module of interior radius 19.5 and scaled down for a smaller hull.
 */
final class BridgeDeck implements CoscoFeature {

    /** A console's reserved cell, the way it must face, and where its operator stands. */
    record ConsoleCell(String role, BlockCell cell, BlockFacing facing, BlockCell operator) {
    }

    private final CoscoLayout layout;
    private final int floor;
    private final int czi;
    private final double scale;
    private final int half;
    private final int screenZ;
    private final int sideLo;
    private final int sideHi;
    private final int wingAft;
    private final BlockRegion box;
    private final List<ConsoleCell> consoles = new ArrayList<>();
    /** The main viewscreen's columns, and its highest level; its lowest is level 1, the deck. */
    private final int screenLeft;
    private final int screenRight;
    private final int screenTop;

    BridgeDeck(CoscoLayout layout) {
        this.layout = layout;
        CoscoShape shape = layout.shape();
        this.floor = shape.bridgeFloor();
        this.czi = layout.czi;
        double interior = shape.bridgeModule().radius() - 3.5;
        this.scale = Math.max(0.4, Math.min(1.0, interior / 19.5));
        this.half = s(12);
        this.screenZ = s(16);
        this.sideLo = -half - 1;
        this.sideHi = half;
        this.wingAft = -s(7);
        double r = shape.bridgeModule().radius();
        double top = shape.bridgeDome().baseY() + shape.bridgeDome().rise();
        this.box = BlockRegion.between(new BlockCell((int) Math.floor(-r) - 1, floor, czi + (int) Math.floor(-r) - 1),
                new BlockCell((int) Math.ceil(r) + 1, (int) Math.ceil(top) + 1, czi + (int) Math.ceil(r) + 1));
        consoles.add(console("HELM", -3, 11, BlockFacing.NORTH));
        consoles.add(console("TACTICAL", 2, 11, BlockFacing.NORTH));
        consoles.add(console("CAPTAIN", 0, 6, BlockFacing.NORTH));
        consoles.add(console("SCIENCE", -9, 7, BlockFacing.EAST));
        consoles.add(console("DAMAGE_CONTROL", -9, 3, BlockFacing.EAST));
        consoles.add(console("ENGINEERING", 8, 7, BlockFacing.WEST));
        // ADR-0078's viewscreen console, beside the Captain's, facing the main viewscreen.
        consoles.add(console("VIEWSCREEN", 3, 6, BlockFacing.NORTH));
        // ADR-0136 D3's Computer Station, added by the Lumen computer fit-out: Damage Control's mirror on the port
        // side, aft of Engineering, its operator standing inboard of it.
        consoles.add(console("COMPUTER", 8, 3, BlockFacing.WEST));
        int[] screen = screenRectangle();
        this.screenLeft = screen[0];
        this.screenRight = screen[1];
        this.screenTop = screen[2];
    }

    /**
     * The widest panel the rule allows, and the tallest (ADR-0083; {@code ViewscreenPanel.MAX_WIDTH} and
     * {@code MAX_HEIGHT}, which this main-source-set generator cannot name: {@code CoscoViewscreenTest} pins
     * them equal).
     */
    static final int MAX_SCREEN_WIDTH = 48;
    static final int MAX_SCREEN_HEIGHT = 27;

    /**
     * The main viewscreen's rectangle: of every rectangle standing on the deck in the front wall whose every
     * cell is wall the bridge paints and faces a cell of the bridge's air, the one of greatest area — on a
     * tie the one nearest 16:9 — within the panel bound. The dome curves down to the wall, so the wall is
     * widest at the deck and narrows as it rises; the best rectangle trades width for height. At her
     * length it is sixteen tiles by eight, where Issue #215's was eight by three.
     *
     * @return {left x, right x, top level}
     */
    private int[] screenRectangle() {
        int left = Integer.MIN_VALUE;
        int right = Integer.MAX_VALUE;
        int[] best = {0, -1, 0};
        long bestArea = 0;
        double bestAspect = Double.MAX_VALUE;
        for (int level = 1; level <= MAX_SCREEN_HEIGHT; level++) {
            int[] span = faceSpan(level);
            if (span == null) {
                break;
            }
            left = Math.max(left, span[0]);
            right = Math.min(right, span[1]);
            if (right < left) {
                break;
            }
            int width = right - left + 1;
            int cut = Math.max(0, width - MAX_SCREEN_WIDTH);
            int l = left + cut / 2;
            int r = right - (cut - cut / 2);
            long area = (long) (r - l + 1) * level;
            double aspect = Math.abs(Math.log((r - l + 1) / (double) level / (16.0 / 9.0)));
            if (area > bestArea || area == bestArea && aspect < bestAspect) {
                best = new int[] {l, r, level};
                bestArea = area;
                bestAspect = aspect;
            }
        }
        return best;
    }

    /**
     * The run of the front wall, at one level, whose cells the bridge paints as wall and which face the
     * bridge's own air: the run through the centreline, or null when there is none.
     */
    private int[] faceSpan(int level) {
        int y = floor + level;
        int centre = -1;
        if (!faces(centre, y)) {
            return null;
        }
        int left = centre;
        while (left - 1 > sideLo && faces(left - 1, y)) {
            left--;
        }
        int right = centre;
        while (right + 1 < sideHi && faces(right + 1, y)) {
            right++;
        }
        return new int[] {left, right};
    }

    /** Whether a front-wall cell is painted by this deck and has the bridge's air in front of it. */
    private boolean faces(int x, int y) {
        int wall = czi + screenZ;
        int front = wall - 1;
        return x > sideLo && x < sideHi
                && layout.interiorAt(x, y, wall)
                && layout.shape().regionOf(x, y, wall) == CoscoShape.Region.BRIDGE
                && layout.interiorAt(x, y, front)
                && layout.shape().regionOf(x, y, front) == CoscoShape.Region.BRIDGE;
    }

    private int s(int value) {
        return (int) Math.round(value * scale);
    }

    private ConsoleCell console(String role, int x, int dz, BlockFacing facing) {
        int sx = x < 0 ? -1 - s(-1 - x) : s(x);
        int sz = s(dz);
        BlockCell cell = new BlockCell(sx, floor + 1, czi + sz);
        BlockCell operator = new BlockCell(sx + facing.stepX(), floor + 1, czi + sz + facing.stepZ());
        return new ConsoleCell(role, cell, facing, operator);
    }

    List<ConsoleCell> consoles() {
        return consoles;
    }

    /** @return the viewscreen's cells: a panel in the front wall, facing aft into the bridge */
    List<BlockCell> viewscreen() {
        List<BlockCell> cells = new ArrayList<>();
        for (int x = screenLeft; x <= screenRight; x++) {
            for (int level = 1; level <= screenTop; level++) {
                cells.add(new BlockCell(x, floor + level, czi + screenZ));
            }
        }
        return cells;
    }

    /** @return a cell a player stands in just inside the bridge's aft door */
    BlockCell bridgeAnchor() {
        return new BlockCell(-1, floor + 1, czi + 1);
    }

    /** @return a cell just inside the ready room's door */
    BlockCell readyRoomAnchor() {
        return new BlockCell(sideHi + 1, floor + 1, czi + s(3));
    }

    /** @return a cell just inside the conference room's door */
    BlockCell conferenceAnchor() {
        return new BlockCell(sideLo - 1, floor + 1, czi + s(3));
    }

    /** @return the hull camera's cell: the module's forward skin at eye height, looking ahead */
    BlockCell cameraCell() {
        int z = czi;
        while (layout.inside(0, floor + 3, z + 1)) {
            z++;
        }
        return new BlockCell(0, floor + 3, z);
    }

    int floor() {
        return floor;
    }

    @Override
    public BlockRegion box() {
        return box;
    }

    @Override
    public Phase phase() {
        return Phase.ROOM;
    }

    /** What a deck-1 cell is: 0 air, else the block. */
    private CoscoBlocks.Block plan(int x, int y, int dz) {
        int level = y - floor;
        boolean inBridge = dz >= 0 && x >= sideLo + 1 && x <= sideHi - 1 && dz < screenZ;
        boolean port = x > sideHi;
        boolean starboard = x < sideLo;
        if (level == 0) {
            return CoscoBlocks.Block.CATWALK;
        }
        if (dz >= screenZ) {
            // The viewscreen wall and the solid bulk forward of it, to the hull.
            return dz == screenZ && isScreen(x, y) ? CoscoBlocks.Block.BLACK_CONCRETE : CoscoBlocks.Block.WALL_PANEL;
        }
        if (level >= 5) {
            // The bridge rises into the dome; everything else has a ceiling at level 5.
            return inBridge ? null : level == 5 ? CoscoBlocks.Block.CATWALK : CoscoBlocks.Block.WALL_PANEL;
        }
        if (dz == -1 && x >= sideLo && x <= sideHi) {
            boolean door = (x == -1 || x == 0) && level <= 3;
            return door ? null : CoscoBlocks.Block.WALL_PANEL;
        }
        if ((x == sideLo || x == sideHi) && dz >= wingAft) {
            boolean door = (dz == s(3) || dz == s(3) + 1) && level <= 3;
            return door ? null : CoscoBlocks.Block.WALL_PANEL;
        }
        if ((port || starboard) && dz == wingAft) {
            return CoscoBlocks.Block.WALL_PANEL;
        }
        if ((port || starboard) && dz < wingAft) {
            // Aft of the wings: the lobby opens across.
            return null;
        }
        return null;
    }

    private boolean isScreen(int x, int y) {
        int level = y - floor;
        return x >= screenLeft && x <= screenRight && level >= 1 && level <= screenTop;
    }

    @Override
    public void paint(SectionCanvas c) {
        if (!c.meets(box)) {
            return;
        }
        int xLo = Math.max(box.min().x(), c.minX());
        int xHi = Math.min(box.max().x(), c.maxX());
        int yLo = Math.max(box.min().y(), c.minY());
        int yHi = Math.min(box.max().y(), c.maxY());
        int zLo = Math.max(box.min().z(), c.minZ());
        int zHi = Math.min(box.max().z(), c.maxZ());
        for (int x = xLo; x <= xHi; x++) {
            for (int y = yLo; y <= yHi; y++) {
                for (int z = zLo; z <= zHi; z++) {
                    if (!c.interior(x, y, z)) {
                        continue;
                    }
                    if (y > floor && layout.shape().regionOf(x, y, z) != CoscoShape.Region.BRIDGE) {
                        continue;
                    }
                    c.set(x, y, z, plan(x, y, z - czi));
                }
            }
        }
        fittings(c);
    }

    private void put(SectionCanvas c, int x, int level, int dz, CoscoBlocks.Block block, BlockFacing facing) {
        int y = floor + level;
        int z = czi + dz;
        if (c.contains(x, y, z) && c.interior(x, y, z) && c.isEmpty(x, y, z)) {
            c.set(x, y, z, block, facing);
        }
    }

    private void fittings(SectionCanvas c) {
        // The bridge: a grey deck, a red aisle from the aft door to the captain, and the captain's rail.
        for (int x = sideLo + 1; x <= sideHi - 1; x++) {
            for (int dz = 0; dz < screenZ; dz++) {
                boolean aisle = (x == -1 || x == 0) && dz <= s(5);
                boolean reserved = false;
                for (ConsoleCell console : consoles) {
                    reserved |= console.cell().x() == x && console.cell().z() == czi + dz;
                }
                if (!reserved) {
                    put(c, x, 1, dz, aisle ? CoscoBlocks.Block.RED_CARPET : CoscoBlocks.Block.GRAY_CARPET, null);
                }
            }
        }
        for (int x = -s(4); x <= s(4) - 1; x++) {
            if (x != -1 && x != 0) {
                put(c, x, 1, s(8), CoscoBlocks.Block.SPRUCE_SLAB, null);
            }
        }
        // Ready room: desk and chair, shelves, a couch and a plant.
        int rx = sideHi + 2;
        put(c, rx + 3, 1, s(6), CoscoBlocks.Block.DARK_OAK_SLAB, null);
        put(c, rx + 3, 1, s(7), CoscoBlocks.Block.DARK_OAK_SLAB, null);
        put(c, rx + 4, 1, s(6), CoscoBlocks.Block.DARK_OAK_STAIRS, BlockFacing.EAST);
        put(c, rx + 4, 1, s(8), CoscoBlocks.Block.BOOKSHELF, null);
        put(c, rx + 4, 2, s(8), CoscoBlocks.Block.BOOKSHELF, null);
        put(c, rx + 1, 1, -s(5), CoscoBlocks.Block.BIRCH_STAIRS, BlockFacing.NORTH);
        put(c, rx + 2, 1, -s(5), CoscoBlocks.Block.BIRCH_STAIRS, BlockFacing.NORTH);
        put(c, rx + 3, 1, -s(5), CoscoBlocks.Block.POTTED_AZALEA, null);
        put(c, rx + 1, 1, s(8), CoscoBlocks.Block.LECTERN, BlockFacing.WEST);
        // Conference room: a long table with chairs either side.
        int cx = sideLo - 4;
        for (int dz = -s(3); dz <= s(7); dz++) {
            put(c, cx, 1, dz, CoscoBlocks.Block.QUARTZ_SLAB, null);
            put(c, cx - 1, 1, dz, CoscoBlocks.Block.QUARTZ_STAIRS, BlockFacing.WEST);
            put(c, cx + 1, 1, dz, CoscoBlocks.Block.QUARTZ_STAIRS, BlockFacing.EAST);
        }
        put(c, sideLo - 1, 1, -s(5), CoscoBlocks.Block.POTTED_FERN, null);
    }
}
