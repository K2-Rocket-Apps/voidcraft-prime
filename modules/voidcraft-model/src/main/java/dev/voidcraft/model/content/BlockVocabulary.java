package dev.voidcraft.model.content;

import dev.voidcraft.model.block.BlockTypeId;

/** Whether the game has a block, so a template that names one it lacks is refused rather than built as air. */
@FunctionalInterface
public interface BlockVocabulary {

    /**
     * @param type a block id
     * @return whether the running game has it registered
     */
    boolean knows(BlockTypeId type);
}
