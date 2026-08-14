package dev.voidcraft.domain.component;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import java.util.List;
import java.util.Optional;

/** One bounded identity-ordered page used by lifecycle reconciliation jobs. */
public record ComponentCursorPage(
        List<ComponentRecord> matches,
        Optional<ComponentKey> lastExamined,
        int examined,
        boolean exhausted) {

    public ComponentCursorPage {
        matches = List.copyOf(matches);
        if (examined < 0 || matches.size() > examined) {
            throw new IllegalArgumentException("component cursor counts are inconsistent");
        }
    }
}
