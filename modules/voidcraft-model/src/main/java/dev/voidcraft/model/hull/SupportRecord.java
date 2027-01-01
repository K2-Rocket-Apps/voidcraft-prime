package dev.voidcraft.model.hull;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * One person's support at an absolute simulation step. Feet, velocity and the last safe place
 * always use the same axes. Only the network codec may substitute a connection number for an id.
 */
public record SupportRecord(Frame frame, float yaw, float pitch, Down down, Hold hold, long step,
        int ticksSinceContact) {

    public enum Kind {
        WORLD, SHIP
    }

    public enum Down {
        DECK, WORLD, NONE
    }

    public enum Hold {
        GRAVITY, STANDING, SEAT, INSIDE, COASTING, SWIMMING
    }

    public sealed interface Frame permits World, Deck {
    }

    public record World(WorldPoint feet, WorldVector velocity, WorldPoint lastSafe) implements Frame {
        public World {
            Objects.requireNonNull(feet);
            Objects.requireNonNull(velocity);
            Objects.requireNonNull(lastSafe);
        }
    }

    public record Deck(ShipId ship, int incarnation, ModelPoint feet, ModelVector velocity, ModelPoint lastSafe)
            implements Frame {
        public Deck {
            Objects.requireNonNull(ship);
            Objects.requireNonNull(feet);
            Objects.requireNonNull(velocity);
            Objects.requireNonNull(lastSafe);
            if (incarnation < 0) {
                throw new IllegalArgumentException("negative ship incarnation");
            }
        }
    }

    public SupportRecord {
        Objects.requireNonNull(frame);
        Objects.requireNonNull(down);
        Objects.requireNonNull(hold);
        if (!Float.isFinite(yaw) || !Float.isFinite(pitch) || step < 0 || ticksSinceContact < 0) {
            throw new IllegalArgumentException("invalid support angles or time");
        }
        if (down == Down.DECK && frame instanceof World) {
            throw new IllegalArgumentException("deck gravity needs a ship frame");
        }
    }

    public Kind kind() {
        return frame instanceof Deck ? Kind.SHIP : Kind.WORLD;
    }

    public boolean aboard(ShipId ship, int incarnation) {
        return frame instanceof Deck deck && deck.ship().equals(ship) && deck.incarnation() == incarnation;
    }
}
