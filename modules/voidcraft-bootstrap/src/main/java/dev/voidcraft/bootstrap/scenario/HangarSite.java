package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Where one hangar bay is in a carrier, in the carrier's own coordinates (ADR-0076): everything a
 * hull author has to say for a {@link HangarService} to launch and recover a craft from it.
 *
 * <p>This is the whole contract a carrier offers. A scenario hull ({@link TenderHull}) declares its
 * bays with it; a USS Cosco generator places bays in her hull the same way and registers them the
 * same way. The carrier's own blocks are the author's: the bay's walls, deck and mouth, its door
 * blocks, and a hangar console near it, plus the docked shell, which {@link #placeShell} adds to a
 * carrier blueprint so the bay starts docked.
 *
 * @param name what the bay is called on its console, such as {@code Shuttle Bay}
 * @param craft the craft it holds
 * @param bay the bay's volume: every cell a craft must be inside to be recovered, inclusive
 * @param mouth a cell of the opening the craft leaves through, on the bay's outer face
 * @param outward which way the mouth opens, out of the carrier; horizontal
 * @param door the cells of the mouth's exterior door leaves, empty for an open bay
 * @param dock where the craft's hull origin sits when it is docked
 */
public record HangarSite(
        String name, HangarCraft craft, BlockRegion bay, BlockCell mouth, BlockFacing outward, List<BlockCell> door,
        BlockCell dock) {

    public HangarSite {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(craft, "craft");
        Objects.requireNonNull(bay, "bay");
        Objects.requireNonNull(mouth, "mouth");
        Objects.requireNonNull(outward, "outward");
        Objects.requireNonNull(dock, "dock");
        door = List.copyOf(door);
        if (name.isBlank() || name.length() > dev.voidcraft.model.hangar.HangarPanel.MAX_LINE_LENGTH) {
            throw new IllegalArgumentException("a bay needs a short name: '" + name + "'");
        }
        if (outward == BlockFacing.UP || outward == BlockFacing.DOWN) {
            throw new IllegalArgumentException("a bay mouth opens sideways, not " + outward);
        }
        if (!bay.contains(dock)) {
            throw new IllegalArgumentException(name + ": the dock " + dock + " is outside the bay " + bay.min() + ".."
                    + bay.max());
        }
        BlockRegion shellBounds = shellBounds(craft, outward, dock);
        if (!bay.contains(shellBounds.min()) || !bay.contains(shellBounds.max())) {
            throw new IllegalArgumentException(name + ": the docked " + craft.name() + " (" + shellBounds.min() + ".."
                    + shellBounds.max() + ") does not fit inside the bay " + bay.min() + ".." + bay.max());
        }
        for (BlockCell leaf : door) {
            if (shellBounds.contains(leaf)) {
                throw new IllegalArgumentException(name + ": door leaf " + leaf + " is inside the docked craft");
            }
        }
    }

    /**
     * The docked shell, turned so its bow points out of the mouth, relative to {@link #dock}.
     *
     * @return the shell
     */
    public Blueprint shell() {
        return HangarCraft.turnedBowToward(craft.shell(), outward);
    }

    /**
     * Every block of the docked shell, in carrier coordinates.
     *
     * @return the blocks by carrier cell
     */
    public Map<BlockCell, Blueprint.Placement> shellBlocks() {
        java.util.LinkedHashMap<BlockCell, Blueprint.Placement> blocks = new java.util.LinkedHashMap<>();
        shell().blocks().forEach((cell, placement) ->
                blocks.put(new BlockCell(dock.x() + cell.x(), dock.y() + cell.y(), dock.z() + cell.z()), placement));
        return java.util.Collections.unmodifiableMap(blocks);
    }

    /**
     * The inclusive bounds of the docked shell, in carrier coordinates.
     *
     * @return the bounds
     */
    public BlockRegion shellBounds() {
        return shellBounds(craft, outward, dock);
    }

    private static BlockRegion shellBounds(HangarCraft craft, BlockFacing outward, BlockCell dock) {
        BlockRegion local = craft.boundsToward(outward);
        return BlockRegion.between(
                new BlockCell(dock.x() + local.min().x(), dock.y() + local.min().y(), dock.z() + local.min().z()),
                new BlockCell(dock.x() + local.max().x(), dock.y() + local.max().y(), dock.z() + local.max().z()));
    }

    /**
     * Adds the docked shell to a carrier's blueprint, so a carrier is built with its bay docked.
     *
     * @param carrier the carrier's blueprint, in the same coordinates as this site
     */
    public void placeShell(Blueprint carrier) {
        shellBlocks().forEach((cell, placement) -> placement.facing().ifPresentOrElse(
                facing -> carrier.set(cell, placement.type(), facing), () -> carrier.set(cell, placement.type())));
    }

    /**
     * This site moved by an offset, as a hull committed at a ship-local origin moves every cell.
     *
     * @param origin where the carrier's hull origin landed in ship-local space
     * @return the site in ship-local cells
     */
    public HangarSite at(BlockCell origin) {
        return new HangarSite(name, craft,
                BlockRegion.between(offset(bay.min(), origin), offset(bay.max(), origin)),
                offset(mouth, origin), outward, door.stream().map(cell -> offset(cell, origin)).toList(),
                offset(dock, origin));
    }

    private static BlockCell offset(BlockCell cell, BlockCell by) {
        return new BlockCell(cell.x() + by.x(), cell.y() + by.y(), cell.z() + by.z());
    }
}
