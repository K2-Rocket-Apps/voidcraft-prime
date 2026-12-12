package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.repair.RepairAccessPort;
import dev.voidcraft.domain.repair.RepairInventoryPort;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairReservation;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The scripted crew physical repair recognises, and the damage-control locker they carry.
 *
 * <p>{@code RepairAccessPort}'s own contract is that one port serves "players, automation, NPC
 * crew, and future repair drones". The shipped port, {@code FabricRepairAccess}, knows only
 * players: it asks for a live {@code ServerPlayer} holding the right tool within reach. A scenario's
 * damage controller has no body, so the composition root puts this roster in front of it and
 * forwards every other actor to it unchanged. The roster is empty unless a scenario enlists
 * someone, which only happens behind {@code -Dvoidcraft.devCommands=true}.
 *
 * <p><b>What an enlisted crew member is admitted without, and why.</b> Exactly the checks that
 * need a body: holding the tool in a main hand, standing within six metres, and a player's build
 * and permission level. The same shape as {@code StationAccessMode.SERVER}, which waives only the
 * proximity a headless seat cannot answer. What still applies is everything {@code RepairSystem}
 * decides: the task must exist, be the server's own work order for that target, not be busy, and be
 * repairable; the material must be in the locker and is escrowed, consumed or refunded exactly once;
 * the hazard gate, the duration and the revision-fenced commit are production. And a crew member
 * repairs only the ship they were enlisted aboard.
 *
 * <p>Bounded and server-thread only.
 */
@CalledOn(ThreadRole.GAME)
public final class ScenarioCrewRoster {

    /** The most crew all scenarios together may enlist. */
    public static final int MAX_CREW = 64;

    private final Map<ActorKey, ShipKey> crew = new LinkedHashMap<>();
    private final Map<ActorKey, Map<BlockTypeId, Integer>> lockers = new HashMap<>();
    private final Map<RepairActionKey, List<RepairMaterial>> escrow = new HashMap<>();
    private int consumed;
    private int refunded;

    /**
     * Enlists a crew member aboard one ship.
     *
     * @param actor the crew member
     * @param ship the ship they may repair
     */
    public void enlist(ActorKey actor, ShipKey ship) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(ship, "ship");
        if (!crew.containsKey(actor) && crew.size() >= MAX_CREW) {
            throw new IllegalStateException("at most " + MAX_CREW + " scenario crew may be enlisted");
        }
        crew.put(actor, ship);
    }

    /**
     * Discharges a crew member and empties their locker. Material in escrow for work still running
     * is forgotten with them: {@code RepairSystem} interrupts that work when the ship goes.
     *
     * @param actor the crew member
     */
    public void discharge(ActorKey actor) {
        crew.remove(Objects.requireNonNull(actor, "actor"));
        lockers.remove(actor);
        escrow.keySet().removeIf(action -> action.actor().equals(actor));
    }

    /**
     * @param actor anyone
     * @return whether a scenario enlisted them
     */
    public boolean isCrew(ActorKey actor) {
        return crew.containsKey(actor);
    }

    /** @return how many crew are enlisted, for leak tests and status */
    public int size() {
        return crew.size();
    }

    /**
     * Puts material in a crew member's locker, as a quartermaster would.
     *
     * @param actor the crew member
     * @param type the block
     * @param count how many
     */
    public void stock(ActorKey actor, BlockTypeId type, int count) {
        if (!crew.containsKey(actor)) {
            throw new IllegalStateException("actor " + actor + " is not enlisted");
        }
        if (count < 1 || count > 64) {
            throw new IllegalArgumentException("stock 1..64 at a time, got " + count);
        }
        lockers.computeIfAbsent(actor, ignored -> new HashMap<>()).merge(type, count, Integer::sum);
    }

    /**
     * @param actor a crew member
     * @param type a block
     * @return how many they carry
     */
    public int held(ActorKey actor, BlockTypeId type) {
        return lockers.getOrDefault(actor, Map.of()).getOrDefault(type, 0);
    }

    /** @return reservations consumed by committed repairs */
    public int consumed() {
        return consumed;
    }

    /** @return reservations refunded by refused or interrupted repairs */
    public int refunded() {
        return refunded;
    }

    /**
     * The roster's access verdict for its own crew.
     *
     * @param action the repair action
     * @param task the server's work order
     * @return empty when admitted, else the named refusal
     */
    public Optional<RepairFaultCode> validate(RepairActionKey action, RepairTask task) {
        ShipKey assigned = crew.get(action.actor());
        if (assigned == null) {
            return Optional.of(RepairFaultCode.ACTOR_UNAUTHORIZED);
        }
        return assigned.equals(task.ship().ship())
                ? Optional.empty()
                : Optional.of(RepairFaultCode.ACTOR_UNAUTHORIZED);
    }

    /**
     * The access port the composition root hands {@code RepairSystem}: this roster for its crew,
     * and the player port for everybody else.
     *
     * @param players the shipped access port
     * @return the combined port
     */
    public RepairAccessPort accessBefore(RepairAccessPort players) {
        Objects.requireNonNull(players, "players");
        return (action, task) -> isCrew(action.actor()) ? validate(action, task) : players.validate(action, task);
    }

    /**
     * The inventory port the composition root hands {@code RepairSystem}: this roster's lockers for
     * its crew, and the players' inventories for everybody else.
     *
     * @param players the shipped inventory port
     * @return the combined port
     */
    public RepairInventoryPort inventoryBefore(RepairInventoryPort players) {
        Objects.requireNonNull(players, "players");
        return new RepairInventoryPort() {
            @Override
            public Optional<RepairReservation> reserve(RepairActionKey action, RepairToolId tool,
                    RepairMaterial material) {
                return isCrew(action.actor()) ? reserveFromLocker(action, List.of(material))
                        : players.reserve(action, tool, material);
            }

            @Override
            public Optional<RepairReservation> reserve(RepairActionKey action, RepairToolId tool,
                    List<RepairMaterial> materials) {
                return isCrew(action.actor()) ? reserveFromLocker(action, materials)
                        : players.reserve(action, tool, materials);
            }

            @Override
            public void consume(RepairReservation reservation) {
                if (escrow.remove(reservation.action()) != null) {
                    consumed++;
                } else if (!isCrew(reservation.action().actor())) {
                    players.consume(reservation);
                }
            }

            @Override
            public void refund(RepairReservation reservation) {
                List<RepairMaterial> materials = escrow.remove(reservation.action());
                if (materials != null) {
                    if (isCrew(reservation.action().actor())) {
                        Map<BlockTypeId, Integer> locker =
                                lockers.computeIfAbsent(reservation.action().actor(), ignored -> new HashMap<>());
                        materials.forEach(material -> locker.merge(material.type(), material.count(), Integer::sum));
                    }
                    refunded++;
                } else if (!isCrew(reservation.action().actor())) {
                    players.refund(reservation);
                }
            }
        };
    }

    private Optional<RepairReservation> reserveFromLocker(RepairActionKey action, List<RepairMaterial> materials) {
        Map<BlockTypeId, Integer> locker = lockers.getOrDefault(action.actor(), Map.of());
        if (escrow.containsKey(action)) {
            return Optional.empty();
        }
        for (RepairMaterial material : materials) {
            if (locker.getOrDefault(material.type(), 0) < material.count()) {
                return Optional.empty();
            }
        }
        for (RepairMaterial material : materials) {
            lockers.get(action.actor()).merge(material.type(), -material.count(), Integer::sum);
        }
        escrow.put(action, List.copyOf(materials));
        return Optional.of(new RepairReservation(action));
    }
}
