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
 * each other, and any one of its tiles answers "can this player read the screen" as well as all of them.
 *
 * <p>Server game thread only.
 */
public final class ViewscreenDisplayIndex {

    /** The most display cells held per ship per window. */
    public static final int MAXIMUM_DISPLAYS_PER_SHIP = 16;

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
        }
    }

    /**
     * The cells of every display on a ship that showed a picture in this window or the last.
     *
     * @param ship the ship
     * @return the cells, at most twice {@link #MAXIMUM_DISPLAYS_PER_SHIP}; empty when none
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
