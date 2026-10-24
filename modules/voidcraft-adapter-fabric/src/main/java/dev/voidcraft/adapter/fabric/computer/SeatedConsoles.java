package dev.voidcraft.adapter.fabric.computer;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.ConsoleMenu;
import dev.voidcraft.adapter.fabric.seat.SeatService;
import java.util.Optional;
import net.minecraft.server.level.ServerPlayer;

/**
 * The console a player is seated at, found from server state alone (ADR-0136 D4): the console whose menu they hold
 * open — a console's seat lasts exactly as long as its menu — or the chair they sit in. Lumen acts through it, so its
 * requests share the seat's session, station, sequence counter and lease with the player's own presses.
 */
public final class SeatedConsoles {

    private SeatedConsoles() {
    }

    /**
     * The console a player is seated at.
     *
     * @param player the player
     * @return the console, empty when they are at none
     */
    public static Optional<BridgeStationBlockEntity> of(ServerPlayer player) {
        if (player.containerMenu instanceof ConsoleMenu menu) {
            Optional<BridgeStationBlockEntity> console = menu.console();
            if (console.isPresent()) {
                return console;
            }
        }
        return SeatService.chairOf(player);
    }
}
