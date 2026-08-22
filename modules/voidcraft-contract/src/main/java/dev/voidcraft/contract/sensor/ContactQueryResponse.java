package dev.voidcraft.contract.sensor;

import dev.voidcraft.model.sensor.KnowledgeRefusal;
import java.util.Objects;
import java.util.Optional;

/**
 * The answer to a {@link ContactQuery}: the disclosed contact, or a reason that discloses nothing.
 *
 * <p>An allowed response carries a full {@link ContactProjection} rather than only the requested
 * fields. Answering a narrower question with a narrower payload would leak by omission — a client
 * that asks for six fields and receives four has learned which two it has not earned, and could
 * enumerate the whole matrix that way. The projection it receives is the one it was already
 * entitled to.
 *
 * @param contact the disclosed contact, present only when the query was admitted
 * @param refusal why it was not, present only when {@code contact} is absent
 */
public record ContactQueryResponse(
        Optional<ContactProjection> contact, Optional<KnowledgeRefusal> refusal) {

    public ContactQueryResponse {
        Objects.requireNonNull(contact, "contact");
        Objects.requireNonNull(refusal, "refusal");
        if (contact.isPresent() == refusal.isPresent()) {
            throw new IllegalArgumentException(
                    "a response is either a disclosed contact or a refusal, never both or neither");
        }
    }

    /**
     * An admitted query.
     *
     * @param contact the disclosed contact
     * @return the response
     */
    public static ContactQueryResponse allowed(ContactProjection contact) {
        return new ContactQueryResponse(Optional.of(contact), Optional.empty());
    }

    /**
     * A refused query.
     *
     * @param refusal the reason
     * @return the response
     */
    public static ContactQueryResponse refused(KnowledgeRefusal refusal) {
        return new ContactQueryResponse(Optional.empty(), Optional.of(refusal));
    }
}
