package dev.voidcraft.adapter.fabric.client.ship;

/**
 * Where the client gets its {@link ClientShipEngine}: one engine, chosen here.
 *
 * <p>The engine is a constant rather than something installed at start-up, so a renderer that asks for it every frame
 * costs what the direct static call did, and nothing can ask too early.
 */
public final class ClientShips {

    private static final ClientShipEngine ENGINE = new VsClientShipEngine();

    private ClientShips() {
    }

    /** @return the engine that moves and draws ships on this client */
    public static ClientShipEngine engine() {
        return ENGINE;
    }
}
