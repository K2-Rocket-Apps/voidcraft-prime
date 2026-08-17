package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.adapter.vs.VsTestShipPlan;
import dev.voidcraft.adapter.vs.VsTestShipSpawn;
import dev.voidcraft.adapter.vs.VsTestShipSpawnException;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;
import java.util.Optional;

/**
 * Ship resolution shared by every dev command: turning a raw ship id or a world position into the
 * live {@link ShipHandle} the real Ship API hands out, through the same {@code ShipDirectory} and
 * {@code ShipLocatorPort} production code uses.
 *
 * <p>Nothing here mints or guesses an identity. A ship that is not currently {@code ACTIVE} is
 * refused exactly the way any other authoritative caller is refused.
 */
final class DevShips {

    private DevShips() {
    }

    /**
     * Resolves a live handle for a ship id, refusing with the exact reason the Ship API gave.
     *
     * @param ctx the dev command context
     * @param shipKeyValue the raw {@code ShipKey} value, positive
     * @return the live handle
     * @throws DevCommandException when the key is not positive or the ship refused resolution
     */
    static ShipHandle resolve(DevCommandContext ctx, long shipKeyValue) {
        Objects.requireNonNull(ctx, "ctx");
        ShipKey key;
        try {
            key = new ShipKey(shipKeyValue);
        } catch (IllegalArgumentException invalid) {
            throw new DevCommandException("invalid ship id " + shipKeyValue + ": " + invalid.getMessage());
        }
        ShipResult<ShipHandle> resolved = ctx.shipDirectory().resolve(key);
        if (!resolved.isAvailable()) {
            throw new DevCommandException(
                    "ship#" + shipKeyValue + " is not usable: "
                            + resolved.fault().orElseThrow().code());
        }
        return resolved.orElseThrow();
    }

    /**
     * The ship managing the chunk at a world position, if any — "the ship I am standing on".
     *
     * @param ctx the dev command context
     * @param dimension the dimension the point was measured in
     * @param point the world position
     * @return the owning ship's live handle
     * @throws DevCommandException when the position is not on any ship, or the owning ship is not
     *     currently usable
     */
    static ShipHandle resolveAt(DevCommandContext ctx, DimensionKey dimension, WorldPoint point) {
        Objects.requireNonNull(ctx, "ctx");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(point, "point");
        Optional<ShipHandle> claim = ctx.shipLocator().shipManagingChunkAt(dimension, point);
        if (claim.isEmpty()) {
            throw new DevCommandException(
                    "no ship claims the chunk at " + point + " in " + dimension
                            + "; stand on an assembled ship or pass an explicit ship id");
        }
        ShipHandle handle = claim.get();
        ShipResult<ShipHandle> resolved = ctx.shipDirectory().resolve(handle.ship());
        if (!resolved.isAvailable()) {
            throw new DevCommandException(
                    "ship#" + handle.ship().value() + " is not usable: "
                            + resolved.fault().orElseThrow().code());
        }
        return resolved.orElseThrow();
    }

    /**
     * Creates a real Valkyrien Skies ship near a position and reports what the engine made.
     *
     * <p>The reply deliberately names an engine ship id rather than a Voidcraft one, and says so.
     * Nothing here registers the new ship with any Voidcraft system: the adapter's ordinary
     * loaded-ship reconciliation discovers it on a later tick, which is why the reply tells the
     * developer to run {@code ship list} rather than printing an identity this command does not have.
     *
     * @param ctx the dev command context
     * @param dimension the dimension the position was measured in
     * @param origin the invoking player's position
     * @param yawDegrees the invoking player's yaw, in Minecraft's convention
     * @return the summary line
     * @throws DevCommandException when the engine could not create a ship there
     */
    static String spawnFixtureShip(
            DevCommandContext ctx, DimensionKey dimension, WorldPoint origin, float yawDegrees) {
        Objects.requireNonNull(origin, "origin");
        try {
            return spawnFixtureShip(ctx, dimension, VsTestShipPlan.inFrontOf(origin, yawDegrees));
        } catch (VsTestShipSpawnException refused) {
            // inFrontOf refuses a non-finite yaw before any spawner is reached.
            throw new DevCommandException(refused.getMessage());
        }
    }

    /**
     * Creates a real Valkyrien Skies ship centred on explicit block coordinates.
     *
     * <p>The form a headless server can use. {@code spawnfixture} with no arguments needs a player to
     * measure a site from; this one takes the site directly, which is what lets the console — and
     * {@code scripts/dev-ship-spawn-smoke.sh} — exercise the same path with no client attached.
     *
     * @param ctx the dev command context
     * @param dimension the dimension to build in
     * @param centreX the plate's centre block x
     * @param centreY the plate's layer
     * @param centreZ the plate's centre block z
     * @return the summary line
     * @throws DevCommandException when the engine could not create a ship there
     */
    static String spawnFixtureShipAt(
            DevCommandContext ctx, DimensionKey dimension, int centreX, int centreY, int centreZ) {
        return spawnFixtureShip(ctx, dimension, new VsTestShipPlan(centreX, centreY, centreZ));
    }

    private static String spawnFixtureShip(
            DevCommandContext ctx, DimensionKey dimension, VsTestShipPlan plan) {
        Objects.requireNonNull(ctx, "ctx");
        Objects.requireNonNull(dimension, "dimension");
        VsTestShipSpawn spawned;
        try {
            spawned = ctx.shipSpawner().spawn(dimension, plan);
        } catch (VsTestShipSpawnException refused) {
            throw new DevCommandException(refused.getMessage());
        }
        String summary = "assembled Valkyrien Skies ship " + spawned.engineShipId() + " from a "
                + VsTestShipPlan.PLATE_EDGE + "x" + VsTestShipPlan.PLATE_EDGE + " stone plate ("
                + spawned.blockCount() + " blocks) at " + spawned.centreX() + " " + spawned.centreY()
                + " " + spawned.centreZ() + " in " + dimension
                + "; it is discovered on a following tick, so run 'ship list' or stand on it and run"
                + " 'ship here' in a moment to get its Voidcraft id";
        if (spawned.matchedThePlan()) {
            return summary;
        }
        // The block count above is what the engine actually took, so it already tells the truth; this
        // says why it disagrees with the plan, because a developer reading "43 blocks" should not have
        // to work out for themselves that seven of their own went into the ship.
        return summary + " -- WARNING: Valkyrien Skies did not consume the footprint this command"
                + " planned (" + spawned.blockCount() + " of " + VsTestShipPlan.PLATE_BLOCK_COUNT
                + " plate cells, plus " + spawned.blocksAbsorbedOutsideFootprint()
                + " block(s) from outside it). Surrounding terrain may have been absorbed into the"
                + " ship. See the server log.";
    }
}
