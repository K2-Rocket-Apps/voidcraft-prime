package dev.voidcraft.bootstrap.engine;

import dev.voidcraft.domain.ship.ShipSavedTransferPort;
import dev.voidcraft.domain.ship.ShipTransferPort;
import dev.voidcraft.model.hull.HoldOwner;
import dev.voidcraft.model.planet.PlanetFrames.Motion;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipFrame;
import java.util.Optional;
import java.util.Set;

/**
 * Moving a whole ship in one step, holding her while that happens, and finding her again after a crash: planet
 * crossings (ADR-0163, ADR-0170), warp (ADR-0171) and the developer's own relocation. Server thread only.
 *
 * <p>Every move here fences the ship first: her handle goes stale, so nothing acts on where she was, and the matching
 * settle call gives her back once the engine holds her at her destination.
 */
public interface ShipMoves extends ReplicatedShips, CrewCarry {

    /** A move beyond this distance in one step is a teleport, in metres (ADR-0171). */
    double TELEPORT_METRES = 2_000;

    /**
     * Keep the departing ship visible to observers while they receive her warp departure.
     *
     * @param ship the departing hull
     */
    void watchDeparture(ShipKey ship);

    /** @return whether a fenced transfer or warp is already in progress for this ship */
    boolean fencedForMove(ShipKey ship);

    /** @return the saved engine identity, even for a ship that has yet to load */
    Optional<Long> savedEngineIdOf(ShipKey ship);

    /** @return every current identity, or empty if unavailable. Only a successful read can prove a deletion. */
    Optional<Set<Long>> engineIds();

    /**
     * Retires a ship Voidcraft has just deleted now, rather than after the window an unloaded ship is waited for
     * (Issue #315).
     *
     * @param engineId the engine id that was deleted
     * @return whether the ship was tracked and the engine no longer has it
     */
    boolean retireDeleted(long engineId);

    /** @return the planet transfer's port, fenced and journalled by its caller */
    ShipTransferPort transfers();

    /** @return the reader of a saved ship's pose, for a recovery that runs before the engine has loaded her */
    ShipSavedTransferPort savedTransfers();

    /**
     * @param ship the ship
     * @return the binding she is saved under, for {@link #savedTransfers}, when one was ever written
     */
    Optional<String> savedBindingOf(ShipKey ship);

    /**
     * Writes which key belongs to which saved ship now, off the game thread. It is otherwise written only when a ship
     * unloads and at shutdown, so a caller about to make a move it must recover from after a crash asks for it first.
     */
    void persistIdentities();

    /**
     * Fences a ship and moves her within her dimension for a warp (ADR-0171 D2). One call is one move, made only after
     * the journal entry naming it is durable.
     *
     * @param handle the ship
     * @param target the pose and velocities to give her
     * @return the fenced incarnation, which {@link #settleWarpMove} takes
     * @throws IllegalStateException when the handle is stale, she is held by a transfer, or the level is not loaded;
     *     nothing is fenced then
     */
    ShipHandle beginWarpMove(ShipHandle handle, Motion target);

    /**
     * @param fenced what {@link #beginWarpMove} returned
     * @param expected the dimension she must be held in
     * @return her frame once she is ACTIVE again; empty while the engine is still placing her
     */
    Optional<ShipFrame> settleWarpMove(ShipHandle fenced, DimensionKey expected);

    /**
     * Developer tool only (Issue #745): fences a ship and moves her to a pose in any loaded dimension. There is no
     * journal, so a crash mid-move is not recovered, and she arrives at rest.
     *
     * @param handle the ship
     * @param target the pose to give her
     * @return the fenced incarnation, which {@link #settleDeveloperRelocation} takes
     * @throws IllegalStateException when the handle is stale, the ship is not available, she is held by a transfer, or
     *     the destination level is not loaded; nothing is fenced then
     */
    ShipHandle beginDeveloperRelocation(ShipHandle handle, Motion target);

    /**
     * @param fenced what {@link #beginDeveloperRelocation} returned
     * @param expected the dimension she was sent to
     * @param anyDimension whether to take her back wherever the engine holds her
     * @return her frame once she is ACTIVE again; empty while she is still on her way
     * @throws IllegalStateException when {@code fenced} is not a developer relocation's current fence
     */
    Optional<ShipFrame> settleDeveloperRelocation(ShipHandle fenced, DimensionKey expected, boolean anyDimension);

    /**
     * Developer tool only ({@code planet park}, Issue #39): moves a ship within her own dimension to a pose, with the
     * given velocities. Not a gameplay movement path.
     *
     * @param handle the ship
     * @param target the pose and velocities
     */
    void placeForFixture(ShipHandle handle, Motion target);

    /** @return whether any subsystem still holds this ship */
    boolean heldStill(ShipKey ship);

    /**
     * Holds a ship still, or lets her go. Held, she is not moved by gravity, contact or thrust.
     *
     * @param ship the ship
     * @param owner the subsystem changing its own hold
     * @param still whether to hold her
     * @return whether the engine has that ship loaded
     */
    boolean holdStill(ShipKey ship, HoldOwner owner, boolean still);

    /**
     * Holds a ship at rest for the players she carries while their clients change dimension, or lets her go (ADR-0170
     * Amendment 1). Let go, she stays at rest.
     *
     * @param ship the ship, by key: a crossing gives her a new incarnation while she is held
     * @param still whether to hold her
     * @return whether the engine has her loaded, so the request was applied
     */
    boolean holdForCrew(ShipKey ship, boolean still);
}
