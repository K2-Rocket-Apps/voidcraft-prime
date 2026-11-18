package dev.voidcraft.persistence.ownership;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.ownership.CrewPolicy;
import dev.voidcraft.domain.ownership.CrewRole;
import dev.voidcraft.domain.ownership.OwnershipBook.Invitation;
import dev.voidcraft.domain.ownership.OwnershipBook.ShipOwnership;
import dev.voidcraft.domain.ownership.OwnershipBook.Transfer;
import dev.voidcraft.domain.ownership.ShipOrigin;
import dev.voidcraft.model.ship.ShipKey;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Schema 1 of a survival ownership file. */
class OwnershipCodecTest {

    private final UUID owner = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private final UUID guest = UUID.fromString("00000000-0000-0000-0000-000000000002");

    @Test
    @DisplayName("a row survives a round trip, including an invitation whose name has spaces")
    void roundTrip() {
        Map<UUID, CrewRole> members = new LinkedHashMap<>();
        members.put(owner, CrewRole.OWNER);
        members.put(guest, CrewRole.GUEST);
        ShipOwnership row = new ShipOwnership(new ShipKey(4), 70, ShipOrigin.PLAYER_ASSEMBLED, owner, members,
                CrewPolicy.defaults(),
                List.of(new Invitation(3, new ShipKey(4), guest, CrewRole.CREW, owner, "Hawk \\ One", 90, 2)),
                new Transfer(guest, 8), 8, 2, 4, false, false, List.of("assembled by " + owner));
        ShipOwnership back = OwnershipCodec.decode(OwnershipCodec.encode(row));
        assertEquals(row.ship(), back.ship());
        assertEquals(row.engineId(), back.engineId());
        assertEquals(row.origin(), back.origin());
        assertEquals(row.owner(), back.owner());
        assertEquals(row.members(), back.members());
        assertEquals(row.policy(), back.policy());
        assertEquals(row.invitations(), back.invitations());
        assertEquals(row.transfer(), back.transfer());
        assertEquals(row.audit(), back.audit());
    }

    @Test
    @DisplayName("a bad checksum, a newer schema, and a non-player principal are refused")
    void refuses() {
        byte[] encoded = OwnershipCodec.encode(plain());
        encoded[encoded.length - 3] ^= 1;
        assertThrows(CorruptOwnershipException.class, () -> OwnershipCodec.decode(encoded));
        String text = new String(OwnershipCodec.encode(plain()), StandardCharsets.UTF_8);
        assertThrows(CorruptOwnershipException.class,
                () -> OwnershipCodec.decode(rewritten(text, "schema 1", "schema 2")));
        assertThrows(CorruptOwnershipException.class,
                () -> OwnershipCodec.decode(rewritten(text, "principal 1", "principal 2")));
        assertTrue(ShipOwnership.playerRow(plain(), 2).isEmpty());
    }

    private static ShipOwnership plain() {
        return new ShipOwnership(new ShipKey(4), 70, ShipOrigin.UNKNOWN, null, Map.of(), CrewPolicy.defaults(),
                List.of(), null, 0, 0, 1, false, false, List.of());
    }

    private static byte[] rewritten(String text, String from, String to) {
        int mark = text.lastIndexOf("\ncrc ");
        String body = text.substring(0, mark + 1).replace(from, to);
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(body.getBytes(StandardCharsets.UTF_8));
        return (body + "crc " + crc.getValue() + "\n").getBytes(StandardCharsets.UTF_8);
    }
}
