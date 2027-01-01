package dev.voidcraft.bootstrap.engine.own;

import dev.voidcraft.bootstrap.engine.ShipPlates;
import dev.voidcraft.domain.vessel.AssembledPlate;
import dev.voidcraft.domain.vessel.Labelled;
import dev.voidcraft.domain.vessel.ShipConstructionException;
import dev.voidcraft.domain.vessel.ShipConstructionPort;
import dev.voidcraft.domain.vessel.ShipPlateException;
import dev.voidcraft.domain.vessel.ShipPlatePlan;
import dev.voidcraft.domain.vessel.ShipPlateSpawn;
import dev.voidcraft.domain.vessel.SiteReport;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import java.util.List;
import java.util.Optional;
import net.minecraft.world.phys.AABB;

/** Private hull storage never reserves any host chunk. Never auto-assemble a plate in the host level. */
final class StoredPlates implements ShipPlates, ShipConstructionPort {
    private final StoredFleet fleet;

    StoredPlates(StoredFleet fleet) {
        this.fleet = fleet;
    }

    @Override
    public Optional<Claim> claimOf(long engineShipId) {
        return Optional.empty();
    }

    @Override
    public boolean claimInUse(int minChunkX, int minChunkZ) {
        return false;
    }

    @Override
    public boolean isShipyardChunk(DimensionKey dimension, int chunkX, int chunkZ) {
        return false;
    }

    @Override
    public List<Long> shipsNamedWithPrefix(String prefix) {
        return fleet.named(prefix);
    }

    @Override
    public int shipCount() {
        return fleet.numbers().size();
    }

    @Override
    public Labelled shipsLabelled(String label) {
        return new Labelled(fleet.labelled(label), 0);
    }

    @Override
    public Optional<ShipKey> shipOf(AssembledPlate plate) {
        return fleet.key(plate.engineShipId());
    }

    @Override
    public boolean crewAboard(ShipKey ship) {
        return fleet.byKey(ship).filter(h -> !h.aboard().isEmpty()).isPresent();
    }

    @Override
    public Optional<String> shipIntersecting(DimensionKey dimension, int minX, int minY, int minZ, int maxX,
            int maxY, int maxZ) {
        for (var hull : fleet.distant()) {
            if (!hull.dimension().equals(dimension)) {
                continue;
            }
            var low = hull.extent().min();
            var high = hull.extent().max();
            AABB bounds = null;
            for (int mask = 0; mask < 8; mask++) {
                var corner = new ModelPoint((mask & 1) == 0 ? low.x() : high.x() + 1,
                        (mask & 2) == 0 ? low.y() : high.y() + 1, (mask & 4) == 0 ? low.z() : high.z() + 1);
                var point = hull.worldAnchor().plus(hull.rotation().rotate(corner.minus(hull.modelAnchor())));
                var single = new AABB(point.x(), point.y(), point.z(), point.x(), point.y(), point.z());
                bounds = bounds == null ? single : bounds.minmax(single);
            }
            if (bounds.intersects(minX, minY, minZ, maxX + 1.0, maxY + 1.0, maxZ + 1.0)) {
                return Optional.of("Stored ship " + hull.engineId());
            }
        }
        return Optional.empty();
    }

    @Override
    public SiteReport inspectSite(DimensionKey dimension, BlockRegion hullVolume) {
        var low = hullVolume.min();
        var high = hullVolume.max();
        var conflict = shipIntersecting(dimension, low.x(), low.y(), low.z(), high.x(), high.y(), high.z());
        return conflict.map(name -> new SiteReport(SiteReport.Kind.SHIP_IN_VOLUME, name))
                .orElseGet(() -> new SiteReport(SiteReport.Kind.NOT_RESIDENT, "No active ship level"));
    }

    @Override
    public AssembledPlate assemble(DimensionKey dimension, BlockCell centre, String label)
            throws ShipConstructionException {
        throw new ShipConstructionException("Cannot assemble without a private ship level");
    }

    @Override
    public ShipPlateSpawn spawn(DimensionKey dimension, ShipPlatePlan plan) {
        throw new ShipPlateException("Cannot place a plate without a private ship level");
    }

    @Override
    public boolean name(long engineShipId, String name) {
        return false;
    }

    @Override
    public boolean turn(long engineShipId, double yawDegrees) {
        return false;
    }

    @Override
    public boolean delete(ShipKey ship) {
        return false;
    }

    @Override
    public boolean delete(long engineShipId) {
        return false;
    }
}
