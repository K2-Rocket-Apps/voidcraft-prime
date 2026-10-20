package dev.voidcraft.adapter.fabric.seat;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;

/**
 * The invisible seat a player rides while sitting in a chair (ADR-0129 D1).
 *
 * <p>It is placed at the chair in the ship's own shipyard frame, where the chair block itself lives. Valkyrien
 * Skies treats any vehicle standing inside a ship's shipyard as mounted to that ship, so the rider is carried with
 * her and given her frame's camera with no Valkyrien Skies type named anywhere in Voidcraft. The pinned data file
 * {@code data/voidcraft/vs_entities/seat.json} keeps it in the shipyard rather than relying on its name.
 *
 * <p>It has no physics, no hitbox anyone can hit, nothing to save and no life of its own: a seat with no rider is
 * removed on its next tick, and the server's seat service, not this entity, decides when a rider stands up.
 */
public final class VoidcraftSeatEntity extends Entity {

    /** How far above the chair's lower cell the rider is carried, so a sitting body rests on the seat pan. */
    public static final double RIDING_OFFSET = 0.02;
    /** How far the occupant may turn their head either side of the chair's facing, in degrees. */
    public static final float YAW_LIMIT = 115.0f;
    /** How far the occupant may look up, in degrees (Minecraft's pitch is negative upward). */
    public static final float PITCH_UP_LIMIT = -60.0f;
    /** How far the occupant may look down, in degrees. */
    public static final float PITCH_DOWN_LIMIT = 70.0f;

    private int ridden;

    /**
     * @param type the entity type
     * @param level the level
     */
    public VoidcraftSeatEntity(EntityType<? extends VoidcraftSeatEntity> type, Level level) {
        super(type, level);
        this.noPhysics = true;
    }

    @Override
    protected void defineSynchedData() {
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
    }

    @Override
    public boolean shouldBeSaved() {
        return false;
    }

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide) {
            return;
        }
        if (isVehicle()) {
            ridden++;
        } else if (ridden > 0 || tickCount > 2) {
            // A seat nobody rides is gone at once; it never outlives its occupant.
            discard();
        }
    }

    @Override
    public double getPassengersRidingOffset() {
        return RIDING_OFFSET;
    }

    @Override
    protected boolean canAddPassenger(Entity passenger) {
        return getPassengers().isEmpty();
    }

    @Override
    public boolean isPickable() {
        return false;
    }

    @Override
    public boolean isPushable() {
        return false;
    }

    @Override
    public boolean canBeCollidedWith() {
        return false;
    }

    /**
     * Sits the occupant facing the way the chair faces, level, as a person settling into a chair does: whatever way
     * they were looking as they sat, they look over the chair's front, where its holograms are (ADR-0131). This runs
     * on both sides as the passenger is added, so the client's own look, which it owns, is turned too.
     */
    @Override
    protected void addPassenger(Entity passenger) {
        super.addPassenger(passenger);
        float yaw = getYRot();
        passenger.setYRot(yaw);
        passenger.yRotO = yaw;
        passenger.setYHeadRot(yaw);
        passenger.setXRot(0.0f);
        passenger.xRotO = 0.0f;
    }

    @Override
    public void onPassengerTurned(Entity passenger) {
        clampLook(passenger);
    }

    @Override
    protected void positionRider(Entity passenger, Entity.MoveFunction move) {
        super.positionRider(passenger, move);
        clampLook(passenger);
    }

    /** Keeps the occupant's head inside what a person in this chair can turn to. */
    private void clampLook(Entity passenger) {
        float seatYaw = getYRot();
        float relative = Mth.wrapDegrees(passenger.getYRot() - seatYaw);
        float clamped = Mth.clamp(relative, -YAW_LIMIT, YAW_LIMIT);
        if (clamped != relative) {
            float yaw = seatYaw + clamped;
            passenger.setYRot(yaw);
            passenger.yRotO = yaw;
            passenger.setYHeadRot(yaw);
        }
        float pitch = Mth.clamp(passenger.getXRot(), PITCH_UP_LIMIT, PITCH_DOWN_LIMIT);
        if (pitch != passenger.getXRot()) {
            passenger.setXRot(pitch);
            passenger.xRotO = pitch;
        }
    }
}
