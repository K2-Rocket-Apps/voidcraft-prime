package dev.voidcraft.application.hangar;

import dev.voidcraft.model.hangar.HangarAction;
import dev.voidcraft.model.hangar.HangarBayState;
import dev.voidcraft.model.hangar.HangarFault;
import dev.voidcraft.model.hangar.HangarPanel;
import dev.voidcraft.model.hangar.HangarResponse;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Optional;
import java.util.UUID;

/**
 * What a placed hangar console may ask of the server (ADR-0076), in model types only, so the Fabric
 * transport module that owns the block reaches no domain or composition-root class.
 *
 * <p>The client never names a bay, a craft, a ship or a place. It used a block, and it presses one
 * of the actions the panel listed; everything else — the console's ship and cell, which bay it
 * serves, whether the player is at it, the developer flag and the player's permission, the carrier's
 * state and every launch or recovery precondition — is re-read from authoritative state on every
 * call. A press is only a request: the work it starts runs over later server ticks and reports as it
 * goes.
 *
 * <p>Implemented by the composition root's hangar service, which exists only on a server started
 * with {@code -Dvoidcraft.devCommands=true}.
 */
@CalledOn(ThreadRole.GAME)
public interface HangarControl {

    /**
     * The panel of the bay a console serves, as the player who used it may see it.
     *
     * @param player the player who used the console
     * @param dimension the dimension the level belongs to
     * @param placement where the level stores the console block
     * @return the panel, or the refusal when the console, the bay, the player or the flag says no
     */
    Result<HangarPanel> panel(UUID player, DimensionKey dimension, BlockCell placement);

    /**
     * Asks for one action at a console.
     *
     * @param player the player who pressed it
     * @param dimension the dimension the level belongs to
     * @param placement where the level stores the console block
     * @param action the action pressed
     * @return what was started, or why not
     */
    HangarResponse request(UUID player, DimensionKey dimension, BlockCell placement, HangarAction action);

    /**
     * The live state of the bay a console serves, for an open panel to redraw from.
     *
     * @param dimension the dimension the level belongs to
     * @param placement where the level stores the console block
     * @return the bay's state, empty when the console serves no bay
     */
    Optional<HangarBayState> stateAt(DimensionKey dimension, BlockCell placement);

    /**
     * Whether a player is still at a console, by its ship's own proximity verdict.
     *
     * @param player the player
     * @param dimension the dimension the level belongs to
     * @param placement where the level stores the console block
     * @return true while they are within reach of it
     */
    boolean atConsole(UUID player, DimensionKey dimension, BlockCell placement);

    /**
     * A value or a refusal.
     *
     * @param value the value, when there is one
     * @param fault the refusal, when there is one
     * @param detail the numbers behind a refusal; empty otherwise
     * @param <T> the value's type
     */
    record Result<T>(Optional<T> value, Optional<HangarFault> fault, String detail) {

        public Result {
            if (value.isPresent() == fault.isPresent()) {
                throw new IllegalArgumentException("a result is a value or a refusal, not both or neither");
            }
            java.util.Objects.requireNonNull(detail, "detail");
        }

        /**
         * @param value the value
         * @param <T> its type
         * @return a result holding it
         */
        public static <T> Result<T> of(T value) {
            return new Result<>(Optional.of(value), Optional.empty(), "");
        }

        /**
         * @param fault why not
         * @param detail the numbers behind it
         * @param <T> the value's type
         * @return a refusal
         */
        public static <T> Result<T> refused(HangarFault fault, String detail) {
            return new Result<>(Optional.empty(), Optional.of(fault), detail);
        }
    }
}
