package dev.voidcraft.contract.hull;

import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.hull.SupportRecord;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.nio.ByteBuffer;
import java.util.Objects;
import java.util.Optional;
import java.util.function.ToIntFunction;

/** Client deck movement and server support. A ship number has meaning only within a single visit. */
public final class AboardWire {
    public static final String MOVE = "voidcraft:aboard_move_v1";
    public static final String STATE = "voidcraft:aboard_state_v1";
    public static final int MOVE_BYTES = 66;
    public static final int MAX_STATE_BYTES = 378;
    private static final int MAX_REASON = 256;

    private AboardWire() {
    }

    @FunctionalInterface
    public interface Lookup {
        Optional<ShipId> resolve(long visit, int number);
    }

    public record Move(long visit, long sequence, int number, int incarnation, long drawnStep, ModelPoint feet,
            float yaw, float pitch, boolean onGround) {
        public Move {
            if (visit < 0 || sequence < 0 || incarnation < 0 || drawnStep < 0) {
                throw new IllegalArgumentException("invalid movement time or incarnation");
            }
            HullBytes.connection(number);
            Objects.requireNonNull(feet);
            HullBytes.angles(yaw, pitch);
        }
    }

    public record State(long visit, long sequence, SupportRecord support, String reason) {
        public State {
            if (visit < 0 || sequence < 0) {
                throw new IllegalArgumentException("invalid support visit or sequence");
            }
            Objects.requireNonNull(support);
            Objects.requireNonNull(reason);
        }
    }

    public static byte[] encode(Move move) {
        var out = HullBytes.start(MOVE_BYTES).putLong(move.visit()).putLong(move.sequence())
                .putInt(move.number()).putInt(move.incarnation()).putLong(move.drawnStep());
        HullBytes.put(out, move.feet());
        out.putFloat(move.yaw()).putFloat(move.pitch()).put((byte) (move.onGround() ? 1 : 0));
        return out.array();
    }

    public static Move move(byte[] bytes) {
        return HullBytes.read(bytes, MOVE_BYTES, in -> new Move(in.getLong(), in.getLong(), in.getInt(),
                in.getInt(), in.getLong(), HullBytes.point(in), in.getFloat(), in.getFloat(), HullBytes.flag(in)));
    }

    public static byte[] encode(State state, ToIntFunction<ShipId> connection) {
        var out = HullBytes.start(MAX_STATE_BYTES).putLong(state.visit()).putLong(state.sequence());
        var support = state.support();
        out.put((byte) support.kind().ordinal());
        if (support.frame() instanceof SupportRecord.Deck deck) {
            out.putInt(HullBytes.connection(connection.applyAsInt(deck.ship()))).putInt(deck.incarnation());
            HullBytes.put(out, deck.feet());
            out.putDouble(deck.velocity().x()).putDouble(deck.velocity().y()).putDouble(deck.velocity().z());
            HullBytes.put(out, deck.lastSafe());
        } else {
            var world = (SupportRecord.World) support.frame();
            out.putDouble(world.feet().x()).putDouble(world.feet().y()).putDouble(world.feet().z());
            out.putDouble(world.velocity().x()).putDouble(world.velocity().y()).putDouble(world.velocity().z());
            out.putDouble(world.lastSafe().x()).putDouble(world.lastSafe().y()).putDouble(world.lastSafe().z());
        }
        out.putFloat(support.yaw()).putFloat(support.pitch());
        out.put((byte) support.down().ordinal()).put((byte) support.hold().ordinal());
        out.putLong(support.step()).putInt(support.ticksSinceContact());
        HullBytes.text(out, state.reason(), MAX_REASON);
        return HullBytes.finish(out);
    }

    public static State state(byte[] bytes, Lookup lookup) {
        return HullBytes.read(bytes, MAX_STATE_BYTES, in -> {
            long visit = in.getLong();
            long sequence = in.getLong();
            SupportRecord.Frame frame = switch (HullBytes.kind(in, SupportRecord.Kind.values())) {
                case WORLD -> new SupportRecord.World(world(in),
                        new WorldVector(in.getDouble(), in.getDouble(), in.getDouble()), world(in));
                case SHIP -> deck(in, visit, lookup);
            };
            var support = new SupportRecord(frame, in.getFloat(), in.getFloat(),
                    HullBytes.kind(in, SupportRecord.Down.values()), HullBytes.kind(in, SupportRecord.Hold.values()),
                    in.getLong(), in.getInt());
            return new State(visit, sequence, support, HullBytes.text(in, MAX_REASON));
        });
    }

    private static SupportRecord.Deck deck(ByteBuffer in, long visit, Lookup lookup) {
        int number = HullBytes.connection(in.getInt());
        var ship = lookup.resolve(visit, number)
                .orElseThrow(() -> new IllegalArgumentException("ship not present on visit"));
        return new SupportRecord.Deck(ship, in.getInt(), HullBytes.point(in),
                new ModelVector(in.getDouble(), in.getDouble(), in.getDouble()), HullBytes.point(in));
    }

    private static WorldPoint world(ByteBuffer in) {
        return new WorldPoint(in.getDouble(), in.getDouble(), in.getDouble());
    }
}
