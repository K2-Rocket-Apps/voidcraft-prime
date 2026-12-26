package dev.voidcraft.bootstrap.engine;

import dev.voidcraft.bootstrap.engine.vs.VsShipEngine;

/**
 * Which ship engine this build plays on: the one line to change for another, and the only class that names a binding.
 *
 * <p>The boundary rules ({@code confine} in {@code module-rules.txt}) refuse the engine's adapter anywhere on the
 * server side outside the binding's own package, and refuse the binding outside this one.
 */
public final class ShipEngines {

    private static final ShipEngine SELECTED = new VsShipEngine();

    private ShipEngines() {
    }

    /** @return the engine */
    public static ShipEngine selected() {
        return SELECTED;
    }
}
