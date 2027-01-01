package dev.voidcraft.adapter.fabric.client.ship;

import dev.voidcraft.adapter.engine.client.net.ClientShipStore;
import dev.voidcraft.adapter.fabric.client.gravity.CrewGravityClient;
import dev.voidcraft.adapter.fabric.gravity.CrewGravityPacket;
import dev.voidcraft.model.hull.CellBox;
import dev.voidcraft.model.hull.HullView;
import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.trial.ScriptedPlate;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;

/** Opt-in local client physics check, with a real player and an isolated deck. Never run on a live server. */
public final class AboardTrial {
    private static final ShipId ID = new ShipId(1048, 1);
    private static final BlockPos BASE = ScriptedPlate.BASE;
    private static final CellBox EXTENT = new CellBox(BASE.getX() - 16, BASE.getY() - 1, BASE.getZ() - 16,
            BASE.getX() + 15, BASE.getY() + 8, BASE.getZ() + 15);
    private static final ModelPoint FEET = new ModelPoint(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() - 6.5);
    private boolean ran;
    private final NetworkWalk replay = Boolean.getBoolean("voidcraft.trial.network")
            ? new NetworkWalk(ID) : null;

    public static void install() {
        var trial = new AboardTrial();
        ClientTickEvents.END_CLIENT_TICK.register(trial::tick);
        if (trial.replay != null) trial.replay.install();
    }

    private void tick(Minecraft game) {
        var player = game.player;
        if (ran || game.level == null || player == null || game.screen != null || player.isSpectator()
                || player.getAbilities().flying || game.level.getDayTime() != 4000 || player.getY() < 149
                || !player.onGround() || game.getCurrentServer() == null
                || !game.getCurrentServer().ip.startsWith("127.0.0.1:")) return;
        ran = true;
        var host = game.level;
        var engine = (OwnClientShipEngine) ClientShips.engine();
        var at = player.position();
        var speed = player.getDeltaMovement();
        float yaw = player.getYRot();
        float pitch = player.getXRot();
        boolean ground = player.onGround();
        try {
            var store = new ClientShipStore(1);
            if (!store.appear(1, 1,
                    new HullView(ID, 1, 1, 1, 1, EXTENT, Map.of()))) throw new AssertionError("ship identity");
            engine.connect(host, store);
            var deck = new Deck(game, host);
            var floor = BASE.offset(0, -1, -7);
            if (!host.getBlockState(floor).isAir() || deck.getBlockState(floor).isAir()) {
                throw new AssertionError("deck isolation");
            }
            System.out.println("ABOARD isolated columns=" + deck.cache.chunks.size() + " host=air");
            carry(engine, deck, player, false, false);
            carry(engine, deck, player, true, false);
            carry(engine, deck, player, true, true);
            if (!host.getBlockState(floor).isAir()) throw new AssertionError("host changed");
            System.out.println("ABOARD PASS");
            if (replay != null) replay.start();
        } catch (Throwable failure) {
            System.out.println("ABOARD FAIL " + failure);
            failure.printStackTrace();
        } finally {
            CrewGravityClient.reset();
            engine.disconnect();
            player.setPos(at.x, at.y, at.z);
            player.setDeltaMovement(speed);
            player.setYRot(yaw);
            player.setXRot(pitch);
            player.setOnGround(ground);
        }
    }

    private void carry(OwnClientShipEngine engine, Deck deck, LocalPlayer player, boolean walk, boolean slab) {
        CrewGravityClient.reset();
        // The original route along x=0 crosses the half slab at z=-3. The next lane is flat.
        double lane = walk && !slab ? 2 : 0;
        var start = new ModelPoint(FEET.x() + lane, FEET.y(), FEET.z());
        player.setPos(-29.5 + lane, 150, -6.5);
        player.setDeltaMovement(Vec3.ZERO);
        player.setYRot(0);
        player.setXRot(0);
        CrewGravityClient.onServerState(new CrewGravityPacket.Payload(true, 1, Optional.of(start)));
        double forward = 0;
        double drift = 0;
        int grounded = 0;
        int onSlab = 0;
        boolean backDown = false;
        var columns = new LongOpenHashSet(deck.cache.chunks.keySet());
        for (int step = 0; step <= 60; step++) {
            var pose = ScriptedPlate.pose(step);
            engine.publish(ID, deck, new ClientDeck(pose, pose, EXTENT), ShipBand.PIVOT, columns);
            Vec3 input = walk && step >= 2 && step < 28 ? new Vec3(0, 0, 1) : Vec3.ZERO;
            if (!CrewGravityClient.travel(player, input)) throw new AssertionError("released at " + step);
            var status = CrewGravityClient.status().orElseThrow();
            if (walk && !slab && replay != null) {
                replay.record(step, new ModelPoint(status.feetX(), status.feetY(), status.feetZ()), status.onGround());
            }
            forward = status.feetZ() - FEET.z();
            double lift = status.feetY() - start.y();
            double sideways = status.feetX() - start.x();
            drift = Math.max(drift, Math.hypot(sideways, slab ? 0 : lift));
            if (slab) {
                double z = status.feetZ() - BASE.getZ();
                boolean overlaps = z > -3.3 + 1e-6 && z < -1.7 - 1e-6;
                if (lift < -1e-6 || lift > 0.5 + 1e-6 || overlaps && Math.abs(lift - 0.5) > 1e-6) {
                    throw new AssertionError("slab clearance at " + step + " z=" + z + " lift=" + lift);
                }
                if (overlaps && status.onGround()) onSlab++;
                if (z > -1.7 && onSlab > 0 && Math.abs(lift) <= 1e-6 && status.onGround()) backDown = true;
                if (backDown && Math.abs(lift) > 1e-6) throw new AssertionError("rose after leaving the slab");
            }
            if (status.ship() != 1 || !walk && Math.abs(forward) > 1e-6) throw new AssertionError("wrong feet");
            if (status.onGround()) grounded++;
            if (step % 30 == 0) {
                System.out.println("ABOARD walk=" + walk + " step=" + step + " forward=" + forward
                        + " world=" + player.position() + " slab=" + slab + " lift=" + lift);
            }
        }
        System.out.println("ABOARD walk=" + walk + " held=61 grounded=" + grounded + " drift=" + drift);
        if (slab) {
            System.out.println("ABOARD slab grounded=" + onSlab + " returned=" + backDown);
            if (onSlab == 0 || !backDown || forward < 5 || drift > 1e-6) throw new AssertionError("slab movement");
        } else if (grounded < 59 || drift > 1e-6 || walk && forward < 1) {
            throw new AssertionError("deck movement");
        }
    }

    private static final class Deck extends ClientLevel {
        private final Columns cache;

        Deck(Minecraft game, ClientLevel host) {
            super(game.getConnection(), new ClientLevelData(host.getDifficulty(), false, false),
                    host.dimension(), host.dimensionTypeRegistration(), 2, 2, game::getProfiler,
                    game.levelRenderer, false, 0);
            cache = new Columns(this);
            ScriptedPlate.build().forEach((pos, state) -> {
                var chunk = cache.chunks.computeIfAbsent(ChunkPos.asLong(pos),
                        ignored -> new LevelChunk(this, new ChunkPos(pos)));
                chunk.getSection(getSectionIndex(pos.getY())).setBlockState(pos.getX() & 15, pos.getY() & 15,
                        pos.getZ() & 15, state, false);
            });
        }

        @Override public int getMinBuildHeight() { return ShipBand.MIN_Y; }
        @Override public int getHeight() { return ShipBand.HEIGHT; }
        @Override public ClientChunkCache getChunkSource() { return cache == null ? super.getChunkSource() : cache; }
    }

    private static final class Columns extends ClientChunkCache {
        private final Map<Long, LevelChunk> chunks = new HashMap<>();

        Columns(ClientLevel level) {
            super(level, 2);
        }

        @Override public boolean hasChunk(int x, int z) { return chunks.containsKey(ChunkPos.asLong(x, z)); }

        @Override public LevelChunk getChunk(int x, int z, ChunkStatus status, boolean required) {
            var chunk = chunks.get(ChunkPos.asLong(x, z));
            return chunk != null || !required ? chunk : super.getChunk(x, z, status, true);
        }
    }
}
