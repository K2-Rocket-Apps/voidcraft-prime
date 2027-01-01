package dev.voidcraft.application.seat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.PlacedBlock;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Where a seated player stands up (ADR-0129 D5): the first clear cell round the chair, never a refusal.
 */
class SeatGatewayTest {

    private static final ShipHandle SHIP = new ShipHandle(new ShipKey(9L), new ShipEpoch(2L));
    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final BlockCell CHAIR = new BlockCell(100, 64, 200);
    /** Her model origin sits at world (1000, 80, -50), unrotated, so a point's world place is easy to check. */
    private static final ShipFrame FRAME =
            new ShipFrame(SPACE, ModelPoint.ORIGIN, new WorldPoint(1000, 80, -50), Rotation.IDENTITY, 1.0);

    private final Set<BlockCell> solid = new HashSet<>();

    @Test
    @DisplayName("a clear deck puts the player in front of the chair, through her live frame")
    void standsInFront() {
        SeatStand stand = gateway(true).standFrom(PlacedBlock.host(SPACE, CHAIR), 0, 1).orElseThrow();
        assertEquals(new ModelPoint(100.5, 64 + SeatGateway.ARRIVAL_CLEARANCE, 201.5), stand.shipFeet());
        assertEquals(new WorldPoint(1100.5, 144 + SeatGateway.ARRIVAL_CLEARANCE, 151.5), stand.feet());
        assertEquals(SHIP.ship(), stand.ship());
        assertTrue(stand.clear());
    }

    @Test
    @DisplayName("a console in front sends the player to the chair's left, then right, then behind")
    void triesEachSideInTurn() {
        solid.add(new BlockCell(100, 64, 201));
        assertEquals(new BlockCell(101, 64, 200),
                cellOf(gateway(true).standFrom(PlacedBlock.host(SPACE, CHAIR), 0, 1).orElseThrow()));
        solid.add(new BlockCell(101, 64, 200));
        assertEquals(new BlockCell(99, 64, 200),
                cellOf(gateway(true).standFrom(PlacedBlock.host(SPACE, CHAIR), 0, 1).orElseThrow()));
        solid.add(new BlockCell(99, 65, 200));
        assertEquals(new BlockCell(100, 64, 199),
                cellOf(gateway(true).standFrom(PlacedBlock.host(SPACE, CHAIR), 0, 1).orElseThrow()),
                "a low ceiling over a side cell leaves no headroom there");
    }

    @Test
    @DisplayName("boxed in on every side, the player is still let out, on top of the chair")
    void neverRefused() {
        for (BlockCell cell : SeatGateway.candidates(CHAIR, 1, 0)) {
            solid.add(cell);
        }
        SeatStand stand = gateway(true).standFrom(PlacedBlock.host(SPACE, CHAIR), 1, 0).orElseThrow();
        assertEquals(new BlockCell(100, 66, 200), cellOf(stand));
        assertFalse(stand.clear(), "the placement says it found no clear cell");
    }

    @Test
    @DisplayName("a chair no longer aboard a live ship has no placement: the platform leaves the player be")
    void shipGone() {
        assertTrue(gateway(false).standFrom(PlacedBlock.host(SPACE, CHAIR), 0, 1).isEmpty());
    }

    @Test
    @DisplayName("a chair faces one horizontal axis")
    void facingIsValidated() {
        assertThrows(IllegalArgumentException.class,
                () -> gateway(true).standFrom(PlacedBlock.host(SPACE, CHAIR), 1, 1));
        assertThrows(IllegalArgumentException.class,
                () -> gateway(true).standFrom(PlacedBlock.host(SPACE, CHAIR), 0, 0));
    }

    private static BlockCell cellOf(SeatStand stand) {
        return new BlockCell((int) Math.floor(stand.shipFeet().x()), (int) Math.floor(stand.shipFeet().y()),
                (int) Math.floor(stand.shipFeet().z()));
    }

    private SeatGateway gateway(boolean live) {
        ShipLocatorPort locator = new ShipLocatorPort() {
            @Override
            public Optional<ShipHandle> shipManagingChunkAt(DimensionKey dimension, WorldPoint point) {
                return Optional.empty();
            }

            @Override
            public Optional<ShipBlockSite> shipOwningPlacedBlock(PlacedBlock block) {
                DimensionKey dimension = block.world();
                BlockCell placement = block.cell();
                return live ? Optional.of(new ShipBlockSite(SHIP, placement)) : Optional.empty();
            }

            @Override
            public ShipResult<List<ShipHandle>> shipsIntersecting(WorldAabb box) {
                return ShipResult.of(List.of());
            }

            @Override
            public double maxIntersectionEdgeMetres() {
                return 64.0;
            }
        };
        ShipStatePort state = new ShipStatePort() {
            @Override
            public ShipResult<ShipFrame> frameOf(ShipHandle ship) {
                return live ? ShipResult.of(FRAME)
                        : ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_NOT_LOADED, ship));
            }

            @Override
            public ShipResult<ShipKinematics> kinematicsOf(ShipHandle ship) {
                throw new UnsupportedOperationException("standing up reads no kinematics");
            }
        };
        ShipBlockPort blocks = new ShipBlockPort() {
            @Override
            public ShipResult<BlockRegion> extentOf(ShipHandle ship) {
                throw new UnsupportedOperationException();
            }

            @Override
            public long maxSampleRegionCells() {
                return 0;
            }

            @Override
            public ShipResult<BlockSample> sample(ShipHandle ship, BlockCell cell) {
                boolean filled = solid.contains(cell) || cell.equals(CHAIR)
                        || cell.equals(new BlockCell(CHAIR.x(), CHAIR.y() + 1, CHAIR.z()));
                return ShipResult.of(new BlockSample(cell,
                        filled ? new BlockTypeId("voidcraft", "hull") : BlockTypeId.AIR, filled));
            }

            @Override
            public ShipResult<List<BlockSample>> sampleRegion(ShipHandle ship, BlockRegion region) {
                throw new UnsupportedOperationException();
            }

            @Override
            public ShipResult<CommittedPlan> commit(BlockMutationPlan plan) {
                throw new UnsupportedOperationException("standing up writes nothing");
            }

            @Override
            public ShipResult<CommittedPlan> commitWithoutStructureNotification(BlockMutationPlan plan) {
                throw new UnsupportedOperationException("standing up writes nothing");
            }

            @Override
            public void addStructureListener(dev.voidcraft.domain.ship.ShipStructureListener listener) {
                throw new UnsupportedOperationException("standing up listens to nothing");
            }
        };
        return new SeatGateway(locator, state, blocks);
    }
}
