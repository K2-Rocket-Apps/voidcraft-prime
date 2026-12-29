package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Who has been told that a ship's warp is under way, so that every one of them is told when it is no longer theirs.
 *
 * <p>Seen live (2026-12-28): a scenario stopped in transit deleted its ship, and her crew went on being told she was at
 * warp until the game closed; a player who had left a ship was shown her strip. The server worked out whom to tell from
 * the live world each tick (her roster, who stands on her) and the id her crew know her by from the live engine, and
 * both are gone exactly when a warp ends badly. This ledger is kept as records are sent: for each ship, the engine id
 * her records were sent under and everyone sent a busy one. A player who is no longer among those told for
 * {@link #GRACE_TICKS} (stepped off, fell out, was taken elsewhere, died, changed dimension) is released; when her warp
 * ends, or she is deleted, everyone still in it is released, under the id they were told. A released player's client
 * ends her picture, strip and sound.
 *
 * <p>Pure; the server thread's. Bounded by the players told, at most {@link WarpRuntime#MAX_PLAYERS} a ship.
 */
final class WarpAudience {

    /**
     * How long a player told of a busy warp may be missing from those told before they are released: a jump on her
     * deck, or a fall back onto it, can take a player off her for a moment without taking them out of her warp.
     */
    static final long GRACE_TICKS = 40;

    /** One player to be told a ship's warp is no longer theirs. */
    record Release(UUID player, ShipKey ship, long engineId) {
    }

    private static final class Told {
        long engineId;
        final Map<UUID, Long> lastTold = new HashMap<>();
    }

    private final Map<ShipKey, Told> told = new HashMap<>();

    /**
     * A record of a ship was just sent to these players.
     *
     * @param ship the ship
     * @param engineId the engine id it was sent under
     * @param busy whether her drive is busy (a warp her crew are in, or about to be)
     * @param crew who it was sent to
     * @param tick the warp clock
     * @return those who are no longer hers and are to be released
     */
    List<Release> sent(ShipKey ship, long engineId, boolean busy, Collection<UUID> crew, long tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(crew, "crew");
        List<Release> released = new ArrayList<>();
        if (!busy) {
            // Her crew have the record that ends it; anyone else told she was busy is told now.
            Told was = told.remove(ship);
            if (was != null) {
                for (UUID player : was.lastTold.keySet()) {
                    if (!crew.contains(player)) {
                        released.add(new Release(player, ship, was.engineId));
                    }
                }
            }
            return released;
        }
        Told now = told.computeIfAbsent(ship, ignored -> new Told());
        now.engineId = engineId;
        for (UUID player : crew) {
            now.lastTold.put(player, tick);
        }
        for (Iterator<Map.Entry<UUID, Long>> it = now.lastTold.entrySet().iterator(); it.hasNext();) {
            Map.Entry<UUID, Long> entry = it.next();
            if (tick - entry.getValue() >= GRACE_TICKS) {
                it.remove();
                released.add(new Release(entry.getKey(), ship, now.engineId));
            }
        }
        return released;
    }

    /**
     * Her warp has ended without a record to her crew (she was deleted): everyone told is released.
     *
     * @param ship the ship
     * @return those to release
     */
    List<Release> ended(ShipKey ship) {
        Told was = told.remove(Objects.requireNonNull(ship, "ship"));
        List<Release> released = new ArrayList<>();
        if (was != null) {
            for (UUID player : was.lastTold.keySet()) {
                released.add(new Release(player, ship, was.engineId));
            }
        }
        return released;
    }

    /**
     * A player has disconnected: their client forgets every warp by itself.
     *
     * @param player the player
     */
    void disconnected(UUID player) {
        for (Told each : told.values()) {
            each.lastTold.remove(player);
        }
    }

    /**
     * @param ship a ship
     * @return the engine id her busy records were last sent under, -1 when none was
     */
    long engineIdOf(ShipKey ship) {
        Told each = told.get(ship);
        return each == null ? -1 : each.engineId;
    }

    /**
     * @param ship a ship
     * @return how many players are held as told of her busy warp
     */
    int size(ShipKey ship) {
        Told each = told.get(ship);
        return each == null ? 0 : each.lastTold.size();
    }
}
