package dev.voidcraft.adapter.vs.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.voidcraft.adapter.vs.networking.ShipDeltaFanOut;
import io.netty.buffer.ByteBuf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.core.impl.shadow.Fq;

/**
 * ADR-0146: every player tracking a ship is sent the same ship-data delta each tick.
 *
 * <p>{@code Et.i()} is Valkyrien Skies 2.4.11's server ship world network pass, as the mod jar ships it: for each
 * player, a buffer; for each ship that player tracks, her id, a fresh tree of her {@code ShipData} (active chunk columns,
 * boxes and the rest), and her one delta encoder inlined: {@code codec.a(encoder.b, tree, buffer)} then
 * {@code encoder.b = tree}. The encoder is shared by every player, so only the first player of a ship was diffed from
 * what their client held; the rest were diffed from the tree the first player's encode had just stored.
 *
 * <p>This replaces the old tree that codec call is given with {@link ShipDeltaFanOut}'s baseline for it, the tree the
 * encoder held when the pass began, and lets the engine's own codec and store run unchanged. One player: the same
 * bytes as before. {@code VsShipDeltaFanOutContractTest} pins the call, the store and the loop against the mod jar's
 * 2.4.11 classes; a pin that moves them fails startup here (required injections) rather than corrupting a second
 * player's ships.
 */
@Mixin(targets = "org.valkyrienskies.core.impl.shadow.Et", remap = false)
public abstract class VsShipDeltaFanOutMixin {

    @Unique
    private final ShipDeltaFanOut voidcraft$fanOut = new ShipDeltaFanOut();

    @Inject(method = "i()V", at = @At("HEAD"), remap = false)
    private void voidcraft$beginFanOut(CallbackInfo callback) {
        voidcraft$fanOut.begin();
    }

    @WrapOperation(method = "i()V", remap = false, at = @At(value = "INVOKE", remap = false,
            target = "Lorg/valkyrienskies/core/impl/shadow/Fq;a(Ljava/lang/Object;Ljava/lang/Object;Lio/netty/buffer/ByteBuf;)Lio/netty/buffer/ByteBuf;"))
    private ByteBuf voidcraft$diffFromThePassBaseline(Fq<Object> codec, Object remembered, Object tree, ByteBuf out,
            Operation<ByteBuf> original) {
        return original.call(codec, voidcraft$fanOut.baselineFor(remembered, tree), tree, out);
    }

    @Inject(method = "i()V", at = @At("RETURN"), remap = false)
    private void voidcraft$endFanOut(CallbackInfo callback) {
        voidcraft$fanOut.end();
    }
}
