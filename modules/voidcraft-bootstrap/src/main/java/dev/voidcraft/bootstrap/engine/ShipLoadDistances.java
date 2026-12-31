package dev.voidcraft.bootstrap.engine;

/**
 * How near a player must be for the engine to load a ship, and how far before it lets her go, as the running server is
 * configured.
 *
 * @param loadMetres the distance she loads at
 * @param unloadMetres the distance she unloads at
 */
public record ShipLoadDistances(double loadMetres, double unloadMetres) {
}
