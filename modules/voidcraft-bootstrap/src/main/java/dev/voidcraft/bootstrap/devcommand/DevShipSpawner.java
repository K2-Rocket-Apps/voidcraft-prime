package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.adapter.vs.VsTestShipPlan;
import dev.voidcraft.adapter.vs.VsTestShipSpawn;
import dev.voidcraft.model.space.DimensionKey;

/**
 * How the developer command suite creates a real Valkyrien Skies ship.
 *
 * <p>One method, and an interface rather than a direct call, for one reason: the live implementation
 * is {@code VsTestShipFixture}, which needs a running {@code MinecraftServer} and mutates world
 * blocks. Everything else in this package is unit tested against real domain systems in a plain JVM,
 * and a mandatory Minecraft collaborator would end that. A test supplies a spawner that returns a
 * canned {@link VsTestShipSpawn}; the composition root supplies one bound to the server.
 *
 * <p>The return type is the adapter's own record and not a copy of it. It carries nothing but
 * primitives — no Valkyrien Skies object crosses this interface, which is what ADR-0002's
 * {@code signature-forbid org.valkyrienskies} rule requires of anything leaving the adapter.
 */
public interface DevShipSpawner {

    /**
     * Builds and assembles a deterministic test plate at a planned site.
     *
     * <p>The site arrives already computed. Keeping {@link VsTestShipPlan#inFrontOf} on the caller's
     * side of this seam is what lets a unit test assert the exact block coordinates a given player
     * position and yaw produce, rather than only that <i>something</i> was spawned.
     *
     * @param dimension the dimension to build in
     * @param plan where the plate goes
     * @return what was created
     * @throws dev.voidcraft.adapter.vs.VsTestShipSpawnException when no ship could be created
     */
    VsTestShipSpawn spawn(DimensionKey dimension, VsTestShipPlan plan);
}
