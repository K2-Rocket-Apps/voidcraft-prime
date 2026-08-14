package dev.voidcraft.model.component;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * A versioned, caused record of one authoritative component mutation.
 *
 * <p>Register, remove, and update each produce one of these. Persistence drop/restore does not:
 * those are lifecycle around the same records, not gameplay mutations. Issue #10 owns the journal
 * that will retain these; this type is the event itself.
 */
public sealed interface ComponentEvent {

    /**
     * The component that changed.
     *
     * @return the stable identity
     */
    ComponentKey component();

    /**
     * The ship that owns the component.
     *
     * @return the ship key
     */
    ShipKey ship();

    /**
     * The revision after the mutation, or the revision that was removed.
     *
     * @return the revision stamped on the event
     */
    ComponentRevision revision();

    /**
     * The tick the mutation was committed.
     *
     * @return the tick stamp
     */
    TickStamp tick();

    /**
     * Why the mutation happened.
     *
     * @return the cause
     */
    ComponentCause cause();

    /**
     * A component was added to the registry.
     *
     * @param record the live record after registration
     * @param tick the tick
     * @param cause why it was registered
     */
    record Registered(ComponentRecord record, TickStamp tick, ComponentCause cause) implements ComponentEvent {

        public Registered {
            Objects.requireNonNull(record, "record");
            Objects.requireNonNull(tick, "tick");
            Objects.requireNonNull(cause, "cause");
        }

        @Override
        public ComponentKey component() {
            return record.key();
        }

        @Override
        public ShipKey ship() {
            return record.ship();
        }

        @Override
        public ComponentRevision revision() {
            return record.revision();
        }
    }

    /**
     * A component's health, operating state, extension, or placement changed.
     *
     * @param before the live record before the mutation
     * @param after the live record after the mutation
     * @param tick the tick
     * @param cause why it changed
     */
    record Updated(ComponentRecord before, ComponentRecord after, TickStamp tick, ComponentCause cause)
            implements ComponentEvent {

        public Updated {
            Objects.requireNonNull(before, "before");
            Objects.requireNonNull(after, "after");
            Objects.requireNonNull(tick, "tick");
            Objects.requireNonNull(cause, "cause");
            if (!before.key().equals(after.key())) {
                throw new IllegalArgumentException(
                        "updated event keys do not match: " + before.key() + " vs " + after.key());
            }
            if (!before.ship().equals(after.ship())) {
                throw new IllegalArgumentException(
                        "updated event ships do not match: " + before.ship() + " vs " + after.ship());
            }
        }

        @Override
        public ComponentKey component() {
            return after.key();
        }

        @Override
        public ShipKey ship() {
            return after.ship();
        }

        @Override
        public ComponentRevision revision() {
            return after.revision();
        }
    }

    /**
     * A component was removed from the registry.
     *
     * @param record the record that was removed
     * @param tick the tick
     * @param cause why it was removed
     */
    record Removed(ComponentRecord record, TickStamp tick, ComponentCause cause) implements ComponentEvent {

        public Removed {
            Objects.requireNonNull(record, "record");
            Objects.requireNonNull(tick, "tick");
            Objects.requireNonNull(cause, "cause");
        }

        @Override
        public ComponentKey component() {
            return record.key();
        }

        @Override
        public ShipKey ship() {
            return record.ship();
        }

        @Override
        public ComponentRevision revision() {
            return record.revision();
        }
    }

    /**
     * A component kept its stable identity while moving between stable ship owners.
     *
     * @param before record before reconciliation
     * @param after record after reconciliation
     * @param tick committing tick
     * @param cause why ownership changed
     */
    record OwnershipTransferred(
            ComponentRecord before, ComponentRecord after, TickStamp tick, ComponentCause cause)
            implements ComponentEvent {

        public OwnershipTransferred {
            Objects.requireNonNull(before, "before");
            Objects.requireNonNull(after, "after");
            Objects.requireNonNull(tick, "tick");
            Objects.requireNonNull(cause, "cause");
            if (!before.key().equals(after.key())) {
                throw new IllegalArgumentException(
                        "ownership transfer keys do not match: " + before.key() + " vs " + after.key());
            }
            if (before.ship().equals(after.ship())) {
                throw new IllegalArgumentException("ownership transfer must change the owning ship");
            }
            if (!after.revision().equals(before.revision().next())) {
                throw new IllegalArgumentException("ownership transfer must advance the component revision");
            }
        }

        @Override
        public ComponentKey component() {
            return after.key();
        }

        @Override
        public ShipKey ship() {
            return after.ship();
        }

        @Override
        public ComponentRevision revision() {
            return after.revision();
        }
    }
}
