package dev.voidcraft.engine.live;

import dev.voidcraft.engine.TickResult;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;

/** Final cell writes for a completed server tick, before moving any ship sections. */
public record DamageBatch(List<Edit> edits) {

    public DamageBatch {
        edits = List.copyOf(edits);
    }

    /** The body at seal time, or the body that hit the ground for a ground edit. */
    public record Edit(BodyId body, BlockCell cell, Change change) {
    }

    public static DamageBatch from(TickResult tick) {
        return new DamageBatch(List.of());
    }
}
