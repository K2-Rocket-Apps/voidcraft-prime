package dev.voidcraft.bootstrap.engine.vs;

import dev.voidcraft.adapter.vs.VsTestShipFixture;
import dev.voidcraft.bootstrap.engine.ShipPlates;
import dev.voidcraft.domain.vessel.ShipPlatePlan;
import dev.voidcraft.domain.vessel.ShipPlateSpawn;
import dev.voidcraft.model.space.DimensionKey;
import java.util.List;
import java.util.Optional;

/** {@link ShipPlates} over the fixture that drives Valkyrien Skies' own assembler item and commands. */
record VsShipPlates(VsTestShipFixture fixture) implements ShipPlates {

    @Override
    public ShipPlateSpawn spawn(DimensionKey dimension, ShipPlatePlan plan) {
        return fixture.spawn(dimension, plan);
    }

    @Override
    public boolean name(long engineShipId, String name) {
        return fixture.name(engineShipId, name);
    }

    @Override
    public List<Long> shipsNamedWithPrefix(String prefix) {
        return fixture.shipsNamedWithPrefix(prefix);
    }

    @Override
    public boolean holdStill(long engineShipId, boolean still) {
        return fixture.holdStill(engineShipId, still);
    }

    @Override
    public boolean turn(long engineShipId, double yawDegrees) {
        return fixture.turn(engineShipId, yawDegrees);
    }

    @Override
    public boolean delete(long engineShipId) {
        return fixture.delete(engineShipId);
    }

    @Override
    public int shipCount() {
        return fixture.shipCount();
    }

    @Override
    public Optional<Claim> claimOf(long engineShipId) {
        return fixture.claimOf(engineShipId).map(claim -> new Claim(claim.dimension(), claim.minChunkX(),
                claim.minChunkZ(), claim.maxChunkX(), claim.maxChunkZ()));
    }

    @Override
    public boolean claimInUse(int minChunkX, int minChunkZ) {
        return fixture.claimInUse(minChunkX, minChunkZ);
    }

    @Override
    public Optional<String> shipIntersecting(DimensionKey dimension, int minX, int minY, int minZ, int maxX, int maxY,
            int maxZ) {
        return fixture.shipIntersecting(dimension, minX, minY, minZ, maxX, maxY, maxZ);
    }

    @Override
    public boolean isShipyardChunk(DimensionKey dimension, int chunkX, int chunkZ) {
        return fixture.isShipyardChunk(dimension, chunkX, chunkZ);
    }
}
