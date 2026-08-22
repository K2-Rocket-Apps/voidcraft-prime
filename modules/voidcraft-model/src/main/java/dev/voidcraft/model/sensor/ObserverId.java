package dev.voidcraft.model.sensor;

/**
 * The identity of one knowledge holder.
 *
 * <p>An observer is not an actor and not a ship. It is the pair of the two — this actor, seated on
 * this ship, in this role — because that pair is what earns and loses knowledge. The same player
 * moving to another ship is a different observer with different contacts, and reusing an
 * {@link dev.voidcraft.model.actor.ActorKey} here would have made "what does this player know"
 * ambiguous the first time somebody crewed two ships in one session.
 *
 * <p>The value never reaches a client. Contacts are addressed on the wire by a per-observer
 * {@code ContactToken}, so possession of a wire value grants nothing and reveals nothing about
 * another observer's set.
 *
 * @param value the identity, positive; zero is refused so a default-initialised field cannot pass
 *     for a real observer
 */
public record ObserverId(long value) {

    public ObserverId {
        if (value <= 0L) {
            throw new IllegalArgumentException("observer id must be positive, got " + value);
        }
    }

    @Override
    public String toString() {
        return "observer#" + value;
    }
}
