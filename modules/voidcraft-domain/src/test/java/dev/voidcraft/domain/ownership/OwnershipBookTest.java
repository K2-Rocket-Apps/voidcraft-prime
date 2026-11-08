package dev.voidcraft.domain.ownership;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.ownership.AccessAnswer.Kind;
import dev.voidcraft.model.ship.ShipKey;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Survival ownership is a separate store from match sides and from task-board crew. */
class OwnershipBookTest {

    private static final ShipKey SHIP = new ShipKey(4);
    private static final ShipKey OTHER = new ShipKey(9);
    private static final long ENGINE = 70;
    private final AtomicLong clock = new AtomicLong(1_000);
    private final Set<UUID> known = new HashSet<>();
    private final OwnershipBook book = new OwnershipBook(clock::get, known::contains);
    private final UUID owner = known("owner");
    private final UUID friend = known("friend");

    @Test
    @DisplayName("an observed ship is unknown and not claimable; sitting is not a grant")
    void unknownIsNotClaimable() {
        book.observe(SHIP, ENGINE);
        assertEquals(Kind.LEGACY, book.access(SHIP, owner, ShipPermission.HELM, ENGINE, false).kind());
        book.observe(SHIP, ENGINE);
        assertTrue(book.roster(SHIP, owner).isEmpty());
    }

    @Test
    @DisplayName("a null-player or dropped assembly does not grant, and a reload of an existing key does not either")
    void assemblyProof() {
        book.adoptAssembled(SHIP, ENGINE);
        assertEquals(Kind.LEGACY, book.access(SHIP, owner, ShipPermission.HELM, ENGINE, false).kind());
        book.noteAssembly(ENGINE, owner);
        book.dropPendingAssemblies();
        assertFalse(book.adoptAssembled(new ShipKey(5), ENGINE));
        book.noteAssembly(81, owner);
        assertTrue(book.adoptAssembled(new ShipKey(6), 81));
        book.observe(new ShipKey(7), 82);
        book.noteAssembly(82, owner);
        assertTrue(book.adoptAssembled(new ShipKey(7), 82));
        assertEquals(Kind.ALLOW,
                book.access(new ShipKey(7), owner, ShipPermission.CONFIGURE_SHIP, 82, false).kind());
        OwnershipBook reloaded = new OwnershipBook(clock::get, known::contains);
        reloaded.restore(book.snapshot());
        reloaded.noteAssembly(81, friend);
        assertFalse(reloaded.adoptAssembled(new ShipKey(6), 81));
        assertEquals(Kind.ALLOW,
                reloaded.access(new ShipKey(6), owner, ShipPermission.CONFIGURE_SHIP, 81, false).kind());
        assertEquals(Kind.DENY, reloaded.access(new ShipKey(6), friend, ShipPermission.HELM, 81, false).kind());
    }

    @Test
    @DisplayName("system and match rows cannot be commissioned, and match reset leaves player rows")
    void systemAndMatch() {
        book.markSystem(SHIP, ENGINE);
        assertEquals(OwnershipRefusal.NOT_COMMISSIONABLE, book.commission(SHIP, ENGINE, owner).orElseThrow());
        book.markMatch(OTHER, 3);
        assertEquals(OwnershipRefusal.NOT_COMMISSIONABLE, book.commission(OTHER, 3, owner).orElseThrow());
        book.noteAssembly(90, owner);
        assertTrue(book.adoptAssembled(new ShipKey(11), 90));
        assertEquals(1, book.deleteMatchRows());
        assertEquals(Kind.ALLOW, book.access(new ShipKey(11), owner, ShipPermission.HELM, 90, false).kind());
        assertEquals(Kind.LEGACY, book.access(SHIP, owner, ShipPermission.HELM, ENGINE, false).kind());
    }

    @Test
    @DisplayName("a live match is not read as survival ownership, even when a player row exists")
    void matchWins() {
        book.noteAssembly(ENGINE, owner);
        book.adoptAssembled(SHIP, ENGINE);
        assertEquals(Kind.MATCH, book.access(SHIP, friend, ShipPermission.MODIFY_HULL, ENGINE, true).kind());
    }

    @Test
    @DisplayName("commission refuses an unknown player, a second commission, and an engine mismatch")
    void commissionGuards() {
        book.observe(SHIP, ENGINE);
        assertEquals(OwnershipRefusal.UNKNOWN_PLAYER, book.commission(SHIP, ENGINE, UUID.randomUUID()).orElseThrow());
        assertTrue(book.commission(SHIP, ENGINE, owner).isEmpty());
        assertEquals(OwnershipRefusal.ALREADY_OWNED, book.commission(SHIP, ENGINE, friend).orElseThrow());
        book.observe(SHIP, ENGINE + 1);
        assertEquals(Kind.DENY, book.access(SHIP, owner, ShipPermission.HELM, ENGINE, false).kind());
        assertEquals("engine", book.access(SHIP, owner, ShipPermission.HELM, ENGINE, false).reason());
    }

    @Test
    @DisplayName("crew commands stay inside the actor's authority and a stale revision writes nothing")
    void crewCommands() {
        own(SHIP, ENGINE);
        long revision = book.membershipRevision(SHIP).orElseThrow();
        assertEquals(OwnershipRefusal.NOT_GRANTABLE,
                book.invite(owner, SHIP, friend, CrewRole.OWNER, "Hawk", revision).orElseThrow());
        assertEquals(OwnershipRefusal.UNKNOWN_PLAYER,
                book.invite(owner, SHIP, UUID.randomUUID(), CrewRole.CREW, "Hawk", revision).orElseThrow());
        assertTrue(book.invite(owner, SHIP, friend, CrewRole.OFFICER, "Hawk", revision).isEmpty());
        OwnershipBook.Invitation invite = book.invitations(friend).get(0);
        assertEquals(OwnershipRefusal.STALE, book.accept(friend, invite.id(), revision).orElseThrow());
        assertTrue(book.roster(SHIP, friend).isEmpty());
        assertTrue(book.accept(friend, invite.id(), invite.revision()).isEmpty());
        assertEquals(Kind.ALLOW, book.access(SHIP, friend, ShipPermission.TACTICAL, ENGINE, false).kind());
        assertEquals(Kind.DENY, book.access(SHIP, friend, ShipPermission.CAPTAIN, ENGINE, false).kind());
        long now = book.membershipRevision(SHIP).orElseThrow();
        assertEquals(OwnershipRefusal.NOT_ALLOWED,
                book.setRole(friend, SHIP, owner, CrewRole.CREW, now).orElseThrow());
        assertTrue(book.setRole(owner, SHIP, friend, CrewRole.GUEST, now).isEmpty());
        assertEquals(Kind.DENY, book.access(SHIP, friend, ShipPermission.PAIR_COMMUNICATOR, ENGINE, false).kind());
        assertEquals(Kind.ALLOW, book.access(SHIP, friend, ShipPermission.USE_DOORS, ENGINE, false).kind());
    }

    @Test
    @DisplayName("a captain cannot transfer or grant officer when the switch is off, and cannot configure the ship")
    void captainLimits() {
        own(SHIP, ENGINE);
        UUID captain = known("captain");
        long revision = book.membershipRevision(SHIP).orElseThrow();
        assertTrue(book.invite(owner, SHIP, captain, CrewRole.CAPTAIN, "Hawk", revision).isEmpty());
        OwnershipBook.Invitation invite = book.invitations(captain).get(0);
        book.accept(captain, invite.id(), invite.revision());
        assertEquals(Kind.DENY, book.access(SHIP, captain, ShipPermission.CONFIGURE_SHIP, ENGINE, false).kind());
        assertEquals(OwnershipRefusal.NOT_ALLOWED,
                book.requestTransfer(captain, SHIP, friend, book.ownershipRevision(SHIP).orElseThrow()).orElseThrow());
        book.restore(withoutOfficerGrant(book.snapshot()));
        long seen = book.membershipRevision(SHIP).orElseThrow();
        assertEquals(OwnershipRefusal.NOT_GRANTABLE,
                book.invite(captain, SHIP, friend, CrewRole.OFFICER, "Hawk", seen).orElseThrow());
        assertTrue(book.invite(captain, SHIP, friend, CrewRole.CREW, "Hawk", seen).isEmpty());
    }

    @Test
    @DisplayName("transfer waits for acceptance, then the previous owner is no longer the owner")
    void transfer() {
        own(SHIP, ENGINE);
        long membership = book.membershipRevision(SHIP).orElseThrow();
        assertTrue(book.invite(owner, SHIP, friend, CrewRole.OFFICER, "Hawk", membership).isEmpty());
        OwnershipBook.Invitation invite = book.invitations(friend).get(0);
        assertTrue(book.accept(friend, invite.id(), invite.revision()).isEmpty());
        long ownership = book.ownershipRevision(SHIP).orElseThrow();
        assertEquals(OwnershipRefusal.NOT_ALLOWED,
                book.requestTransfer(owner, SHIP, known("stranger"), ownership).orElseThrow());
        assertTrue(book.requestTransfer(owner, SHIP, friend, ownership).isEmpty());
        assertEquals(Kind.ALLOW, book.access(SHIP, owner, ShipPermission.CONFIGURE_SHIP, ENGINE, false).kind());
        long offered = book.ownershipRevision(SHIP).orElseThrow();
        assertTrue(book.acceptTransfer(friend, SHIP, offered).isEmpty());
        assertEquals(Kind.ALLOW, book.access(SHIP, friend, ShipPermission.CONFIGURE_SHIP, ENGINE, false).kind());
        assertEquals(Kind.DENY, book.access(SHIP, owner, ShipPermission.CONFIGURE_SHIP, ENGINE, false).kind());
        assertEquals(Kind.ALLOW, book.access(SHIP, owner, ShipPermission.HELM, ENGINE, false).kind());
    }

    @Test
    @DisplayName("removal revokes this ship only, and an expired invite cannot be accepted after a reload")
    void revokeAndExpiry() {
        own(SHIP, ENGINE);
        own(OTHER, 8);
        long revision = book.membershipRevision(SHIP).orElseThrow();
        book.invite(owner, SHIP, friend, CrewRole.CREW, "Hawk", revision);
        OwnershipBook.Invitation invite = book.invitations(friend).get(0);
        book.accept(friend, invite.id(), invite.revision());
        AtomicReference<ShipKey> lostOn = new AtomicReference<>();
        book.setListener((ship, player, lost) -> lostOn.set(ship));
        long current = book.membershipRevision(SHIP).orElseThrow();
        assertTrue(book.remove(owner, SHIP, friend, current).isEmpty());
        assertEquals(SHIP, lostOn.get());
        assertEquals(Kind.DENY, book.access(SHIP, friend, ShipPermission.RECALL, ENGINE, false).kind());
        assertEquals(Kind.ALLOW, book.access(OTHER, owner, ShipPermission.RECALL, 8, false).kind());
        long again = book.membershipRevision(SHIP).orElseThrow();
        book.invite(owner, SHIP, friend, CrewRole.CREW, "Hawk", again);
        OwnershipBook.Invitation pending = book.invitations(friend).get(0);
        clock.addAndGet(OwnershipBook.INVITE_MILLIS + 1);
        OwnershipBook reloaded = new OwnershipBook(clock::get, known::contains);
        reloaded.restore(book.snapshot());
        assertEquals(OwnershipRefusal.EXPIRED, reloaded.accept(friend, pending.id(), pending.revision()).orElseThrow());
        assertTrue(reloaded.invitations(friend).isEmpty());
    }

    @Test
    @DisplayName("assembly stops at 32 ships, and an invitation number is the invitee's rather than the first row")
    void capAndInvitationIdentity() {
        for (int index = 0; index < OwnershipBook.MAX_SHIPS_PER_PLAYER; index++) {
            book.noteAssembly(1_000L + index, owner);
            assertTrue(book.adoptAssembled(new ShipKey(1_000L + index), 1_000L + index));
        }
        book.noteAssembly(2_000, owner);
        assertFalse(book.adoptAssembled(new ShipKey(2_000), 2_000));
        assertEquals(Kind.LEGACY, book.access(new ShipKey(2_000), owner, ShipPermission.HELM, 2_000, false).kind());
        UUID second = known("second");
        OwnershipBook fresh = new OwnershipBook(clock::get, known::contains);
        fresh.restore(List.of(
                ownedRow(SHIP, ENGINE, new OwnershipBook.Invitation(1, SHIP, friend, CrewRole.CREW, owner, "Hawk",
                        9_000, 0)),
                ownedRow(OTHER, 8, new OwnershipBook.Invitation(1, OTHER, second, CrewRole.CREW, owner, "Other",
                        9_000, 0))));
        assertTrue(fresh.accept(friend, 1, 0).isEmpty());
        assertEquals(Kind.DENY, fresh.access(OTHER, friend, ShipPermission.RECALL, 8, false).kind());
        assertEquals(Kind.ALLOW, fresh.access(SHIP, friend, ShipPermission.RECALL, ENGINE, false).kind());
        assertTrue(fresh.accept(second, 1, 0).isEmpty());
    }

    @Test
    @DisplayName("a captain cannot remove or demote another captain")
    void captainsDoNotDismissEachOther() {
        own(SHIP, ENGINE);
        UUID captain = known("captain");
        UUID other = known("other-captain");
        long revision = book.membershipRevision(SHIP).orElseThrow();
        assertTrue(book.invite(owner, SHIP, captain, CrewRole.CAPTAIN, "Hawk", revision).isEmpty());
        OwnershipBook.Invitation first = book.invitations(captain).get(0);
        assertTrue(book.accept(captain, first.id(), first.revision()).isEmpty());
        long next = book.membershipRevision(SHIP).orElseThrow();
        assertTrue(book.invite(owner, SHIP, other, CrewRole.CAPTAIN, "Hawk", next).isEmpty());
        OwnershipBook.Invitation second = book.invitations(other).get(0);
        assertTrue(book.accept(other, second.id(), second.revision()).isEmpty());
        long seen = book.membershipRevision(SHIP).orElseThrow();
        assertEquals(OwnershipRefusal.NOT_ALLOWED, book.remove(captain, SHIP, other, seen).orElseThrow());
        assertEquals(OwnershipRefusal.NOT_ALLOWED,
                book.setRole(captain, SHIP, other, CrewRole.CREW, seen).orElseThrow());
        assertTrue(book.remove(owner, SHIP, other, seen).isEmpty());
    }

    @Test
    @DisplayName("a transfer offer is listed for the recipient until accepted or declined")
    void transferOfferIsVisibleToRecipient() {
        own(SHIP, ENGINE);
        long membership = book.membershipRevision(SHIP).orElseThrow();
        assertTrue(book.invite(owner, SHIP, friend, CrewRole.OFFICER, "Hawk", membership).isEmpty());
        OwnershipBook.Invitation invite = book.invitations(friend).get(0);
        assertTrue(book.accept(friend, invite.id(), invite.revision()).isEmpty());
        assertTrue(book.transfersOfferedTo(friend).isEmpty());
        long ownership = book.ownershipRevision(SHIP).orElseThrow();
        assertTrue(book.requestTransfer(owner, SHIP, friend, ownership).isEmpty());
        assertEquals(List.of(SHIP), book.transfersOfferedTo(friend));
        assertTrue(book.declineTransfer(friend, SHIP).isEmpty());
        assertTrue(book.transfersOfferedTo(friend).isEmpty());
    }

    @Test
    @DisplayName("a retired key grants nothing, and a new key does not inherit the old crew")
    void retiredKey() {
        own(SHIP, ENGINE);
        book.tombstone(SHIP);
        assertEquals("tombstoned", book.access(SHIP, owner, ShipPermission.HELM, ENGINE, false).reason());
        book.noteAssembly(99, friend);
        assertTrue(book.adoptAssembled(new ShipKey(12), 99));
        assertEquals(Kind.DENY, book.access(new ShipKey(12), owner, ShipPermission.HELM, 99, false).kind());
        assertEquals(Kind.ALLOW, book.access(new ShipKey(12), friend, ShipPermission.HELM, 99, false).kind());
        // The retired hull must not keep counting against the 32-ship assembly/accept cap.
        for (int index = 0; index < OwnershipBook.MAX_SHIPS_PER_PLAYER - 1; index++) {
            long engine = 200L + index;
            book.noteAssembly(engine, friend);
            assertTrue(book.adoptAssembled(new ShipKey(100 + index), engine), "slot " + index);
        }
        book.noteAssembly(500, friend);
        assertFalse(book.adoptAssembled(new ShipKey(500), 500));
    }

    @Test
    @DisplayName("only the owner changes switches, and turning Crew's Helm off takes that permission")
    void policySwitchRevokesCrewHelm() {
        own(SHIP, ENGINE);
        assertTrue(book.invite(owner, SHIP, friend, CrewRole.CREW, "hull", 0).isEmpty());
        OwnershipBook.Invitation invite = book.invitations(friend).get(0);
        assertTrue(book.accept(friend, invite.id(), invite.revision()).isEmpty());
        assertEquals(Kind.ALLOW, book.access(SHIP, friend, ShipPermission.HELM, ENGINE, false).kind());
        AtomicReference<Set<ShipPermission>> lost = new AtomicReference<>();
        book.setListener((ship, player, permissions) -> {
            if (player.equals(friend)) {
                lost.set(permissions);
            }
        });
        assertTrue(book.configure(friend, SHIP, new CrewPolicy(false, false, true)).isPresent());
        assertEquals(Kind.ALLOW, book.access(SHIP, friend, ShipPermission.HELM, ENGINE, false).kind());
        assertTrue(book.configure(owner, SHIP, new CrewPolicy(false, false, true)).isEmpty());
        assertEquals(Kind.DENY, book.access(SHIP, friend, ShipPermission.HELM, ENGINE, false).kind());
        assertTrue(lost.get().contains(ShipPermission.HELM));
        assertTrue(book.configure(owner, SHIP, new CrewPolicy(false, true, true)).isEmpty());
        assertEquals(Kind.ALLOW, book.access(SHIP, friend, ShipPermission.MODIFY_HULL, ENGINE, false).kind());
        lost.set(null);
        assertTrue(book.configure(owner, SHIP, new CrewPolicy(false, false, true)).isEmpty());
        assertEquals(Kind.DENY, book.access(SHIP, friend, ShipPermission.MODIFY_HULL, ENGINE, false).kind());
        assertTrue(lost.get().contains(ShipPermission.MODIFY_HULL));
        assertFalse(lost.get().contains(ShipPermission.HELM));
    }

    private void own(ShipKey ship, long engine) {
        book.noteAssembly(engine, owner);
        assertTrue(book.adoptAssembled(ship, engine));
    }

    private OwnershipBook.ShipOwnership ownedRow(ShipKey ship, long engine, OwnershipBook.Invitation invite) {
        Map<UUID, CrewRole> members = new LinkedHashMap<>();
        members.put(owner, CrewRole.OWNER);
        return new OwnershipBook.ShipOwnership(ship, engine, ShipOrigin.PLAYER_ASSEMBLED, owner, members,
                CrewPolicy.defaults(), List.of(invite), null, 0, 0, invite.id(), false, false, List.of());
    }

    private UUID known(String name) {
        UUID id = UUID.nameUUIDFromBytes(name.getBytes());
        known.add(id);
        return id;
    }

    private static java.util.List<OwnershipBook.ShipOwnership> withoutOfficerGrant(
            java.util.List<OwnershipBook.ShipOwnership> rows) {
        return rows.stream().map(row -> new OwnershipBook.ShipOwnership(row.ship(), row.engineId(), row.origin(),
                row.owner(), row.members(), new CrewPolicy(row.policy().crewHelm(), row.policy().crewHull(), false),
                row.invitations(), row.transfer(), row.ownershipRevision(), row.membershipRevision(),
                row.nextInviteId(), row.tombstone(), row.engineMismatch(), row.audit())).toList();
    }
}
