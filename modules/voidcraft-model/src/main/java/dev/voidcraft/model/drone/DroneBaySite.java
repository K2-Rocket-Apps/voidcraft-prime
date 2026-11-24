package dev.voidcraft.model.drone;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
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
 * @param design the installed mechanism and handedness
 * @param powerConsumer the bay's consumer component on the ship's power network, once fitted (Stage 5)
 */
public record DroneBaySite(
        DroneBayId id,
        ComponentGrade largest,
        BlockCell dock,
        BlockCell mouth,
        Optional<ComponentKey> powerConsumer,
        DroneBayDesign design) {

    public DroneBaySite(DroneBayId id, ComponentGrade largest, BlockCell dock, BlockCell mouth,
            Optional<ComponentKey> powerConsumer) {
        this(id, largest, dock, mouth, powerConsumer, DroneBayDesign.LEGACY);
    }

    /** Centre of the cradle, including the half-cell offset of an even-width shaft. */
    public ModelPoint dockPosition() {
        double offset = design == DroneBayDesign.BASTION ? 1.0 : 0.5;
        return new ModelPoint(dock.x() + offset, dock.y() + 0.5, dock.z() + offset);
    }

    /** The feed's physical cell survives loss of its discovered component key. */
    public Optional<BlockCell> feedCell() {
        return switch (design) {
            case LEGACY -> Optional.empty();
            case ENDEAVOUR, ENDEAVOUR_CAPITAL -> Optional.of(dock.offset(1, -1, 0));
            case STRAKE_PORT -> Optional.of(dock.offset(-1, 1, 2));
            case STRAKE_STARBOARD -> Optional.of(dock.offset(1, 1, -3));
            case BASTION -> Optional.of(dock.offset(id.value() <= 3 ? -5 : 4, 4, 0));
        };
    }

    /** Centreline directly over the cradle at the safe open-flight waypoint. */
    public ModelPoint mouthPosition() {
        if (design != DroneBayDesign.BASTION) {
            return mouth.centreInModel();
        }
        return new ModelPoint(mouth.x() + 1.0, mouth.y() + 0.5, mouth.z() + 1.0);
    }

    public DroneBaySite {
        Objects.requireNonNull(design, "design");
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
