package dev.voidcraft.bootstrap.engine;

import dev.voidcraft.adapter.fabric.VoidcraftBuildIdentity;
import dev.voidcraft.bootstrap.engine.own.OwnShipEngine;
import dev.voidcraft.bootstrap.engine.vs.VsShipEngine;

/** Only initialize the binding selected by the packaged descriptor. */
public final class ShipEngines {

    private static final class Old {
        static final ShipEngine INSTANCE = new VsShipEngine();
    }

    private static final class Own {
        static final ShipEngine INSTANCE = new OwnShipEngine();
    }

    private ShipEngines() {
    }

    static ShipEngine choose(boolean own) {
        return own ? Own.INSTANCE : Old.INSTANCE;
    }

    private static final class Build {
        static final ShipEngine INSTANCE = choose(VoidcraftBuildIdentity.ownEngine());
    }

    /** @return the engine for the lifetime of this build */
    public static ShipEngine selected() {
        return Build.INSTANCE;
    }
}
