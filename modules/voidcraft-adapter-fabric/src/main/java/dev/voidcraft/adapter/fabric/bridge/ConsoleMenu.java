package dev.voidcraft.adapter.fabric.bridge;

import java.util.Optional;

/**
 * A console's menu, which is open for exactly as long as its operator holds the seat (ADR-0019 D9). The ship computer
 * finds the console a player is seated at through it (ADR-0136 D4), so a Lumen request travels the same seat, session
 * and lease the player's own key presses do.
 */
public interface ConsoleMenu {

    /**
     * The console this menu is open on.
     *
     * @return the console, empty on the client
     */
    Optional<BridgeStationBlockEntity> console();
}
