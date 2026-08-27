package dev.voidcraft.domain.repair;

import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairTask;
import java.util.Optional;

/**
 * Server-side authority, context, range, protection, and hazard gate for repair work.
 *
 * <p>Implementations resolve a real actor before this method runs. They return the first named
 * refusal and must never trust a client-provided role, distance, protection verdict, or hazard
 * state. The same port serves players, automation, NPC crew, and future repair drones.
 */
@FunctionalInterface
public interface RepairAccessPort {

    /**
     * Validates whether the named action may begin or continue against its server-issued task.
     *
     * @param task the task whose target and recipe the server owns
     * @return empty when it may proceed, otherwise the named refusal
     */
    Optional<RepairFaultCode> validate(RepairActionKey action, RepairTask task);
}
