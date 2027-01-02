package dev.voidcraft.contract.fighter;

import dev.voidcraft.model.fighter.FighterActivity;
import dev.voidcraft.model.fighter.FighterEvent;
import dev.voidcraft.model.fighter.FighterInput;
import dev.voidcraft.model.fighter.FighterStyle;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.nio.BufferOverflowException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** The fighter scenario's two messages as bytes. A message that is not exactly right is refused whole. */
public final class FighterCodec {

    /** The most bytes one client message takes. */
    public static final int MAX_CONTROLS_BYTES = 64;
    /** The most bytes one server message takes. */
    public static final int MAX_SCENE_BYTES = 8_192;
    private static final byte VERSION = 1;

    private FighterCodec() {
    }

    /** @return one client tick as bytes */
    public static byte[] encode(FighterControls c) {
        ByteBuffer out = ByteBuffer.allocate(MAX_CONTROLS_BYTES);
        FighterInput in = c.input();
        out.put(VERSION).put((byte) c.style().id())
                .put((byte) (c.activity().map(FighterActivity::ordinal).orElse(-1).intValue()));
        rotation(out, in.aim());
        out.put(unit(in.lever())).put(unit(in.push())).put(unit(in.left())).put(unit(in.up()));
        out.put((byte) ((in.boost() ? 1 : 0) | (in.brake() ? 2 : 0) | (in.drift() ? 4 : 0) | (in.assist() ? 8 : 0)
                | (in.flip() ? 16 : 0) | (c.shot().isPresent() ? 32 : 0)));
        out.putDouble(c.viewTick());
        c.shot().ifPresent(way -> vector(out, way));
        return Arrays.copyOf(out.array(), out.position());
    }

    /**
     * @return the client tick
     * @throws IllegalArgumentException when the bytes are not one
     */
    public static FighterControls controls(byte[] bytes) {
        try {
            ByteBuffer in = ByteBuffer.wrap(bytes);
            version(in);
            FighterStyle style = FighterStyle.fromId(in.get());
            int activity = in.get();
            Rotation aim = rotation(in);
            double lever = in.get() / 127.0;
            double push = in.get() / 127.0;
            double left = in.get() / 127.0;
            double up = in.get() / 127.0;
            int flags = in.get();
            double view = in.getDouble();
            Optional<WorldVector> shot = (flags & 32) != 0 ? Optional.of(vector(in)) : Optional.empty();
            whole(in);
            return new FighterControls(style, activity < 0 ? Optional.empty()
                    : Optional.of(FighterActivity.of(activity)), new FighterInput(aim, lever, push, left, up,
                    (flags & 1) != 0, (flags & 2) != 0, (flags & 4) != 0, (flags & 8) != 0, (flags & 16) != 0),
                    Double.isFinite(view) ? view : 0, shot);
        } catch (BufferUnderflowException | NullPointerException broken) {
            throw new IllegalArgumentException("a fighter message was cut short", broken);
        }
    }

    /** @return one server tick as bytes */
    public static byte[] encode(FighterScene s) {
        ByteBuffer out = ByteBuffer.allocate(MAX_SCENE_BYTES);
        try {
            out.put(VERSION).putLong(s.tick());
            point(out, s.middle());
            point(out, s.at());
            vector(out, s.velocity());
            rotation(out, s.attitude());
            out.put((byte) s.style().id()).put((byte) s.activity().ordinal());
            out.putFloat((float) s.energy()).putFloat((float) s.heat()).putFloat((float) s.shield())
                    .putFloat((float) s.hull());
            out.put((byte) ((s.locked() ? 1 : 0) | (s.jammed() ? 2 : 0) | (s.safe() ? 4 : 0)
                    | (s.outside() ? 8 : 0)));
            FighterScene.Score n = s.score();
            out.putInt(n.kills()).putInt(n.deaths()).putInt(n.fired()).putInt(n.hits()).putInt(n.wave())
                    .putInt(n.nextRing()).putInt(n.lapTicks()).putInt(n.bestLap());
            out.put((byte) s.drones().size());
            for (FighterScene.Drone d : s.drones()) {
                out.putInt(d.id()).put((byte) d.kind().ordinal());
                point(out, d.at());
                vector(out, d.velocity());
                rotation(out, d.attitude());
                out.putFloat((float) d.health()).put((byte) (d.boosting() ? 1 : 0));
            }
            out.put((byte) s.events().size());
            for (FighterEvent e : s.events()) {
                out.put((byte) e.kind().ordinal()).putInt(e.subject());
                point(out, e.at());
                vector(out, e.velocity());
                out.putFloat((float) e.amount());
            }
        } catch (BufferOverflowException large) {
            throw new IllegalStateException("a fighter scene is larger than " + MAX_SCENE_BYTES + " bytes", large);
        }
        return Arrays.copyOf(out.array(), out.position());
    }

    /**
     * @return the server tick
     * @throws IllegalArgumentException when the bytes are not one
     */
    public static FighterScene scene(byte[] bytes) {
        try {
            ByteBuffer in = ByteBuffer.wrap(bytes);
            version(in);
            long tick = in.getLong();
            WorldPoint middle = point(in);
            WorldPoint at = point(in);
            WorldVector velocity = vector(in);
            Rotation attitude = rotation(in);
            FighterStyle style = FighterStyle.fromId(in.get());
            FighterActivity activity = FighterActivity.of(in.get());
            double energy = in.getFloat();
            double heat = in.getFloat();
            double shield = in.getFloat();
            double hull = in.getFloat();
            int flags = in.get();
            FighterScene.Score score = new FighterScene.Score(in.getInt(), in.getInt(), in.getInt(), in.getInt(),
                    in.getInt(), in.getInt(), in.getInt(), in.getInt());
            List<FighterScene.Drone> drones = new ArrayList<>();
            for (int i = count(in, FighterScene.MAX_DRONES); i > 0; i--) {
                drones.add(new FighterScene.Drone(in.getInt(), FighterActivity.of(in.get()), point(in), vector(in),
                        rotation(in), in.getFloat(), in.get() != 0));
            }
            List<FighterEvent> events = new ArrayList<>();
            for (int i = count(in, FighterScene.MAX_EVENTS); i > 0; i--) {
                int kind = in.get();
                if (kind < 0 || kind >= FighterEvent.Kind.values().length) {
                    throw new IllegalArgumentException("no fighter event " + kind);
                }
                events.add(new FighterEvent(FighterEvent.Kind.values()[kind], in.getInt(), point(in), vector(in),
                        in.getFloat()));
            }
            whole(in);
            return new FighterScene(tick, middle, at, velocity, attitude, style, activity, energy,
                    (flags & 1) != 0, heat, (flags & 2) != 0, shield, hull, (flags & 4) != 0, (flags & 8) != 0,
                    score, drones, events);
        } catch (BufferUnderflowException | NullPointerException broken) {
            throw new IllegalArgumentException("a fighter message was cut short", broken);
        }
    }

    private static void version(ByteBuffer in) {
        byte version = in.get();
        if (version != VERSION) {
            throw new IllegalArgumentException("fighter message version " + version);
        }
    }

    private static void whole(ByteBuffer in) {
        if (in.hasRemaining()) {
            throw new IllegalArgumentException(in.remaining() + " bytes after a fighter message");
        }
    }

    private static int count(ByteBuffer in, int most) {
        int count = in.get();
        if (count < 0 || count > most) {
            throw new IllegalArgumentException(count + " entries, of at most " + most);
        }
        return count;
    }

    private static byte unit(double value) {
        return (byte) Math.round(value * 127);
    }

    private static void point(ByteBuffer out, WorldPoint p) {
        out.putDouble(p.x()).putDouble(p.y()).putDouble(p.z());
    }

    private static WorldPoint point(ByteBuffer in) {
        return new WorldPoint(in.getDouble(), in.getDouble(), in.getDouble());
    }

    private static void vector(ByteBuffer out, WorldVector v) {
        out.putFloat((float) v.x()).putFloat((float) v.y()).putFloat((float) v.z());
    }

    private static WorldVector vector(ByteBuffer in) {
        return new WorldVector(in.getFloat(), in.getFloat(), in.getFloat());
    }

    private static void rotation(ByteBuffer out, Rotation r) {
        out.putFloat((float) r.x()).putFloat((float) r.y()).putFloat((float) r.z()).putFloat((float) r.w());
    }

    private static Rotation rotation(ByteBuffer in) {
        float x = in.getFloat();
        float y = in.getFloat();
        float z = in.getFloat();
        float w = in.getFloat();
        double norm = (double) x * x + (double) y * y + (double) z * z + (double) w * w;
        if (!(Math.abs(norm - 1) < 0.01)) {
            throw new IllegalArgumentException("not a turn: " + x + " " + y + " " + z + " " + w);
        }
        return Rotation.normalized(x, y, z, w);
    }
}
