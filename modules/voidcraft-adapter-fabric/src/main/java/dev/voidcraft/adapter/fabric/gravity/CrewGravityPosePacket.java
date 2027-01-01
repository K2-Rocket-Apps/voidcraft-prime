package dev.voidcraft.adapter.fabric.gravity;

import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;
import java.util.function.BiConsumer;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Issue #513: a held player's client tells the server where their feet are in the ship's own frame, every
 * tick it holds them, after its movement packet.
 *
 * <p>ADR-0079's held player is simulated in her frame and placed in the world through the client's own view
 * of her transform, which lags the server's by the round trip. The server used to take that world point and
 * read it back into her frame through its <i>current</i> transform, so under way it found the feet her speed
 * times that lag aft of where they were: off her bridge deck at 50 m/s on the Endeavour, and off a capital
 * hull's at 200. The feet in her frame are the client's own simulation state and lag nothing.
 *
 * <p>What the server does with it is {@code CrewGravityHook}'s: believed only for the ship it last told the
 * client holds them, only within her motion over a lag allowance of the world position the client sent
 * ({@code CrewGravityService.poseAgrees}), and the hold is still the field's own rule at those feet.
 */
public final class CrewGravityPosePacket {

    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "crew_gravity_pose");

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/gravity");

    /**
     * One report.
     *
     * @param shipId the Valkyrien Skies id of the ship whose field the client holds them in
     * @param feet their feet, in her frame
     * @param moves how many server position packets the client has handled on this connection: a report made
     *     before the client heard of a server move describes where it was, not where the server put it
     * @param grounded whether the local collision with the deck left them standing
     */
    public record Pose(long shipId, ModelPoint feet, long moves, boolean grounded) {

        /** A report from before the deck contact flag cannot establish a take-off. */
        public Pose(long shipId, ModelPoint feet, long moves) {
            this(shipId, feet, moves, false);
        }

        public Pose {
            Objects.requireNonNull(feet, "feet");
            if (shipId == 0L) {
                throw new IllegalArgumentException("a pose names a ship");
            }
            if (moves < 0L) {
                throw new IllegalArgumentException("a move count is not negative");
            }
        }
    }

    /**
     * How often a held player's client reports (chasestage, 2026-12-30): every tick while their feet move in her frame
     * or the world carries them (she is under way), at once on another ship or a server move, and otherwise every
     * {@link #KEEP_TICKS} ticks, inside the server's freshness ({@code CrewGravityHook.POSE_FRESH_TICKS}, 4). Standing
     * still on a ship at rest, the server's own reading of their world position finds the same feet, so nothing is
     * lost; each report it takes in costs it a log line on its network thread.
     */
    public static final class Pace {

        /** The longest a report waits while nothing moves, ticks. */
        public static final int KEEP_TICKS = 3;
        /** Less than this, metres, is standing still. */
        static final double STILL_METRES = 1.0e-3;

        private Pose last;
        private double x;
        private double y;
        private double z;
        private long tick;

        /**
         * @param pose this tick's report
         * @param worldX their feet in the world, as the client has them
         * @param worldY their feet in the world
         * @param worldZ their feet in the world
         * @param now the client's tick
         * @return whether it is sent; when it is, it is the last sent
         */
        public boolean due(Pose pose, double worldX, double worldY, double worldZ, long now) {
            Objects.requireNonNull(pose, "pose");
            boolean due = last == null || last.shipId() != pose.shipId() || last.moves() != pose.moves()
                    || last.grounded() != pose.grounded()
                    || now - tick >= KEEP_TICKS || now < tick
                    || moved(last.feet().x() - pose.feet().x(), last.feet().y() - pose.feet().y(),
                            last.feet().z() - pose.feet().z())
                    || moved(x - worldX, y - worldY, z - worldZ);
            if (due) {
                last = pose;
                x = worldX;
                y = worldY;
                z = worldZ;
                tick = now;
            }
            return due;
        }

        private static boolean moved(double dx, double dy, double dz) {
            return dx * dx + dy * dy + dz * dz > STILL_METRES * STILL_METRES;
        }

        /** The hold ended: the next report goes at once. */
        public void reset() {
            last = null;
        }
    }

    private CrewGravityPosePacket() {
    }

    public static void write(FriendlyByteBuf buf, Pose pose) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(pose, "pose");
        buf.writeLong(pose.shipId());
        buf.writeDouble(pose.feet().x());
        buf.writeDouble(pose.feet().y());
        buf.writeDouble(pose.feet().z());
        buf.writeVarLong(pose.moves());
        buf.writeBoolean(pose.grounded());
    }

    /**
     * @throws IllegalArgumentException for no ship or feet that are not a finite point
     */
    public static Pose read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        long shipId = buf.readLong();
        double x = buf.readDouble();
        double y = buf.readDouble();
        double z = buf.readDouble();
        long moves = buf.readVarLong();
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw new IllegalArgumentException("a pose's feet must be a finite point");
        }
        return new Pose(shipId, new ModelPoint(x, y, z), moves, buf.isReadable() && buf.readBoolean());
    }

    /**
     * Registers the server's receiver. Each report is handed to the server thread in arrival order, behind
     * the movement packet the client sent just before it, which vanilla queues the same way.
     *
     * @param receiver what to do with a report, on the server thread
     */
    public static void registerServer(BiConsumer<ServerPlayer, Pose> receiver) {
        Objects.requireNonNull(receiver, "receiver");
        ServerPlayNetworking.registerGlobalReceiver(CHANNEL, (server, player, handler, buf, responder) -> {
            Pose pose;
            try {
                pose = read(buf);
            } catch (RuntimeException malformed) {
                LOGGER.debug("Issue #513: a malformed crew pose from {} was dropped: {}", player.getGameProfile()
                        .getName(), malformed.getMessage());
                return;
            }
            server.execute(() -> receiver.accept(player, pose));
        });
    }
}
