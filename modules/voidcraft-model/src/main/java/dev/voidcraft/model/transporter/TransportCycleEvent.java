package dev.voidcraft.model.transporter;

import dev.voidcraft.model.space.WorldPoint;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * One moment of a transport, as a client near either end is told it on {@code voidcraft:transporter_cycle} (ADR-0152,
 * plan section 14.5). The server sends where each passenger's two slots are now, in world space, and how far through
 * the sequence it is; the client draws the beam from that and decides nothing.
 *
 * @param kind which moment
 * @param operation the operation's id
 * @param sequenceTick ticks since ENERGIZE on the server
 * @param legs each passenger's two slots, world space
 * @param look how the beam is drawn: its tint and pulses (plan section 14.2)
 * @param commitTick the sequence tick of the commit: 32 for the standard profile, later for an involuntary one, whose
 *     stages 1 to 3 stretch to fill its warning
 */
public record TransportCycleEvent(Kind kind, UUID operation, int sequenceTick, List<Leg> legs, Look look,
        int commitTick) {

    /** The wire version. */
    public static final int VERSION = 3;

    /** The standard profile's commit tick. */
    public static final int STANDARD_COMMIT = 32;

    /** The latest commit tick an event may name. */
    public static final int MAX_COMMIT = 1_200;

    /** The most legs an event carries. */
    public static final int MAX_LEGS = 16;

    /** The most bytes an event's wire form may take. */
    public static final int MAX_BYTES = 2_048;

    /** Which moment. */
    public enum Kind {
        /** ENERGIZE accepted, or a late joiner's first sight of a running sequence. */
        START,
        /** Where the slots are now, while the ships move. */
        UPDATE,
        /** The passengers were moved. */
        COMMIT,
        /** It ended with someone moved. */
        COMPLETE,
        /** It ended with nobody moved. */
        ABORT
    }

    /**
     * How a transport is drawn (plan section 14.2): its kind, never its outcome.
     *
     * <p>Append only: the ordinal is on the wire.
     */
    public enum Look {
        /** A voluntary transport, a recall or a beam-up: the blue-white beam. */
        STANDARD,
        /** An emergency extraction: the same beam with amber pulses. */
        EMERGENCY,
        /** A person beamed against their will: a red-violet tint, so it is never mistaken for a voluntary beam. */
        INVOLUNTARY;

        /**
         * @param kind an operation's kind
         * @return how it is drawn
         */
        public static Look of(TransportOperationKind kind) {
            return switch (Objects.requireNonNull(kind, "kind")) {
                case EMERGENCY_RECALL -> EMERGENCY;
                case INVOLUNTARY -> INVOLUNTARY;
                default -> STANDARD;
            };
        }
    }

    /**
     * A standard-looking event at the standard commit.
     *
     * @param kind which moment
     * @param operation the operation's id
     * @param sequenceTick ticks since ENERGIZE on the server
     * @param legs each passenger's two slots, world space
     */
    public TransportCycleEvent(Kind kind, UUID operation, int sequenceTick, List<Leg> legs) {
        this(kind, operation, sequenceTick, legs, Look.STANDARD, STANDARD_COMMIT);
    }

    /**
     * One passenger, with the ends of their beam a viewer is near: a player near only the destination is not told
     * where it came from, and the other way round (ADR-0152 Amendment 12).
     *
     * @param passenger the player
     * @param from their source slot, world space, when the viewer is near it
     * @param to their destination slot, world space, when the viewer is near it
     */
    public record Leg(UUID passenger, java.util.Optional<WorldPoint> from, java.util.Optional<WorldPoint> to) {

        public Leg {
            Objects.requireNonNull(passenger, "passenger");
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(to, "to");
            if (from.isEmpty() && to.isEmpty()) {
                throw new IllegalArgumentException("a leg names at least one end");
            }
        }

        /**
         * @param passenger the player
         * @param from their source slot
         * @param to their destination slot
         */
        public Leg(UUID passenger, WorldPoint from, WorldPoint to) {
            this(passenger, java.util.Optional.of(from), java.util.Optional.of(to));
        }
    }

    /**
     * @param near whether a viewer is near a point
     * @return what that viewer is sent: the legs with an end near them, each with only the ends near them; empty when
     *     none is
     */
    public java.util.Optional<TransportCycleEvent> seenFrom(java.util.function.Predicate<WorldPoint> near) {
        List<Leg> seen = new ArrayList<>();
        for (Leg leg : legs) {
            java.util.Optional<WorldPoint> from = leg.from().filter(near);
            java.util.Optional<WorldPoint> to = leg.to().filter(near);
            if (from.isPresent() || to.isPresent()) {
                seen.add(new Leg(leg.passenger(), from, to));
            }
        }
        return seen.isEmpty() ? java.util.Optional.empty()
                : java.util.Optional.of(new TransportCycleEvent(kind, operation, sequenceTick, seen, look, commitTick));
    }

    public TransportCycleEvent {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(look, "look");
        if (commitTick < 1 || commitTick > MAX_COMMIT) {
            throw new IllegalArgumentException("commit tick out of range: " + commitTick);
        }
        legs = List.copyOf(legs);
        if (legs.size() > MAX_LEGS) {
            throw new IllegalArgumentException("an event carries at most " + MAX_LEGS + " legs, got " + legs.size());
        }
    }

    /** @return the event's bytes */
    public byte[] encode() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            out.writeByte(kind.ordinal());
            out.writeLong(operation.getMostSignificantBits());
            out.writeLong(operation.getLeastSignificantBits());
            out.writeInt(sequenceTick);
            out.writeByte(look.ordinal());
            out.writeShort(commitTick);
            out.writeByte(legs.size());
            for (Leg leg : legs) {
                out.writeLong(leg.passenger().getMostSignificantBits());
                out.writeLong(leg.passenger().getLeastSignificantBits());
                out.writeByte((leg.from().isPresent() ? 1 : 0) | (leg.to().isPresent() ? 2 : 0));
                for (java.util.Optional<WorldPoint> end : List.of(leg.from(), leg.to())) {
                    if (end.isPresent()) {
                        out.writeDouble(end.get().x());
                        out.writeDouble(end.get().y());
                        out.writeDouble(end.get().z());
                    }
                }
            }
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return bytes.toByteArray();
    }

    /**
     * @param bytes an event's bytes, from the server
     * @return the event
     * @throws IllegalArgumentException when the bytes are not an event this version reads
     */
    public static TransportCycleEvent decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length > MAX_BYTES) {
            throw new IllegalArgumentException("a transporter cycle event is at most " + MAX_BYTES + " bytes");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readByte() != VERSION) {
                throw new IllegalArgumentException("unknown transporter cycle version");
            }
            int kind = in.readByte();
            if (kind < 0 || kind >= Kind.values().length) {
                throw new IllegalArgumentException("unknown cycle kind " + kind);
            }
            UUID operation = new UUID(in.readLong(), in.readLong());
            int sequenceTick = in.readInt();
            int look = in.readByte();
            if (look < 0 || look >= Look.values().length) {
                throw new IllegalArgumentException("unknown cycle look " + look);
            }
            int commitTick = in.readUnsignedShort();
            int count = in.readByte();
            if (count < 0 || count > MAX_LEGS) {
                throw new IllegalArgumentException("leg count out of range: " + count);
            }
            List<Leg> legs = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                UUID passenger = new UUID(in.readLong(), in.readLong());
                int ends = in.readByte();
                if (ends < 1 || ends > 3) {
                    throw new IllegalArgumentException("a leg names one end or both, got " + ends);
                }
                java.util.Optional<WorldPoint> from = (ends & 1) != 0 ? java.util.Optional.of(new WorldPoint(
                        in.readDouble(), in.readDouble(), in.readDouble())) : java.util.Optional.empty();
                java.util.Optional<WorldPoint> to = (ends & 2) != 0 ? java.util.Optional.of(new WorldPoint(
                        in.readDouble(), in.readDouble(), in.readDouble())) : java.util.Optional.empty();
                legs.add(new Leg(passenger, from, to));
            }
            if (in.available() != 0) {
                throw new IllegalArgumentException("trailing bytes after a transporter cycle event");
            }
            return new TransportCycleEvent(Kind.values()[kind], operation, sequenceTick, legs, Look.values()[look],
                    commitTick);
        } catch (IOException truncated) {
            throw new IllegalArgumentException("truncated transporter cycle event", truncated);
        }
    }
}
