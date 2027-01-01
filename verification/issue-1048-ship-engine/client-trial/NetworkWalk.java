package dev.voidcraft.adapter.fabric.client.ship;

import dev.voidcraft.contract.hull.AboardWire;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.hull.SupportRecord;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.resources.ResourceLocation;

/** Replay a real client path through the server, one outstanding report at a time. */
final class NetworkWalk {
    private static final ResourceLocation MOVE = new ResourceLocation(AboardWire.MOVE);
    private final List<AboardWire.Move> reports = new ArrayList<>();
    private final ShipId id;
    private boolean sending;
    private boolean waiting;
    private int next;
    private int floorCorrections;
    private int delay;
    private double worst;

    NetworkWalk(ShipId id) {
        this.id = id;
    }

    void install() {
        if (!ClientPlayNetworking.registerGlobalReceiver(new ResourceLocation(AboardWire.STATE),
                (game, handler, data, sender) -> {
                    int length = data.readableBytes();
                    if (length > AboardWire.MAX_STATE_BYTES) return;
                    var bytes = new byte[length];
                    data.readBytes(bytes);
                    game.execute(() -> receive(bytes));
                })) throw new AssertionError("duplicate support channel");
        ClientTickEvents.END_CLIENT_TICK.register(game -> {
            if (!sending || waiting || delay-- > 0) return;
            if (game.getCurrentServer() == null || !game.getCurrentServer().ip.startsWith("127.0.0.1:")) {
                throw new AssertionError("wrong test connection");
            }
            var payload = PacketByteBufs.create();
            payload.writeBytes(AboardWire.encode(reports.get(next)));
            waiting = true;
            ClientPlayNetworking.send(MOVE, payload);
        });
    }

    void record(int step, ModelPoint feet, boolean ground) {
        if (step != reports.size()) throw new AssertionError("missing client pose");
        reports.add(new AboardWire.Move(1, step + 1, 1, 1, step, feet, 0, 0, ground));
    }

    void start() {
        if (reports.size() != 61 || !ClientPlayNetworking.canSend(MOVE)) {
            throw new AssertionError("movement channel or poses missing");
        }
        var end = reports.get(60).feet();
        reports.add(new AboardWire.Move(2, 62, 1, 1, 60, end, 0, 0, true));
        reports.add(new AboardWire.Move(1, 63, 1, 1, 60, end.plus(new ModelVector(8, 0, 0)), 0, 0, true));
        reports.add(new AboardWire.Move(1, 64, 1, 1, 61, end, 0, 0, true));
        reports.add(new AboardWire.Move(1, 65, 1, 1, 60, end, 0, 0, true));
        reports.add(reports.get(64));
        sending = true;
    }

    private void receive(byte[] bytes) {
        try {
            if (!sending || !waiting) throw new AssertionError("unsolicited state");
            var state = AboardWire.state(bytes, (visit, number) ->
                    visit == 1 && number == 1 ? Optional.of(id) : Optional.empty());
            var move = reports.get(next);
            if (state.visit() != 1 || state.sequence() != move.sequence() || !state.support().aboard(id, 1)
                    || state.support().step() != Math.min(60, next)) throw new AssertionError("state mismatch");
            var actual = ((SupportRecord.Deck) state.support().frame()).feet();
            var expected = reports.get(Math.min(60, next)).feet();
            worst = Math.max(worst, actual.minus(expected).length());
            String status = switch (next) {
                case 61 -> "WRONG_SHIP";
                case 62 -> "TOO_FAR";
                case 63 -> "FUTURE_STEP";
                case 65 -> "DUPLICATE";
                default -> move.onGround() ? "ACCEPTED" : "GROUND_MISMATCH";
            };
            if (!status.equals(state.reason()) || worst > 1e-7) throw new AssertionError("reply " + state);
            if (status.equals("GROUND_MISMATCH")) floorCorrections++;
            waiting = false;
            delay = 1;
            if (++next == reports.size()) {
                sending = false;
                System.out.println("NETWORK PASS replies=" + next + " floorCorrections=" + floorCorrections
                        + " worstMetres=" + worst);
            }
        } catch (Throwable failure) {
            sending = false;
            System.out.println("NETWORK FAIL index=" + next + " " + failure);
            failure.printStackTrace();
        }
    }
}
