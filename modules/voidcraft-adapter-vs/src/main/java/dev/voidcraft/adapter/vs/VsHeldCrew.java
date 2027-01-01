package dev.voidcraft.adapter.vs;

import dev.voidcraft.domain.gravity.CrewFooting;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Consumer;
import java.util.function.Function;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.api.ValkyrienSkies;
import org.valkyrienskies.mod.common.util.IEntityDraggingInformationProvider;

/**
 * ADR-0079 Amendment 8: what Valkyrien Skies does for the crew it carries, done for the crew an artificial gravity
 * field holds. Its dragger is switched off for them ({@link VsEntityDragging#forget}), so it takes them for people who
 * are aboard nothing: what they dropped, threw or left behind when they died stayed where it was while she flew on,
 * and a player who logged out aboard came back to an empty place in the sky.
 *
 * <p>The composition root names the hook that knows who is held. Server thread only.
 */
public final class VsHeldCrew {

    /** Valkyrien Skies' own four tags: it reads them back, under its own setting, when the player returns. */
    private static final String SHIP = "LastShipId";
    private static final String X = "RelativeShipX";
    private static final String Y = "RelativeShipY";
    private static final String Z = "RelativeShipZ";
    /** Ours beside them: the point is their feet on her deck, whichever way up she is by the time they return. */
    private static final String ON_DECK = "voidcraft:on_deck";
    private static final double SAME_PLACE = 1e-3;

    /** Told of a player loaded where a field held them. */
    @FunctionalInterface
    public interface Returning {

        /**
         * @param player the player, being loaded
         * @param ship the engine id of the ship they are aboard
         * @param feet their feet in her frame
         */
        void aboard(ServerPlayer player, long ship, ModelPoint feet);
    }

    private static volatile Function<ServerPlayer, Optional<CrewFooting>> held = player -> Optional.empty();
    private static volatile Consumer<MinecraftServer> placing = server -> { };
    private static volatile Returning returning = (player, ship, feet) -> { };

    private VsHeldCrew() {
    }

    /**
     * @param holding what holds a player, the dying and the leaving included
     * @param placed puts the server's copy of every held player where their ship now has them
     * @param returned keeps a player loaded aboard a ship where they are on her until their client is ready
     */
    public static void heldBy(Function<ServerPlayer, Optional<CrewFooting>> holding, Consumer<MinecraftServer> placed,
            Returning returned) {
        held = Objects.requireNonNull(holding, "holding");
        placing = Objects.requireNonNull(placed, "placed");
        returning = Objects.requireNonNull(returned, "returned");
    }

    /**
     * Valkyrien Skies has moved its ships for this tick, and with them everybody it carries itself.
     *
     * @param server the server
     */
    public static void shipsMoved(MinecraftServer server) {
        placing.accept(server);
    }

    /** Forgets the hook, once the server has stopped and every player is saved. */
    public static void clear() {
        held = player -> Optional.empty();
        placing = server -> { };
        returning = (player, ship, feet) -> { };
    }

    /** What holds an entity on this server. */
    static Optional<CrewFooting> holding(Entity entity) {
        return entity instanceof ServerPlayer player ? held.apply(player) : Optional.empty();
    }

    /**
     * An item a held player dropped starts its life carried by her, as Valkyrien Skies starts one dropped by the crew
     * it carries.
     *
     * @param crew who dropped it
     * @param item the item, null when nothing was dropped
     */
    public static void dropped(Entity crew, Entity item) {
        if (item instanceof IEntityDraggingInformationProvider provider) {
            Ship ship = shipHolding(crew);
            if (ship != null) {
                provider.vs$dragImmediately(ship);
            }
        }
    }

    /**
     * A projectile a held player let fly has her velocity at that point as well as its own.
     *
     * @param crew who shot or threw it, null when nobody did
     * @param projectile the projectile, before its first tick
     */
    public static void launched(Entity crew, Entity projectile) {
        Ship ship = crew == null ? null : shipHolding(crew);
        if (ship == null) {
            return;
        }
        Vector3d arm = new Vector3d(projectile.getX(), projectile.getY(), projectile.getZ())
                .sub(ship.getTransform().getPositionInWorld());
        Vector3d perTick = ship.getAngularVelocity().cross(arm, new Vector3d()).add(ship.getVelocity()).mul(0.05);
        projectile.push(perTick.x, perTick.y, perTick.z);
    }

    /**
     * Saves where on her deck a held player stands.
     *
     * @param player the player being saved
     * @param tag their data
     */
    public static void save(ServerPlayer player, CompoundTag tag) {
        // Native dragging rules out a second shove on a projectile. A save still needs the accepted deck feet.
        Optional<CrewFooting> hold = holding(player);
        if (hold.isEmpty()) {
            return;
        }
        Ship ship = ValkyrienSkies.getShipById(player.level(), hold.get().ship());
        if (ship == null) {
            return;
        }
        Vector3d feet = feet(hold.get(), ship, player);
        tag.putLong(SHIP, ship.getId());
        tag.putDouble(X, feet.x);
        tag.putDouble(Y, feet.y);
        tag.putDouble(Z, feet.z);
        tag.putBoolean(ON_DECK, true);
    }

    /**
     * After Valkyrien Skies has put a returning player at the point saved: turns it into the place of someone standing
     * on her deck there. Does nothing when it left them where they were (its setting is off, or the ship is gone).
     *
     * <p>Somebody whose ship has left for another world is put back where they were saved, whether her field held them
     * or Valkyrien Skies carried them: it looks her up in every world and never asks which one she is in, so they stood
     * at her place there, in the world she had left.
     *
     * @param player the player being loaded
     * @param tag their data
     */
    public static void load(ServerPlayer player, CompoundTag tag) {
        if (!tag.contains(SHIP)) {
            return;
        }
        Ship ship = ValkyrienSkies.getShipById(player.level(), tag.getLong(SHIP));
        if (ship == null) {
            return;
        }
        if (!isIn(ship, savedIn(player.server, tag))) {
            ListTag at = tag.getList("Pos", Tag.TAG_DOUBLE);
            player.setPos(at.getDouble(0), at.getDouble(1), at.getDouble(2));
            return;
        }
        if (!tag.getBoolean(ON_DECK)) {
            return;
        }
        Vector3d feet = new Vector3d(tag.getDouble(X), tag.getDouble(Y), tag.getDouble(Z));
        Vector3d put = ship.getShipToWorld().transformPosition(feet, new Vector3d());
        if (player.position().distanceToSqr(new Vec3(put.x, put.y, put.z)) > SAME_PLACE) {
            return;
        }
        double eye = player.getEyeHeight();
        Vector3d eyes = ship.getShipToWorld().transformPosition(new Vector3d(feet).add(0, eye, 0));
        player.setPos(eyes.x, eyes.y - eye, eyes.z);
        returning.aboard(player, ship.getId(), new ModelPoint(feet.x, feet.y, feet.z));
    }

    /**
     * The world a player was saved in, null when there is none of that name any more. Not {@code player.level()}:
     * vanilla loads everybody in the Overworld and sets their own world afterwards.
     */
    private static ServerLevel savedIn(MinecraftServer server, CompoundTag tag) {
        ResourceLocation name = ResourceLocation.tryParse(tag.getString("Dimension"));
        return name == null ? null : server.getLevel(ResourceKey.create(Registries.DIMENSION, name));
    }

    private static boolean isIn(Ship ship, ServerLevel level) {
        return level != null && ValkyrienSkies.api().getDimensionId(level).equals(ship.getChunkClaimDimension());
    }

    /** The ship whose field holds an entity, null when none does or Valkyrien Skies already carries it. */
    private static Ship shipHolding(Entity entity) {
        Optional<CrewFooting> hold = holding(entity);
        if (hold.isEmpty() || VsEntityDragging.carrier(entity).equals(OptionalLong.of(hold.get().ship()))) {
            return null;
        }
        return ValkyrienSkies.getShipById(entity.level(), hold.get().ship());
    }

    /** The feet in her frame of somebody her field holds. */
    static Vector3d feet(CrewFooting hold, Ship ship, Entity body) {
        return feet(hold, ship.getWorldToShip(), new Vector3d(body.getX(), body.getEyeY(), body.getZ()),
                body.getEyeHeight());
    }

    /**
     * @param hold her field's hold on them
     * @param worldToShip her transform now
     * @param eyes their eyes in the world: they hang from there, along her up
     * @param eyeHeight how high their eyes are above their feet
     * @return their feet in her frame
     */
    static Vector3d feet(CrewFooting hold, Matrix4dc worldToShip, Vector3dc eyes, double eyeHeight) {
        return hold.feet().map(at -> new Vector3d(at.x(), at.y(), at.z()))
                .orElseGet(() -> worldToShip.transformPosition(eyes, new Vector3d()).sub(0, eyeHeight, 0));
    }
}
