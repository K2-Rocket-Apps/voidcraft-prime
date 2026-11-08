package dev.voidcraft.domain.ownership;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/**
 * The server's Survival ownership book for one world. Mutations that are refused leave the row as it was.
 * Match authority is not stored here: callers pass whether a match currently owns the ship.
 */
public final class OwnershipBook {

    /** Members on one ship. */
    public static final int MAX_MEMBERS = 64;
    /** Pending invitations on one ship. */
    public static final int MAX_INVITES = 16;
    /** Ships one player may belong to. */
    public static final int MAX_SHIPS_PER_PLAYER = 32;
    /** How long an invitation stays acceptable. */
    public static final long INVITE_MILLIS = 72L * 60 * 60 * 1000;
    private static final int AUDIT = 32;

    private final LongSupplier clock;
    private final Predicate<UUID> knownPlayers;
    private final Map<Long, Row> rows = new LinkedHashMap<>();
    private final Map<Long, UUID> pendingAssembly = new LinkedHashMap<>();
    private long nextInviteId;
    private ChangeListener listener = (ship, player, lost) -> { };

    /**
     * @param clock epoch millis
     * @param knownPlayers whether the server already knows that account
     */
    public OwnershipBook(LongSupplier clock, Predicate<UUID> knownPlayers) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.knownPlayers = Objects.requireNonNull(knownPlayers, "knownPlayers");
    }

    /**
     * @param listener told when a player loses permissions on one ship
     */
    public void setListener(ChangeListener listener) {
        this.listener = Objects.requireNonNull(listener, "listener");
    }

    /**
     * First time this key is seen with no proof. Writes {@link ShipOrigin#UNKNOWN} and no owner.
     *
     * @param ship the key
     * @param engineId the engine id bound to it
     */
    public void observe(ShipKey ship, long engineId) {
        Row row = rows.get(require(ship).value());
        if (row == null) {
            rows.put(ship.value(), Row.create(ship, engineId, ShipOrigin.UNKNOWN));
            return;
        }
        row.noteEngine(engineId);
    }

    /**
     * @param ship a ship created by a scenario, a dev spawn, or content, in the creation tick
     * @param engineId its engine id
     */
    public void markSystem(ShipKey ship, long engineId) {
        markUnowned(ship, engineId, ShipOrigin.SYSTEM);
    }

    /**
     * @param ship a ship the match runtime just created
     * @param engineId its engine id
     */
    public void markMatch(ShipKey ship, long engineId) {
        markUnowned(ship, engineId, ShipOrigin.MATCH);
    }

    /**
     * @param engineId an engine id created by one assembler use
     * @param player the player on that call
     */
    public void noteAssembly(long engineId, UUID player) {
        pendingAssembly.put(engineId, Objects.requireNonNull(player, "player"));
    }

    /**
     * Drops every assembly still waiting. A note stays until its ship is discovered: engine ids are not reused, and
     * dropping one on the next server tick loses the owner when discovery takes more than a tick.
     */
    public void dropPendingAssemblies() {
        pendingAssembly.clear();
    }

    /**
     * @param engineId an engine id
     * @return the player waiting to own it, removing that wait
     */
    public Optional<UUID> claimAssembly(long engineId) {
        return Optional.ofNullable(pendingAssembly.remove(engineId));
    }

    /**
     * Binds a newly minted key to a pending assembly. A key that already has a row is a reload and is not granted.
     *
     * @param ship the new key
     * @param engineId the engine id just adopted
     * @return whether an owner was written
     */
    public boolean adoptAssembled(ShipKey ship, long engineId) {
        UUID player = pendingAssembly.remove(engineId);
        if (player == null) {
            return false;
        }
        Row existing = rows.get(require(ship).value());
        if (existing != null && (existing.owner != null || existing.tombstone
                || (existing.origin != ShipOrigin.UNKNOWN && existing.origin != ShipOrigin.PLAYER_ASSEMBLED))) {
            return false;
        }
        if (membershipCount(player) >= MAX_SHIPS_PER_PLAYER) {
            return false;
        }
        Row row = existing == null ? Row.create(ship, engineId, ShipOrigin.PLAYER_ASSEMBLED) : existing;
        row.origin = ShipOrigin.PLAYER_ASSEMBLED;
        row.owner = player;
        row.members.put(player, CrewRole.OWNER);
        row.noteEngine(engineId);
        row.audit("assembled by " + player);
        rows.put(ship.value(), row);
        return true;
    }

    /** @param ship a retired key */
    public void tombstone(ShipKey ship) {
        Row row = rows.get(require(ship).value());
        if (row == null) {
            row = Row.create(ship, 0, ShipOrigin.UNKNOWN);
            rows.put(ship.value(), row);
        }
        row.tombstone = true;
        row.audit("retired");
    }

    /** Deletes rows whose origin is {@link ShipOrigin#MATCH}. Player rows stay. */
    public int deleteMatchRows() {
        int removed = 0;
        var iterator = rows.entrySet().iterator();
        while (iterator.hasNext()) {
            if (iterator.next().getValue().origin == ShipOrigin.MATCH) {
                iterator.remove();
                removed++;
            }
        }
        return removed;
    }

    /**
     * @param ship an active ship with no owner
     * @param engineId the live engine id
     * @param player a known account
     * @return why it was refused, or empty when the owner was written
     */
    public Optional<OwnershipRefusal> commission(ShipKey ship, long engineId, UUID player) {
        Objects.requireNonNull(player, "player");
        if (!knownPlayers.test(player)) {
            return Optional.of(OwnershipRefusal.UNKNOWN_PLAYER);
        }
        Row row = rows.get(require(ship).value());
        if (row == null) {
            row = Row.create(ship, engineId, ShipOrigin.UNKNOWN);
            rows.put(ship.value(), row);
        }
        Optional<OwnershipRefusal> blocked = row.blocked();
        if (blocked.isPresent()) {
            return blocked;
        }
        if (row.origin == ShipOrigin.SYSTEM || row.origin == ShipOrigin.MATCH) {
            return Optional.of(OwnershipRefusal.NOT_COMMISSIONABLE);
        }
        if (row.owner != null) {
            return Optional.of(OwnershipRefusal.ALREADY_OWNED);
        }
        if (row.engineId != engineId) {
            return Optional.of(OwnershipRefusal.ENGINE_MISMATCH);
        }
        if (membershipCount(player) >= MAX_SHIPS_PER_PLAYER) {
            return Optional.of(OwnershipRefusal.FULL);
        }
        row.origin = ShipOrigin.OPERATOR_COMMISSION;
        row.owner = player;
        row.members.put(player, CrewRole.OWNER);
        row.ownershipRevision++;
        row.audit("commissioned " + player);
        return Optional.empty();
    }

    /**
     * @param actor a member allowed to invite
     * @param ship their ship
     * @param invitee a known player
     * @param role a rank the actor may grant
     * @param shipName the name copied onto the invitation
     * @param seenRevision the membership revision the actor is acting on
     * @return why it was refused, or empty
     */
    public Optional<OwnershipRefusal> invite(UUID actor, ShipKey ship, UUID invitee, CrewRole role, String shipName,
            long seenRevision) {
        Probe probed = writable(ship, actor, seenRevision);
        if (probed instanceof Refusal refusal) {
            return Optional.of(refusal.reason);
        }
        Owned owned = (Owned) probed;
        if (!knownPlayers.test(invitee)) {
            return Optional.of(OwnershipRefusal.UNKNOWN_PLAYER);
        }
        if (!ShipAccessPolicy.mayGrant(owned.role, role, owned.row.policy)) {
            return Optional.of(OwnershipRefusal.NOT_GRANTABLE);
        }
        if (owned.row.members.containsKey(invitee)) {
            return Optional.of(OwnershipRefusal.ALREADY_MEMBER);
        }
        if (owned.row.invites.size() >= MAX_INVITES) {
            return Optional.of(OwnershipRefusal.FULL);
        }
        owned.row.bumpMembership();
        long id = ++nextInviteId;
        owned.row.nextInviteId = Math.max(owned.row.nextInviteId, id);
        owned.row.invites.put(id, new Invitation(id, ship, invitee, role, actor,
                shipName == null ? "ship-" + ship.value() : shipName, clock.getAsLong() + INVITE_MILLIS,
                owned.row.membershipRevision));
        owned.row.audit("invite " + invitee + " " + role);
        return Optional.empty();
    }

    /**
     * @param actor who withdraws the invitation
     * @param ship the ship
     * @param invitee whose invitation
     * @param seenRevision the revision the actor saw
     * @return why it was refused, or empty
     */
    public Optional<OwnershipRefusal> cancel(UUID actor, ShipKey ship, UUID invitee, long seenRevision) {
        Probe probed = writable(ship, actor, seenRevision);
        if (probed instanceof Refusal refusal) {
            return Optional.of(refusal.reason);
        }
        Owned owned = (Owned) probed;
        if (!ShipAccessPolicy.grants(owned.role, ShipPermission.ADMINISTER_CREW, owned.row.policy)) {
            return Optional.of(OwnershipRefusal.NOT_ALLOWED);
        }
        boolean removed = owned.row.invites.values().removeIf(invite -> invite.invitee().equals(invitee));
        if (!removed) {
            return Optional.of(OwnershipRefusal.NOT_FOUND);
        }
        owned.row.bumpMembership();
        owned.row.audit("cancel " + invitee);
        return Optional.empty();
    }

    /**
     * @param player the invitee
     * @param inviteId the invitation
     * @param seenRevision the invitation's revision
     * @return why it was refused, or empty
     */
    public Optional<OwnershipRefusal> accept(UUID player, long inviteId, long seenRevision) {
        Located located = findInvite(player, inviteId);
        if (located == null) {
            return Optional.of(OwnershipRefusal.NOT_FOUND);
        }
        Invitation invite = located.invite;
        if (invite.revision() != seenRevision) {
            return Optional.of(OwnershipRefusal.STALE);
        }
        if (clock.getAsLong() > invite.expiresAt()) {
            located.row.invites.remove(inviteId);
            return Optional.of(OwnershipRefusal.EXPIRED);
        }
        Optional<OwnershipRefusal> blocked = located.row.blocked();
        if (blocked.isPresent()) {
            return blocked;
        }
        if (located.row.members.containsKey(player)) {
            located.row.invites.remove(inviteId);
            return Optional.of(OwnershipRefusal.ALREADY_MEMBER);
        }
        if (located.row.members.size() >= MAX_MEMBERS || membershipCount(player) >= MAX_SHIPS_PER_PLAYER) {
            return Optional.of(OwnershipRefusal.FULL);
        }
        located.row.invites.remove(inviteId);
        located.row.members.put(player, invite.role());
        located.row.bumpMembership();
        located.row.audit("accept " + player + " " + invite.role());
        return Optional.empty();
    }

    /**
     * @param player the invitee
     * @param inviteId the invitation
     * @return why it was refused, or empty
     */
    public Optional<OwnershipRefusal> decline(UUID player, long inviteId) {
        Located located = findInvite(player, inviteId);
        if (located == null) {
            return Optional.of(OwnershipRefusal.NOT_FOUND);
        }
        located.row.invites.remove(inviteId);
        located.row.bumpMembership();
        located.row.audit("decline " + player);
        return Optional.empty();
    }

    /**
     * @param actor who removes
     * @param ship the ship
     * @param member who loses membership
     * @param seenRevision the revision the actor saw
     * @return why it was refused, or empty
     */
    public Optional<OwnershipRefusal> remove(UUID actor, ShipKey ship, UUID member, long seenRevision) {
        return changeMember(actor, ship, member, seenRevision, null);
    }

    /**
     * @param actor who changes the rank
     * @param ship the ship
     * @param member whose rank changes
     * @param role the new rank
     * @param seenRevision the revision the actor saw
     * @return why it was refused, or empty
     */
    public Optional<OwnershipRefusal> setRole(UUID actor, ShipKey ship, UUID member, CrewRole role, long seenRevision) {
        return changeMember(actor, ship, member, seenRevision, role);
    }

    /**
     * @param player who leaves
     * @param ship the ship
     * @return why it was refused, or empty
     */
    public Optional<OwnershipRefusal> leave(UUID player, ShipKey ship) {
        Row row = rows.get(require(ship).value());
        if (row == null || !row.members.containsKey(player)) {
            return Optional.of(OwnershipRefusal.WRONG_SHIP);
        }
        if (row.members.get(player) == CrewRole.OWNER) {
            return Optional.of(OwnershipRefusal.OWNER_CANNOT_LEAVE);
        }
        drop(row, player);
        row.audit("leave " + player);
        return Optional.empty();
    }

    /**
     * @param owner the current owner
     * @param ship the ship
     * @param recipient who must accept
     * @param seenRevision the ownership revision the owner saw
     * @return why it was refused, or empty
     */
    public Optional<OwnershipRefusal> requestTransfer(UUID owner, ShipKey ship, UUID recipient, long seenRevision) {
        Row row = rows.get(require(ship).value());
        Optional<OwnershipRefusal> blocked = gate(row, seenRevision, true);
        if (blocked.isPresent()) {
            return blocked;
        }
        if (!owner.equals(row.owner) || row.members.get(owner) != CrewRole.OWNER) {
            return Optional.of(OwnershipRefusal.NOT_ALLOWED);
        }
        if (!knownPlayers.test(recipient) || recipient.equals(owner)) {
            return Optional.of(OwnershipRefusal.UNKNOWN_PLAYER);
        }
        // Docs and /shipcrew transfer-accept both require the recipient already be aboard; a stranger
        // cannot stand on the ship or /shipcrew use it, so the offer would never be accept-able.
        if (!row.members.containsKey(recipient)) {
            return Optional.of(OwnershipRefusal.NOT_ALLOWED);
        }
        row.transfer = new Transfer(recipient, row.ownershipRevision + 1);
        row.ownershipRevision++;
        row.audit("transfer offered " + recipient);
        return Optional.empty();
    }

    /**
     * @param player the offered recipient
     * @param ship the ship
     * @param seenRevision the ownership revision on the offer
     * @return why it was refused, or empty
     */
    public Optional<OwnershipRefusal> acceptTransfer(UUID player, ShipKey ship, long seenRevision) {
        Row row = rows.get(require(ship).value());
        Optional<OwnershipRefusal> blocked = gate(row, seenRevision, true);
        if (blocked.isPresent()) {
            return blocked;
        }
        if (row.transfer == null || !row.transfer.recipient().equals(player)
                || row.transfer.revision() != seenRevision) {
            return Optional.of(OwnershipRefusal.NOT_FOUND);
        }
        if (membershipCount(player) >= MAX_SHIPS_PER_PLAYER && !row.members.containsKey(player)) {
            return Optional.of(OwnershipRefusal.FULL);
        }
        UUID previous = row.owner;
        Set<ShipPermission> before = ShipAccessPolicy.held(CrewRole.OWNER, row.policy);
        row.members.put(previous, CrewRole.CAPTAIN);
        row.members.put(player, CrewRole.OWNER);
        row.owner = player;
        row.transfer = null;
        row.ownershipRevision++;
        row.audit("transfer accepted " + player);
        Set<ShipPermission> after = ShipAccessPolicy.held(CrewRole.CAPTAIN, row.policy);
        EnumSet<ShipPermission> lost = EnumSet.copyOf(before);
        lost.removeAll(after);
        if (!lost.isEmpty()) {
            listener.permissionsLost(ship, previous, Set.copyOf(lost));
        }
        return Optional.empty();
    }

    /**
     * @param player the offered recipient
     * @param ship the ship
     * @return why it was refused, or empty
     */
    public Optional<OwnershipRefusal> declineTransfer(UUID player, ShipKey ship) {
        Row row = rows.get(require(ship).value());
        if (row == null || row.transfer == null || !row.transfer.recipient().equals(player)) {
            return Optional.of(OwnershipRefusal.NOT_FOUND);
        }
        row.transfer = null;
        row.ownershipRevision++;
        row.audit("transfer declined " + player);
        return Optional.empty();
    }

    /**
     * Changes the owner's switches. Only a member who holds {@link ShipPermission#CONFIGURE_SHIP} may do it. Crew who
     * lose a permission because a switch turned off are reported to the listener, on this ship only.
     *
     * @param actor the player
     * @param ship their ship
     * @param next the switches to store
     * @return why it was refused, or empty
     */
    public Optional<OwnershipRefusal> configure(UUID actor, ShipKey ship, CrewPolicy next) {
        Objects.requireNonNull(next, "policy");
        Row row = rows.get(require(ship).value());
        if (row == null || row.tombstone || row.owner == null) {
            return Optional.of(OwnershipRefusal.WRONG_SHIP);
        }
        CrewRole role = row.members.get(actor);
        if (role == null || !ShipAccessPolicy.grants(role, ShipPermission.CONFIGURE_SHIP, row.policy)) {
            return Optional.of(OwnershipRefusal.NOT_ALLOWED);
        }
        if (next.equals(row.policy)) {
            return Optional.empty();
        }
        Map<UUID, Set<ShipPermission>> before = new LinkedHashMap<>();
        row.members.forEach((id, rank) -> before.put(id, ShipAccessPolicy.held(rank, row.policy)));
        row.policy = next;
        row.bumpMembership();
        row.audit("policy");
        before.forEach((id, held) -> {
            EnumSet<ShipPermission> lost = EnumSet.copyOf(held);
            lost.removeAll(ShipAccessPolicy.held(row.members.get(id), next));
            if (!lost.isEmpty()) {
                listener.permissionsLost(ship, id, Set.copyOf(lost));
            }
        });
        return Optional.empty();
    }

    /**
     * @param ship a ship
     * @return its switches, when it has an owner
     */
    public Optional<CrewPolicy> policy(ShipKey ship) {
        Row row = rows.get(require(ship).value());
        if (row == null || row.owner == null) {
            return Optional.empty();
        }
        return Optional.of(row.policy);
    }

    /**
     * @param ship the ship
     * @param player the player, or null when asking what an outsider would get
     * @param permission the action
     * @param engineId the live engine id
     * @param matchOwnsShip whether a live match owns this ship
     * @return which rule applies
     */
    public AccessAnswer access(ShipKey ship, UUID player, ShipPermission permission, long engineId,
            boolean matchOwnsShip) {
        if (matchOwnsShip) {
            return AccessAnswer.match();
        }
        Row row = rows.get(require(ship).value());
        if (row == null || row.origin == ShipOrigin.UNKNOWN || row.origin == ShipOrigin.SYSTEM
                || row.origin == ShipOrigin.MATCH || row.owner == null) {
            return AccessAnswer.legacy();
        }
        if (row.tombstone) {
            return AccessAnswer.deny("tombstoned");
        }
        if (row.engineMismatch || row.engineId != engineId) {
            return AccessAnswer.deny("engine");
        }
        CrewRole role = player == null ? null : row.members.get(player);
        if (role == null) {
            return AccessAnswer.deny("not_member");
        }
        return ShipAccessPolicy.grants(role, permission, row.policy)
                ? AccessAnswer.allow()
                : AccessAnswer.deny("permission");
    }

    /**
     * @param player a player
     * @return invitations still open for them, after dropping expired ones
     */
    public List<Invitation> invitations(UUID player) {
        List<Invitation> open = new ArrayList<>();
        long now = clock.getAsLong();
        for (Row row : rows.values()) {
            row.invites.values().removeIf(invite -> invite.invitee().equals(player) && now > invite.expiresAt());
            for (Invitation invite : row.invites.values()) {
                if (invite.invitee().equals(player)) {
                    open.add(invite);
                }
            }
        }
        return List.copyOf(open);
    }

    /**
     * @param player the offered recipient
     * @return live ships that currently offer ownership to them
     */
    public List<ShipKey> transfersOfferedTo(UUID player) {
        List<ShipKey> open = new ArrayList<>();
        for (Row row : rows.values()) {
            if (row.tombstone || row.transfer == null || !row.transfer.recipient().equals(player)) {
                continue;
            }
            open.add(row.ship);
        }
        return List.copyOf(open);
    }

    /**
     * @param ship a ship
     * @param viewer a member
     * @return the roster they may see, or empty when they are not a member
     */
    public Optional<Roster> roster(ShipKey ship, UUID viewer) {
        Row row = rows.get(require(ship).value());
        if (row == null || !row.members.containsKey(viewer)) {
            return Optional.empty();
        }
        List<Member> members = new ArrayList<>();
        row.members.forEach((id, role) -> members.add(new Member(id, role)));
        List<Invitation> invites = ShipAccessPolicy.grants(row.members.get(viewer), ShipPermission.ADMINISTER_CREW,
                row.policy) ? List.copyOf(row.invites.values()) : List.of();
        return Optional.of(new Roster(List.copyOf(members), invites, row.membershipRevision, row.ownershipRevision));
    }

    /** @return every row, for a save */
    public List<ShipOwnership> snapshot() {
        List<ShipOwnership> copy = new ArrayList<>();
        for (Row row : rows.values()) {
            copy.add(row.snapshot());
        }
        return List.copyOf(copy);
    }

    /**
     * Replaces the book with a previously saved snapshot. Pending assemblies are not part of the save.
     *
     * @param saved the rows
     */
    public void restore(List<ShipOwnership> saved) {
        rows.clear();
        pendingAssembly.clear();
        nextInviteId = 0;
        for (ShipOwnership ship : saved) {
            rows.put(ship.ship().value(), Row.from(ship));
            nextInviteId = Math.max(nextInviteId, ship.nextInviteId());
            for (Invitation invite : ship.invitations()) {
                nextInviteId = Math.max(nextInviteId, invite.id());
            }
        }
    }

    /** @return the membership revision, or empty when the ship has no row */
    public Optional<Long> membershipRevision(ShipKey ship) {
        Row row = rows.get(require(ship).value());
        return row == null ? Optional.empty() : Optional.of(row.membershipRevision);
    }

    /** @return the ownership revision, or empty when the ship has no row */
    public Optional<Long> ownershipRevision(ShipKey ship) {
        Row row = rows.get(require(ship).value());
        return row == null ? Optional.empty() : Optional.of(row.ownershipRevision);
    }

    /**
     * @param ship a ship
     * @param player a player
     * @return their rank, or empty when they are not a member
     */
    public Optional<CrewRole> role(ShipKey ship, UUID player) {
        Row row = rows.get(require(ship).value());
        if (row == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(row.members.get(player));
    }

    /**
     * @param ship a ship
     * @return the current owner, when the row has one
     */
    public Optional<UUID> ownerOf(ShipKey ship) {
        Row row = rows.get(require(ship).value());
        if (row == null || row.owner == null || row.tombstone) {
            return Optional.empty();
        }
        return Optional.of(row.owner);
    }

    /**
     * @param player a player
     * @return the ships they belong to, in key order
     */
    public List<ShipKey> shipsOf(UUID player) {
        List<ShipKey> ships = new ArrayList<>();
        for (Row row : rows.values()) {
            if (row.members.containsKey(player) && !row.tombstone) {
                ships.add(row.ship);
            }
        }
        ships.sort((left, right) -> Long.compare(left.value(), right.value()));
        return List.copyOf(ships);
    }

    /**
     * @param actor a station actor
     * @return the player UUID that actor was minted from, when they are a member of some ship
     */
    public Optional<UUID> playerFor(ActorKey actor) {
        Objects.requireNonNull(actor, "actor");
        for (Row row : rows.values()) {
            for (UUID player : row.members.keySet()) {
                if (ActorKeys.fromUuid(player).equals(actor)) {
                    return Optional.of(player);
                }
            }
        }
        return Optional.empty();
    }

    private Optional<OwnershipRefusal> changeMember(UUID actor, ShipKey ship, UUID member, long seenRevision,
            CrewRole replacement) {
        Probe probed = writable(ship, actor, seenRevision);
        if (probed instanceof Refusal refusal) {
            return Optional.of(refusal.reason);
        }
        Owned owned = (Owned) probed;
        CrewRole targetNow = owned.row.members.get(member);
        if (targetNow == null) {
            return Optional.of(OwnershipRefusal.NOT_FOUND);
        }
        if (targetNow == CrewRole.OWNER
                || (owned.role == CrewRole.CAPTAIN && targetNow == CrewRole.CAPTAIN)) {
            return Optional.of(OwnershipRefusal.NOT_ALLOWED);
        }
        if (replacement == null) {
            drop(owned.row, member);
            owned.row.audit("remove " + member);
            return Optional.empty();
        }
        if (!ShipAccessPolicy.mayGrant(owned.role, replacement, owned.row.policy)) {
            return Optional.of(OwnershipRefusal.NOT_GRANTABLE);
        }
        Set<ShipPermission> before = ShipAccessPolicy.held(targetNow, owned.row.policy);
        owned.row.members.put(member, replacement);
        owned.row.bumpMembership();
        owned.row.audit("role " + member + " " + replacement);
        Set<ShipPermission> after = ShipAccessPolicy.held(replacement, owned.row.policy);
        EnumSet<ShipPermission> lost = EnumSet.copyOf(before);
        lost.removeAll(after);
        if (!lost.isEmpty()) {
            listener.permissionsLost(ship, member, Set.copyOf(lost));
        }
        return Optional.empty();
    }

    private void drop(Row row, UUID player) {
        CrewRole role = row.members.remove(player);
        row.bumpMembership();
        if (role != null) {
            listener.permissionsLost(row.ship, player, ShipAccessPolicy.held(role, row.policy));
        }
    }

    private void markUnowned(ShipKey ship, long engineId, ShipOrigin origin) {
        Row row = rows.get(require(ship).value());
        if (row == null) {
            rows.put(ship.value(), Row.create(ship, engineId, origin));
            return;
        }
        if (row.owner != null || row.tombstone) {
            return;
        }
        boolean matchTakesSystem = origin == ShipOrigin.MATCH
                && (row.origin == ShipOrigin.UNKNOWN || row.origin == ShipOrigin.SYSTEM
                        || row.origin == ShipOrigin.MATCH);
        if (matchTakesSystem || row.origin == ShipOrigin.UNKNOWN || row.origin == origin) {
            row.origin = origin;
            row.noteEngine(engineId);
        }
    }

    private int membershipCount(UUID player) {
        int count = 0;
        for (Row row : rows.values()) {
            if (!row.tombstone && row.members.containsKey(player)) {
                count++;
            }
        }
        return count;
    }

    private Probe writable(ShipKey ship, UUID actor, long seenRevision) {
        Row row = rows.get(require(ship).value());
        Optional<OwnershipRefusal> blocked = gate(row, seenRevision, false);
        if (blocked.isPresent()) {
            return new Refusal(blocked.get());
        }
        CrewRole role = row.members.get(actor);
        if (role == null) {
            return new Refusal(OwnershipRefusal.WRONG_SHIP);
        }
        if (!ShipAccessPolicy.grants(role, ShipPermission.ADMINISTER_CREW, row.policy)) {
            return new Refusal(OwnershipRefusal.NOT_ALLOWED);
        }
        return new Owned(row, role);
    }

    private Optional<OwnershipRefusal> gate(Row row, long seenRevision, boolean ownership) {
        if (row == null) {
            return Optional.of(OwnershipRefusal.WRONG_SHIP);
        }
        Optional<OwnershipRefusal> blocked = row.blocked();
        if (blocked.isPresent()) {
            return blocked;
        }
        long current = ownership ? row.ownershipRevision : row.membershipRevision;
        if (current != seenRevision) {
            return Optional.of(OwnershipRefusal.STALE);
        }
        return Optional.empty();
    }

    private Located findInvite(UUID player, long inviteId) {
        Located found = null;
        for (Row row : rows.values()) {
            Invitation invite = row.invites.get(inviteId);
            if (invite == null || !invite.invitee().equals(player)) {
                continue;
            }
            if (found != null) {
                return null;
            }
            found = new Located(row, invite);
        }
        return found;
    }

    private static ShipKey require(ShipKey ship) {
        return Objects.requireNonNull(ship, "ship");
    }

    /** Told when membership changes remove permissions on one ship. */
    public interface ChangeListener {
        /**
         * @param ship the ship
         * @param player who lost them
         * @param lost the permissions they no longer have
         */
        void permissionsLost(ShipKey ship, UUID player, Set<ShipPermission> lost);
    }

    /**
     * @param id their id
     * @param role their rank
     */
    public record Member(UUID id, CrewRole role) {
    }

    /**
     * @param id the invitation
     * @param ship the ship
     * @param invitee who was invited
     * @param role the offered rank
     * @param inviter who invited them
     * @param shipName the name copied at invite time
     * @param expiresAt epoch millis
     * @param revision the membership revision to send back
     */
    public record Invitation(long id, ShipKey ship, UUID invitee, CrewRole role, UUID inviter, String shipName,
            long expiresAt, long revision) {
    }

    /**
     * @param members the crew
     * @param invitations pending invitations, empty when the viewer may not administer crew
     * @param membershipRevision the revision a crew change must echo
     * @param ownershipRevision the revision a transfer must echo
     */
    public record Roster(List<Member> members, List<Invitation> invitations, long membershipRevision,
            long ownershipRevision) {
    }

    /**
     * @param recipient who may accept
     * @param revision the ownership revision to echo
     */
    public record Transfer(UUID recipient, long revision) {
    }

    private record Located(Row row, Invitation invite) {
    }

    private sealed interface Probe {
    }

    private record Owned(Row row, CrewRole role) implements Probe {
    }

    private record Refusal(OwnershipRefusal reason) implements Probe {
    }

    /**
     * One durable row. Principal kind other than player is rejected by {@link #from}.
     *
     * @param ship the key
     * @param engineId the bound engine id
     * @param origin why the row exists
     * @param owner the owner, or null
     * @param members ranks, including the owner
     * @param policy the owner's switches
     * @param invitations open invitations
     * @param transfer a pending transfer, or null
     * @param ownershipRevision bumped on owner changes
     * @param membershipRevision bumped on crew changes
     * @param nextInviteId the last issued invitation id
     * @param tombstone a retired key
     * @param engineMismatch the live engine id disagreed at observation
     * @param audit the latest notes, oldest first, at most 32
     */
    public record ShipOwnership(ShipKey ship, long engineId, ShipOrigin origin, UUID owner, Map<UUID, CrewRole> members,
            CrewPolicy policy, List<Invitation> invitations, Transfer transfer, long ownershipRevision,
            long membershipRevision, long nextInviteId, boolean tombstone, boolean engineMismatch, List<String> audit) {

        /**
         * @param principalKind {@code 1} for a player. Any other kind is not a player row.
         * @return empty when the kind is not a player
         */
        public static Optional<ShipOwnership> playerRow(ShipOwnership row, int principalKind) {
            return principalKind == 1 ? Optional.of(row) : Optional.empty();
        }
    }

    private static final class Row implements Probe {
        private final ShipKey ship;
        private long engineId;
        private ShipOrigin origin;
        private UUID owner;
        private final Map<UUID, CrewRole> members = new LinkedHashMap<>();
        private CrewPolicy policy = CrewPolicy.defaults();
        private final Map<Long, Invitation> invites = new LinkedHashMap<>();
        private Transfer transfer;
        private long ownershipRevision;
        private long membershipRevision;
        private long nextInviteId;
        private boolean tombstone;
        private boolean engineMismatch;
        private final ArrayDeque<String> audit = new ArrayDeque<>();

        private Row(ShipKey ship) {
            this.ship = ship;
        }

        static Row create(ShipKey ship, long engineId, ShipOrigin origin) {
            Row row = new Row(ship);
            row.engineId = engineId;
            row.origin = origin;
            return row;
        }

        static Row from(ShipOwnership saved) {
            Row row = new Row(saved.ship());
            row.engineId = saved.engineId();
            row.origin = saved.origin();
            row.owner = saved.owner();
            row.members.putAll(saved.members());
            row.policy = saved.policy();
            for (Invitation invite : saved.invitations()) {
                row.invites.put(invite.id(), invite);
            }
            row.transfer = saved.transfer();
            row.ownershipRevision = saved.ownershipRevision();
            row.membershipRevision = saved.membershipRevision();
            row.nextInviteId = saved.nextInviteId();
            row.tombstone = saved.tombstone();
            row.engineMismatch = saved.engineMismatch();
            row.audit.addAll(saved.audit());
            return row;
        }

        void noteEngine(long live) {
            if (engineId != live) {
                engineMismatch = true;
            }
        }

        Optional<OwnershipRefusal> blocked() {
            if (tombstone) {
                return Optional.of(OwnershipRefusal.TOMBSTONED);
            }
            if (engineMismatch) {
                return Optional.of(OwnershipRefusal.ENGINE_MISMATCH);
            }
            return Optional.empty();
        }

        void bumpMembership() {
            membershipRevision++;
            if (invites.isEmpty()) {
                return;
            }
            Map<Long, Invitation> updated = new LinkedHashMap<>();
            for (Invitation invite : invites.values()) {
                Invitation current = new Invitation(invite.id(), invite.ship(), invite.invitee(), invite.role(),
                        invite.inviter(), invite.shipName(), invite.expiresAt(), membershipRevision);
                updated.put(current.id(), current);
            }
            invites.clear();
            invites.putAll(updated);
        }

        void audit(String line) {
            audit.addLast(line);
            while (audit.size() > AUDIT) {
                audit.removeFirst();
            }
        }

        ShipOwnership snapshot() {
            return new ShipOwnership(ship, engineId, origin, owner, Map.copyOf(members), policy,
                    List.copyOf(invites.values()), transfer, ownershipRevision, membershipRevision, nextInviteId,
                    tombstone, engineMismatch, List.copyOf(audit));
        }
    }
}
