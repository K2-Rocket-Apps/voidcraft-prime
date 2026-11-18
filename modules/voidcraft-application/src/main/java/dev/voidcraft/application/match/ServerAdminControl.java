package dev.voidcraft.application.match;

import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;

/** The server-thread operator actions exposed by the permission-gated admin command. */
public interface ServerAdminControl {

    /** The two destinations an operator may move a player to outside a match. */
    enum Destination {
        LOBBY, QUEUE
    }

    /** Read-only views an operator may request for a live ship. */
    enum Inspection {
        CONDITION, FLIGHT, POWER
    }

    List<String> status();

    List<String> start(OptionalInt shipsPerSide, OptionalInt timeLimitSeconds, String operator);

    List<String> abort(String operator);

    List<String> extend(int seconds, String operator);

    List<String> queue();

    List<String> clearQueue(String operator);

    List<String> kick(UUID player, String operator);

    List<String> move(UUID player, Destination destination, String operator);

    List<String> arenaCheck();

    List<String> shipIds();

    List<String> inspect(ShipKey ship, Inspection inspection);
}
