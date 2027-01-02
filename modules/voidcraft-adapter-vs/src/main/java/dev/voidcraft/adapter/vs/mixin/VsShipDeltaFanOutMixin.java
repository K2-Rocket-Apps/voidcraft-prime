package dev.voidcraft.adapter.vs.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.voidcraft.adapter.vs.networking.ShipDeltaFanOut;
import dev.voidcraft.adapter.vs.profile.VsServerWork;
import io.netty.buffer.ByteBuf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.core.impl.api.ServerShipInternal;
import org.valkyrienskies.core.impl.game.ships.ShipDataCommon;
import org.valkyrienskies.core.impl.shadow.Es;
import org.valkyrienskies.core.impl.shadow.Fq;
import org.valkyrienskies.core.impl.util.serialization.VSJacksonUtil;

/**
 * ADR-0146: every player tracking a ship is sent the same ship-data delta each tick, diffed from what their clients
 * hold.
 *
 * <p>{@code Et.i()} is Valkyrien Skies 2.4.11's server ship world network pass: for each player, a buffer; for each
 * ship that player tracks, her id, a fresh tree of her {@code ShipData} (active chunk columns, boxes and the rest), and
 * her one delta encoder inlined: {@code codec.a(encoder.b, tree, buffer)} then {@code encoder.b = tree}. After that
 * loop it sends each player a create of the ships it newly tracks, built from {@code ship.asShipDataCommon()}.
 *
 * <ol>
 * <li>The codec call goes through {@link ShipDeltaFanOut}: every player of a ship is diffed from the tree the encoder
 * held when the pass began, once per ship, and sent those bytes. The engine's store of the new tree runs unchanged.
 * Before, only the first player was diffed from what their client held.</li>
 * <li>Whenever a ship is sent whole in a create, her encoder's memory is reset to her current tree, exactly as the
 * engine builds it when she loads ({@code Es.<init>}: {@code deltaMapper.valueToTree(ship.b)}). The engine moves the
 * memory only when it diffs the ship for someone, so a ship nobody tracked kept an old tree while her create carried
 * the new one; the next pass then diffed every new arrival from the old tree onto the new.</li>
 * </ol>
 *
 * <p>One player whose ship's memory is current: the same bytes as before. {@code VsShipDeltaFanOutContractTest} pins
 * both calls, the store and the loop against the mod jar's 2.4.11 classes; the injections are required, so a pin that
 * moves them fails startup rather than corrupting a second player's ships.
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
            target = "Lorg/valkyrienskies/core/impl/shadow/Fq;"
                    + "a(Ljava/lang/Object;Ljava/lang/Object;Lio/netty/buffer/ByteBuf;)Lio/netty/buffer/ByteBuf;"))
    private ByteBuf voidcraft$diffOncePerShipFromThePassBaseline(Fq<Object> codec, Object remembered, Object tree,
            ByteBuf out, Operation<ByteBuf> original) {
        return voidcraft$fanOut.diff(remembered, tree, out,
                (from, to, buffer) -> original.call(codec, from, to, buffer));
    }

    @WrapOperation(method = "i()V", remap = false, at = @At(value = "INVOKE", remap = false,
            target = "Lorg/valkyrienskies/core/impl/api/ServerShipInternal;"
                    + "asShipDataCommon()Lorg/valkyrienskies/core/impl/game/ships/ShipDataCommon;"))
    private ShipDataCommon voidcraft$sentWholeResetsHerEncoder(ServerShipInternal ship,
            Operation<ShipDataCommon> original) {
        if (ship instanceof Es loaded) {
            // Voidcraft's own serialization inside the engine's network pass (the tick overlay's SHIP_ENGINE).
            VsServerWork.voidcraftEnter();
            try {
                loaded.d.b = VSJacksonUtil.INSTANCE.getDeltaMapper().valueToTree(loaded.b);
            } finally {
                VsServerWork.voidcraftLeave();
            }
        }
        return original.call(ship);
    }

    @Inject(method = "i()V", at = @At("RETURN"), remap = false)
    private void voidcraft$endFanOut(CallbackInfo callback) {
        voidcraft$fanOut.end();
    }
}
