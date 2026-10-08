package dev.voidcraft.model.crew;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.StationRole;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * One crew member the framework schedules work for (ADR-0112 D6).
 *
 * <p>The actor key is an ordinary {@link ActorKey} and carries no kind: the station pipeline and the repair
 * gate cannot tell this actor from a player, which is the point. What this record adds is only what the
 * scheduler needs to choose work — which roles the actor is assigned on which ship, and which tools they say
 * they carry. The tools are a planning hint; the repair system's own inventory gate decides whether the tool
 * and material are really there.
 *
 * @param actor the actor identity
 * @param ship the ship they crew
 * @param roles their assigned roles, at least one
 * @param equipment the tools they carry
 * @param state whether they can take work
 * @param assignmentRevision bumped every time roles or equipment change, so held work can be re-checked
 * @param enlistedTick when they were enlisted
 */
public record CrewActor(
        ActorKey actor,
        ShipKey ship,
        Set<StationRole> roles,
        Set<RepairToolId> equipment,
        CrewActorState state,
        long assignmentRevision,
        long enlistedTick) {

    /** The most roles one actor may hold. */
    public static final int MAX_ROLES = 8;

    /** The most tools one actor may carry. */
    public static final int MAX_EQUIPMENT = 16;

    public CrewActor {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(roles, "roles");
        Objects.requireNonNull(equipment, "equipment");
        Objects.requireNonNull(state, "state");
        if (roles.isEmpty() || roles.size() > MAX_ROLES) {
            throw new IllegalArgumentException("a crew actor holds 1.." + MAX_ROLES + " roles");
        }
        if (equipment.size() > MAX_EQUIPMENT) {
            throw new IllegalArgumentException("a crew actor carries at most " + MAX_EQUIPMENT + " tools");
        }
        if (assignmentRevision < 0L || enlistedTick < 0L) {
            throw new IllegalArgumentException("revision and tick must not be negative");
        }
        roles = sorted(roles, Comparator.comparing(StationRole::id));
        equipment = sorted(equipment, Comparator.comparing(RepairToolId::toString));
    }

    /** @return true when the actor can take work now */
    public boolean active() {
        return state == CrewActorState.ACTIVE;
    }

    /**
     * @param role a role
     * @return true when the actor is assigned it
     */
    public boolean holds(StationRole role) {
        return roles.contains(role);
    }

    /**
     * @param roles the new roles
     * @param equipment the new tools
     * @return this actor reassigned, with its revision bumped
     */
    public CrewActor reassigned(Set<StationRole> roles, Set<RepairToolId> equipment) {
        return new CrewActor(actor, ship, roles, equipment, state, assignmentRevision + 1, enlistedTick);
    }

    /**
     * @param next the new state
     * @return this actor in that state
     */
    public CrewActor in(CrewActorState next) {
        return new CrewActor(actor, ship, roles, equipment, next, assignmentRevision, enlistedTick);
    }

    private static <T> Set<T> sorted(Set<T> values, Comparator<T> order) {
        List<T> copy = new java.util.ArrayList<>(values);
        copy.forEach(value -> Objects.requireNonNull(value, "element"));
        copy.sort(order);
        return java.util.Collections.unmodifiableSet(new LinkedHashSet<>(copy));
    }
}
