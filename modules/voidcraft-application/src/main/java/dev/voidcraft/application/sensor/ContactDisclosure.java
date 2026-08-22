package dev.voidcraft.application.sensor;

import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;

/**
 * Turns one authoritative contact into what one observer may see.
 *
 * <p>The query gate needs a projection and the projector lives in {@code voidcraft-replication},
 * which ADR-0002 does not let {@code voidcraft-application} name. Rather than move the projector or
 * widen the module graph for a convenience, the gate declares the one operation it needs and the
 * composition root supplies it. Command ingress therefore depends on the <em>idea</em> of
 * disclosure without depending on the replication layer that implements it.
 */
@FunctionalInterface
public interface ContactDisclosure {

    /**
     * Discloses one contact to one observer.
     *
     * @param record the authoritative record
     * @param context who is being told
     * @param now the current tick
     * @return the disclosed contact, empty when nothing may be disclosed
     */
    Optional<ContactProjection> disclose(
            ContactRecord record, ObserverContext context, TickStamp now);
}
