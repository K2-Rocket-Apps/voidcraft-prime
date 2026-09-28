package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * A hand-placed room that replaces the district plan inside an axis-aligned box: a hall several decks
 * tall, a bay, a bridge.
 *
 * <p>Inside its box it clears every interior cell, keeps a floor on its lowest deck, removes the
 * floors of any decks it spans above that, and walls its box's faces wherever they are interior (where
 * a face meets the hull, the hull is the wall). Doorways are cut through those walls; then its fittings
 * are painted.
 */
final class BoxRoom implements CoscoFeature {

    /** A doorway two wide and three high through one of the box's side faces, on one deck. */
    record Doorway(int x, int z, int floor, boolean alongX) {
    }

    private final String name;
    private final CoscoRooms.Kind kind;
    private final int x0;
    private final int x1;
    private final int z0;
    private final int z1;
    private final int lowFloor;
    private final int highFloor;
    private final boolean walls;
    private final List<Doorway> doorways = new ArrayList<>();
    private final List<Consumer<SectionCanvas>> fittings = new ArrayList<>();
    private final BlockRegion box;

    BoxRoom(String name, CoscoRooms.Kind kind, int x0, int x1, int z0, int z1, int lowFloor, int highFloor,
            boolean walls) {
        this.name = name;
        this.kind = kind;
        this.x0 = Math.min(x0, x1);
        this.x1 = Math.max(x0, x1);
        this.z0 = Math.min(z0, z1);
        this.z1 = Math.max(z0, z1);
        this.lowFloor = lowFloor;
        this.highFloor = highFloor;
        this.walls = walls;
        this.box = BlockRegion.between(new BlockCell(this.x0, lowFloor, this.z0),
                new BlockCell(this.x1, highFloor + CoscoSpec.DECK_AIR, this.z1));
    }

    String name() {
        return name;
    }

    CoscoRooms.Kind kind() {
        return kind;
    }

    int x0() {
        return x0;
    }

    int x1() {
        return x1;
    }

    int z0() {
        return z0;
    }

    int z1() {
        return z1;
    }

    int lowFloor() {
        return lowFloor;
    }

    int highFloor() {
        return highFloor;
    }

    /**
     * Cuts a doorway through a side face.
     *
     * @param x the doorway's first cell x
     * @param z the doorway's first cell z
     * @param floor the deck
     * @param alongX true when the doorway's width runs along x (a face of constant z)
     * @return this room
     */
    BoxRoom doorway(int x, int z, int floor, boolean alongX) {
        doorways.add(new Doorway(x, z, floor, alongX));
        return this;
    }

    List<Doorway> doorways() {
        return doorways;
    }

    /**
     * Adds fittings painted after the room is cleared and walled.
     *
     * @param fitting a painter
     * @return this room
     */
    BoxRoom fit(Consumer<SectionCanvas> fitting) {
        fittings.add(fitting);
        return this;
    }

    boolean contains(int x, int y, int z) {
        return x >= x0 && x <= x1 && z >= z0 && z <= z1 && y >= lowFloor && y <= highFloor + CoscoSpec.DECK_AIR;
    }

    boolean onFace(int x, int z) {
        return x == x0 || x == x1 || z == z0 || z == z1;
    }

    boolean isDoorway(int x, int y, int z) {
        int floor = CoscoSpec.floorOf(y);
        int level = CoscoSpec.levelOf(y);
        if (level < 1 || level > 3) {
            return false;
        }
        for (Doorway d : doorways) {
            if (d.floor() != floor) {
                continue;
            }
            if (d.alongX() ? z == d.z() && (x == d.x() || x == d.x() + 1)
                    : x == d.x() && (z == d.z() || z == d.z() + 1)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public BlockRegion box() {
        return box;
    }

    @Override
    public Phase phase() {
        return Phase.ROOM;
    }

    @Override
    public void paint(SectionCanvas c) {
        if (!c.meets(box)) {
            return;
        }
        int xLo = Math.max(x0, c.minX());
        int xHi = Math.min(x1, c.maxX());
        int yLo = Math.max(box.min().y(), c.minY());
        int yHi = Math.min(box.max().y(), c.maxY());
        int zLo = Math.max(z0, c.minZ());
        int zHi = Math.min(z1, c.maxZ());
        for (int x = xLo; x <= xHi; x++) {
            for (int y = yLo; y <= yHi; y++) {
                int floor = CoscoSpec.floorOf(y);
                int level = CoscoSpec.levelOf(y);
                for (int z = zLo; z <= zHi; z++) {
                    if (!c.interior(x, y, z)) {
                        continue;
                    }
                    boolean face = walls && onFace(x, z);
                    if (level == 0) {
                        if (floor == lowFloor || face) {
                            c.set(x, y, z, CoscoBlocks.Block.CATWALK);
                        } else {
                            c.clear(x, y, z);
                        }
                    } else if (face && !isDoorway(x, y, z)) {
                        c.set(x, y, z, CoscoBlocks.Block.WALL_PANEL);
                    } else {
                        c.clear(x, y, z);
                    }
                }
            }
        }
        for (Consumer<SectionCanvas> fitting : fittings) {
            fitting.accept(c);
        }
    }
}
