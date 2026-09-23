package dev.voidcraft.client.tactical;

import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.model.sensor.ContactToken;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Everything the Tactical console shows, fully decided: every section in operator order, the
 * designated contact, and this seat's lock on it for the shared lock indicator to draw.
 *
 * @param sections every {@link TacticalSection.Id}, once each, in declaration order
 * @param target the contact this seat has designated, empty when none
 * @param targetLock this seat's lock on that contact, empty when it holds none
 */
public record TacticalConsoleView(
        List<TacticalSection> sections, Optional<ContactToken> target, Optional<Readout> targetLock) {

    public TacticalConsoleView {
        Objects.requireNonNull(sections, "sections");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(targetLock, "targetLock");
        sections = List.copyOf(sections);
        TacticalSection.Id[] ids = TacticalSection.Id.values();
        if (sections.size() != ids.length) {
            throw new IllegalArgumentException("a view carries every section exactly once");
        }
        for (int index = 0; index < ids.length; index++) {
            if (sections.get(index).id() != ids[index]) {
                throw new IllegalArgumentException("sections must be in operator order");
            }
        }
        if (targetLock.isPresent() && !targetLock.get().contact().equals(target.orElse(null))) {
            throw new IllegalArgumentException("the target lock must be a lock on the target");
        }
    }

    /**
     * One section.
     *
     * @param id which
     * @return that section
     */
    public TacticalSection section(TacticalSection.Id id) {
        return sections.get(Objects.requireNonNull(id, "id").ordinal());
    }
}
