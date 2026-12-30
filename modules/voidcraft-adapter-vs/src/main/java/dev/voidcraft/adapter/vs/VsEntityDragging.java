package dev.voidcraft.adapter.vs;

import java.util.Objects;
import java.util.OptionalDouble;
import net.minecraft.world.entity.Entity;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.api.ValkyrienSkies;
import org.valkyrienskies.mod.common.util.EntityDraggingInformation;
import org.valkyrienskies.mod.common.util.IEntityDraggingInformationProvider;

/**
 * Issue #39: forgets which ship an entity last stood on. Valkyrien Skies 2.4.11 drags an entity by the change in its
 * last ship's transform between ticks; after that ship is teleported (a planet transfer, or the developer's fixture
 * park) the change is the whole jump, and the entity was flung by it, sweeping its collision box across a million
 * blocks of chunks in one tick (seen live: a 60 s tick and the watchdog). Called when the entity is placed aboard
 * by teleport, and for a few ticks after, so the dragger starts afresh from where it now stands.
 *
 * <p>Issue #43 (ADR-0171 Amendment 9): it drags anyone who stood on her in the last
 * {@link EntityDraggingInformation#TICKS_TO_DRAG_ENTITIES} ticks, aboard or not, on the server and on every client.
 * A player who climbed off her 0.7 s before her warp jump was carried 5,600 km into the corridor with her (seen live,
 * 2026-12-28; one who left 2.3 s before stayed). {@link #forgetTeleported} is therefore called by the dragger itself,
 * after her new transform is in place and before anyone is dragged by it: a teleport drags nobody, and those her
 * move carries are placed by the server ({@code ShipCrewCarrier}).
 */
public final class VsEntityDragging {

    /**
     * The distance, in metres, beyond which a ship is taken to have teleported rather than flown in one tick, and a
     * position report to have been made in another of her frames. Equal to the client guard's
     * ({@code VsClientDragGuard.TELEPORT_METRES}): the fastest a ship flies is a few metres a tick.
     */
    public static final double TELEPORT_METRES = 2_000;

    /**
     * The turn, in degrees, beyond which a ship is taken to have been turned by a teleport rather than flown round in
     * one tick. The hardest any ship turns is the Halcyon's 90 degrees a second, 4.5 a tick, and a client five ticks
     * behind sees 22.5 at once; a warp's ENGAGE turn swings her in place by up to 180 (the Cosco hang, 2026-12-29:
     * 88 degrees, her position unchanged, so nothing counted it a teleport).
     */
    public static final double TELEPORT_DEGREES = 30;

    private VsEntityDragging() { }

    /** Clears the drag state; a later stand on a ship sets it again in the ordinary way. */
    public static void forget(Entity entity) {
        if (!(Objects.requireNonNull(entity, "entity") instanceof IEntityDraggingInformationProvider provider)) {
            return;
        }
        forget(provider.getDraggingInformation());
    }

    private static void forget(EntityDraggingInformation information) {
        information.setLastShipStoodOn(null);
        information.setTicksSinceStoodOnShip(EntityDraggingInformation.TICKS_TO_DRAG_ENTITIES);
        information.setAddedMovementLastTick(new Vector3d());
        information.setAddedYawRotLastTick(0);
        information.setRelativePositionOnShip(null);
        information.setServerRelativePlayerPosition(null);
    }

    /**
     * Whether two positions are further apart than any ship flies in a tick.
     *
     * @param a one position, world metres
     * @param b the other
     * @return true when one cannot have been reached from the other but by a teleport
     */
    public static boolean teleported(Vector3dc a, Vector3dc b) {
        return a.distance(b) > TELEPORT_METRES;
    }

    /**
     * Whether two poses of a ship are further apart than she flies or turns in a tick.
     *
     * @param a one position, world metres
     * @param ra her rotation there, ship to world
     * @param b the other position
     * @param rb her rotation there
     * @return true when one cannot have been reached from the other but by a teleport
     */
    public static boolean teleported(Vector3dc a, Quaterniondc ra, Vector3dc b, Quaterniondc rb) {
        return teleported(a, b) || turnDegrees(ra, rb) > TELEPORT_DEGREES;
    }

    /**
     * The angle of the turn from one rotation to another, the short way round, whatever the sign of either
     * quaternion.
     *
     * @param a one rotation, unit
     * @param b the other
     * @return degrees, 0 to 180
     */
    public static double turnDegrees(Quaterniondc a, Quaterniondc b) {
        double dot = Math.abs(a.x() * b.x() + a.y() * b.y() + a.z() * b.z() + a.w() * b.w());
        return Math.toDegrees(2 * Math.acos(Math.min(1, dot)));
    }

    /**
     * Forgets an entity's drag state when the ship that would drag it this tick has just teleported, so the dragger
     * does not carry it by the jump. The dragger's own call, on the server and on a client, after her transforms are
     * updated (her {@code prevTickTransform} is where she was, her transform where she is now).
     *
     * @param entity an entity about to be dragged
     * @return how far she jumped, metres, when its drag state was forgotten; empty when it is dragged as before
     */
    public static OptionalDouble forgetTeleported(Entity entity) {
        if (!(Objects.requireNonNull(entity, "entity") instanceof IEntityDraggingInformationProvider provider)) {
            return OptionalDouble.empty();
        }
        EntityDraggingInformation information = provider.getDraggingInformation();
        Long shipId = information.getLastShipStoodOn();
        if (shipId == null || !information.isEntityBeingDraggedByAShip()) {
            return OptionalDouble.empty();
        }
        Ship ship = ValkyrienSkies.getShipById(entity.level(), shipId);
        if (ship == null) {
            return OptionalDouble.empty();
        }
        Vector3dc now = ship.getTransform().getPositionInWorld();
        Vector3dc before = ship.getPrevTickTransform().getPositionInWorld();
        return forgetIfTeleported(information, now, ship.getTransform().getShipToWorldRotation(), before,
                ship.getPrevTickTransform().getShipToWorldRotation())
                ? OptionalDouble.of(now.distance(before)) : OptionalDouble.empty();
    }

    /**
     * The decision of {@link #forgetTeleported}, on the engine's own drag record.
     *
     * @param information an entity's drag record
     * @param now where its ship is this tick
     * @param before where she was last tick
     * @return whether the record was forgotten: it was being dragged and she teleported
     */
    static boolean forgetIfTeleported(EntityDraggingInformation information, Vector3dc now,
            Vector3dc before) {
        return forgetIfTeleported(information, now, IDENTITY, before, IDENTITY);
    }

    private static final Quaterniondc IDENTITY = new org.joml.Quaterniond();

    /**
     * As {@link #forgetIfTeleported(EntityDraggingInformation, Vector3dc, Vector3dc)}, a turn by a teleport
     * counted as well.
     *
     * @param information an entity's drag record
     * @param now where its ship is this tick
     * @param turnedNow her rotation this tick
     * @param before where she was last tick
     * @param turnedBefore her rotation last tick
     * @return whether the record was forgotten
     */
    static boolean forgetIfTeleported(EntityDraggingInformation information, Vector3dc now, Quaterniondc turnedNow,
            Vector3dc before, Quaterniondc turnedBefore) {
        Objects.requireNonNull(information, "information");
        if (information.getLastShipStoodOn() == null || !information.isEntityBeingDraggedByAShip()
                || !teleported(now, turnedNow, before, turnedBefore)) {
            return false;
        }
        forget(information);
        return true;
    }
}
