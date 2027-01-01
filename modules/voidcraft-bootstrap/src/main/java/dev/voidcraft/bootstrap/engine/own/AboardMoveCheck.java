package dev.voidcraft.bootstrap.engine.own;

import dev.voidcraft.contract.hull.AboardWire;
import dev.voidcraft.engine.live.BodySlide;
import dev.voidcraft.engine.live.DeckStep;
import dev.voidcraft.model.hull.SupportRecord;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * One ordered movement stream for a connected player under deck gravity. The server supplies the
 * position, speed allowance and collision shapes. The only client coordinates here are the requested
 * end point on the deck. The ship's travel in the world never spends walking distance.
 */
final class AboardMoveCheck {
    private long lastSequence = -1;
    private long tick = -1;
    private double spent;

    /** Snapshot taken immediately before each check, including the last accepted feet. */
    record Deck(long tick, long step, SupportRecord.Deck support, ShipFrame frame, ModelVector half,
            double allowance, Function<BlockRegion, List<BodySlide.Shape>> nearby) {
        Deck {
            Objects.requireNonNull(support);
            Objects.requireNonNull(frame);
            Objects.requireNonNull(half);
            Objects.requireNonNull(nearby);
            if (tick < 0 || step < 0 || !Double.isFinite(allowance) || allowance < 0) {
                throw new IllegalArgumentException("invalid deck movement window");
            }
        }
    }

    enum Status {
        ACCEPTED, DUPLICATE, WRONG_SHIP, FUTURE_STEP, TOO_FAR, EMBEDDED, BLOCKED, GROUND_MISMATCH
    }

    /** Only a resolved move can change support. An early refusal leaves the server's prior record intact. */
    record Decision(Status status, ModelPoint feet, boolean onDeck) {
        boolean resolved() {
            return status == Status.ACCEPTED || status == Status.BLOCKED || status == Status.GROUND_MISMATCH;
        }
    }

    Decision check(AboardWire.Move move, AboardWire.Lookup ships, Deck deck) {
        var support = deck.support();
        var start = support.feet();
        if (move.incarnation() != support.incarnation()
                || ships.resolve(move.visit(), move.number()).filter(support.ship()::equals).isEmpty()) {
            return new Decision(Status.WRONG_SHIP, start, false);
        }
        if (move.sequence() <= lastSequence) {
            return new Decision(Status.DUPLICATE, start, false);
        }
        if (deck.tick() < tick) {
            throw new IllegalArgumentException("server tick went backwards");
        }
        if (deck.tick() != tick) {
            tick = deck.tick();
            spent = 0;
        }
        lastSequence = move.sequence();
        if (move.drawnStep() > deck.step()) {
            return new Decision(Status.FUTURE_STEP, start, false);
        }
        var wanted = move.feet().minus(start);
        double distance = wanted.length();
        if (!Double.isFinite(distance) || distance > deck.allowance() - spent) {
            return new Decision(Status.TOO_FAR, start, false);
        }
        var swept = DeckStep.moveHeld(deck.frame(), start, deck.half(), wanted, deck.nearby());
        if (swept.slide().embedded()) {
            return new Decision(Status.EMBEDDED, start, false);
        }
        spent += distance;
        if (swept.feet().minus(move.feet()).length() > 1e-7) {
            return new Decision(Status.BLOCKED, swept.feet(), swept.onDeck());
        }
        Status status = move.onGround() == swept.onDeck() ? Status.ACCEPTED : Status.GROUND_MISMATCH;
        return new Decision(status, swept.feet(), swept.onDeck());
    }
}
