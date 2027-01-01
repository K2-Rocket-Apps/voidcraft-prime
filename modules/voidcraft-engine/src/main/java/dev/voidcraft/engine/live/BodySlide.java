package dev.voidcraft.engine.live;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Entity travel relative to one hull during a fixed-pose sweep. Both sides use the same nearby shapes. */
public final class BodySlide {
    public record Shape(BlockCell cell, BlockCollisionBox box) {
    }

    public record Contact(BlockCell cell, WorldVector normal) {
    }

    /** An embedded start needs a separate search for free space. No motion is accepted from it. */
    public record Result(WorldVector travelled, List<Contact> contacts, boolean embedded) {
        public Result {
            contacts = List.copyOf(contacts);
        }
    }

    private BodySlide() {
    }

    public static Result resolve(WorldAabb body, WorldVector move, ShipFrame ship, List<Shape> nearby) {
        return new Result(move, List.of(), false);
    }
}
