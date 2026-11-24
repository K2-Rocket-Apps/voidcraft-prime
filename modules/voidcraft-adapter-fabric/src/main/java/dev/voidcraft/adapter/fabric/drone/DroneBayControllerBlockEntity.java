package dev.voidcraft.adapter.fabric.drone;

import dev.voidcraft.model.component.ComponentGrade;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import software.bernie.geckolib.animatable.GeoBlockEntity;
import software.bernie.geckolib.core.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.core.animation.AnimatableManager;
import software.bernie.geckolib.core.animation.AnimationController;
import software.bernie.geckolib.core.animation.RawAnimation;
import software.bernie.geckolib.util.GeckoLibUtil;

/** Persists and replicates the most recent observed actuator positions. Positions are percentages of full travel. */
public final class DroneBayControllerBlockEntity extends BlockEntity implements GeoBlockEntity {

    private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);
    private Motion motion = new Motion("endeavour", false, 0, 0, 0, 0, false);
    private ComponentGrade occupant = ComponentGrade.STANDARD;
    private String fitClip = "";
    private RawAnimation clampFit;
    private Motion previous = motion;
    private int travelTick;

    public int travelTick() {
        return travelTick;
    }

    public void setTravelTick(int tick) {
        if (tick != travelTick) {
            travelTick = tick;
            setChanged();
        }
    }

    private long receivedAt = Long.MIN_VALUE;

    public record Motion(String variant, boolean starboard, int outer, int inner, int lift, int released,
            boolean fault) {
        public Motion {
            variant = switch (variant) {
                case "endeavour_capital", "strake", "bastion" -> variant;
                default -> "endeavour";
            };
            outer = Mth.clamp(outer, 0, 100);
            inner = Mth.clamp(inner, 0, 100);
            lift = Mth.clamp(lift, 0, 100);
            released = Mth.clamp(released, 0, 100);
        }
    }

    public DroneBayControllerBlockEntity(BlockPos pos, BlockState state) {
        super(DroneBayControllerBlock.type, pos, state);
    }

    public Motion motion() {
        return motion;
    }

    public void setOccupantGrade(ComponentGrade grade) {
        if (grade != occupant) {
            occupant = grade;
            setChanged();
            if (level != null && !level.isClientSide) {
                level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
            }
        }
    }

    public Motion previousMotion() {
        return previous;
    }

    public float blend(float partialTick) {
        return level != null && receivedAt == level.getGameTime() ? partialTick : 1;
    }

    public void setMotion(String variant, boolean starboard, int outer, int inner, int lift, int released,
            boolean fault) {
        Motion next = new Motion(variant, starboard, outer, inner, lift, released, fault);
        if (motion.equals(next)) {
            return;
        }
        Motion old = motion;
        motion = next;
        setChanged();
        if (level != null && !level.isClientSide) {
            if ((next.outer > 0 && old.outer == 0) || (next.inner > 0 && old.inner == 0)) {
                level.playSound(null, worldPosition, SoundEvents.PISTON_EXTEND, SoundSource.BLOCKS, .35f, .7f);
            } else if ((next.outer == 0 && old.outer > 0) || (next.inner == 0 && old.inner > 0)) {
                level.playSound(null, worldPosition, SoundEvents.IRON_DOOR_CLOSE, SoundSource.BLOCKS, .4f, .8f);
            }
            if (next.released == 100 && old.released < 100) {
                level.playSound(null, worldPosition, SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.BLOCKS, .35f, .85f);
            } else if (next.released == 0 && old.released > 0) {
                level.playSound(null, worldPosition, SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.BLOCKS, .4f, .8f);
            }
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putInt("TravelTick", travelTick);
        tag.putInt("Occupant", occupant.wireCode());
        tag.putString("Bay", motion.variant);
        tag.putBoolean("Starboard", motion.starboard);
        tag.putInt("Outer", motion.outer);
        tag.putInt("Inner", motion.inner);
        tag.putInt("Lift", motion.lift);
        tag.putInt("Released", motion.released);
        tag.putBoolean("Fault", motion.fault);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        occupant = ComponentGrade.fromWireCode(tag.getInt("Occupant")).orElse(ComponentGrade.STANDARD);
        travelTick = Math.max(0, tag.getInt("TravelTick"));
        Motion next = new Motion(tag.getString("Bay"), tag.getBoolean("Starboard"), tag.getInt("Outer"),
                tag.getInt("Inner"), tag.getInt("Lift"), tag.getInt("Released"), tag.getBoolean("Fault"));
        previous = receivedAt == Long.MIN_VALUE || !motion.variant.equals(next.variant) ? next : motion;
        motion = next;
        receivedAt = level == null ? Long.MIN_VALUE : level.getGameTime();
    }

    @Override
    public CompoundTag getUpdateTag() {
        return saveWithoutMetadata();
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        controllers.add(new AnimationController<>(this, "clamp_fit", 4, state -> {
            String family = motion.variant.equals("endeavour_capital") ? "endeavour" : motion.variant;
            String name = "animation.drone_bay_" + family + ".fit_" + occupant.id();
            if (!fitClip.equals(name)) {
                fitClip = name;
                clampFit = RawAnimation.begin().thenPlayAndHold(name);
            }
            return state.setAndContinue(clampFit);
        }));
    }

    @Override
    public AnimatableInstanceCache getAnimatableInstanceCache() {
        return cache;
    }
}
