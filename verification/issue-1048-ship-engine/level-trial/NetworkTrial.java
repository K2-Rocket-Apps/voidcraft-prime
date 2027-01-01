package dev.voidcraft.bootstrap.engine.own;

import dev.voidcraft.contract.hull.AboardWire;
import dev.voidcraft.engine.live.BodySlide;
import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.hull.SupportRecord;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.trial.ScriptedPlate;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Test-only packet endpoint for one disposable loopback connection and a real private level. */
public final class NetworkTrial {
    private static final ShipId ID = new ShipId(1048, 1);
    private static final ResourceLocation STATE = new ResourceLocation(AboardWire.STATE);
    private static final ModelVector HALF = new ModelVector(0.3, 0.9, 0.3);
    private final AboardMoveCheck movement = new AboardMoveCheck();
    private ModelPoint feet = ShipBand.PIVOT.plus(new ModelVector(2.5, 0, -6.5));
    private MinecraftServer owner;
    private ServerPlayer witness;
    private Function<BlockRegion, List<BodySlide.Shape>> shapes;
    private int reports;

    public void start(MinecraftServer server, Function<BlockRegion, List<BodySlide.Shape>> shapes) {
        this.owner = server;
        this.shapes = shapes;
        System.out.println("NETWORK private deck ready");
    }

    public void install() {
        if (!ServerPlayNetworking.registerGlobalReceiver(new ResourceLocation(AboardWire.MOVE),
                (server, player, handler, data, response) -> {
                    if (data.readableBytes() != AboardWire.MOVE_BYTES) return;
                    var bytes = new byte[AboardWire.MOVE_BYTES];
                    data.readBytes(bytes);
                    server.execute(() -> receive(server, player, bytes));
                })) throw new AssertionError("duplicate movement channel");
    }

    private SupportRecord.Deck support() {
        return new SupportRecord.Deck(ID, 1, feet, ModelVector.ZERO, feet);
    }

    private void receive(MinecraftServer server, ServerPlayer player, byte[] bytes) {
        try {
            if (server != owner || !server.isSameThread() || !player.getGameProfile().getName().equals("DeckWitness")
                    || witness != null && player != witness || player.isSpectator() || reports >= 66) {
                throw new AssertionError("unexpected movement source");
            }
            witness = player;
            var move = AboardWire.move(bytes);
            int step = Math.min(60, reports);
            var deck = new AboardMoveCheck.Deck(server.getTickCount(), step, support(),
                    ScriptedPlate.frame(step), HALF, 1, shapes);
            var checked = movement.check(move, (visit, number) -> visit == 1 && number == 1
                    ? Optional.of(ID) : Optional.empty(), deck);
            if (checked.resolved()) feet = checked.feet();
            var now = new SupportRecord(support(), move.yaw(), move.pitch(), SupportRecord.Down.DECK,
                    SupportRecord.Hold.GRAVITY, step, 0);
            var state = new AboardWire.State(1, move.sequence(), now, checked.status().name());
            var out = PacketByteBufs.create();
            out.writeBytes(AboardWire.encode(state, id -> id.equals(ID) ? 1 : 0));
            ServerPlayNetworking.send(player, STATE, out);
            reports++;
            System.out.println("NETWORK reply=" + reports + " tick=" + server.getTickCount()
                    + " seq=" + move.sequence() + " result=" + checked.status() + " feet=" + feet);
        } catch (Throwable failure) {
            System.out.println("NETWORK FAIL " + failure);
            failure.printStackTrace();
        }
    }
}
