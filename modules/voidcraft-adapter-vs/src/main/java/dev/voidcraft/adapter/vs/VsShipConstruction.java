package dev.voidcraft.adapter.vs;

import dev.voidcraft.domain.vessel.AssembledPlate;
import dev.voidcraft.domain.vessel.Labelled;
import dev.voidcraft.domain.vessel.ShipConstructionException;
import dev.voidcraft.domain.vessel.ShipConstructionPort;
import dev.voidcraft.domain.vessel.ShipPlateException;
import dev.voidcraft.domain.vessel.ShipPlatePlan;
import dev.voidcraft.domain.vessel.ShipPlateSpawn;
import dev.voidcraft.domain.vessel.SiteReport;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;

/**
 * The live {@link ShipConstructionPort} (ADR-0111 D4): the engine-specific half of building a ship from content, over
 * {@link VsTestShipFixture}'s unchanged route (a plate of stone, and the assembler item driven server-side).
 *
 * <p>This is the first caller outside the developer suite to take ADR-0024's dependency on the engine's assembler item
 * (ADR-0024's amendment for Issue #414): a release that renames the item or widens its footprint produces the same
 * named refusal here that it does for {@code ship spawnfixture}, now in a server's log.
 *
 * <p>Everything here runs on the server thread, loads no chunk, and names no engine type in a signature.
 */
public final class VsShipConstruction implements ShipConstructionPort {

    private static final Pattern SLUG = Pattern.compile("[a-z0-9-]{1,64}");
    private static final int CHUNK_SHIFT = 4;

    /** How far inside a site volume a ship's bounds must reach to count as inside it. */
    private static final double EDGE_TOUCH_METRES = 0.01;
    private static final int SECTION_EDGE = 16;

    private final MinecraftServer server;
    private final VsTestShipFixture fixture;
    private final VsShipAdapter adapter;

    /**
     * @param server the running server
     * @param fixture the fixture that drives the assembler
     * @param adapter the adapter that maps engine ids to Voidcraft keys
     */
    public VsShipConstruction(MinecraftServer server, VsTestShipFixture fixture, VsShipAdapter adapter) {
        this.server = Objects.requireNonNull(server, "server");
        this.fixture = Objects.requireNonNull(fixture, "fixture");
        this.adapter = Objects.requireNonNull(adapter, "adapter");
    }

    @Override
    public SiteReport inspectSite(DimensionKey dimension, BlockRegion hullVolume) {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(hullVolume, "hullVolume");
        ServerLevel level = levelOf(dimension);
        if (level == null) {
            return new SiteReport(SiteReport.Kind.NOT_RESIDENT, "no loaded level for " + dimension);
        }
        int minChunkX = hullVolume.min().x() >> CHUNK_SHIFT;
        int maxChunkX = hullVolume.max().x() >> CHUNK_SHIFT;
        int minChunkZ = hullVolume.min().z() >> CHUNK_SHIFT;
        int maxChunkZ = hullVolume.max().z() >> CHUNK_SHIFT;
        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                if (!level.hasChunk(cx, cz)) {
                    return new SiteReport(SiteReport.Kind.NOT_RESIDENT, "chunk " + cx + ", " + cz + " is not loaded");
                }
            }
        }
        Optional<BlockPos> block = firstBlock(level, hullVolume, minChunkX, maxChunkX, minChunkZ, maxChunkZ);
        if (block.isPresent()) {
            return new SiteReport(SiteReport.Kind.BLOCKS_IN_VOLUME, "a block stands at " + block.get().toShortString());
        }
        // Inset by a hundredth of a metre: admission keeps hulls a whole margin apart, so a ship whose bounds end
        // exactly where this volume begins is not inside it, and the engine's own intersection test counts a touch.
        Optional<String> ship = fixture.shipIntersecting(dimension, hullVolume.min().x() + EDGE_TOUCH_METRES,
                hullVolume.min().y() + EDGE_TOUCH_METRES, hullVolume.min().z() + EDGE_TOUCH_METRES,
                hullVolume.max().x() + 1.0 - EDGE_TOUCH_METRES, hullVolume.max().y() + 1.0 - EDGE_TOUCH_METRES,
                hullVolume.max().z() + 1.0 - EDGE_TOUCH_METRES);
        if (ship.isPresent()) {
            return new SiteReport(SiteReport.Kind.SHIP_IN_VOLUME, ship.get());
        }
        AABB box = new AABB(hullVolume.min().x(), hullVolume.min().y(), hullVolume.min().z(),
                hullVolume.max().x() + 1.0, hullVolume.max().y() + 1.0, hullVolume.max().z() + 1.0);
        List<Entity> entities = level.getEntities((Entity) null, box, entity -> true);
        if (!entities.isEmpty()) {
            return new SiteReport(SiteReport.Kind.ENTITY_IN_VOLUME, entities.get(0).getName().getString()
                    + " is at " + entities.get(0).blockPosition().toShortString());
        }
        return SiteReport.clear();
    }

    /** The first block that is not air inside a volume whose chunks are all loaded, or empty. */
    private static Optional<BlockPos> firstBlock(
            ServerLevel level, BlockRegion volume, int minChunkX, int maxChunkX, int minChunkZ, int maxChunkZ) {
        int minY = Math.max(volume.min().y(), level.getMinBuildHeight());
        int maxY = Math.min(volume.max().y(), level.getMaxBuildHeight() - 1);
        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                LevelChunk chunk = level.getChunk(cx, cz);
                for (int index = chunk.getSectionIndex(minY); index <= chunk.getSectionIndex(maxY); index++) {
                    LevelChunkSection section = chunk.getSection(index);
                    if (section.hasOnlyAir()) {
                        continue;
                    }
                    int sectionY = chunk.getSectionYFromSectionIndex(index) << CHUNK_SHIFT;
                    BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
                    for (int x = Math.max(volume.min().x(), cx << CHUNK_SHIFT);
                            x <= Math.min(volume.max().x(), (cx << CHUNK_SHIFT) + SECTION_EDGE - 1); x++) {
                        for (int z = Math.max(volume.min().z(), cz << CHUNK_SHIFT);
                                z <= Math.min(volume.max().z(), (cz << CHUNK_SHIFT) + SECTION_EDGE - 1); z++) {
                            for (int y = Math.max(minY, sectionY);
                                    y <= Math.min(maxY, sectionY + SECTION_EDGE - 1); y++) {
                                at.set(x, y, z);
                                if (!chunk.getBlockState(at).isAir()) {
                                    return Optional.of(at.immutable());
                                }
                            }
                        }
                    }
                }
            }
        }
        return Optional.empty();
    }

    @Override
    public AssembledPlate assemble(DimensionKey dimension, BlockCell plateCentre, String label)
            throws ShipConstructionException {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(plateCentre, "plateCentre");
        Objects.requireNonNull(label, "label");
        if (!SLUG.matcher(label).matches()) {
            throw new ShipConstructionException("the label \"" + label + "\" is not a slug the engine accepts");
        }
        ShipPlateSpawn spawn;
        try {
            spawn = fixture.spawn(dimension, new ShipPlatePlan(plateCentre.x(), plateCentre.y(), plateCentre.z()));
        } catch (ShipPlateException refused) {
            throw new ShipConstructionException(refused.getMessage(), refused);
        }
        if (!spawn.matchedThePlan()) {
            fixture.delete(spawn.engineShipId());
            throw new ShipConstructionException("the engine assembled " + spawn.blockCount() + " blocks and absorbed "
                    + spawn.blocksAbsorbedOutsideFootprint() + " outside the plate: not the 49 of a plate");
        }
        boolean named = fixture.name(spawn.engineShipId(), label);
        if (!named || !fixture.slugOf(spawn.engineShipId()).map(label::equals).orElse(false)) {
            // A ship without its label must never be left standing: it could not be found again.
            fixture.delete(spawn.engineShipId());
            throw new ShipConstructionException("the engine did not keep the name " + label
                    + " on ship " + spawn.engineShipId());
        }
        return new AssembledPlate(spawn.engineShipId(), plateCentre);
    }

    @Override
    public Optional<ShipKey> shipOf(AssembledPlate plate) {
        Objects.requireNonNull(plate, "plate");
        return adapter.handleForEngineId(plate.engineShipId()).map(ShipHandle::ship);
    }

    @Override
    public Labelled shipsLabelled(String label) {
        Objects.requireNonNull(label, "label");
        List<ShipKey> found = new ArrayList<>();
        int undiscovered = 0;
        for (long engineId : fixture.shipsNamed(label)) {
            Optional<ShipHandle> handle = adapter.handleForEngineId(engineId);
            if (handle.isPresent()) {
                found.add(handle.get().ship());
            } else {
                undiscovered++;
            }
        }
        return new Labelled(found, undiscovered);
    }

    @Override
    public boolean crewAboard(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (adapter.shipCarrying(player).map(ship::equals).orElse(false)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean delete(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        // A key no engine id answers for is a ship that is not there to delete: not a deletion that succeeded.
        return adapter.engineIdFor(ship).map(fixture::delete).orElse(false);
    }

    private ServerLevel levelOf(DimensionKey dimension) {
        for (ServerLevel level : server.getAllLevels()) {
            if (level.dimension().location().getNamespace().equals(dimension.namespace())
                    && level.dimension().location().getPath().equals(dimension.path())) {
                return level;
            }
        }
        return null;
    }
}
