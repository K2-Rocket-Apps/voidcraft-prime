package dev.voidcraft.model.repair;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/** A localized, server-issued repair target. */
public sealed interface RepairTarget permits RepairTarget.Block, RepairTarget.Component {

    /** A physical block cell. */
    record Block(BlockCell cell) implements RepairTarget {

        public Block {
            Objects.requireNonNull(cell, "cell");
        }
    }

    /** A revision-fenced component at a physical cell. */
    record Component(ComponentKey key, ComponentRevision revision, BlockCell cell) implements RepairTarget {

        public Component {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(revision, "revision");
            Objects.requireNonNull(cell, "cell");
        }
    }
}
