package dev.voidcraft.model.drone;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;
import java.util.Optional;

/**
 * Where one bay stands on its ship, in ship-local cells (spec section 7). Every bay fabricates: the Bastion's shafts
 * through the maintenance hall's fabricator, the small bays in their own cradle.
 *
 * @param id the bay
 * @param largest the largest class its cradle holds (Endeavour 2's 3 × 3 bay holds a folded CAPITAL)
 * @param dock the cradle cell a docked drone occupies
 * @param mouth the first open cell outside the bay door, where flight paths start and end
 * @param powerConsumer the bay's consumer component on the ship's power network, once fitted (Stage 5)
 */
public record DroneBaySite(
        DroneBayId id,
        ComponentGrade largest,
        BlockCell dock,
        BlockCell mouth,
        Optional<ComponentKey> powerConsumer) {

    public DroneBaySite {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(largest, "largest");
        Objects.requireNonNull(dock, "dock");
        Objects.requireNonNull(mouth, "mouth");
        Objects.requireNonNull(powerConsumer, "powerConsumer");
        if (dock.equals(mouth)) {
            throw new IllegalArgumentException("a bay's mouth must lie outside its cradle");
        }
    }
}
