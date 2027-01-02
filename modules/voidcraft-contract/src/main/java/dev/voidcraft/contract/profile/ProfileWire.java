package dev.voidcraft.contract.profile;

import dev.voidcraft.model.profile.TickWork;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * Versioned, bounded binary encoding of the {@code voidcraft:tps_v2} channel. Integers are canonical unsigned
 * varints (a value is written in its shortest form and any other form is refused); a peak is sent as its excess
 * over the mean. Unknown values, truncation, overlong numbers, malformed UTF-8 and trailing bytes invalidate the
 * whole message.
 */
public final class ProfileWire {
    /** The largest frame either side accepts; {@code ProfileWireTest} proves the widest legal frame fits. */
    public static final int MAX = 8773;
    /** The largest request. */
    public static final int REQUEST_MAX = 13;
    private static final byte VERSION = 2;

    private ProfileWire() { }

    public static byte[] encode(ProfileRequest ask) {
        var out = new Out(REQUEST_MAX);
        out.b(VERSION).b(ask.view().ordinal()).b(ask.focus().ordinal()).v(ask.focusId()).v(ask.requestId());
        return out.bytes();
    }

    public static Optional<ProfileRequest> request(byte[] data) {
        if (data == null || data.length < 5 || data.length > REQUEST_MAX) {
            return Optional.empty();
        }
        try {
            var in = ByteBuffer.wrap(data);
            if (in.get() != VERSION) {
                return Optional.empty();
            }
            var view = pick(ProfileView.values(), in.get());
            var focus = pick(FocusKind.values(), in.get());
            var ask = new ProfileRequest(view, focus, v(in), v(in));
            return in.hasRemaining() ? Optional.empty() : Optional.of(ask);
        } catch (IllegalArgumentException | BufferUnderflowException invalid) {
            return Optional.empty();
        }
    }

    public static byte[] encode(ProfileOpen open) {
        var out = new Out(REQUEST_MAX);
        out.b(VERSION).b(open.tab().ordinal()).b(open.focus().ordinal()).v(open.focusId());
        return out.bytes();
    }

    public static Optional<ProfileOpen> open(byte[] data) {
        if (data == null || data.length < 4 || data.length > REQUEST_MAX) {
            return Optional.empty();
        }
        try {
            var in = ByteBuffer.wrap(data);
            if (in.get() != VERSION) {
                return Optional.empty();
            }
            var open = new ProfileOpen(pick(ProfileOpen.Tab.values(), in.get()), pick(FocusKind.values(), in.get()),
                    v(in));
            return in.hasRemaining() ? Optional.empty() : Optional.of(open);
        } catch (IllegalArgumentException | BufferUnderflowException invalid) {
            return Optional.empty();
        }
    }

    public static byte[] encode(ProfileFrame frame) {
        var out = new Out(MAX);
        out.b(VERSION).b(frame.denied() ? 2 : frame.overview().isPresent() ? 1 : 0);
        out.l(frame.sequence()).l(frame.millis()).l(frame.generation()).l(frame.intervalMillis()).v(frame.requestId());
        var i = frame.interval();
        out.v(i.count()).v(i.meanUs()).v(i.peakUs() - i.meanUs()).l(i.peakTick()).v(i.late());
        var t = frame.summary();
        out.d(t.one()).d(t.five()).d(t.minute()).v(t.samples()).v(t.latest()).v(t.p50()).v(t.p95()).v(t.p99())
                .v(t.max()).v(t.late());
        frame.overview().ifPresent(o -> overview(out, o));
        return out.bytes();
    }

    private static void overview(Out out, TickOverview o) {
        out.v(o.ticks()).v(o.solves()).v(o.wallUs()).v(o.cpuUs() + 1).v(o.gcUs()).v(o.minecraftUs())
                .v(o.skiesUs()).v(o.voidcraftUs()).v(o.otherUs()).v(o.shipsUs()).v(o.sharedUs());
        works(out, o.systems());
        ships(out, o.ships());
        out.v(o.moreShips()).v(o.moreShipsUs());
        works(out, o.phases());
        out.v(o.recent().size());
        for (var tick : o.recent()) {
            out.v(tick.wallUs()).v(tick.minecraftUs()).v(tick.skiesUs()).v(tick.voidcraftUs());
        }
        var focus = o.focus();
        out.b(focus.map(f -> f.kind().ordinal()).orElse(0));
        focus.ifPresent(f -> {
            out.v(f.id()).s(f.name()).v(f.meanUs()).v(f.peakUs() - f.meanUs()).v(f.sharedUs());
            works(out, f.systems());
            ships(out, f.ships());
        });
    }

    private static void works(Out out, List<TickOverview.Work> rows) {
        out.v(rows.size());
        for (var w : rows) {
            out.v(w.id()).v(w.meanUs()).v(w.peakUs() - w.meanUs()).v(w.calls()).v(w.active());
        }
    }

    private static void ships(Out out, List<TickOverview.Ship> rows) {
        out.v(rows.size());
        for (var s : rows) {
            out.v(s.id()).s(s.name()).v(s.meanUs()).v(s.peakUs() - s.meanUs()).v(s.top().size());
            for (var share : s.top()) {
                out.v(share.work()).v(share.meanUs());
            }
        }
    }

    public static Optional<ProfileFrame> frame(byte[] data) {
        if (data == null || data.length < 2 || data.length > MAX || data[0] != VERSION || data[1] < 0
                || data[1] > 2) {
            return Optional.empty();
        }
        try {
            var in = ByteBuffer.wrap(data).position(2);
            long sequence = l(in), millis = l(in), generation = l(in), interval = l(in);
            int requestId = v(in);
            int count = v(in), mean = v(in);
            var window = new ProfileFrame.Interval(count, mean, peak(mean, v(in)), l(in), v(in));
            var t = new TickSummary(in.getDouble(), in.getDouble(), in.getDouble(), v(in), v(in), v(in), v(in),
                    v(in), v(in), v(in));
            var overview = data[1] == 1 ? Optional.of(overview(in)) : Optional.<TickOverview>empty();
            if (in.hasRemaining()) {
                return Optional.empty();
            }
            return Optional.of(new ProfileFrame(sequence, millis, t, overview, data[1] == 2, generation, interval,
                    requestId, window));
        } catch (IllegalArgumentException | BufferUnderflowException invalid) {
            return Optional.empty();
        }
    }

    private static TickOverview overview(ByteBuffer in) {
        int ticks = v(in), solves = v(in), wall = v(in), cpu = v(in) - 1, gc = v(in), minecraft = v(in);
        int skies = v(in), voidcraft = v(in), other = v(in), ships = v(in), shared = v(in);
        var systems = works(in, TickWork.values().length);
        var rows = ships(in, TickOverview.SHIPS);
        int more = v(in), moreUs = v(in);
        var phases = works(in, TickOverview.PHASES);
        int n = size(in, TickOverview.RECENT);
        var recent = new ArrayList<TickOverview.Tick>(n);
        for (int i = 0; i < n; i++) {
            recent.add(new TickOverview.Tick(v(in), v(in), v(in), v(in)));
        }
        var kind = pick(FocusKind.values(), in.get());
        Optional<TickOverview.Focus> focus = Optional.empty();
        if (kind != FocusKind.NONE) {
            int id = v(in);
            String name = s(in);
            int mean = v(in), peak = peak(mean, v(in)), alone = v(in);
            focus = Optional.of(new TickOverview.Focus(kind, id, name, mean, peak, alone,
                    works(in, TickWork.values().length), ships(in, TickOverview.SHIPS)));
        }
        return new TickOverview(ticks, solves, wall, cpu, gc, minecraft, skies, voidcraft, other, ships, shared,
                systems, rows, more, moreUs, phases, recent, focus);
    }

    private static List<TickOverview.Work> works(ByteBuffer in, int limit) {
        int n = size(in, limit);
        var rows = new ArrayList<TickOverview.Work>(n);
        for (int i = 0; i < n; i++) {
            int id = v(in), mean = v(in);
            rows.add(new TickOverview.Work(id, mean, peak(mean, v(in)), v(in), v(in)));
        }
        return rows;
    }

    private static List<TickOverview.Ship> ships(ByteBuffer in, int limit) {
        int n = size(in, limit);
        var rows = new ArrayList<TickOverview.Ship>(n);
        for (int i = 0; i < n; i++) {
            int id = v(in);
            String name = s(in);
            int mean = v(in), peak = peak(mean, v(in));
            int shares = size(in, TickOverview.TOP);
            var top = new ArrayList<TickOverview.Share>(shares);
            for (int j = 0; j < shares; j++) {
                top.add(new TickOverview.Share(v(in), v(in)));
            }
            rows.add(new TickOverview.Ship(id, name, mean, peak, top));
        }
        return rows;
    }

    private static int peak(int mean, int excess) {
        long peak = (long) mean + excess;
        if (mean < 0 || excess < 0 || peak > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("invalid peak");
        }
        return (int) peak;
    }

    private static int size(ByteBuffer in, int limit) {
        int n = v(in);
        if (n < 0 || n > limit) {
            throw new IllegalArgumentException("invalid count");
        }
        return n;
    }

    private static <E> E pick(E[] values, byte ordinal) {
        if (ordinal < 0 || ordinal >= values.length) {
            throw new IllegalArgumentException("unknown value");
        }
        return values[ordinal];
    }

    /** A canonical unsigned 32-bit varint, returned as the int with those bits. */
    private static int v(ByteBuffer in) {
        long value = read(in, 5);
        if (value > 0xFFFF_FFFFL) {
            throw new IllegalArgumentException("varint out of range");
        }
        return (int) value;
    }

    private static long l(ByteBuffer in) {
        long value = read(in, 9);
        if (value < 0) {
            throw new IllegalArgumentException("varlong out of range");
        }
        return value;
    }

    private static long read(ByteBuffer in, int most) {
        long value = 0;
        for (int i = 0; i < most; i++) {
            int b = in.get() & 0xFF;
            value |= (long) (b & 0x7F) << (7 * i);
            if ((b & 0x80) == 0) {
                if (b == 0 && i > 0) {
                    throw new IllegalArgumentException("overlong varint");
                }
                return value;
            }
        }
        throw new IllegalArgumentException("varint too long");
    }

    private static String s(ByteBuffer in) {
        int n = size(in, TickOverview.NAME_BYTES);
        byte[] bytes = new byte[n];
        in.get(bytes);
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException malformed) {
            throw new IllegalArgumentException("malformed name");
        }
    }

    private static final class Out {
        private final byte[] data;
        private int at;

        Out(int capacity) {
            data = new byte[capacity];
        }

        Out b(int value) {
            data[at++] = (byte) value;
            return this;
        }

        Out v(int value) {
            return l(value & 0xFFFF_FFFFL);
        }

        Out l(long value) {
            while ((value & ~0x7FL) != 0) {
                b((int) (value & 0x7F) | 0x80);
                value >>>= 7;
            }
            return b((int) value);
        }

        Out d(double value) {
            long bits = Double.doubleToLongBits(value);
            for (int shift = 56; shift >= 0; shift -= 8) {
                b((int) (bits >>> shift));
            }
            return this;
        }

        Out s(String text) {
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            v(bytes.length);
            System.arraycopy(bytes, 0, data, at, bytes.length);
            at += bytes.length;
            return this;
        }

        byte[] bytes() {
            return Arrays.copyOf(data, at);
        }
    }
}
