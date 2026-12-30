package dev.voidcraft.adapter.fabric.client.personal;

import dev.voidcraft.adapter.fabric.personal.AxEvent;
import dev.voidcraft.adapter.fabric.personal.AxMode;
import dev.voidcraft.client.personal.AxMotion;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.world.entity.LivingEntity;

/** One filter per holder, never per render call or per changing item NBT. */
final class AxPoses {
    private static final Map<LivingEntity, AxMotion> FILTERS = new WeakHashMap<>();
    private static final AxMotion STILL = new AxMotion();

    private AxPoses() {
    }

    static void tick(LivingEntity e) {
        if (!AnnihilatorRenderer.matches(e.getMainHandItem())) {
            FILTERS.remove(e);
            return;
        }
        AxEffects.heatSpill(e);
        var motion = AxEffects.motion(e.getId());
        boolean firing = motion != null && (motion.kind() == AxEvent.Kind.CHARGE
                || motion.kind() == AxEvent.Kind.FIRE && motion.age(0) < motion.duration() + 4);
        boolean moving = !e.isPassenger();
        boolean aim = e.isUsingItem() && AnnihilatorRenderer.matches(e.getUseItem());
        FILTERS.computeIfAbsent(e, ignored -> new AxMotion()).step(
                moving ? Math.hypot(e.getX() - e.xOld, e.getZ() - e.zOld) : 0,
                moving ? e.getY() - e.yOld : 0, e.onGround() || !moving,
                e.isSprinting() && !firing, aim || firing, e.isCrouching(),
                e.getYRot() - e.yRotO, e.getXRot() - e.xRotO);
    }

    static AxMotion.Pose sample(LivingEntity e, float delta, boolean first) {
        var filter = FILTERS.getOrDefault(e, STILL);
        var motion = AxEffects.motion(e.getId());
        double kick = 0;
        double vibration = 0;
        double reload = 0;
        if (motion != null) {
            double age = motion.age(delta);
            if (motion.kind() == AxEvent.Kind.FIRE) {
                kick = AxMotion.recoil(motion.mode().ordinal(), age);
                if (motion.mode() == AxMode.HEAVY_BEAM && age < motion.duration()) {
                    vibration = Math.sin(age * 2.4) * .65 + Math.sin(age * 4.1) * .25;
                }
            } else if (motion.kind() == AxEvent.Kind.RELOAD) {
                reload = Math.sin(Math.PI * Math.min(1, age / 17));
            }
        }
        return filter.pose(delta, e.tickCount, kick, vibration, reload);
    }
}
