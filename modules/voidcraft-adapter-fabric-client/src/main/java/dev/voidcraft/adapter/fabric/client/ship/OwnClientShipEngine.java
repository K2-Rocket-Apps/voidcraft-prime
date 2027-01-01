package dev.voidcraft.adapter.fabric.client.ship;

import dev.voidcraft.adapter.engine.client.draw.WarpRenderMatrix;
import dev.voidcraft.adapter.engine.client.net.ClientShipStore;
import dev.voidcraft.client.space.HullBox;
import dev.voidcraft.contract.warp.WarpRenderMotion;
import dev.voidcraft.model.hull.HullPose;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
import java.util.function.LongPredicate;
import java.util.function.LongSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** A private level is addressed by ship identity. Matching coordinates in another level are unrelated. */
final class OwnClientShipEngine implements ClientShipEngine {
    private record View(long number, ClientLevel level, ClientDeck deck, ModelPoint centre, LongSet columns) {
    }

    private final Map<ShipId, View> views = new TreeMap<>();
    private final Map<Level, ShipId> levels = new IdentityHashMap<>();
    private final Map<Integer, ShipId> carriers = new HashMap<>();
    private final Map<ShipId, WarpRenderMotion> motions = new HashMap<>();
    private ClientShipStore ships;
    private ClientLevel host;
    private LongPredicate hidden = number -> false;
    private BooleanSupplier anyHidden = () -> false;
    private LongPredicate far = number -> false;
    private LongSupplier clock = System::nanoTime;
    private ShipId departing;
    private HullPose departure;

    void connect(ClientLevel world, ClientShipStore store) {
        Objects.requireNonNull(world);
        Objects.requireNonNull(store);
        disconnect();
        host = world;
        ships = store;
    }

    void disconnect() {
        views.clear();
        levels.clear();
        motions.clear();
        carriers.clear();
        forgetWarpPlace();
        ships = null;
        host = null;
    }

    void publish(ShipId id, ClientLevel level, ClientDeck deck, ModelPoint centre, LongSet columns) {
        if (host == null || level == host || level == null || !id.equals(levels.getOrDefault(level, id))) {
            throw new IllegalArgumentException("A deck must have its own connected level");
        }
        var hull = ships.view(id).orElseThrow();
        var view = new View(hull.number(), level, Objects.requireNonNull(deck), Objects.requireNonNull(centre),
                LongSets.unmodifiable(new it.unimi.dsi.fastutil.longs.LongOpenHashSet(columns)));
        var previous = views.put(id, view);
        if (previous != null) {
            levels.remove(previous.level());
        }
        levels.put(level, id);
    }

    void remove(ShipId id) {
        var removed = views.remove(id);
        if (removed != null) {
            levels.remove(removed.level());
        }
        carriers.values().removeIf(id::equals);
        motions.remove(id);
        if (id.equals(departing)) {
            forgetWarpPlace();
        }
    }

    void supports(int entity, Optional<ShipId> id) {
        if (id.isPresent()) {
            carriers.put(entity, id.orElseThrow());
        } else {
            carriers.remove(entity);
        }
    }

    private Optional<View> view(Level level, long number) {
        if (ships == null || level != host && !levels.containsKey(level)) {
            return Optional.empty();
        }
        return ships.permanent(number).filter(id -> level == host || id.equals(levels.get(level))).map(views::get);
    }

    private Matrix4dc drawn(ShipId id, View view) {
        var pose = view.deck().drawn();
        var motion = motions.get(id);
        if (motion != null) {
            var offsets = motion.at(clock.getAsLong());
            if (offsets != null) {
                if (motion.holdsThroughJump() && id.equals(departing)) {
                    pose = departure;
                }
                return WarpRenderMatrix.toWorld(new Vector3d(pose.px(), pose.py(), pose.pz()), ClientDeck.pivot(),
                        ClientDeck.rotation(pose), new Vector3d(1), offsets, new Matrix4d());
            }
        }
        return ClientDeck.matrix(pose);
    }

    @Override
    public Optional<Matrix4dc> renderShipToWorld(Level level, long shipId) {
        return view(level, shipId).map(v -> drawn(ships.permanent(shipId).orElseThrow(), v));
    }

    @Override
    public Optional<Matrix4dc> tickShipToWorld(Level level, long shipId) {
        return view(level, shipId).map(v -> ClientDeck.matrix(v.deck().tick()));
    }

    @Override
    public Optional<Vector3d> worldVelocityAt(Level level, long shipId, double x, double y, double z) {
        return view(level, shipId).map(v -> v.deck().velocity(x, y, z));
    }

    @Override
    public Optional<BlockRegion> blockExtent(Level level, long shipId) {
        return view(level, shipId).map(v -> {
            var e = v.deck().extent();
            return BlockRegion.between(new BlockCell(e.minX(), e.minY(), e.minZ()),
                    new BlockCell(e.maxX(), e.maxY(), e.maxZ()));
        });
    }

    @Override
    public boolean isLoaded(Level level, long shipId) {
        return view(level, shipId).isPresent();
    }

    @Override
    public Optional<ClientLevel> storageLevel(ClientLevel world, long shipId) {
        return view(world, shipId).map(View::level);
    }

    @Override
    public Optional<Long> shipOwningPlacedBlock(Level level, BlockPos placement) {
        return Optional.ofNullable(levels.get(level)).map(views::get)
                .filter(v -> v.deck().extent().contains(placement.getX(), placement.getY(), placement.getZ()))
                .map(View::number);
    }

    private Optional<View> carried(Entity entity) {
        return entity.level() == host ? Optional.ofNullable(carriers.get(entity.getId())).map(views::get)
                : Optional.empty();
    }

    @Override
    public Optional<Long> shipCarrying(Entity entity) {
        return carried(entity).map(View::number);
    }

    @Override
    public Optional<Motion> carryingMotion(Entity entity) {
        return carried(entity).map(v -> {
            var c = v.deck().tick().toWorld(v.centre());
            return new Motion(v.number(), new Vector3d(c.x(), c.y(), c.z()), v.deck().velocity(c.x(), c.y(), c.z()));
        });
    }

    @Override
    public Optional<Touch> touching(Level level, AABB box) {
        if (level == host && host != null) {
            for (var v : views.values()) {
                var hit = v.deck().touch(v.level(), box);
                if (hit.isPresent()) {
                    var p = hit.orElseThrow();
                    var velocity = v.deck().velocity(p.x(), p.y(), p.z()).mul(0.05);
                    return Optional.of(new Touch(v.number(), velocity.x, velocity.y, velocity.z));
                }
            }
        }
        return Optional.empty();
    }

    @Override
    public void visitDrawnShips(Level level, DrawnShipVisitor visitor) {
        if (level != host) {
            return;
        }
        for (var entry : views.entrySet()) {
            var v = entry.getValue();
            var deck = v.level();
            if (!hides(v.number()) && !far.test(v.number())
                    && !visitor.visit(drawn(entry.getKey(), v), v.deck().bounds(),
                            pos -> deck.getChunkSource().hasChunk(pos.getX() >> 4, pos.getZ() >> 4)
                                    ? deck.getBlockState(pos).getVisualShape(deck, pos, CollisionContext.empty())
                                    : Shapes.empty())) {
                break;
            }
        }
    }

    @Override
    public void hideShips(LongPredicate hiddenShips, BooleanSupplier anyHiddenNow) {
        hidden = Objects.requireNonNull(hiddenShips);
        anyHidden = Objects.requireNonNull(anyHiddenNow);
    }

    @Override
    public void refreshHiddenShips() {
        // Visibility predicates are evaluated at the point of use, never cached per ship.
    }

    @Override
    public boolean hides(long shipId) {
        return anyHidden.getAsBoolean() && hidden.test(shipId);
    }

    @Override
    public boolean hidesBlock(Level level, BlockPos pos) {
        return shipOwningPlacedBlock(level, pos).filter(this::hides).isPresent();
    }

    @Override
    public boolean hidesEntity(Entity entity) {
        return !(entity instanceof net.minecraft.client.player.LocalPlayer)
                && shipCarrying(entity).filter(this::hides).isPresent();
    }

    @Override
    public boolean hidesPoint(Level level, double x, double y, double z) {
        if (!anyHidden.getAsBoolean()) {
            return false;
        }
        if (level != host) {
            return hidesBlock(level, BlockPos.containing(x, y, z));
        }
        return shipsNear(level, x, y, z, 0).stream().anyMatch(hidden::test);
    }

    @Override
    public String hidingDiagnostics() {
        return "Hidden hulls " + views.values().stream().filter(v -> hides(v.number())).count() + "/" + views.size();
    }

    @Override
    public OptionalLong releaseFromTeleportedShip(Entity entity) {
        return OptionalLong.empty();
    }

    @Override
    public List<String> describeShips(Minecraft client) {
        if (client.level == null || client.level != host) {
            return List.of();
        }
        return views.values().stream().map(v -> v.number() + " tick " + v.deck().tick().pivot()
                + " drawn " + v.deck().drawn().pivot()).toList();
    }

    @Override
    public Optional<Long> shipAt(Level level, double x, double y, double z) {
        return shipsNear(level, x, y, z, 0).stream().findFirst();
    }

    @Override
    public void installDrawnFar(LongPredicate drawnFar) {
        far = Objects.requireNonNull(drawnFar);
    }

    @Override
    public boolean nearHullLoaded(Level level, long shipId) {
        return nearHullCoverage(level, shipId) == 1.0;
    }

    @Override
    public double nearHullCoverage(Level level, long shipId) {
        return view(level, shipId).map(v -> coverage(v.columns(), column -> v.level().getChunkSource()
                .hasChunk(ChunkPos.getX(column), ChunkPos.getZ(column))))
                .orElse(0.0);
    }

    static double coverage(LongSet columns, LongPredicate resident) {
        if (columns.isEmpty()) {
            return 0.0;
        }
        int count = 0;
        for (var it = columns.iterator(); it.hasNext(); ) {
            if (resident.test(it.nextLong())) {
                count++;
            }
        }
        return (double) count / columns.size();
    }

    boolean hasSupport(int entity) {
        return carriers.containsKey(entity);
    }

    @Override
    public List<HullBox> nearbyHulls(Level level, Vec3 at, double reach) {
        return shipsNear(level, at.x, at.y, at.z, reach).stream().filter(id -> !hides(id)).map(id -> {
            var v = view(level, id).orElseThrow();
            var b = v.deck().bounds();
            var inverse = renderShipToWorld(level, id).orElseThrow().invert(new Matrix4d());
            return new HullBox(inverse, b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ);
        }).toList();
    }

    @Override
    public List<Long> shipsNear(Level level, double x, double y, double z, double within) {
        if (level != host || within < 0) {
            return List.of();
        }
        return views.values().stream().filter(v -> v.deck().distanceSquared(x, y, z) <= within * within)
                .map(View::number).toList();
    }

    @Override
    public LongSet activeColumns(Level level, long shipId) {
        return view(level, shipId).map(View::columns).orElse(LongSets.EMPTY_SET);
    }

    @Override
    public void rememberWarpPlace(Level level, long shipId) {
        forgetWarpPlace();
        view(level, shipId).ifPresent(v -> {
            departing = ships.permanent(shipId).orElseThrow();
            departure = v.deck().drawn();
        });
    }

    @Override
    public void forgetWarpPlace() {
        departing = null;
        departure = null;
    }

    @Override
    public boolean startWarp(Level level, long shipId, WarpRenderMotion motion) {
        if (!isLoaded(level, shipId)) {
            return false;
        }
        motions.put(ships.permanent(shipId).orElseThrow(), Objects.requireNonNull(motion));
        return true;
    }

    @Override
    public void warpClock(LongSupplier frame) {
        clock = Objects.requireNonNull(frame);
    }

    @Override
    public Optional<Matrix4dc> restShipToWorld(Level level, long shipId) {
        return view(level, shipId).map(v -> ClientDeck.matrix(v.deck().drawn()));
    }

    @Override
    public boolean warpMoving(long shipId) {
        return ships != null && ships.permanent(shipId).filter(motions::containsKey).isPresent();
    }

    @Override
    public void tidyWarpMotions(Level level) {
        if (level == host && !motions.isEmpty()) {
            long now = clock.getAsLong();
            motions.entrySet().removeIf(e -> !views.containsKey(e.getKey()) || e.getValue().at(now) == null);
        }
    }

    @Override
    public void clearWarpMotions(Level level) {
        if (level == host) {
            motions.clear();
        }
    }

    @Override
    public Matrix4d warpToWorld(Vector3dc position, Vector3dc pivot, Quaterniondc rotation, Vector3dc scale,
            double[] offsets, Matrix4d dest) {
        return WarpRenderMatrix.toWorld(position, pivot, rotation, scale, offsets, dest);
    }
}
