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
 * the sequence it is; the client draws the beam from that and decides nothing. Since version 4 an end on a ship also
 * names her, by the engine's id, and the feet on her deck, so the client can carry the beam with her between updates
 * (#1114, ADR-0152 Amendment 29); and every event says whether the move was made, so a client that first hears of a
 * transport after its commit shows the arrival rather than a passenger held at the source.
 *
 * @param kind which moment
 * @param operation the operation's id
 * @param sequenceTick ticks since ENERGIZE on the server
 * @param legs each passenger's two slots, world space
 * @param look how the beam is drawn: its tint and pulses (plan section 14.2)
 * @param commitTick the sequence tick of the commit: 32 for the standard profile, later for an involuntary one, whose
 *     stages 1 to 3 stretch to fill its warning
 * @param committed whether the server has moved the passengers
 */
public record TransportCycleEvent(Kind kind, UUID operation, int sequenceTick, List<Leg> legs, Look look,
        int commitTick, boolean committed) {

    /** The wire version. */
    public static final int VERSION = 4;

    /** The standard profile's commit tick. */
    public static final int STANDARD_COMMIT = 32;

    /** The latest commit tick an event may name. */
    public static final int MAX_COMMIT = 1_200;

    /** The most legs an event carries. */
    public static final int MAX_LEGS = 16;

    /** The bytes before the first leg: version, kind, operation, tick, look, commit tick, committed, count. */
    private static final int HEADER_BYTES = 1 + 1 + 16 + 4 + 1 + 2 + 1 + 1;

    /** The bytes of a leg with both ends on decks: passenger, flags, and each end's place, ship and feet. */
    private static final int FULL_LEG_BYTES = 16 + 1 + 2 * (24 + 8 + 24);

    /** The most bytes an event's wire form may take: sixteen legs with both ends on decks. */
    public static final int MAX_BYTES = HEADER_BYTES + MAX_LEGS * FULL_LEG_BYTES;

    private static final int FROM = 1;
    private static final int TO = 2;
    private static final int FROM_DECK = 4;
    private static final int TO_DECK = 8;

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
     * An event that is committed when it is itself the commit or the completion.
     *
     * @param kind which moment
     * @param operation the operation's id
     * @param sequenceTick ticks since ENERGIZE on the server
     * @param legs each passenger's two slots
     * @param look how the beam is drawn
     * @param commitTick the sequence tick of the commit
     */
    public TransportCycleEvent(Kind kind, UUID operation, int sequenceTick, List<Leg> legs, Look look,
            int commitTick) {
        this(kind, operation, sequenceTick, legs, look, commitTick, kind == Kind.COMMIT || kind == Kind.COMPLETE);
    }

    /**
     * Where one end of a beam is: in the world, and on a ship's deck when it is on one.
     *
     * @param at the feet, world space, where the server last read them; what a client without the ship draws at
     * @param deck the ship and the feet on her deck, empty for a slot in the open world
     */
    public record End(WorldPoint at, java.util.Optional<Deck> deck) {

        public End {
            Objects.requireNonNull(at, "at");
            Objects.requireNonNull(deck, "deck");
        }

        /** @param at a slot in the open world */
        public End(WorldPoint at) {
            this(at, java.util.Optional.empty());
        }
    }

    /**
     * An end's place on a ship: the engine's id for her, as every other packet names a ship, and the feet in her own
     * model coordinates, the ones her model-to-world transform takes.
     *
     * @param ship the engine's id for the ship
     * @param x the feet, model space
     * @param y the same
     * @param z the same
     */
    public record Deck(long ship, double x, double y, double z) {

        public Deck {
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                throw new IllegalArgumentException("a deck's feet must be finite");
            }
        }
    }

    /**
     * One passenger, with the ends of their beam a viewer is near: a player near only the destination is not told
     * where it came from, nor on what ship, and the other way round (ADR-0152 Amendment 12).
     *
     * @param passenger the player
     * @param from their source slot, when the viewer is near it
     * @param to their destination slot, when the viewer is near it
     */
    public record Leg(UUID passenger, java.util.Optional<End> from, java.util.Optional<End> to) {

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
         * @param from their source slot, in the open world
         * @param to their destination slot, in the open world
         */
        public Leg(UUID passenger, WorldPoint from, WorldPoint to) {
            this(passenger, java.util.Optional.of(new End(from)), java.util.Optional.of(new End(to)));
        }
    }

    /**
     * @param near whether a viewer is near a point
     * @return what that viewer is sent: the legs with an end near them, each with only the ends near them, their ships
     *     included; empty when none is
     */
    public java.util.Optional<TransportCycleEvent> seenFrom(java.util.function.Predicate<WorldPoint> near) {
        List<Leg> seen = new ArrayList<>();
        for (Leg leg : legs) {
            java.util.Optional<End> from = leg.from().filter(end -> near.test(end.at()));
            java.util.Optional<End> to = leg.to().filter(end -> near.test(end.at()));
            if (from.isPresent() || to.isPresent()) {
                seen.add(new Leg(leg.passenger(), from, to));
            }
        }
        return seen.isEmpty() ? java.util.Optional.empty()
                : java.util.Optional.of(new TransportCycleEvent(kind, operation, sequenceTick, seen, look, commitTick,
                        committed));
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
            out.writeBoolean(committed);
            out.writeByte(legs.size());
            for (Leg leg : legs) {
                out.writeLong(leg.passenger().getMostSignificantBits());
                out.writeLong(leg.passenger().getLeastSignificantBits());
                out.writeByte((leg.from().isPresent() ? FROM : 0) | (leg.to().isPresent() ? TO : 0)
                        | (leg.from().flatMap(End::deck).isPresent() ? FROM_DECK : 0)
                        | (leg.to().flatMap(End::deck).isPresent() ? TO_DECK : 0));
                for (java.util.Optional<End> end : List.of(leg.from(), leg.to())) {
                    if (end.isPresent()) {
                        out.writeDouble(end.get().at().x());
                        out.writeDouble(end.get().at().y());
                        out.writeDouble(end.get().at().z());
                        if (end.get().deck().isPresent()) {
                            Deck deck = end.get().deck().get();
                            out.writeLong(deck.ship());
                            out.writeDouble(deck.x());
                            out.writeDouble(deck.y());
                            out.writeDouble(deck.z());
                        }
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
            int committed = in.readByte();
            if (committed != 0 && committed != 1) {
                throw new IllegalArgumentException("a transporter cycle event's committed flag is " + committed);
            }
            int count = in.readByte();
            if (count < 0 || count > MAX_LEGS) {
                throw new IllegalArgumentException("leg count out of range: " + count);
            }
            List<Leg> legs = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                UUID passenger = new UUID(in.readLong(), in.readLong());
                int ends = in.readByte();
                if ((ends & (FROM | TO)) == 0 || (ends & ~(FROM | TO | FROM_DECK | TO_DECK)) != 0
                        || ((ends & FROM_DECK) != 0 && (ends & FROM) == 0)
                        || ((ends & TO_DECK) != 0 && (ends & TO) == 0)) {
                    throw new IllegalArgumentException("a leg names one end or both, each on a deck or not, got "
                            + ends);
                }
                java.util.Optional<End> from = (ends & FROM) != 0 ? java.util.Optional.of(readEnd(in,
                        (ends & FROM_DECK) != 0)) : java.util.Optional.empty();
                java.util.Optional<End> to = (ends & TO) != 0 ? java.util.Optional.of(readEnd(in,
                        (ends & TO_DECK) != 0)) : java.util.Optional.empty();
                legs.add(new Leg(passenger, from, to));
            }
            if (in.available() != 0) {
                throw new IllegalArgumentException("trailing bytes after a transporter cycle event");
            }
            return new TransportCycleEvent(Kind.values()[kind], operation, sequenceTick, legs, Look.values()[look],
                    commitTick, committed == 1);
        } catch (IOException truncated) {
            throw new IllegalArgumentException("truncated transporter cycle event", truncated);
        }
    }

    /** One end's place and, when it is on one, its deck; a number that is not finite is refused. */
    private static End readEnd(DataInputStream in, boolean onDeck) throws IOException {
        WorldPoint at = new WorldPoint(in.readDouble(), in.readDouble(), in.readDouble());
        if (!onDeck) {
            return new End(at);
        }
        return new End(at, java.util.Optional.of(new Deck(in.readLong(), in.readDouble(), in.readDouble(),
                in.readDouble())));
    }
}
