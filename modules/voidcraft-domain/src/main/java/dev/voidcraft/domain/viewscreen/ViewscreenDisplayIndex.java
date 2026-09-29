package dev.voidcraft.domain.viewscreen;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Which main viewscreens are showing a picture on each ship, as their own server ticks last reported
 * it: the physical displays ADR-0066's bridge tactical picture is disclosed through.
 *
 * <p>Every viewscreen tile resolves its camera link on its own server tick ({@code ViewscreenBlockEntity
 * .serverTick}); the status source records each tile whose resolved signal is {@code LIVE} or
 * {@code DEGRADED} here. A screen that shows static — unpowered, no camera, broken link — shows no
 * picture, so it discloses nothing and is not recorded.
 *
 * <p>Reports are kept for two windows: the one being filled and the one before it. The publisher calls
 * {@link #roll} once per publish window, so a display counts while it reported in the current window or
 * the previous one, and a display that stopped ticking (broken, unloaded, or its ship gone) drops out
 * within two windows without anything having to notice it leave.
 *
 * <p>Bounded, and cheap however large the screens: the first {@link #MAXIMUM_DISPLAYS_PER_SHIP} tiles a ship
 * reports in a window are all held; after that a tile is held only when no held tile shares its
 * {@value #SAME_SCREEN_BLOCKS}-block cube (cubes aligned to multiples of {@value #SAME_SCREEN_BLOCKS}), up to
 * {@link #MAXIMUM_CELLS_PER_SHIP}. So every tile that reported is within {@value #SAME_SCREEN_BLOCKS} − 1
 * blocks, on every axis, of a held one, and "can this player read the screen" is answered as well by the
 * held tiles as by all of them — for a 48×27 wall (ADR-0083) as for Issue #215's 8×5. Deciding costs one
 * set lookup per tile. Without the spread, the Endeavour's 21-tile main screen alone once filled the cap
 * and a second screen on her was never recorded; with the old rule's 32 cells, a 1,296-tile wall's first
 * few rows would have filled it and nobody standing at its far end would have been sent the picture.
 *
 * <p>Server game thread only.
 */
public final class ViewscreenDisplayIndex {

    /** How many of a ship's tiles are held before only one per cube is. */
    public static final int MAXIMUM_DISPLAYS_PER_SHIP = 16;

    /** The side of the aligned cube one held tile stands for. */
    public static final int SAME_SCREEN_BLOCKS = 8;

    /**
     * The hard ceiling per ship per window: enough for two 48×27 walls' cubes (35 each at most) and several
     * smaller screens.
     */
    public static final int MAXIMUM_CELLS_PER_SHIP = 128;

    private Map<ShipKey, Held> current = new LinkedHashMap<>();
    private Map<ShipKey, Held> previous = new LinkedHashMap<>();

    /** One ship's held tiles and the cubes they stand for. */
    private static final class Held {
        private final Set<BlockCell> cells = new LinkedHashSet<>();
        private final Set<BlockCell> cubes = new HashSet<>();
    }

    /**
     * Records one tile's resolved state.
     *
     * @param ship the ship the tile is placed on
     * @param cell the tile's ship-local cell
     * @param signal what it resolved to this tick
     */
    public void observe(ShipKey ship, BlockCell cell, ViewscreenSignalState signal) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(signal, "signal");
        if (signal != ViewscreenSignalState.LIVE && signal != ViewscreenSignalState.DEGRADED) {
            return;
        }
        Held held = current.computeIfAbsent(ship, ignored -> new Held());
        BlockCell cube = cubeOf(cell);
        if (held.cells.size() < MAXIMUM_DISPLAYS_PER_SHIP) {
            if (held.cells.add(cell)) {
                held.cubes.add(cube);
            }
            return;
        }
        if (held.cells.size() >= MAXIMUM_CELLS_PER_SHIP || held.cubes.contains(cube)) {
            return;
        }
        held.cells.add(cell);
        held.cubes.add(cube);
    }

    /**
     * The cells of every display on a ship that showed a picture in this window or the last.
     *
     * @param ship the ship
     * @return the cells, at most twice {@link #MAXIMUM_CELLS_PER_SHIP}; empty when none
     */
    public List<BlockCell> live(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Set<BlockCell> cells = new LinkedHashSet<>();
        Held now = current.get(ship);
        if (now != null) {
            cells.addAll(now.cells);
        }
        Held before = previous.get(ship);
        if (before != null) {
            cells.addAll(before.cells);
        }
        return List.copyOf(new ArrayList<>(cells));
    }

    /** Starts a new window: the one just filled becomes the previous one. */
    public void roll() {
        previous = current;
        current = new LinkedHashMap<>();
    }

    private static BlockCell cubeOf(BlockCell cell) {
        return new BlockCell(Math.floorDiv(cell.x(), SAME_SCREEN_BLOCKS), Math.floorDiv(cell.y(), SAME_SCREEN_BLOCKS),
                Math.floorDiv(cell.z(), SAME_SCREEN_BLOCKS));
    }
}
