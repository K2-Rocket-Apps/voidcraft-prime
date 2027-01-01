package dev.voidcraft.bootstrap.engine.own;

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
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.persistence.hull.ShipHeader;
import java.util.ArrayList;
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
 * The world binding starts from the save index, before the first private level is admitted.
 * Inactive packages have stable identities and poses, never an interactive body in the host level.
 */
final class OwnShipWorld implements ShipWorld, CrewHold {
    private final StoredFleet fleet;
    private final StoredShipPorts ports;
    private final StoredPlates plates;
    private final OwnMaterials materials;
    private final StoredRange range = new StoredRange();
    private final List<BiConsumer<ShipKey, BlockCell>> replacements = new ArrayList<>();
    private Predicate<ShipHandle> publication;
    private Predicate<ShipHandle> transferPublication;
    private TickStamp stamp = new TickStamp(0);

    OwnShipWorld(MinecraftServer server, StoredFleet fleet) {
        this.fleet = fleet;
        ports = new StoredShipPorts(fleet);
        plates = new StoredPlates(fleet);
        materials = new OwnMaterials(server, fleet);
    }

    private static IllegalStateException noTransfer() {
        return new IllegalStateException("Ship transfers are unavailable in the flight prototype");
    }

    @Override
    public Optional<ShipKey> shipHolding(ServerPlayer player) {
        return Optional.empty();
    }

    @Override
    public Optional<ModelPoint> feetAboard(ServerPlayer player) {
        return Optional.empty();
    }

    @Override
    public String lastReason(ServerPlayer player) {
        return "No loaded deck";
    }

    @Override
    public void putAboard(ServerPlayer player, ShipKey ship, ModelPoint feet) {
        throw new IllegalArgumentException("No loaded deck for " + ship);
    }

    @Override
    public boolean holds(ServerPlayer player) {
        return shipHolding(player).isPresent();
    }

    @Override
    public Optional<CrewHold> crewSupport() {
        return Optional.of(this);
    }

    @Override
    public ShipDirectory directory() {
        return fleet;
    }

    @Override
    public ShipStatePort state() {
        return ports;
    }

    @Override
    public ShipBlockPort blocks() {
        return ports;
    }

    @Override
    public ShipPhysicsPort physics() {
        return ports;
    }

    @Override
    public ShipLifecyclePort lifecycle() {
        return ports;
    }

    @Override
    public ShipLocatorPort locator() {
        return ports;
    }

    @Override
    public ShipProximityPort proximity() {
        return ports;
    }

    @Override
    public TickStamp tick() {
        return stamp;
    }

    @Override
    public Optional<ShipKey> shipCarrying(ServerPlayer player) {
        return shipHolding(player);
    }

    @Override
    public Optional<ShipKey> shipMountedBy(ServerPlayer player) {
        return Optional.empty();
    }

    @Override
    public boolean touchesShip(ServerPlayer player, double margin) {
        return false;
    }

    @Override
    public boolean insidePendingShip(ServerPlayer player) {
        return false;
    }

    @Override
    public List<DormantHull> dormantHulls() {
        return fleet.distant();
    }

    @Override
    public boolean fencedForMove(ShipKey ship) {
        return false;
    }

    @Override
    public Optional<Long> savedEngineIdOf(ShipKey ship) {
        return fleet.byKey(ship).map(ShipHeader::number);
    }

    @Override
    public Optional<Set<Long>> engineIds() {
        return Optional.of(knownEngineIds());
    }

    @Override
    public void watchDeparture(ShipKey ship) {
        throw noTransfer();
    }

    @Override
    public Optional<Long> engineIdFor(ShipKey ship) {
        return savedEngineIdOf(ship);
    }

    @Override
    public Optional<ShipHandle> handleForEngineId(long engineId) {
        return fleet.key(engineId).flatMap(key -> fleet.resolve(key).value());
    }

    @Override
    public Optional<ShipKey> shipKeyForEngine(long engineId) {
        return fleet.key(engineId);
    }

    @Override
    public Set<Long> knownEngineIds() {
        return fleet.numbers();
    }

    @Override
    public Optional<String> nameOf(ShipKey ship) {
        return fleet.byKey(ship).map(ShipHeader::name).filter(name -> !name.isBlank());
    }

    @Override
    public void runProjectedStateMutation(Runnable mutation) {
        mutation.run();
    }

    @Override
    public void forgetCarrier(Entity entity) {
        // A stored hull has no support association with a live entity.
    }

    @Override
    public void setPlayerInteractionPoses(BiFunction<ServerPlayer, ShipHandle, PlayerInteractionPose> source) {
        throw new IllegalStateException("Interaction poses belong to deck support");
    }

    @Override
    public ShipTransferPort transfers() {
        throw noTransfer();
    }

    @Override
    public ShipSavedTransferPort savedTransfers() {
        throw noTransfer();
    }

    @Override
    public Optional<String> savedBindingOf(ShipKey ship) {
        return fleet.byKey(ship).map(h -> h.id().toString());
    }

    @Override
    public void persistIdentities() {
        // All identities in this catalog have already been read from durable headers.
    }

    @Override
    public ShipHandle beginWarpMove(ShipHandle handle, Motion target) {
        throw noTransfer();
    }

    @Override
    public Optional<ShipFrame> settleWarpMove(ShipHandle fenced, DimensionKey expected) {
        throw noTransfer();
    }

    @Override
    public ShipHandle beginDeveloperRelocation(ShipHandle handle, Motion target) {
        throw noTransfer();
    }

    @Override
    public Optional<ShipFrame> settleDeveloperRelocation(ShipHandle fenced, DimensionKey expected,
            boolean anyDimension) {
        throw noTransfer();
    }

    @Override
    public void placeForFixture(ShipHandle handle, Motion target) {
        throw new IllegalArgumentException("No active fixture for " + handle);
    }

    @Override
    public boolean heldStill(ShipKey ship) {
        return false;
    }

    @Override
    public ShipLoad keepLoaded(ShipKey ship, ShipLoad.Box box) {
        if (!fleet.resolve(ship).isAvailable()) {
            throw new IllegalArgumentException("No resident ship level for " + ship);
        }
        return ShipLoad.resident();
    }

    @Override
    public boolean holdStill(ShipKey ship, HoldOwner owner, boolean still) {
        return false;
    }

    @Override
    public boolean holdForCrew(ShipKey ship, boolean still) {
        throw noTransfer();
    }

    @Override
    public void beginTick(long serverTick) {
        stamp = new TickStamp(serverTick);
    }

    @Override
    public void reconcileLifecycle() {
        // The stored catalog is immutable. It has no pending admissions to reconcile.
    }

    @Override
    public void watchCollisions(Set<CollisionDimension> dimensions) {
        throw new IllegalStateException("The solver supplies its own crash contacts");
    }

    @Override
    public void setIndexPublicationGate(Predicate<ShipHandle> gate) {
        publication = Objects.requireNonNull(gate);
    }

    @Override
    public void setTransferIndexPublicationGate(Predicate<ShipHandle> gate) {
        transferPublication = Objects.requireNonNull(gate);
    }

    @Override
    public void onBlockReplacement(BiConsumer<ShipKey, BlockCell> listener) {
        replacements.add(Objects.requireNonNull(listener));
    }

    @Override
    public boolean retireDeleted(long engineId) {
        return false;
    }

    @Override
    public List<String> physicsResidencyReport() {
        return List.of("Stored hulls " + fleet.numbers().size(), "Active hulls " + fleet.activeShips().size());
    }

    @Override
    public Optional<FlightProbeSample> lastFlightProbe(ShipHandle handle) {
        return Optional.empty();
    }

    @Override
    public DecompressionEntityPort entityEffects() {
        return ports;
    }

    @Override
    public CollisionStepRing collisionWitnessSteps() {
        throw new IllegalStateException("The solver supplies its own crash contacts");
    }

    @Override
    public CollisionGeometryPort collisionGeometry() {
        throw new IllegalStateException("The solver supplies its own crash contacts");
    }

    @Override
    public CollisionMaterialPort collisionMaterials() {
        return materials;
    }

    @Override
    public CollisionBodyPort collisionRangeBodies() {
        return range;
    }

    @Override
    public ShipConstructionPort construction() {
        return plates;
    }

    @Override
    public ShipPlates plates() {
        return plates;
    }

    @Override
    public boolean inShipyard(ServerLevel level, BlockPos pos) {
        return false;
    }
}
