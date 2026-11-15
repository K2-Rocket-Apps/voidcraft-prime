package dev.voidcraft.adapter.vs.mixin;

import dev.voidcraft.adapter.vs.VsTransferReload;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.core.impl.game.ships.ShipPhysicsData;
import org.valkyrienskies.core.impl.shadow.Hg;

/** ADR-0163: repair only the owned transfer's new physics body, before its creation frame is published. */
@Mixin(targets = "org.valkyrienskies.core.impl.shadow.FC", remap = false)
public abstract class VsTransferReloadMixin {
    @Shadow @Final private long a;
    @Shadow @Final private String b;
    @Shadow @Final private ShipPhysicsData q;
    @Shadow @Final @Mutable private Hg f;

    @Inject(method = "<init>", at = @At("RETURN"), remap = false)
    private void voidcraft$preserveTransferMomentum(CallbackInfo callback) {
        if (VsTransferReload.claim(a, b)) { f = voidcraft$completePose(f, q); }
    }

    @Unique
    private static Hg voidcraft$completePose(Hg pose, ShipPhysicsData motion) {
        // FC contains correct native velocities, but FN initializes the body from its zero-velocity pose.
        // Fill that creation frame, once; never issue another move or overwrite a later physics result.
        return new Hg(new Vector3d(pose.b), new Quaterniond(pose.c),
                new Vector3d(motion.getLinearVelocity()), new Vector3d(motion.getAngularVelocity()));
    }
}
