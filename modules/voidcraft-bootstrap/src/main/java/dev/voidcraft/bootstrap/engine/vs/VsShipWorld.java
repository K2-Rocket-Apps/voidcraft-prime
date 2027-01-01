package dev.voidcraft.bootstrap.engine.vs;

import dev.voidcraft.adapter.vs.VsCollisionBodies;
import dev.voidcraft.adapter.vs.VsCollisionGeometry;
import dev.voidcraft.adapter.vs.VsDepartureWatch;
import dev.voidcraft.adapter.vs.VsEntityDragging;
import dev.voidcraft.adapter.vs.VsSavedTransfer;
import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.adapter.vs.VsShipConstruction;
import dev.voidcraft.adapter.vs.VsTestShipFixture;
import dev.voidcraft.application.scenario.ShipLoad;
import dev.voidcraft.bootstrap.engine.CrewHold;
import dev.voidcraft.bootstrap.engine.ShipPlates;
import dev.voidcraft.bootstrap.engine.ShipWorld;
import dev.voidcraft.domain.atmosphere.DecompressionEntityPort;
import dev.voidcraft.domain.collision.CollisionBodyPort;
import dev.voidcraft.domain.collision.CollisionGeometryPort;
import dev.voidcraft.domain.collision.CollisionMaterialPort;
import dev.voidcraft.domain.collision.CollisionStepRing;
import dev.voidcraft.domain.gravity.PlayerInteractionPose;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipLifecyclePort;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShipPhysicsPort;
import dev.voidcraft.domain.ship.ShipProximityPort;
import dev.voidcraft.domain.ship.ShipSavedTransferPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.ship.ShipTransferPort;
import dev.voidcraft.domain.vessel.ShipConstructionPort;
import dev.voidcraft.model.collision.CollisionDimension;
import dev.voidcraft.model.hull.HoldOwner;
import dev.voidcraft.model.physics.FlightProbeSample;
import dev.voidcraft.model.planet.PlanetFrames.Motion;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

/**
 * One server's {@link VsShipAdapter}, with the few adapter classes that stand beside it. The adapter module may not
 * see this one, so it cannot implement {@link ShipWorld} itself.
 */
final class VsShipWorld implements ShipWorld {

    private final MinecraftServer server;
    private final VsShipAdapter adapter;
    private final VsCollisionGeometry geometry;
    private final VsTestShipFixture fixture;
    private final ShipPlates plates;
    private final ShipSavedTransferPort savedTransfers = new VsSavedTransfer();

    VsShipWorld(MinecraftServer server, VsShipAdapter adapter) {
        this.server = Objects.requireNonNull(server, "server");
        this.adapter = Objects.requireNonNull(adapter, "adapter");
        this.geometry = new VsCollisionGeometry(adapter);
        this.fixture = VsTestShipFixture.attachedTo(server);
        this.plates = new VsShipPlates(fixture);
    }

    @Override
    public Optional<CrewHold> crewSupport() {
        return Optional.empty();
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
    public ShipPhysicsPort physics() {
        return adapter.physics();
    }

    @Override
    public ShipLifecyclePort lifecycle() {
        return adapter.lifecycle();
    }

    @Override
    public ShipLocatorPort locator() {
        return adapter.locator();
    }

    @Override
    public ShipProximityPort proximity() {
        return adapter.proximity();
    }

    @Override
    public TickStamp tick() {
        return adapter.tick();
    }

    @Override
    public Optional<ShipKey> shipCarrying(ServerPlayer player) {
        return adapter.shipCarrying(player);
    }

    @Override
    public Optional<ShipKey> shipMountedBy(ServerPlayer player) {
        return adapter.shipMountedBy(player);
    }

    @Override
    public boolean touchesShip(ServerPlayer player, double margin) {
        return adapter.touchesShip(player, margin);
    }

    @Override
    public boolean insidePendingShip(ServerPlayer player) {
        return adapter.insidePendingShip(player);
    }

    @Override
    public List<DormantHull> dormantHulls() {
        return adapter.dormantHulls().stream().map(hull -> new DormantHull(hull.engineId(), hull.handle(),
                hull.dimension(), hull.worldAnchor(), hull.modelAnchor(), hull.rotation(), hull.extent())).toList();
    }

    @Override
    public boolean fencedForMove(ShipKey ship) {
        return adapter.fencedForMove(ship);
    }

    @Override
    public Optional<Long> savedEngineIdOf(ShipKey ship) {
        return adapter.savedEngineIdOf(ship);
    }

    @Override
    public Optional<Set<Long>> engineIds() {
        return adapter.engineIds();
    }

    @Override
    public void watchDeparture(ShipKey ship) {
        adapter.engineIdFor(ship).ifPresent(VsDepartureWatch::departing);
    }

    @Override
    public Optional<Long> engineIdFor(ShipKey ship) {
        return adapter.engineIdFor(ship);
    }

    @Override
    public Optional<ShipHandle> handleForEngineId(long engineId) {
        return adapter.handleForEngineId(engineId);
    }

    @Override
    public Optional<ShipKey> shipKeyForEngine(long engineId) {
        return adapter.shipKeyForEngine(engineId);
    }

    @Override
    public Set<Long> knownEngineIds() {
        return adapter.knownEngineIds();
    }

    @Override
    public Optional<String> nameOf(ShipKey ship) {
        return adapter.nameOf(ship);
    }

    @Override
    public void runProjectedStateMutation(Runnable mutation) {
        VsShipAdapter.runProjectedStateMutation(mutation);
    }

    @Override
    public void forgetCarrier(Entity entity) {
        VsEntityDragging.forget(entity);
    }

    @Override
    public void setPlayerInteractionPoses(BiFunction<ServerPlayer, ShipHandle, PlayerInteractionPose> source) {
        adapter.setPlayerInteractionPoses(source);
    }

    @Override
    public ShipTransferPort transfers() {
        return adapter.transfers();
    }

    @Override
    public ShipSavedTransferPort savedTransfers() {
        return savedTransfers;
    }

    @Override
    public Optional<String> savedBindingOf(ShipKey ship) {
        return adapter.savedBindingOf(ship);
    }

    @Override
    public void persistIdentities() {
        adapter.persistIdentities();
    }

    @Override
    public ShipHandle beginWarpMove(ShipHandle handle, Motion target) {
        return adapter.beginWarpMove(handle, target);
    }

    @Override
    public Optional<ShipFrame> settleWarpMove(ShipHandle fenced, DimensionKey expected) {
        return adapter.settleWarpMove(fenced, expected);
    }

    @Override
    public ShipHandle beginDeveloperRelocation(ShipHandle handle, Motion target) {
        return adapter.beginDeveloperRelocation(handle, target);
    }

    @Override
    public Optional<ShipFrame> settleDeveloperRelocation(ShipHandle fenced, DimensionKey expected,
            boolean anyDimension) {
        return adapter.settleDeveloperRelocation(fenced, expected, anyDimension);
    }

    @Override
    public void placeForFixture(ShipHandle handle, Motion target) {
        adapter.placeForFixture(handle, target);
    }

    @Override
    public boolean heldStill(ShipKey ship) {
        return adapter.heldStill(ship);
    }

    @Override
    public ShipLoad keepLoaded(ShipKey ship, ShipLoad.Box box) {
        return box.hostChunks().get();
    }

    @Override
    public boolean holdStill(ShipKey ship, HoldOwner owner, boolean still) {
        return adapter.holdStill(ship, owner, still);
    }

    @Override
    public boolean holdForCrew(ShipKey ship, boolean still) {
        return adapter.holdForCrew(ship, still);
    }

    @Override
    public void beginTick(long serverTick) {
        adapter.beginTick(serverTick);
    }

    @Override
    public void reconcileLifecycle() {
        adapter.reconcileLifecycle();
    }

    @Override
    public void watchCollisions(Set<CollisionDimension> dimensions) {
        adapter.watchCollisions(dimensions);
    }

    @Override
    public void setIndexPublicationGate(Predicate<ShipHandle> gate) {
        adapter.setIndexPublicationGate(gate);
    }

    @Override
    public void setTransferIndexPublicationGate(Predicate<ShipHandle> gate) {
        adapter.setTransferIndexPublicationGate(gate);
    }

    @Override
    public void onBlockReplacement(BiConsumer<ShipKey, BlockCell> listener) {
        adapter.onBlockReplacement(listener);
    }

    @Override
    public boolean retireDeleted(long engineId) {
        return adapter.retireDeleted(engineId);
    }

    @Override
    public List<String> physicsResidencyReport() {
        return adapter.physicsResidencyReport();
    }

    @Override
    public Optional<FlightProbeSample> lastFlightProbe(ShipHandle handle) {
        return adapter.lastFlightProbe(handle);
    }

    @Override
    public DecompressionEntityPort entityEffects() {
        return adapter.entityEffects();
    }

    @Override
    public CollisionStepRing collisionWitnessSteps() {
        return adapter.collisionWitnessSteps();
    }

    @Override
    public CollisionGeometryPort collisionGeometry() {
        return geometry;
    }

    @Override
    public CollisionMaterialPort collisionMaterials() {
        return geometry;
    }

    @Override
    public CollisionBodyPort collisionRangeBodies() {
        return new VsCollisionBodies(server, adapter);
    }

    @Override
    public ShipConstructionPort construction() {
        return new VsShipConstruction(server, fixture, adapter);
    }

    @Override
    public ShipPlates plates() {
        return plates;
    }

    @Override
    public boolean inShipyard(ServerLevel level, BlockPos pos) {
        return adapter.inShipyard(level, pos);
    }
}
