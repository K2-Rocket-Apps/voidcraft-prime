package dev.voidcraft.contract.match;

import dev.voidcraft.model.match.MatchResults;
import dev.voidcraft.model.match.MatchResults.Award;
import dev.voidcraft.model.match.MatchResults.Family;
import dev.voidcraft.model.match.MatchResults.Role;
import dev.voidcraft.model.match.MatchResults.SideRow;
import dev.voidcraft.model.match.MatchResults.Totals;
import dev.voidcraft.model.match.MatchResults.WeaponCount;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Versioned, strict public results wire format; exact damage is always four signed nonnegative longs. */
public final class MatchResultsCodec {
    public static final int VERSION = 1;
    public static final int MAX_PACKET_BYTES = 12_288;
    /** Includes all roles/families, all maximum names/counters, four awards, and a two-byte Fabric prefix. */
    public static final int WORST_CASE_PACKET_BYTES =
            2 + 1 + 16 + 97 + 33 + 97 + 1 + 4
                    + 4 * (1 + 25 + 1 + 25 + 96)
                    + 64 * (25 + 1 + 1 + 1 + 96 + 8 * 4)
                    + 2 * (1 + 96) + 4 * (49 + 1);

    public byte[] encode(MatchResultsProjection result) {
        Objects.requireNonNull(result, "result");
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            out.writeLong(result.matchId().getMostSignificantBits());
            out.writeLong(result.matchId().getLeastSignificantBits());
            text(out, result.definition());
            text(out, result.outcome());
            text(out, result.cause());
            out.writeByte(result.winner() + 1);
            out.writeByte(result.ships().size());
            for (var ship : result.ships()) {
                out.writeByte(ship.index());
                text(out, ship.name());
                out.writeByte(ship.side());
                text(out, ship.status());
                totals(out, ship.totals());
            }
            out.writeByte(result.actors().size());
            for (var actor : result.actors()) {
                text(out, actor.name());
                out.writeBoolean(actor.ai());
                out.writeByte(actor.ship() + 1);
                out.writeByte(actor.side() + 1);
                totals(out, actor.totals());
                for (Role role : Role.values()) {
                    out.writeInt(actor.roleTicks().getOrDefault(role, 0L).intValue());
                }
            }
            out.writeByte(result.sides().size());
            for (var side : result.sides()) {
                out.writeByte(side.side());
                totals(out, side.totals());
            }
            out.writeByte(result.awards().size());
            for (var award : result.awards()) {
                text(out, award.title());
                out.writeByte(award.actorIndex());
            }
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        byte[] encoded = bytes.toByteArray();
        if (encoded.length + 2 > MAX_PACKET_BYTES) {
            throw new IllegalArgumentException("match result exceeds packet budget");
        }
        return encoded;
    }

    public MatchResultsProjection decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length + 2 > MAX_PACKET_BYTES) {
            throw new IllegalArgumentException("match result exceeds packet budget");
        }
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readUnsignedByte() != VERSION) {
                throw new IllegalArgumentException("unsupported match result version");
            }
            UUID matchId = new UUID(in.readLong(), in.readLong());
            String definition = text(in, 96);
            String outcome = text(in, 32);
            String cause = text(in, 96);
            int winner = in.readUnsignedByte() - 1;
            var ships = new ArrayList<MatchResultsProjection.ShipRow>();
            int count = count(in, MatchResults.MAX_SHIPS);
            for (int index = 0; index < count; index++) {
                ships.add(new MatchResultsProjection.ShipRow(in.readUnsignedByte(), text(in, 24),
                        in.readUnsignedByte(), text(in, 24), totals(in)));
            }
            var actors = new ArrayList<MatchResultsProjection.ActorRow>();
            count = count(in, MatchResults.MAX_ACTORS);
            for (int index = 0; index < count; index++) {
                String name = text(in, 24);
                int flag = in.readUnsignedByte();
                if (flag > 1) {
                    throw new IllegalArgumentException("invalid AI flag");
                }
                int ship = in.readUnsignedByte() - 1;
                int side = in.readUnsignedByte() - 1;
                Totals totals = totals(in);
                Map<Role, Long> roles = new EnumMap<>(Role.class);
                for (Role role : Role.values()) {
                    int ticks = in.readInt();
                    if (ticks < 0) {
                        throw new IllegalArgumentException("negative role time");
                    }
                    if (ticks != 0) {
                        roles.put(role, (long) ticks);
                    }
                }
                actors.add(new MatchResultsProjection.ActorRow(name, flag == 1, ship, side, totals, roles));
            }
            var sides = new ArrayList<SideRow>();
            count = count(in, 2);
            for (int index = 0; index < count; index++) {
                sides.add(new SideRow(in.readUnsignedByte(), totals(in)));
            }
            var awards = new ArrayList<Award>();
            count = count(in, MatchResults.MAX_AWARDS);
            for (int index = 0; index < count; index++) {
                awards.add(new Award(text(in, 48), in.readUnsignedByte()));
            }
            if (in.read() != -1) {
                throw new IllegalArgumentException("trailing match result bytes");
            }
            return new MatchResultsProjection(matchId, definition, outcome, cause, winner,
                    ships, actors, sides, awards);
        } catch (IOException | IllegalArgumentException malformed) {
            throw new IllegalArgumentException("malformed match result", malformed);
        }
    }

    private static void totals(DataOutputStream out, Totals totals) throws IOException {
        out.writeLong(totals.shieldDealt());
        out.writeLong(totals.hullDealt());
        out.writeLong(totals.shieldTaken());
        out.writeLong(totals.hullTaken());
        out.writeInt(totals.kills());
        out.writeInt(totals.assists());
        out.writeInt(totals.disables());
        out.writeInt(totals.destructions());
        out.writeInt(totals.repairs());
        out.writeInt((int) totals.aliveTicks());
        for (Family family : Family.values()) {
            WeaponCount count = totals.weapons().stream().filter(row -> row.family() == family).findFirst()
                    .orElse(new WeaponCount(family, 0, 0));
            out.writeInt(count.shots());
            out.writeInt(count.hits());
        }
    }

    private static Totals totals(DataInputStream in) throws IOException {
        long shieldDealt = in.readLong();
        long hullDealt = in.readLong();
        long shieldTaken = in.readLong();
        long hullTaken = in.readLong();
        int kills = in.readInt();
        int assists = in.readInt();
        int disables = in.readInt();
        int destructions = in.readInt();
        int repairs = in.readInt();
        int alive = in.readInt();
        List<WeaponCount> weapons = new ArrayList<>();
        for (Family family : Family.values()) {
            int shots = in.readInt();
            int hits = in.readInt();
            if (shots != 0 || hits != 0) {
                weapons.add(new WeaponCount(family, shots, hits));
            }
        }
        return new Totals(shieldDealt, hullDealt, shieldTaken, hullTaken, kills, assists,
                disables, destructions, repairs, alive, weapons);
    }

    private static void text(DataOutputStream out, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        out.writeByte(bytes.length);
        out.write(bytes);
    }

    private static String text(DataInputStream in, int max) throws IOException {
        int length = count(in, max);
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
    }

    private static int count(DataInputStream in, int maximum) throws IOException {
        int count = in.readUnsignedByte();
        if (count > maximum) {
            throw new IllegalArgumentException("match count exceeds bound");
        }
        return count;
    }
}
