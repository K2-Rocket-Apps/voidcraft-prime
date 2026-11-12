package dev.voidcraft.contract.appearance;

import dev.voidcraft.model.appearance.AppearanceFilter;
import dev.voidcraft.model.appearance.AppearanceOperation;
import dev.voidcraft.model.appearance.AppearanceSelection;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * What a player asks the server to do with the appearance tool: restyle or restore a selection of placed blocks.
 *
 * <p>It names what to draw and where, never an outcome: the server re-reads every block, decides which may change,
 * and reports what it did. The appearance is a block's registry id, so a modded block is named the same way as a
 * vanilla or Voidcraft one.
 *
 * @param operation apply an appearance, or restore the original look
 * @param appearance the registry id of the block to look like ({@code namespace:path}); empty to restore
 * @param selection which cells
 * @param filter which of the blocks in those cells
 * @param limit the most blocks to change, nearest the anchor first, or 0 for every block selected
 */
public record AppearanceRequest(AppearanceOperation operation, String appearance, AppearanceSelection selection,
        AppearanceFilter filter, int limit) {

    /** The longest registry id the request carries, in characters. */
    public static final int MAX_ID_LENGTH = 192;

    private static final Pattern ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    public AppearanceRequest {
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(appearance, "appearance");
        Objects.requireNonNull(selection, "selection");
        Objects.requireNonNull(filter, "filter");
        if (operation == AppearanceOperation.APPLY && !validId(appearance)) {
            throw new IllegalArgumentException("appearance '" + appearance + "' is not a registry id");
        }
        if (operation == AppearanceOperation.RESTORE && !appearance.isEmpty()) {
            throw new IllegalArgumentException("a restore names no appearance");
        }
        if (limit < 0 || limit > AppearanceSelection.MAX_VOLUME) {
            throw new IllegalArgumentException("limit " + limit + " is outside 0.." + AppearanceSelection.MAX_VOLUME);
        }
        if (!selection.withinLimits()) {
            throw new IllegalArgumentException("selection of " + selection.boxVolume() + " cells is over "
                    + AppearanceSelection.MAX_VOLUME);
        }
    }

    /**
     * @param id a candidate registry id
     * @return whether it is a well-formed {@code namespace:path} within {@link #MAX_ID_LENGTH}
     */
    public static boolean validId(String id) {
        return id != null && id.length() <= MAX_ID_LENGTH && ID.matcher(id).matches();
    }
}
