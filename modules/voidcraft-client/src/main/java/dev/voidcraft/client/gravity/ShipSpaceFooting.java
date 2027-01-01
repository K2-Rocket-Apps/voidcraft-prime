package dev.voidcraft.client.gravity;

import java.util.Objects;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * One step of somebody a ship's gravity holds, where her own blocks and something that is not hers may both be in
 * the way (ADR-0079 Amendment 8). Her blocks answer first, by Minecraft's own collision ({@link Deck}), then the rest
 * of the world ({@link ShipSpaceObstacles}), in turn until neither has anything to say. Pure: no Minecraft.
 */
public final class ShipSpaceFooting {

    /** Two answers closer than this are the same answer. */
    private static final double SAME = 1e-14;
    private static final int ROUNDS = 3;
    /** A fall that brings somebody down by less than this in a tick has been stopped. */
    private static final double HELD_UP = 1e-3;

    /** Her own blocks. */
    @FunctionalInterface
    public interface Deck {

        /**
         * @param from how far the body has already gone from where it began
         * @param wanted how far it would go from there
         * @param grounded whether it stands on something, and so may step up
         * @return how far her blocks let it go
         */
        Vector3dc collide(Vector3dc from, Vector3dc wanted, boolean grounded);
    }

    /**
     * How somebody moved.
     *
     * @param step how far they went
     * @param grounded whether they came down on something
     * @param turnedAside whether something that is not part of her was in the way
     */
    public record Moved(Vector3dc step, boolean grounded, boolean turnedAside) {
    }

    private final Deck deck;
    private final ShipSpaceObstacles obstacles;
    private final double stepHeight;

    /**
     * @param deck her own blocks
     * @param obstacles what is near and not part of her
     * @param stepHeight how high somebody steps up without a jump
     */
    public ShipSpaceFooting(Deck deck, ShipSpaceObstacles obstacles, double stepHeight) {
        this.deck = Objects.requireNonNull(deck, "deck");
        this.obstacles = Objects.requireNonNull(obstacles, "obstacles");
        this.stepHeight = stepHeight;
    }

    /**
     * Moves a body, sliding along what it meets and stepping up what is low enough.
     *
     * @param body the body
     * @param wanted how far it would go
     * @param grounded whether it stood on something before
     * @return how it moved
     */
    public Moved move(ShipSpaceObstacles.Body body, Vector3dc wanted, boolean grounded) {
        Vector3d start = new Vector3d();
        Moved plain = settle(body, start, wanted, grounded);
        if (plain.turnedAside() && !plain.grounded() && wanted.y() < 0 && plain.step().y() > -HELD_UP) {
            // Walls too steep to be a floor, one on each side: nothing below, and no way down. That is standing too.
            plain = new Moved(plain.step(), true, true);
        }
        // Stepping up and settling back down would cancel a jump that already left the deck.
        if (wanted.y() > 0 || !plain.turnedAside() || !(grounded || plain.grounded())
                || across(plain.step()) >= across(wanted) - SAME) {
            return plain;
        }
        // Vanilla's step, over something that is not hers: up, across, and down again.
        Vector3dc up = settle(body, start, new Vector3d(0, stepHeight, 0), false).step();
        Vector3d over = new Vector3d(up)
                .add(settle(body, up, new Vector3d(wanted.x(), 0, wanted.z()), false).step());
        Moved down = settle(body, over, new Vector3d(0, wanted.y() - over.y, 0), false);
        return down.grounded() && across(over) > across(plain.step()) + SAME
                ? new Moved(over.add(down.step()), true, true) : plain;
    }

    private Moved settle(ShipSpaceObstacles.Body body, Vector3dc from, Vector3dc wanted, boolean grounded) {
        Vector3dc step = deck.collide(from, wanted, grounded);
        boolean landed = step.y() != wanted.y() && wanted.y() < 0;
        if (obstacles.isEmpty()) {
            return new Moved(step, landed, false);
        }
        ShipSpaceObstacles.Body here = body.moved(from);
        boolean aside = false;
        for (int round = 0; round < ROUNDS; round++) {
            ShipSpaceObstacles.Step slid = obstacles.slide(here, step);
            if (!slid.hit()) {
                return new Moved(step, landed, aside);
            }
            aside = true;
            landed |= slid.standing();
            Vector3dc along = slid.moved();
            step = deck.collide(from, along, false);
            landed |= step.y() != along.y() && along.y() < 0;
            if (step.distanceSquared(along) < SAME) {
                return new Moved(step, landed, true);
            }
        }
        // Her wall and the rock never agreed on a way: wedged between the two.
        return new Moved(new Vector3d(), landed, true);
    }

    private static double across(Vector3dc step) {
        return step.x() * step.x() + step.z() * step.z();
    }
}
