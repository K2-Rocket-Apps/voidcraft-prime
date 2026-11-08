package dev.voidcraft.persistence.ownership;

import dev.voidcraft.domain.ownership.CrewPolicy;
import dev.voidcraft.domain.ownership.CrewRole;
import dev.voidcraft.domain.ownership.OwnershipBook.Invitation;
import dev.voidcraft.domain.ownership.OwnershipBook.ShipOwnership;
import dev.voidcraft.domain.ownership.OwnershipBook.Transfer;
import dev.voidcraft.domain.ownership.ShipOrigin;
import dev.voidcraft.model.ship.ShipKey;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.CRC32;

/**
 * Schema 1 of one ownership row. The last line is the CRC32 of every byte before it. A bad checksum or a newer
 * schema is refused rather than repaired.
 */
public final class OwnershipCodec {

    /** The schema this runtime writes and reads. */
    public static final int SCHEMA = 1;

    private OwnershipCodec() {
    }

    /**
     * @param row a row
     * @return its file bytes
     */
    public static byte[] encode(ShipOwnership row) {
        StringBuilder body = new StringBuilder();
        body.append("schema ").append(SCHEMA).append('\n');
        body.append("ship ").append(row.ship().value()).append('\n');
        body.append("engine ").append(row.engineId()).append('\n');
        body.append("origin ").append(row.origin().name()).append('\n');
        body.append("owner ").append(row.owner() == null ? "-" : row.owner()).append('\n');
        body.append("principal 1\n");
        body.append("policy ").append(flag(row.policy().crewHelm())).append(' ')
                .append(flag(row.policy().crewHull())).append(' ')
                .append(flag(row.policy().captainGrantsOfficer())).append('\n');
        for (Map.Entry<UUID, CrewRole> member : row.members().entrySet()) {
            body.append("member ").append(member.getKey()).append(' ').append(member.getValue().name()).append('\n');
        }
        for (Invitation invite : row.invitations()) {
            body.append("invite ").append(invite.id()).append(' ').append(invite.invitee()).append(' ')
                    .append(invite.role().name()).append(' ').append(invite.inviter()).append(' ')
                    .append(invite.expiresAt()).append(' ').append(invite.revision()).append(' ')
                    .append(escape(invite.shipName())).append('\n');
        }
        if (row.transfer() == null) {
            body.append("transfer -\n");
        } else {
            body.append("transfer ").append(row.transfer().recipient()).append(' ')
                    .append(row.transfer().revision()).append('\n');
        }
        body.append("revisions ").append(row.ownershipRevision()).append(' ').append(row.membershipRevision())
                .append(' ').append(row.nextInviteId()).append('\n');
        body.append("flags ").append(flag(row.tombstone())).append(' ').append(flag(row.engineMismatch())).append('\n');
        for (String line : row.audit()) {
            body.append("audit ").append(escape(line)).append('\n');
        }
        byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
        String finished = body + "crc " + checksum(payload) + "\n";
        return finished.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * @param bytes a file
     * @return the row
     * @throws CorruptOwnershipException when the bytes are not a schema-1 row with a matching checksum
     */
    public static ShipOwnership decode(byte[] bytes) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        int mark = text.lastIndexOf("\ncrc ");
        if (mark < 0 || !text.endsWith("\n")) {
            throw new CorruptOwnershipException("ownership file has no checksum");
        }
        String body = text.substring(0, mark + 1);
        String crcLine = text.substring(mark + 1, text.length() - 1);
        String[] crcParts = crcLine.split(" ");
        if (crcParts.length != 2 || !crcParts[0].equals("crc")) {
            throw new CorruptOwnershipException("ownership checksum line");
        }
        long expected;
        try {
            expected = Long.parseUnsignedLong(crcParts[1]);
        } catch (NumberFormatException failure) {
            throw new CorruptOwnershipException("ownership checksum");
        }
        if (expected != checksum(body.getBytes(StandardCharsets.UTF_8))) {
            throw new CorruptOwnershipException("ownership checksum does not match");
        }
        try {
            return parse(body);
        } catch (RuntimeException failure) {
            if (failure instanceof CorruptOwnershipException corrupt) {
                throw corrupt;
            }
            throw new CorruptOwnershipException("ownership file");
        }
    }

    private static ShipOwnership parse(String body) {
        Long shipId = null;
        Long engine = null;
        ShipOrigin origin = null;
        UUID owner = null;
        boolean principal = false;
        CrewPolicy policy = null;
        Map<UUID, CrewRole> members = new LinkedHashMap<>();
        List<Invitation> invites = new ArrayList<>();
        Transfer transfer = null;
        boolean sawTransfer = false;
        Long ownershipRevision = null;
        Long membershipRevision = null;
        Long nextInvite = null;
        Boolean tombstone = null;
        Boolean mismatch = null;
        List<String> audit = new ArrayList<>();
        for (String line : body.split("\n", -1)) {
            if (line.isEmpty()) {
                continue;
            }
            String[] parts = line.split(" ");
            switch (parts[0]) {
                case "schema" -> {
                    if (parts.length != 2 || Integer.parseInt(parts[1]) != SCHEMA) {
                        throw new CorruptOwnershipException("ownership schema");
                    }
                }
                case "ship" -> shipId = Long.parseLong(parts[1]);
                case "engine" -> engine = Long.parseLong(parts[1]);
                case "origin" -> origin = ShipOrigin.valueOf(parts[1]);
                case "owner" -> owner = "-".equals(parts[1]) ? null : UUID.fromString(parts[1]);
                case "principal" -> {
                    if (!"1".equals(parts[1])) {
                        throw new CorruptOwnershipException("ownership principal");
                    }
                    principal = true;
                }
                case "policy" -> policy = new CrewPolicy(bit(parts[1]), bit(parts[2]), bit(parts[3]));
                case "member" -> members.put(UUID.fromString(parts[1]), CrewRole.valueOf(parts[2]));
                case "invite" -> invites.add(invite(shipId, parts));
                case "transfer" -> {
                    sawTransfer = true;
                    if (!"-".equals(parts[1])) {
                        transfer = new Transfer(UUID.fromString(parts[1]), Long.parseLong(parts[2]));
                    }
                }
                case "revisions" -> {
                    ownershipRevision = Long.parseLong(parts[1]);
                    membershipRevision = Long.parseLong(parts[2]);
                    nextInvite = Long.parseLong(parts[3]);
                }
                case "flags" -> {
                    tombstone = bit(parts[1]);
                    mismatch = bit(parts[2]);
                }
                case "audit" -> audit.add(unescape(line.substring("audit ".length())));
                default -> throw new CorruptOwnershipException("ownership line " + parts[0]);
            }
        }
        if (shipId == null || engine == null || origin == null || policy == null || !principal || !sawTransfer
                || ownershipRevision == null || membershipRevision == null || nextInvite == null || tombstone == null
                || mismatch == null) {
            throw new CorruptOwnershipException("ownership file is incomplete");
        }
        ShipKey ship = new ShipKey(shipId);
        return new ShipOwnership(ship, engine, origin, owner, Map.copyOf(members), policy, List.copyOf(invites),
                transfer, ownershipRevision, membershipRevision, nextInvite, tombstone, mismatch, List.copyOf(audit));
    }

    private static Invitation invite(Long shipId, String[] parts) {
        if (shipId == null) {
            throw new CorruptOwnershipException("invite before ship");
        }
        String name = unescape(join(parts, 7));
        return new Invitation(Long.parseLong(parts[1]), new ShipKey(shipId), UUID.fromString(parts[2]),
                CrewRole.valueOf(parts[3]), UUID.fromString(parts[4]), name, Long.parseLong(parts[5]),
                Long.parseLong(parts[6]));
    }

    private static String join(String[] parts, int from) {
        StringBuilder joined = new StringBuilder();
        for (int index = from; index < parts.length; index++) {
            if (index > from) {
                joined.append(' ');
            }
            joined.append(parts[index]);
        }
        return joined.toString();
    }

    private static String escape(String text) {
        return text.replace("\\", "\\\\").replace(" ", "\\s").replace("\n", "");
    }

    private static String unescape(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int index = 0; index < text.length(); index++) {
            char current = text.charAt(index);
            if (current != '\\' || index + 1 >= text.length()) {
                out.append(current);
                continue;
            }
            char next = text.charAt(++index);
            out.append(next == 's' ? ' ' : next);
        }
        return out.toString();
    }

    private static int flag(boolean value) {
        return value ? 1 : 0;
    }

    private static boolean bit(String text) {
        if ("1".equals(text)) {
            return true;
        }
        if ("0".equals(text)) {
            return false;
        }
        throw new CorruptOwnershipException("ownership flag");
    }

    private static long checksum(byte[] payload) {
        CRC32 crc = new CRC32();
        crc.update(payload);
        return crc.getValue();
    }
}
