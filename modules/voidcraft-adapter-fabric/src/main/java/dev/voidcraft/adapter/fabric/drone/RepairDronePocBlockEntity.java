package dev.voidcraft.adapter.fabric.drone;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import software.bernie.geckolib.animatable.GeoBlockEntity;
import software.bernie.geckolib.core.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.core.animation.AnimatableManager;
import software.bernie.geckolib.core.animation.AnimationController;
import software.bernie.geckolib.core.animation.RawAnimation;
import software.bernie.geckolib.util.GeckoLibUtil;

/**
 * The PoC stand's block entity (Issue #778): a GeckoLib animatable with one controller that plays the
 * Blockbench-authored hover loop. It holds no gameplay state and sends nothing; the animation is purely
 * client presentation. GeckoLib types stay in the Fabric adapters (ADR-0173 D6).
 */
public final class RepairDronePocBlockEntity extends BlockEntity implements GeoBlockEntity {

    /** The controller that plays the PoC loop. */
    public static final String CONTROLLER = "drone";

    /**
     * The looping PoC animation as exported by Blockbench's GeckoLib plugin
     * ({@code animations/block/repair_drone_poc.animation.json}): hover bob, thruster gimbal and arm
     * articulation.
     */
    public static final String HOVER_ANIMATION = "animation.repair_drone_poc.hover";

    /** Ticks GeckoLib blends between animations on this controller. */
    private static final int TRANSITION_TICKS = 5;

    private static final RawAnimation HOVER = RawAnimation.begin().thenLoop(HOVER_ANIMATION);

    private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);

    /**
     * @param pos   where it is
     * @param state its block state
     */
    public RepairDronePocBlockEntity(BlockPos pos, BlockState state) {
        super(RepairDroneRegistrations.pocBlockEntityType(), pos, state);
    }

    @Override
    public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        controllers.add(new AnimationController<>(this, CONTROLLER, TRANSITION_TICKS,
                state -> state.setAndContinue(HOVER)));
    }

    @Override
    public AnimatableInstanceCache getAnimatableInstanceCache() {
        return cache;
    }
}
