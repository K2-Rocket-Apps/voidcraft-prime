package dev.voidcraft.domain.viewscreen;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.ArrayList;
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
 * <p>Bounded: at most {@link #MAXIMUM_DISPLAYS_PER_SHIP} cells per ship per window, so a hull tiled with
 * screens costs a fixed amount to hold and to test. A panel is up to forty tiles within a few metres of
 * each other, and any one of its tiles answers "can this player read the screen" as well as all of them,
 * so once that many are held, only a tile further than {@value #SAME_SCREEN_BLOCKS} blocks from every
 * held one — another screen — is held, up to {@link #MAXIMUM_CELLS_PER_SHIP}. Without
 * that, the Endeavour's 21-tile main screen alone filled the cap and a second screen on her was never
 * recorded, so nobody standing at it got the picture.
 *
 * <p>Server game thread only.
 */
public final class ViewscreenDisplayIndex {

    /** The most display cells held per ship per window. */
    public static final int MAXIMUM_DISPLAYS_PER_SHIP = 16;

    /** Tiles this close (on every axis) to a held tile are taken to be the same screen. */
    public static final int SAME_SCREEN_BLOCKS = 8;

    /** The hard ceiling: past {@link #MAXIMUM_DISPLAYS_PER_SHIP}, only tiles of another screen are held. */
    public static final int MAXIMUM_CELLS_PER_SHIP = 2 * MAXIMUM_DISPLAYS_PER_SHIP;

    private Map<ShipKey, Set<BlockCell>> current = new LinkedHashMap<>();
    private Map<ShipKey, Set<BlockCell>> previous = new LinkedHashMap<>();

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
        Set<BlockCell> cells = current.computeIfAbsent(ship, ignored -> new LinkedHashSet<>());
        if (cells.size() < MAXIMUM_DISPLAYS_PER_SHIP) {
            cells.add(cell);
            return;
        }
        if (cells.size() >= MAXIMUM_CELLS_PER_SHIP) {
            return;
        }
        for (BlockCell held : cells) {
            if (Math.abs(held.x() - cell.x()) <= SAME_SCREEN_BLOCKS
                    && Math.abs(held.y() - cell.y()) <= SAME_SCREEN_BLOCKS
                    && Math.abs(held.z() - cell.z()) <= SAME_SCREEN_BLOCKS) {
                return;
            }
        }
        cells.add(cell);
    }

    /**
     * The cells of every display on a ship that showed a picture in this window or the last.
     *
     * @param ship the ship
     * @return the cells, at most twice {@link #MAXIMUM_CELLS_PER_SHIP}; empty when none
     */
    public List<BlockCell> live(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Set<BlockCell> cells = new LinkedHashSet<>(current.getOrDefault(ship, Set.of()));
        cells.addAll(previous.getOrDefault(ship, Set.of()));
        return List.copyOf(new ArrayList<>(cells));
    }

    /** Starts a new window: the one just filled becomes the previous one. */
    public void roll() {
        previous = current;
        current = new LinkedHashMap<>();
    }
}
