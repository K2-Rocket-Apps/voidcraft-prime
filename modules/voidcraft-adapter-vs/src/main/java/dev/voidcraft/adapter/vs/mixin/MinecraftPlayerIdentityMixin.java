package dev.voidcraft.adapter.vs.mixin;

import dev.voidcraft.adapter.vs.player.VsPlayerContinuity;
import java.lang.ref.WeakReference;
import java.util.HashSet;
import java.util.UUID;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.mod.common.util.MinecraftPlayer;

/**
 * ADR-0145: a Valkyrien Skies player wrapper answers with its player's real UUID, and resolves its entity through the
 * wrapper that replaced it at a respawn ({@link VsPlayerContinuity}).
 *
 * <p>Every identity question goes through {@code getUuid} in the pinned 2.4.11 class: {@code hashCode} and {@code
 * equals} call it ({@code VsPlayerWrapperContractTest} checks that against the jar), so settling the field there,
 * before anything has hashed the wrapper, fixes the identity everywhere. Every entity question goes through {@code
 * getPlayer} or {@code getPlayerEntityReference}, and the force-watched ships through {@code getForceWatchingShips};
 * each of those is answered by the newest wrapper.
 */
@Mixin(value = MinecraftPlayer.class, remap = false)
public abstract class MinecraftPlayerIdentityMixin implements VsPlayerContinuity.Link {

    @Shadow(remap = false)
    @Final
    @Mutable
    private UUID uuid;

    @Shadow(remap = false)
    @Final
    private WeakReference<Player> playerEntityReference;

    /** Written once, possibly from the network thread; a reader that sees it set also sees the settled UUID. */
    @Unique
    private volatile boolean voidcraft$settled;

    @Unique
    private volatile VsPlayerContinuity.Link voidcraft$successor;

    @Override
    public VsPlayerContinuity.Link voidcraft$successor() {
        return voidcraft$successor;
    }

    @Override
    public void voidcraft$setSuccessor(VsPlayerContinuity.Link successor) {
        voidcraft$successor = successor;
    }

    @Inject(method = "getUuid", at = @At("HEAD"), remap = false)
    private void voidcraft$settleIdentity(CallbackInfoReturnable<UUID> callback) {
        if (voidcraft$settled) {
            return;
        }
        // Nothing asks a wrapper for its identity while its Player is still being constructed (Valkyrien Skies only
        // stores it in a field there), so the entity's UUID is already the profile's: VsPlayerWrapperContractTest.
        Player entity = playerEntityReference.get();
        uuid = VsPlayerContinuity.settledUuid(uuid, entity == null ? null : entity.getUUID(), entity != null);
        voidcraft$settled = VsPlayerContinuity.settled(entity != null, entity != null);
    }

    @Inject(method = "getPlayerEntityReference", at = @At("HEAD"), cancellable = true, remap = false)
    private void voidcraft$newestReference(CallbackInfoReturnable<WeakReference<Player>> callback) {
        VsPlayerContinuity.Link newest = VsPlayerContinuity.newest(this);
        if (newest != this) {
            callback.setReturnValue(((MinecraftPlayer) (Object) newest).getPlayerEntityReference());
        }
    }

    @Inject(method = "getPlayer", at = @At("HEAD"), cancellable = true, remap = false)
    private void voidcraft$newestEntity(CallbackInfoReturnable<Player> callback) {
        VsPlayerContinuity.Link newest = VsPlayerContinuity.newest(this);
        if (newest != this) {
            callback.setReturnValue(((MinecraftPlayer) (Object) newest).getPlayer());
        }
    }

    @Inject(method = "getForceWatchingShips()Ljava/util/HashSet;", at = @At("HEAD"), cancellable = true, remap = false)
    private void voidcraft$newestForceWatching(CallbackInfoReturnable<HashSet<Long>> callback) {
        VsPlayerContinuity.Link newest = VsPlayerContinuity.newest(this);
        if (newest != this) {
            callback.setReturnValue(((MinecraftPlayer) (Object) newest).getForceWatchingShips());
        }
    }
}
