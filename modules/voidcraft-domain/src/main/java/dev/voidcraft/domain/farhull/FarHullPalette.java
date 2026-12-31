package dev.voidcraft.domain.farhull;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.farhull.FarHullLevel;

/**
 * How a block looks from far away (Issue #999): one colour, and whether it glows. The adapter answers from the
 * block's map colour and light emission; the domain never names a Minecraft type.
 */
@FunctionalInterface
public interface FarHullPalette {

    /** The answer for a block that is not drawn from far away at all. */
    int INVISIBLE = -1;

    /**
     * @param type a block type
     * @return {@code 0x00RRGGBB}, with {@link FarHullLevel#LIT} when it glows, or {@link #INVISIBLE}
     */
    int tint(BlockTypeId type);
}
