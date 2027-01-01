package dev.voidcraft.adapter.fabric.client.ship;

import dev.voidcraft.adapter.fabric.VoidcraftBuildIdentity;

/** Select once, before the first client access, without linking the unused renderer. */
public final class ClientShips {
    private static final class Old {
        static final ClientShipEngine INSTANCE = new VsClientShipEngine();
    }

    private static final class Own {
        static final OwnClientShipEngine INSTANCE = new OwnClientShipEngine();
    }

    private ClientShips() {
    }

    static ClientShipEngine choose(boolean own) {
        return own ? Own.INSTANCE : Old.INSTANCE;
    }

    private static final class Build {
        static final ClientShipEngine INSTANCE = choose(VoidcraftBuildIdentity.ownEngine());
    }

    /** @return the engine that moves and draws ships on this client */
    public static ClientShipEngine engine() {
        return Build.INSTANCE;
    }
}
