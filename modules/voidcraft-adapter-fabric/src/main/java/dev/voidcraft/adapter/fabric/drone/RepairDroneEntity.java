package dev.voidcraft.adapter.fabric.drone;

import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.drone.DroneAirframeBounds;
import dev.voidcraft.model.drone.DroneBayDesign;
import dev.voidcraft.model.drone.DroneClass;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.drone.DroneView;
import dev.voidcraft.model.drone.DroneWeaponTarget;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricEntityTypeBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import software.bernie.geckolib.animatable.GeoEntity;
import software.bernie.geckolib.core.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.core.animation.AnimatableManager;
import software.bernie.geckolib.core.animation.Animation;
import software.bernie.geckolib.core.animation.AnimationController;
import software.bernie.geckolib.core.animation.RawAnimation;
import software.bernie.geckolib.util.GeckoLibUtil;

/** A tracked visual of one fleet-owned machine. Only the fleet owns its lifecycle, movement, work and cargo. */
public final class RepairDroneEntity extends Entity implements GeoEntity {

    public static EntityType<RepairDroneEntity> type;
    private static final EntityDataAccessor<Long> SHIP = key(EntityDataSerializers.LONG);
    private static final EntityDataAccessor<BlockPos> ANCHOR = key(EntityDataSerializers.BLOCK_POS);
    private static final EntityDataAccessor<Vector3f> OFFSET = key(EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<Integer> GRADE = key(EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> STATE = key(EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DESIGN = key(EntityDataSerializers.INT);
    private static final EntityDataAccessor<Long> MECHANISM_TICK = key(EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Long> SINCE = key(EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Boolean> PAUSED = key(EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Integer> WORK = key(EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> RELEASED = key(EntityDataSerializers.INT);
    private static final EntityDataAccessor<Optional<BlockPos>> TARGET = key(EntityDataSerializers.OPTIONAL_BLOCK_POS);
    private static final EntityDataAccessor<Vector3f> THRUST = key(EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<Optional<BlockPos>> SUPPORT = key(EntityDataSerializers.OPTIONAL_BLOCK_POS);
    private static final EntityDataAccessor<String> PART = key(EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Vector3f> ROTATION = key(EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<Vector3f> CARRIER_UP = key(EntityDataSerializers.VECTOR3);
    private static final DroneState[] STATES = DroneState.values();
    private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);
    private final Map<String, RawAnimation> clips = new HashMap<>();
    private ShipHandle carrier;
    private DroneWeaponTarget weaponTarget;
    private Predicate<ServerPlayer> visible = player -> false;
    private final DroneRenderSamples samples = new DroneRenderSamples();
    private final DroneRenderSamples rotation = new DroneRenderSamples();
    private ModelPoint lastSample;
    private float bearing;
    private float elevation;
    private float lastSpeed;

    private static <T> EntityDataAccessor<T> key(net.minecraft.network.syncher.EntityDataSerializer<T> serializer) {
        return SynchedEntityData.defineId(RepairDroneEntity.class, serializer);
    }

    static void register() {
        type = Registry.register(BuiltInRegistries.ENTITY_TYPE, new ResourceLocation("voidcraft", "repair_drone"),
                FabricEntityTypeBuilder.<RepairDroneEntity>create(MobCategory.MISC, RepairDroneEntity::new)
                        .dimensions(EntityDimensions.fixed(2.5f, 2)).disableSaving().disableSummon()
                        .fireImmune().trackRangeBlocks(96).trackedUpdateRate(2).build());
    }

    public RepairDroneEntity(EntityType<? extends RepairDroneEntity> type, Level level) {
        super(type, level);
        noPhysics = true;
        setNoGravity(true);
    }

    @Override
    protected void defineSynchedData() {
        entityData.define(CARRIER_UP, new Vector3f(0, 1, 0));
        entityData.define(SHIP, -1L);
        entityData.define(ANCHOR, BlockPos.ZERO);
        entityData.define(OFFSET, new Vector3f());
        entityData.define(GRADE, ComponentGrade.STANDARD.wireCode());
        entityData.define(STATE, DroneState.DOCKED_IDLE.ordinal());
        entityData.define(DESIGN, DroneBayDesign.LEGACY.ordinal());
        entityData.define(SINCE, 0L);
        entityData.define(MECHANISM_TICK, 0L);
        entityData.define(PAUSED, false);
        entityData.define(WORK, 0);
        entityData.define(RELEASED, 0);
        entityData.define(TARGET, Optional.empty());
        entityData.define(THRUST, new Vector3f());
        entityData.define(SUPPORT, Optional.empty());
        entityData.define(PART, "");
        entityData.define(ROTATION, new Vector3f());
    }

    public boolean boundTo(ShipHandle handle) {
        return handle.equals(carrier);
    }

    public void receiveDirectHits(ShipHandle handle, DroneWeaponTarget target) {
        carrier = handle;
        weaponTarget = target;
    }

    private WorldPoint worldPose() {
        return new WorldPoint(getX(), getY(), getZ());
    }

    private boolean targetable(Optional<ServerPlayer> player) {
        return !level().isClientSide && isPickable() && weaponTarget != null
                && player.map(actor -> !actor.isSpectator() && actor.level() == level() && visible.test(actor))
                        .orElse(true);
    }

    public int exposedHealth(Optional<ServerPlayer> player, DamageProvenance source) {
        return targetable(player)
                ? weaponTarget.exposedHealth(player.map(Entity::getUUID), source, worldPose()) : 0;
    }

    public boolean strike(Optional<ServerPlayer> player, DamageProvenance source, int points) {
        return targetable(player) && weaponTarget.strike(player.map(Entity::getUUID), source, worldPose(), points);
    }

    @Override
    protected AABB makeBoundingBox() {
        if (entityData == null || entityData.get(SHIP) < 0) {
            return super.makeBoundingBox();
        }
        Vector3f up = entityData.get(CARRIER_UP);
        return hitbox(position(), new Vec3(up.x, up.y, up.z).normalize(),
                DroneAirframeBounds.of(grade(), state() == DroneState.DAMAGED));
    }

    /** The ship-relative swept cylinder projected onto world axes, including the pivot below the body centre. */
    static AABB hitbox(Vec3 pivot, Vec3 up, DroneAirframeBounds bounds) {
        double halfHeight = (bounds.above() + bounds.below()) / 2;
        Vec3 middle = pivot.add(up.scale((bounds.above() - bounds.below()) / 2));
        return new AABB(middle, middle).inflate(halfExtent(up.x, halfHeight, bounds.radius()),
                halfExtent(up.y, halfHeight, bounds.radius()), halfExtent(up.z, halfHeight, bounds.radius()));
    }

    private static double halfExtent(double up, double halfHeight, double radius) {
        return Math.abs(up) * halfHeight + radius * Math.sqrt(Math.max(0, 1 - up * up));
    }

    @Override
    public boolean isPickable() {
        return isAlive() && state().away();
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        if (!Float.isFinite(amount) || amount <= 0 || source.is(DamageTypeTags.IS_EXPLOSION)
                || !(source.getEntity() instanceof ServerPlayer player)) {
            return false;
        }
        boolean melee = source.is(DamageTypes.PLAYER_ATTACK) && source.getDirectEntity() == player;
        boolean projectile = source.is(DamageTypeTags.IS_PROJECTILE)
                && source.getDirectEntity() instanceof Projectile shot && shot.getOwner() == player;
        if (!melee && !projectile) {
            return false;
        }
        var attacker = new DamageProvenance(ActorKeys.fromUuid(player.getUUID()), Optional.empty(), Optional.empty());
        return strike(Optional.of(player), attacker, (int) Math.ceil(amount));
    }

    public void restrictTracking(Predicate<ServerPlayer> visible) {
        this.visible = visible;
    }

    @Override
    public boolean broadcastToPlayer(ServerPlayer player) {
        return visible.test(player) && super.broadcastToPlayer(player);
    }

    public void sample(long ship, DroneView drone, BlockPos dock, ModelPoint pose, WorldPoint world,
            WorldVector up, Optional<BlockPos> target, int work, int released, DroneBayDesign design, boolean starboard,
            Optional<BlockPos> support, String part) {
        boolean first = lastSample == null;
        boolean attending = drone.state() == DroneState.SCANNING || drone.state() == DroneState.REPAIRING
                || drone.state() == DroneState.VERIFYING || drone.state() == DroneState.RETRACT_TOOLS;
        Vec3 facing = attending && target.isPresent()
                ? Vec3.atCenterOf(target.get()).subtract(pose.x(), pose.y(), pose.z())
                : first ? Vec3.ZERO : new Vec3(pose.x() - lastSample.x(), pose.y() - lastSample.y(),
                        pose.z() - lastSample.z());
        float turn = switch (drone.grade()) {
            case LIGHT -> 25;
            case STANDARD -> 15;
            case CAPITAL -> 8;
            case SUPERCAPITAL, STRATEGIC -> throw dev.voidcraft.model.drone.DroneGrades.refuse(drone.grade());
        };
        if (drone.state().docked() || drone.state() == DroneState.DOCKING) {
            bearing += Mth.clamp(Mth.wrapDegrees((starboard ? 180 : 0) - bearing), -turn, turn);
            elevation = Mth.approach(elevation, 0, turn);
        } else if (facing.lengthSqr() > 1e-6) {
            if (facing.horizontalDistanceSqr() > 1e-6) {
                float aim = (float) Math.toDegrees(Math.atan2(-facing.x, -facing.z));
                bearing += Mth.clamp(Mth.wrapDegrees(aim - bearing), -turn, turn);
            }
            float pitch = attending ? (float) Math.toDegrees(Math.atan2(facing.y, facing.horizontalDistance())) : 0;
            elevation = Mth.approach(elevation, pitch, turn);
        }
        double speedLimit = DroneClass.of(drone.grade()).blocksPerTick(drone.state() == DroneState.DAMAGED);
        float speed = first || !drone.state().flying() ? 0 : (float) Math.min(1,
                pose.minus(lastSample).length() / speedLimit);
        float vertical = first ? 0 : (float) Mth.clamp((pose.y() - lastSample.y()) / speedLimit, -1, 1);
        entityData.set(THRUST, new Vector3f(quantize(speed), quantize(speed - lastSpeed), quantize(vertical)));
        lastSpeed = speed;
        lastSample = pose;
        entityData.set(CARRIER_UP, new Vector3f(quantize((float) up.x()), quantize((float) up.y()),
                quantize((float) up.z())));
        entityData.set(DESIGN, design.ordinal());
        entityData.set(SHIP, ship);
        entityData.set(ANCHOR, dock);
        entityData.set(OFFSET, DroneRenderSamples.offset(dock, pose));
        if (!first && state() != drone.state()) {
            level().broadcastEntityEvent(this, (byte) (70 + drone.state().ordinal()));
        }
        if (first || state() != drone.state()) {
            entityData.set(SINCE, level().getGameTime() - drone.progressTicks());
        }
        long mechanism = DroneMechanismClock.update(entityData.get(MECHANISM_TICK), level().getGameTime(),
                first, state(), drone.state(), entityData.get(RELEASED), released);
        entityData.set(MECHANISM_TICK, mechanism);
        entityData.set(STATE, drone.state().ordinal());
        entityData.set(GRADE, drone.grade().wireCode());
        entityData.set(PAUSED, drone.paused());
        entityData.set(TARGET, target);
        entityData.set(SUPPORT, support);
        entityData.set(PART, part);
        entityData.set(WORK, work);
        entityData.set(RELEASED, released);
        entityData.set(ROTATION, new Vector3f(bearing, elevation, 0));
        setPos(world.x(), world.y(), world.z());
    }

    @Override
    public void onSyncedDataUpdated(EntityDataAccessor<?> field) {
        super.onSyncedDataUpdated(field);
        if (field.equals(CARRIER_UP) || field.equals(GRADE) || field.equals(STATE)) {
            setBoundingBox(makeBoundingBox());
        }
        if (field.equals(OFFSET)) {
            samples.receive(entityData.get(OFFSET), level().getGameTime());
        } else if (field.equals(ROTATION)) {
            rotation.receive(entityData.get(ROTATION), level().getGameTime());
        }
    }

    public Vec3 localPose(float partialTick) {
        return samples.position(entityData.get(ANCHOR), level().getGameTime(), partialTick);
    }

    private static float quantize(float value) {
        return Math.round(value * 32) / 32f;
    }

    /** Relative speed, change in speed and vertical rate as fractions of class-rated flight speed. */
    public Vector3f thrust() {
        return entityData.get(THRUST);
    }

    @Override
    public void handleEntityEvent(byte event) {
        int code = event - 70;
        if (code < 0 || code >= STATES.length) {
            super.handleEntityEvent(event);
            return;
        }
        SoundEvent sound = switch (STATES[code]) {
            case POWERING_UP -> SoundEvents.BEACON_ACTIVATE;
            case SCANNING -> SoundEvents.AMETHYST_BLOCK_CHIME;
            case REPAIRING -> switch (entityData.get(WORK)) {
                case 1 -> SoundEvents.GRINDSTONE_USE;
                case 2 -> SoundEvents.FIRE_EXTINGUISH;
                default -> SoundEvents.REDSTONE_TORCH_BURNOUT;
            };
            case RETRACT_TOOLS -> SoundEvents.PISTON_CONTRACT;
            case EMERGENCY_RECALL, DISABLED_ADRIFT -> SoundEvents.BEACON_DEACTIVATE;
            default -> null;
        };
        if (sound != null) {
            float pitch = switch (grade()) {
                case LIGHT -> 1.55f;
                case STANDARD -> 1.15f;
                case CAPITAL -> .8f;
                case SUPERCAPITAL, STRATEGIC -> throw dev.voidcraft.model.drone.DroneGrades.refuse(grade());
            };
            level().playLocalSound(getX(), getY(), getZ(), sound, SoundSource.BLOCKS, .28f, pitch, false);
        }
    }

    /** True for the drone assigned to this ship-local cradle. Other drones obstruct its occupied path. */
    public boolean belongsTo(long carrier, BlockPos cradle) {
        return ship() == carrier && entityData.get(ANCHOR).equals(cradle);
    }

    public long ship() {
        return entityData.get(SHIP);
    }

    public ComponentGrade grade() {
        return ComponentGrade.fromWireCode(entityData.get(GRADE)).orElse(ComponentGrade.STANDARD);
    }

    public DroneState state() {
        return STATES[entityData.get(STATE)];
    }

    public int stateTicks() {
        return (int) Math.max(0, Math.min(Integer.MAX_VALUE, level().getGameTime() - entityData.get(SINCE)));
    }

    public Optional<BlockPos> target() {
        return entityData.get(TARGET);
    }

    public boolean componentWork() {
        return entityData.get(WORK) == 1;
    }

    public boolean paused() {
        return entityData.get(PAUSED);
    }

    public Optional<BlockPos> support() {
        return entityData.get(SUPPORT);
    }

    public String reservedPart() {
        return entityData.get(PART);
    }

    public boolean weldContact() {
        return state() == DroneState.REPAIRING && !entityData.get(PAUSED) && entityData.get(WORK) == 0;
    }

    public DroneBayDesign design() {
        return DroneBayDesign.values()[entityData.get(DESIGN)];
    }

    /** Full attachment at the cradle, tapered away above the aperture and off its vertical axis. */
    public float cradleAlignment(float partial) {
        Vec3 local = localPose(partial);
        BlockPos dock = entityData.get(ANCHOR);
        double center = design() == DroneBayDesign.BASTION ? 1 : .5;
        double rise = design() == DroneBayDesign.BASTION ? 8 : 2;
        double lateral = Math.hypot(local.x - dock.getX() - center, local.z - dock.getZ() - center);
        return (float) (Mth.clamp(1.5 - lateral, 0, 1)
                * Mth.clamp(rise + 1.5 - (local.y - dock.getY()), 0, 1));
    }

    /** Capital nacelle and exhaust clearance through Endeavour 2's three-cell roof. */
    public float roofClearance(float partial) {
        if (design() != DroneBayDesign.ENDEAVOUR_CAPITAL || grade() != ComponentGrade.CAPITAL) {
            return 1;
        }
        BlockPos dock = entityData.get(ANCHOR);
        Vec3 local = localPose(partial);
        double lateral = Math.hypot(local.x - dock.getX() - .5, local.z - dock.getZ() - .5);
        double roofTop = dock.getY() + 4;
        double skidPlane = local.y - DroneAirframeBounds.of(grade(), false).below();
        return (float) Mth.clamp(Math.max(skidPlane - roofTop, lateral - 2.5), 0, 1);
    }

    public Vec3 orientation(float partialTick) {
        return rotation.position(BlockPos.ZERO, level().getGameTime(), partialTick);
    }

    private long mechanismAge() {
        return Math.max(0, level().getGameTime() - entityData.get(MECHANISM_TICK));
    }

    private String clip() {
        if (entityData.get(PAUSED) && state().flying()) {
            return "flight_hover";
        }
        return switch (state()) {
            case SERVICING -> "docked_idle";
            case DOCKED_IDLE, DOCKED_CHARGING -> DroneMechanismClock.shuttingDown(grade(), mechanismAge())
                    ? "shutdown" : "docked_idle";
            case POWERING_UP -> "startup";
            case PREFLIGHT -> entityData.get(RELEASED) == 100 ? "launch" : "startup";
            case TRANSIT, RESUPPLY_RETURN, RETURN_APPROACH -> "flight_forward";
            case SCANNING -> stateTicks() < 10 ? "inspect_scan" : "tool_deploy";
            case REPAIRING -> switch (entityData.get(WORK)) {
                case 1 -> "component_repair";
                case 2 -> "inspect_scan";
                default -> "weld_repair";
            };
            case VERIFYING -> "inspect_scan";
            case RETRACT_TOOLS -> "tool_retract";
            case HOLDING -> "flight_hover";
            case EMERGENCY_RECALL -> "emergency_recall";
            case DOCKING -> entityData.get(RELEASED) == 100 ? "dock_approach" : "dock_clamp";
            case CLAMPED -> "dock_clamp";
            case DAMAGED -> "damaged_limp";
            case DISABLED_ADRIFT, RECOVERING, DESTROYED -> "shutdown";
        };
    }

    @Override
    public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        controllers.add(new AnimationController<RepairDroneEntity>(this, "mechanism", 4, state -> {
            String name = "animation.repair_drone_" + grade().id() + "." + clip();
            RawAnimation animation = clips.computeIfAbsent(name, key -> RawAnimation.begin().thenPlay(key));
            return state.setAndContinue(animation);
        }) {
            @Override
            protected double adjustTick(double tick) {
                double blended = super.adjustTick(tick);
                if (getAnimationState() != State.RUNNING || currentAnimation == null) {
                    return blended;
                }
                // Leave the crossfade to GeckoLib. After it, seek directly to the server's action age, even
                // on a client's first look halfway through a weld or at a cradle stalled in its stroke.
                Animation animation = currentAnimation.animation();
                double length = animation.length();
                if (!(length > 0) || !Double.isFinite(length)) {
                    return blended;
                }
                double partial = tick - Math.floor(tick);
                double elapsed = stateTicks() + partial;
                String name = animation.name();
                if (name.endsWith(".startup")) {
                    elapsed = state() == DroneState.PREFLIGHT ? length
                            : elapsed * length / (14 + DroneClass.of(grade()).rampTicks());
                } else if (name.endsWith(".tool_deploy")) {
                    elapsed = Math.max(0, elapsed - 10) * length / 10;
                } else if (name.endsWith(".tool_retract")) {
                    elapsed *= length / 10;
                } else if (name.endsWith(".launch") || name.endsWith(".dock_clamp")
                        || (name.endsWith(".shutdown") && DroneMechanismClock.parked(state()))) {
                    elapsed = mechanismAge() + partial;
                }
                return animation.loopType() == Animation.LoopType.LOOP ? elapsed % length
                        : Math.min(elapsed, Math.nextDown(length));
            }
        });
    }

    @Override
    public AnimatableInstanceCache getAnimatableInstanceCache() {
        return cache;
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        // A live fleet recreates its projections on the first tick following load.
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
    }

    @Override
    public boolean shouldBeSaved() {
        return false;
    }
}
