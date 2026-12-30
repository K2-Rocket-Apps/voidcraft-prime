package dev.voidcraft.contract.profile;

import dev.voidcraft.model.profile.TickWork;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Optional;

/** Versioned bounded binary encoding. Unknown values and trailing bytes invalidate the frame. */
public final class ProfileWire {
    public static final int MAX = 1024;
    private static final byte VERSION = 1;

    private ProfileWire() { }

    public static byte[] encode(ProfileRequest ask) {
        return ByteBuffer.allocate(11).put(VERSION).put((byte) ask.view().ordinal())
                .putInt(ask.selector()).put((byte) ask.page()).putInt(ask.requestId()).array();
    }

    public static Optional<ProfileRequest> request(byte[] data) {
        if (data.length != 11 || data[0] != VERSION || data[1] < 0 || data[1] >= ProfilePage.values().length) {
            return Optional.empty();
        }
        try {
            return Optional.of(new ProfileRequest(ProfilePage.values()[data[1]], ByteBuffer.wrap(data).getInt(2),
                    data[6], ByteBuffer.wrap(data).getInt(7)));
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    public static byte[] encode(ProfileFrame frame) {
        ByteBuffer b = ByteBuffer.allocate(MAX);
        b.put(VERSION).put((byte) (frame.denied() ? 2 : frame.detail().isPresent() ? 1 : 0));
        b.putLong(frame.sequence()).putLong(frame.millis()).putLong(frame.generation()).putLong(frame.intervalMillis());
        var interval = frame.interval();
        b.putInt(frame.requestId()).putInt(interval.count()).putInt(interval.meanUs()).putInt(interval.peakUs())
                .putLong(interval.peakTick()).putInt(interval.late());
        var t = frame.summary();
        b.putDouble(t.one()).putDouble(t.five()).putDouble(t.minute()).putInt(t.samples()).putInt(t.latest())
                .putInt(t.p50()).putInt(t.p95()).putInt(t.p99()).putInt(t.max()).putInt(t.late());
        frame.detail().ifPresent(d -> {
            b.put((byte) d.view().ordinal()).putInt(d.selector()).putInt(d.page()).putInt(d.pages()).putInt(d.ticks())
                    .putInt(d.shipCount()).putInt(d.wallUs()).putInt(d.cpuUs()).putInt(d.gcUs()).putInt(d.shipsUs())
                    .putInt(d.sharedUs()).putInt(d.outsideUs()).putInt(d.otherUs()).putInt(d.overflowUs());
            b.putInt(d.selectionUs()).putInt(d.solves()).put((byte) d.rows().size());
            for (var row : d.rows()) {
                b.putInt(row.id()).putInt(row.meanUs()).putInt(row.peakUs()).putInt(row.active())
                        .putInt(row.calls()).putInt(row.phases());
            }
        });
        return Arrays.copyOf(b.array(), b.position());
    }

    public static Optional<ProfileFrame> frame(byte[] data) {
        if (data.length < 2 || data.length > MAX || data[0] != VERSION || data[1] < 0 || data[1] > 2) {
            return Optional.empty();
        }
        try {
            ByteBuffer b = ByteBuffer.wrap(data).position(2);
            long sequence = b.getLong(), millis = b.getLong();
            long generation = b.getLong(), interval = b.getLong();
            int requestId = b.getInt();
            var window = new ProfileFrame.Interval(b.getInt(), b.getInt(), b.getInt(), b.getLong(), b.getInt());
            var t = new TickSummary(b.getDouble(), b.getDouble(), b.getDouble(), b.getInt(), b.getInt(),
                    b.getInt(), b.getInt(), b.getInt(), b.getInt(), b.getInt());
            var detail = data[1] == 1 ? Optional.of(detail(b)) : Optional.<WorkDetail>empty();
            if (b.hasRemaining()) {
                return Optional.empty();
            }
            return Optional.of(new ProfileFrame(sequence, millis, t, detail, data[1] == 2, generation, interval,
                    requestId, window));
        } catch (IllegalArgumentException | BufferUnderflowException invalid) {
            return Optional.empty();
        }
    }

    private static WorkDetail detail(ByteBuffer b) {
        int mode = b.get();
        if (mode < 0 || mode >= ProfilePage.values().length) {
            throw new IllegalArgumentException("unknown timing view");
        }
        var ask = new ProfileRequest(ProfilePage.values()[mode], b.getInt(), b.getInt());
        int pages = b.getInt(), ticks = b.getInt(), ships = b.getInt(), wall = b.getInt(), cpu = b.getInt();
        int gc = b.getInt(), ship = b.getInt(), shared = b.getInt(), outside = b.getInt(), other = b.getInt();
        int overflow = b.getInt();
        int selection = b.getInt(), solves = b.getInt(), count = b.get();
        if (count < 0 || count > WorkDetail.LIMIT) {
            throw new IllegalArgumentException("invalid row count");
        }
        var rows = new ArrayList<WorkDetail.Row>(count);
        for (int i = 0; i < count; i++) {
            var row = new WorkDetail.Row(b.getInt(), b.getInt(), b.getInt(), b.getInt(), b.getInt(), b.getInt());
            if ((ask.view() == ProfilePage.SHIPS || ask.view() == ProfilePage.SYSTEM) && row.id() == 0
                    || row.active() > ticks || ask.view() == ProfilePage.PHASES && row.id() >= 11
                    || (ask.view() == ProfilePage.SHIP || ask.view() == ProfilePage.SYSTEMS)
                    && row.id() >= TickWork.values().length) {
                throw new IllegalArgumentException("invalid row id");
            }
            rows.add(row);
        }
        return new WorkDetail(ask.view(), ask.selector(), ask.page(), pages, ticks, ships,
                wall, cpu, gc, ship, shared, outside, other, overflow, selection, solves, rows);
    }
}
