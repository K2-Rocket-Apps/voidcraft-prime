package dev.voidcraft.adapter.fake;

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
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * The fake world, presented to the shared contract suite.
 *
 * <p>The fixture this builds is chosen so that <b>no check has to be skipped</b>. That is the point
 * of running the suite against the fake at all: the live backend legitimately cannot produce a
 * scaled ship or, in a headless run, an actor at a station, and its report says so. If the fake also
 * skipped those rows, nothing anywhere would execute them and the contract would be enforced by
 * neither backend.
 *
 * <p>In particular the fixture ship is deliberately <b>not on its first epoch</b>: it is suspended
 * and reloaded during construction. A fixture that had never transitioned would make every stale
 * handle check skip, and staleness is the part of this contract most likely to be got wrong.
 */
public final class FakeShipApiBackend implements ShipApiBackend {

    private final FakeShipWorld world;
    private final ShipKey ship;
    private final ShipKey scaled;
    private final BlockCell occupied;
    private final BlockCell vacant;
    private final BlockCell station;
    private final ActorKey stationed;
    private final ActorKey absent;

    private FakeShipApiBackend(
            FakeShipWorld world,
            ShipKey ship,
            ShipKey scaled,
            BlockCell occupied,
            BlockCell vacant,
            BlockCell station,
            ActorKey stationed,
            ActorKey absent) {
        this.world = world;
        this.ship = ship;
        this.scaled = scaled;
        this.occupied = occupied;
        this.vacant = vacant;
        this.station = station;
        this.stationed = stationed;
        this.absent = absent;
    }

    /** The canonical fixture: one plate ship past its first epoch, one crewed station, one scaled ship. */
    public static FakeShipApiBackend standard() {
        FakeShipWorld world = new FakeShipWorld();
        ShipKey ship = world.addPlateShip(
                FakeShipWorld.OVERWORLD, new WorldPoint(1000, 70, 2000), 1.0);

        // A ship at a scale ADR-0006 D3 refuses, parked in another dimension so that it cannot
        // answer a locator query the fixture ship is the subject of. Phase P0 reconciliation is
        // deliberately not run here: the suite asserts the port-level refusal, and the quarantine
        // that follows it is asserted separately, in order, by the lifecycle test.
        ShipKey scaled = world.addPlateShip(
                FakeShipWorld.DEEP_SPACE, new WorldPoint(0, 512, 0), 2.0);

        // Past the first epoch, so the stale-handle checks have a superseded handle to use.
        world.suspend(ship);
        world.reload(ship);

        BlockCell occupied = new BlockCell(4, 8, 4);
        // The hatch: inside the ship's own extent and empty. A cell high above the plate would be
        // inside the chunk claim and outside the extent, which is a point the live adapter answers
        // "no" for — and a fake that answered "yes" would be more permissive than the engine.
        BlockCell vacant = FakeShipWorld.PLATE_HATCH;
        ActorKey stationed = new ActorKey(1L);
        world.placeActor(ship, stationed, occupied);

        return new FakeShipApiBackend(
                world, ship, scaled, occupied, vacant, occupied, stationed, new ActorKey(2L));
    }

    /** The world behind this backend, for tests that need to drive it. */
    public FakeShipWorld world() {
        return world;
    }

    public ShipKey shipKey() {
        return ship;
    }

    @Override
    public String name() {
        return "fake";
    }

    @Override
    public ShipDirectory directory() {
        return world.directory();
    }

    @Override
    public ShipStatePort state() {
        return world.state();
    }

    @Override
    public ShipBlockPort blocks() {
        return world.blocks();
    }

    @Override
    public ShipLocatorPort locator() {
        return world.locator();
    }

    @Override
    public ShipPhysicsPort physics() {
        return world.physics();
    }

    @Override
    public ShipProximityPort proximity() {
        return world.proximity();
    }

    @Override
    public ShipLifecyclePort lifecycle() {
        return world.lifecycle();
    }

    @Override
    public ShipHandle fixtureShip() {
        return world.handleOf(ship);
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
        return world.tick();
    }

    @Override
    public long nextFrameVersion() {
        return world.nextFrameVersion();
    }

    @Override
    public Optional<ActorKey> stationedActor() {
        return Optional.of(stationed);
    }

    @Override
    public Optional<ActorKey> absentActor() {
        return Optional.of(absent);
    }

    @Override
    public Optional<ShipHandle> scaledShip() {
        return Optional.of(world.handleOf(Objects.requireNonNull(scaled, "scaled")));
    }

    /**
     * Produces one result synchronously and reports that the ring is now non-empty.
     *
     * <p>The fake can do this because its "physics thread" is the caller. It is what turns the two
     * drain checks from {@code 0 == 0} into assertions about a queued frame.
     */
    @Override
    public boolean physicsResultIsPending() {
        world.simulatePhysicsTick(ship);
        return true;
    }

    @Override
    public Optional<DimensionKey> otherRealDimension() {
        // A dimension this world genuinely has — the scaled ship lives in it — and the fixture ship
        // does not. A fabricated key would be refused by any implementation and prove nothing.
        return Optional.of(FakeShipWorld.DEEP_SPACE);
    }
}
