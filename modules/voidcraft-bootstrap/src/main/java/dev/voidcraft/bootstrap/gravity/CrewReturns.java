package dev.voidcraft.bootstrap.gravity;

import dev.voidcraft.application.gravity.CrewGravityService;
import dev.voidcraft.application.gravity.CrewGravityService.Verdict;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongFunction;

/**
 * Players logging in aboard a ship, from the tick they are loaded until their client says where they stand on her
 * (ADR-0079 Amendment 6).
 *
 * <p>A client takes a second or more to join: until it knows the channel it cannot be told a field holds it, and until
 * her deck has reached it, it cannot stand on it. She flies on meanwhile. The server knows where on her they stood when
 * they left, so it keeps them there: its copy of them flies with her, her field holds them, and their client is sent
 * after her when it can listen.
 *
 * <p>Server-thread confined. Holds one entry per player joining.
 */
final class CrewReturns {

    /** How long a client may take to say where they stand: half a minute, a slow computer loading the game's world. */
    static final int WAIT_TICKS = 600;
    /** How long a ship loaded with them has to power her generators and to load the blocks of her deck. */
    static final int POWER_TICKS = 100;

    /**
     * Where a returning player stands.
     *
     * @param ship the ship's engine id
     * @param feet their feet, in her frame
     * @param since the tick they were loaded
     */
    record Place(long ship, ModelPoint feet, long since) {
    }

    private final CrewGravityService service;
    private final LongFunction<Optional<ShipHandle>> ships;
    private final Map<UUID, Place> places = new HashMap<>();

    /**
     * @param service the gravity rule
     * @param ships the active ship of an engine id, empty while she is not loaded
     */
    CrewReturns(CrewGravityService service, LongFunction<Optional<ShipHandle>> ships) {
        this.service = Objects.requireNonNull(service, "service");
        this.ships = Objects.requireNonNull(ships, "ships");
    }

    /**
     * A player was loaded aboard a ship.
     *
     * @param player the player
     * @param ship her engine id
     * @param feet where their feet were in her frame when they left
     * @param tick now
     */
    void returned(UUID player, long ship, ModelPoint feet, long tick) {
        places.put(player, new Place(ship, feet, tick));
    }

    /**
     * The server put them at another point of a ship meanwhile.
     *
     * @param player the player
     * @param ship her engine id
     * @param feet where their feet are now, in her frame
     */
    void moved(UUID player, long ship, ModelPoint feet) {
        places.computeIfPresent(player, (id, place) -> new Place(ship, feet, place.since()));
    }

    /**
     * The server has just put a player at a point of a ship: somebody returning stands there from now on, or is no
     * longer aboard.
     *
     * @param player the player
     * @param told the ship their client was last told holds them
     * @param ship the engine id of the ship they were put aboard
     * @param feet where their feet are now, in her frame
     * @param there what her field says at that point
     * @return whether she holds them there
     */
    boolean placed(UUID player, Optional<Long> told, long ship, ModelPoint feet, Verdict there) {
        boolean held = CrewHoldDecision.placed(heldBy(player, told), ship, there);
        if (held) {
            moved(player, ship, feet);
        } else {
            ended(player);
        }
        return held;
    }

    /**
     * @param player a player
     * @return where they stand, empty when they are not returning
     */
    Optional<Place> of(UUID player) {
        return Optional.ofNullable(places.get(player));
    }

    /**
     * @param player a player
     * @param told the ship their client was last told holds them
     * @return the ship that holds them, told or not: a returning player's client cannot be told yet
     */
    Optional<Long> heldBy(UUID player, Optional<Long> told) {
        return told.or(() -> of(player).map(Place::ship));
    }

    /**
     * What her field makes of a returning player, at the feet they left with.
     *
     * @param player the player
     * @param tick now
     * @return the answer, empty when they are not returning, or have waited long enough or for nothing: they are then
     *     somebody at a point of the world like any other
     */
    Optional<CrewHoldDecision.Evaluation> judge(UUID player, long tick) {
        Place place = places.get(player);
        if (place == null) {
            return Optional.empty();
        }
        Verdict verdict = ships.apply(place.ship()).map(ship -> service.judgeAt(ship, place.feet()))
                .orElse(Verdict.FRAME_UNAVAILABLE);
        long waited = tick - place.since();
        if (waited > WAIT_TICKS || waited > POWER_TICKS && !verdict.held() && !verdict.transientUnknown()) {
            places.remove(player);
            return Optional.empty();
        }
        return Optional.of(CrewHoldDecision.Evaluation.judged(place.ship(),
                verdict.held() ? verdict : Verdict.FRAME_UNAVAILABLE));
    }

    /**
     * @param player a player
     * @param eyeHeight how far their eye is above their feet
     * @return where in the world the ship has them now, empty when they are not returning or she is not loaded
     */
    Optional<WorldPoint> at(UUID player, double eyeHeight) {
        return of(player).flatMap(place -> ships.apply(place.ship())
                .flatMap(ship -> service.positionAt(ship, place.feet(), eyeHeight)));
    }

    /**
     * Their client has said where they stand, or something else has become of them.
     *
     * @param player the player
     */
    void ended(UUID player) {
        places.remove(player);
    }

    /** @param online the players online now */
    void retain(Set<UUID> online) {
        places.keySet().retainAll(online);
    }
}
