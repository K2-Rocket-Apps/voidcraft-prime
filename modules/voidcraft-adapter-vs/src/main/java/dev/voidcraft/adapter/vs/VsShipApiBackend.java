package dev.voidcraft.adapter.vs;

import dev.voidcraft.domain.conformance.ShipApiBackend;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipLifecyclePort;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShipPhysicsPort;
import dev.voidcraft.domain.ship.ShipProximityPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * The live adapter, presented to the shared contract suite.
 *
 * <p>The fixture facts are supplied by the harness rather than discovered here, and that division is
 * deliberate: ADR-0001 found no public API to create a ship and ADR-0005 confirmed against a running
 * server that a ship exists because a player used the assembler. The harness is what builds the
 * ship, so the harness is what knows which of its cells holds a block.
 *
 * <p><b>Two capabilities are absent, and the report says so rather than passing quietly.</b>
 * Valkyrien Skies cannot be asked for a ship at a scale other than one on demand, so the two scale
 * rows are reported as {@link dev.voidcraft.domain.conformance.CheckOutcome#SKIPPED} with the reason
 * attached — and the fake executes them on every build, which is why the refusal is not enforced by
 * nobody. Without a player aboard the proximity rows skip in the same way; a two-client run supplies
 * one and they do not.
 */
public final class VsShipApiBackend implements ShipApiBackend {

    private final VsShipAdapter adapter;
    private final ShipHandle ship;
    private final BlockCell occupied;
    private final BlockCell vacant;
    private final BlockCell station;
    private final ActorKey stationed;
    private final ActorKey absent;
    private final boolean physicsResultsQueued;
    private final DimensionKey otherDimension;

    private VsShipApiBackend(VsShipAdapter adapter,
                             ShipHandle ship,
                             BlockCell occupied,
                             BlockCell vacant,
                             BlockCell station,
                             ActorKey stationed,
                             ActorKey absent,
                             boolean physicsResultsQueued,
                             DimensionKey otherDimension) {
        this.adapter = Objects.requireNonNull(adapter, "adapter");
        this.ship = Objects.requireNonNull(ship, "ship");
        this.occupied = Objects.requireNonNull(occupied, "occupied");
        this.vacant = Objects.requireNonNull(vacant, "vacant");
        this.station = Objects.requireNonNull(station, "station");
        this.stationed = stationed;
        this.absent = absent;
        this.physicsResultsQueued = physicsResultsQueued;
        this.otherDimension = otherDimension;
    }

    /**
     * @param occupied a cell of this ship that holds a block
     * @param vacant   a cell inside the ship's chunk claim that holds nothing, which is what makes
     *                 ADR-0006 D6's claim-is-not-occupancy rule testable against a real engine
     * @param stationed an actor aboard, or null when the run is headless
     * @param absent    an actor that is not aboard, or null when the run cannot name one
     * @param physicsResultsQueued whether the harness has paused its drain so a result is waiting
     * @param otherDimension a dimension this server really has and this ship is not in, or null
     */
    public static VsShipApiBackend over(VsShipAdapter adapter,
                                        ShipHandle ship,
                                        BlockCell occupied,
                                        BlockCell vacant,
                                        BlockCell station,
                                        ActorKey stationed,
                                        ActorKey absent,
                                        boolean physicsResultsQueued,
                                        DimensionKey otherDimension) {
        return new VsShipApiBackend(adapter, ship, occupied, vacant, station, stationed, absent,
                physicsResultsQueued, otherDimension);
    }

    @Override
    public String name() {
        return "valkyrien-skies";
    }

    @Override
    public ShipDirectory directory() {
        return adapter.directory();
    }

    @Override
    public ShipStatePort state() {
        return adapter.state();
    }

    @Override
    public ShipBlockPort blocks() {
        return adapter.blocks();
    }

    @Override
    public ShipLocatorPort locator() {
        return adapter.locator();
    }

    @Override
    public ShipPhysicsPort physics() {
        return adapter.physics();
    }

    @Override
    public ShipProximityPort proximity() {
        return adapter.proximity();
    }

    @Override
    public ShipLifecyclePort lifecycle() {
        return adapter.lifecycle();
    }

    @Override
    public ShipHandle fixtureShip() {
        return ship;
    }

    @Override
    public BlockCell occupiedCell() {
        return occupied;
    }

    @Override
    public BlockCell vacantCellInsideClaim() {
        return vacant;
    }

    @Override
    public BlockCell stationCell() {
        return station;
    }

    @Override
    public TickStamp currentTick() {
        return adapter.tick();
    }

    @Override
    public long nextFrameVersion() {
        return adapter.nextFrameVersion();
    }

    @Override
    public Optional<ActorKey> stationedActor() {
        return Optional.ofNullable(stationed);
    }

    @Override
    public Optional<ActorKey> absentActor() {
        return Optional.ofNullable(absent);
    }

    /**
     * Whether the harness has arranged for a result to be queued.
     *
     * <p>This adapter cannot produce one synchronously — results arrive from the engine's physics
     * thread — so the harness pauses its tick driver's drain for a moment beforehand and tells this
     * backend that it did. Saying {@code true} without that arrangement would make the two drain
     * checks fail rather than pass, which is the right direction for a claim a backend makes about
     * itself.
     */
    @Override
    public boolean physicsResultIsPending() {
        return physicsResultsQueued;
    }

    @Override
    public Optional<DimensionKey> otherRealDimension() {
        return Optional.ofNullable(otherDimension);
    }
}
